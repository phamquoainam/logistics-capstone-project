-- Combined Finance and Station TEST only. A deduction approval is evidence,
-- never a cash receipt or a journal entry. No legacy balance is inferred.
DO $scope$
BEGIN
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=current_user AND NOT rolcanlogin
                      AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb
                      AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_get_userbyid((SELECT nspowner FROM pg_namespace WHERE nspname='finance'))<>current_user
       OR pg_has_role('${runtimeRole}', current_user, 'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
            'dispatch.lock_counter_revision(uuid,bigint,uuid,bigint,uuid)','EXECUTE')
    THEN RAISE EXCEPTION 'FREIGHT_TEST_SCOPE_REQUIRED'; END IF;
END $scope$;

ALTER TABLE finance.freight_transaction
    DROP CONSTRAINT freight_transaction_policy_check,
    DROP CONSTRAINT freight_transaction_obligation_id_key,
    ALTER COLUMN counter_id DROP NOT NULL,
    ALTER COLUMN counter_version DROP NOT NULL,
    ALTER COLUMN site_id DROP NOT NULL,
    ADD COLUMN organization_id uuid,
    ADD COLUMN shipment_id uuid REFERENCES orders.organization_booking_receipt(target_id),
    ADD COLUMN revision bigint,
    ADD COLUMN charge_vnd bigint,
    ADD COLUMN paid_vnd bigint,
    ADD COLUMN deducted_vnd bigint,
    ADD COLUMN assignment_id uuid,
    ADD COLUMN assignment_version bigint,
    ADD COLUMN audit_id uuid UNIQUE,
    ADD COLUMN source_receipt_ref uuid UNIQUE,
    ADD COLUMN reason_code text,
    ADD CONSTRAINT freight_revision_once UNIQUE(obligation_id,revision),
    ADD CONSTRAINT freight_approval_reference UNIQUE
        (receipt_id,obligation_id,revision,amount_vnd,charge_vnd,paid_vnd,deducted_vnd),
    ADD CONSTRAINT freight_operation_shape CHECK ((
        (policy='DEC11_STATION_CASH_V1' AND num_nonnulls(counter_id,counter_version,site_id)=3
            AND num_nonnulls(organization_id,shipment_id,revision,charge_vnd,paid_vnd,deducted_vnd,
                assignment_id,assignment_version,audit_id,source_receipt_ref,reason_code)=0)
        OR (policy='DEC-19' AND num_nonnulls(counter_id,counter_version,site_id)=0
            AND num_nulls(organization_id,shipment_id,revision,charge_vnd,paid_vnd,deducted_vnd,
                assignment_id,assignment_version,audit_id,source_receipt_ref,reason_code)=0
            AND revision>0 AND assignment_version>0 AND charge_vnd>0
            AND paid_vnd BETWEEN 0 AND charge_vnd
            AND deducted_vnd BETWEEN 0 AND charge_vnd-paid_vnd
            AND amount_vnd<=charge_vnd-paid_vnd-deducted_vnd
            AND reason_code ~ '^[A-Z][A-Z0-9_]{0,63}$')
    ) IS TRUE);

CREATE UNIQUE INDEX station_payment_once ON finance.freight_transaction(obligation_id)
    WHERE policy='DEC11_STATION_CASH_V1';

-- Existing Station rules, including the deferred balanced pair, still apply to every cash receipt.
-- The mandatory site in freight_entry makes a non-cash approval ineligible for a posting.
DROP TRIGGER verify_station_payment ON finance.freight_transaction;
DROP TRIGGER verify_station_entries ON finance.freight_transaction;
CREATE TRIGGER verify_station_payment BEFORE INSERT ON finance.freight_transaction
    FOR EACH ROW WHEN (NEW.policy='DEC11_STATION_CASH_V1') EXECUTE FUNCTION finance.guard_station_payment();
CREATE CONSTRAINT TRIGGER verify_station_entries AFTER INSERT ON finance.freight_transaction
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.policy='DEC11_STATION_CASH_V1')
    EXECUTE FUNCTION finance.guard_station_payment();

-- The owning application verifies the signed document assignment, full balance receipt
-- and blocking controls through commit. A bare UNPAID Booking is never such a receipt.
CREATE FUNCTION finance.guard_freight_approval() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $approval$
DECLARE prior finance.freight_transaction;
BEGIN
    IF current_setting('transaction_isolation')<>'read committed' OR NEW.organization_id IS NULL
       OR EXISTS (SELECT FROM jsonb_each_text(to_jsonb(NEW)) f
                  WHERE f.value='00000000-0000-0000-0000-000000000000') THEN
        RAISE EXCEPTION 'FREIGHT_APPROVAL_INVALID' USING ERRCODE='23514';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/org/'||NEW.organization_id,0));
    NEW.recorded_at:=clock_timestamp();
    NEW.posting_xid:=pg_current_xact_id();
    IF NOT EXISTS (SELECT FROM finance.pilot_shipping_obligation
        WHERE id=NEW.obligation_id AND organization_id=NEW.organization_id AND shipment_id=NEW.shipment_id
          AND owner_type='BUSINESS' AND policy_version='BR13-BUSINESS-LOCAL-01'
          AND currency='VND' AND payer='SENDER' AND method='CASH_ON_HANDOVER' AND state='UNPAID'
          AND amount_vnd=NEW.charge_vnd AND created_at<=NEW.recorded_at AND xmin<>NEW.posting_xid::xid)
    THEN RAISE EXCEPTION 'FREIGHT_ORIGINAL_UNAVAILABLE' USING ERRCODE='23514'; END IF;

    SELECT * INTO prior FROM finance.freight_transaction
     WHERE obligation_id=NEW.obligation_id AND policy='DEC-19' ORDER BY revision DESC LIMIT 1;
    IF NOT FOUND THEN
        IF NEW.revision<>1 OR NEW.deducted_vnd<>0 THEN
            RAISE EXCEPTION 'FREIGHT_HISTORY_MISSING' USING ERRCODE='23514';
        END IF;
    ELSIF NEW.revision<>prior.revision+1 OR NEW.paid_vnd<prior.paid_vnd
       OR NEW.recorded_at<prior.recorded_at OR NEW.deducted_vnd<>prior.deducted_vnd+prior.amount_vnd
       OR NOT EXISTS (SELECT FROM finance.cod_settlement_deduction d
                       WHERE d.evidence_id=prior.receipt_id AND d.xmin<>NEW.posting_xid::xid) THEN
        RAISE EXCEPTION 'FREIGHT_APPROVAL_STALE' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $approval$;
REVOKE ALL ON FUNCTION finance.guard_freight_approval() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER verify_freight_approval BEFORE INSERT ON finance.freight_transaction
    FOR EACH ROW WHEN (NEW.policy='DEC-19') EXECUTE FUNCTION finance.guard_freight_approval();

-- All seven child fields are mandatory. Validate existing rows as well as future allocations.
ALTER TABLE finance.cod_settlement_deduction ADD CONSTRAINT settlement_original_approval
    FOREIGN KEY(evidence_id,charge_id,evidence_version,approved_vnd,charge_vnd,paid_vnd,deducted_vnd)
    REFERENCES finance.freight_transaction
        (receipt_id,obligation_id,revision,amount_vnd,charge_vnd,paid_vnd,deducted_vnd);

CREATE FUNCTION finance.guard_freight_allocation() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $allocation$
BEGIN
    IF NOT EXISTS (SELECT FROM finance.freight_transaction f
        JOIN finance.cod_settlement s ON s.organization_id=f.organization_id
        WHERE s.settlement_id=NEW.settlement_id AND f.receipt_id=NEW.evidence_id
          AND f.policy='DEC-19' AND f.posting_xid<>pg_current_xact_id() AND f.recorded_at<=s.prepared_at)
    THEN RAISE EXCEPTION 'FREIGHT_APPROVAL_UNAVAILABLE' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END $allocation$;
REVOKE ALL ON FUNCTION finance.guard_freight_allocation() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER verify_freight_allocation BEFORE INSERT ON finance.cod_settlement_deduction
    FOR EACH ROW EXECUTE FUNCTION finance.guard_freight_allocation();
