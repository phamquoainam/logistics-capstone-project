-- E-BUSINESS-CLOCK-TEST-1, opt-in isolated TEST only.
DO $scope$ BEGIN
 IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
 OR NOT identity.local_staff_environment_matches('TEST') THEN RAISE EXCEPTION 'E_CLOCK_TEST_REQUIRED'; END IF;
END $scope$;
CREATE TABLE finance.e_test_business_clock(
 organization_id uuid NOT NULL,shipment_id uuid NOT NULL,obligation_id uuid NOT NULL,
 revision integer NOT NULL CHECK(revision IN(1,2)),business_date date NOT NULL,
 real_anchor timestamptz NOT NULL,business_anchor timestamptz NOT NULL,
 real_end timestamptz NOT NULL CHECK(isfinite(real_end)),
 environment text NOT NULL DEFAULT 'TEST' CHECK(environment='TEST'),
 PRIMARY KEY(organization_id,revision),
 FOREIGN KEY(obligation_id,shipment_id,environment) REFERENCES finance.cod_obligation(id,shipment_id,environment),
 CHECK(isfinite(real_anchor) AND isfinite(business_anchor) AND real_end>real_anchor),
 CHECK(business_anchor>=real_anchor AND business_anchor-real_anchor<=interval '1 day')
);
CREATE FUNCTION finance.guard_e_test_business_clock() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $clock$
DECLARE prior finance.e_test_business_clock%ROWTYPE; n bigint;
BEGIN
 IF TG_OP<>'INSERT' OR current_user<>pg_get_userbyid((SELECT relowner FROM pg_class
 WHERE oid='finance.e_test_business_clock'::regclass)) THEN RAISE EXCEPTION 'E_CLOCK_OWNER_ONLY'; END IF;
 PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/org/'||NEW.organization_id,0));
 IF NOT EXISTS(SELECT FROM finance.cod_obligation o JOIN finance.cod_review_evidence h
 ON h.obligation_id=o.id AND h.organization_id=o.organization_id AND h.shipment_id=o.shipment_id AND h.kind='COVERAGE'
 WHERE o.id=NEW.obligation_id AND o.shipment_id=NEW.shipment_id AND o.organization_id=NEW.organization_id
 AND o.environment='TEST' AND o.xmin IS DISTINCT FROM pg_current_xact_id()::xid)
 OR (SELECT count(*) FROM finance.cod_obligation WHERE organization_id=NEW.organization_id)<>1
 THEN RAISE EXCEPTION 'E_CLOCK_BINDING'; END IF;
 SELECT * INTO prior FROM finance.e_test_business_clock WHERE organization_id=NEW.organization_id ORDER BY revision DESC LIMIT 1;
 NEW.real_anchor:=clock_timestamp();
 IF NEW.revision=1 AND prior.organization_id IS NULL THEN
 NEW.business_anchor:=NEW.real_anchor;
 IF NEW.business_date<>(NEW.real_anchor AT TIME ZONE 'Asia/Ho_Chi_Minh')::date THEN RAISE EXCEPTION 'E_CLOCK_DAY'; END IF;
 ELSIF NEW.revision=2 AND prior.revision=1 AND
 (NEW.shipment_id,NEW.obligation_id,NEW.business_date,NEW.real_end) IS NOT DISTINCT FROM
 (prior.shipment_id,prior.obligation_id,prior.business_date,prior.real_end) THEN
 SELECT count(*) INTO n FROM finance.cod_obligation o
 JOIN finance.cod_collection c ON c.obligation_id=o.id AND c.received_vnd=o.amount_vnd
 JOIN finance.cod_remittance_item i ON i.collection_id=c.id AND i.previous_request_id IS NULL
 JOIN finance.cod_remittance_request r ON r.id=i.request_id AND r.courier_id=c.courier_id
 JOIN finance.cod_count_receipt t ON t.request_id=r.id AND t.cashier_id<>c.courier_id
 JOIN finance.cod_count_item k ON k.request_id=r.id AND k.collection_id=c.id
 JOIN finance.cod_shift_close_item x ON x.request_id=r.id AND x.collection_id=c.id AND x.count_receipt_id=t.id
 JOIN finance.cod_cashier_shift_revision z ON z.shift_id=x.shift_id AND z.revision=x.close_version
 WHERE o.id=NEW.obligation_id AND o.organization_id=NEW.organization_id AND o.shipment_id=NEW.shipment_id
 AND c.environment='TEST' AND r.environment='TEST' AND t.environment='TEST' AND z.environment='TEST'
 AND z.closed AND z.cashier_id=t.cashier_id AND z.recorded_at>=t.recorded_at AND x.holder='CASHIER'
 AND k.counted_vnd=o.amount_vnd AND k.accepted_vnd=o.amount_vnd AND i.declared_vnd=o.amount_vnd
 AND k.outstanding_vnd=0 AND k.excess_vnd=0 AND k.discrepancy_id IS NULL
 AND z.xmin IS DISTINCT FROM pg_current_xact_id()::xid
 AND (SELECT count(*) FROM finance.cod_collection_item WHERE collection_id=c.id)=2
 AND NOT EXISTS(SELECT FROM dispatch.operational_site_assignment a
 JOIN finance.cod_cashier_shift_revision s ON s.shift_id=r.shift_id AND s.revision=r.shift_version
 WHERE a.site_id=s.station_id AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp()
 AND a.effective_to>clock_timestamp() AND a.permission IN
 ('DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','COD_COLLECTION_READ','COD_COLLECTION_CONFIRM',
 'COD_CASHIER_ASSIGN','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE'));
 IF n<>1 OR EXISTS(SELECT FROM finance.cod_reconciliation_period WHERE organization_id=NEW.organization_id)
 THEN RAISE EXCEPTION 'E_CLOCK_FIN03_AND_CLEANUP_REQUIRED'; END IF;
 NEW.business_anchor:=greatest(NEW.real_anchor,
 ((NEW.business_date+1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')+interval '1 microsecond');
 ELSE RAISE EXCEPTION 'E_CLOCK_SINGLE_ADVANCE'; END IF;
 RETURN NEW;
END $clock$;
CREATE TRIGGER e_clock_write BEFORE INSERT OR UPDATE OR DELETE ON finance.e_test_business_clock
 FOR EACH ROW EXECUTE FUNCTION finance.guard_e_test_business_clock();
CREATE TRIGGER e_clock_truncate BEFORE TRUNCATE ON finance.e_test_business_clock
 FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_e_test_business_clock();
REVOKE ALL ON finance.e_test_business_clock FROM PUBLIC,"${runtimeRole}";
GRANT SELECT ON finance.e_test_business_clock TO "${runtimeRole}";
REVOKE ALL ON FUNCTION finance.guard_e_test_business_clock() FROM PUBLIC,"${runtimeRole}";
CREATE FUNCTION finance.e_test_business_now(org uuid) RETURNS timestamptz
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $clock$
DECLARE basis finance.e_test_business_clock%ROWTYPE; actual timestamptz; present boolean;
BEGIN
 IF org IS NULL OR org='00000000-0000-0000-0000-000000000000'
 OR current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
 OR NOT identity.local_staff_environment_matches('TEST') THEN RAISE EXCEPTION 'E_CLOCK_SCOPE'; END IF;
 PERFORM pg_advisory_xact_lock_shared(hashtextextended('finance.reconciliation/v1/org/'||org,0));
 SELECT * INTO basis FROM finance.e_test_business_clock WHERE organization_id=org ORDER BY revision DESC LIMIT 1;
 present:=FOUND; actual:=clock_timestamp();
 IF NOT present THEN RETURN actual; END IF;
 IF actual>=basis.real_end OR actual<basis.real_anchor THEN RAISE EXCEPTION 'E_CLOCK_EXPIRED'; END IF;
 RETURN actual+(basis.business_anchor-basis.real_anchor);
END $clock$;
REVOKE ALL ON FUNCTION finance.e_test_business_now(uuid) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION finance.e_test_business_now(uuid) TO "${runtimeRole}";

CREATE OR REPLACE FUNCTION finance.guard_reconciliation_write() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE
    period finance.cod_reconciliation_period%ROWTYPE;
    due finance.cod_obligation%ROWTYPE;
    cash finance.cod_collection%ROWTYPE;
    req finance.cod_remittance_request%ROWTYPE;
    tally finance.cod_count_receipt%ROWTYPE;
    item finance.cod_count_item%ROWTYPE;
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'RECONCILIATION_WRITE_DENIED' USING ERRCODE='23514';
    END IF;
    IF EXISTS (SELECT FROM jsonb_each_text(to_jsonb(NEW)) f
               WHERE f.value='00000000-0000-0000-0000-000000000000') THEN
        RAISE EXCEPTION 'RECONCILIATION_ID_INVALID' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='cod_reconciliation_period' THEN
        PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/org/'||NEW.organization_id,0));
        NEW.closed_at:=finance.e_test_business_now(NEW.organization_id);
        IF EXISTS (SELECT FROM finance.cod_reconciliation_period
                   WHERE organization_id=NEW.organization_id AND business_date>=NEW.business_date) THEN
            RAISE EXCEPTION 'RECONCILIATION_DAY_CLOSED' USING ERRCODE='23514';
        END IF;
        RETURN NEW;
    END IF;
    SELECT * INTO due FROM finance.cod_obligation WHERE id=NEW.obligation_id;
    IF NOT FOUND OR due.environment<>'TEST' OR due.policy_version<>'BUSINESS_COD_CASH_V1'
        OR due.currency<>'VND' THEN
        RAISE EXCEPTION 'RECONCILIATION_OBLIGATION_INVALID' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='cod_discrepancy_revision' THEN
        PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/org/'||due.organization_id,0));
        NEW.recorded_at:=clock_timestamp();
        IF NOT EXISTS (SELECT FROM finance.cod_count_item i
                       JOIN finance.cod_collection c ON c.id=i.collection_id
                       WHERE c.obligation_id=due.id AND i.discrepancy_id=NEW.source_ref
                         AND c.environment='TEST' AND NEW.source_version=1) THEN
            RAISE EXCEPTION 'RECONCILIATION_DISCREPANCY_UNVERIFIED' USING ERRCODE='23514';
        END IF;
        RETURN NEW;
    END IF;
    SELECT * INTO period FROM finance.cod_reconciliation_period
     WHERE id=NEW.period_id AND xmin=pg_current_xact_id()::xid;
    IF NOT FOUND OR period.organization_id<>due.organization_id OR NEW.shipment_id<>due.shipment_id
        OR NEW.expected_vnd<>due.amount_vnd OR due.created_at>=period.ends_at THEN
        RAISE EXCEPTION 'RECONCILIATION_LINE_INVALID' USING ERRCODE='23514';
    END IF;
    IF (SELECT count(*) FROM finance.cod_reconciliation_line WHERE period_id=NEW.period_id)>=period.line_count THEN
        RAISE EXCEPTION 'RECONCILIATION_LINE_LIMIT' USING ERRCODE='23514';
    END IF;
    IF NEW.collection_id IS NOT NULL THEN
        SELECT * INTO cash FROM finance.cod_collection WHERE id=NEW.collection_id;
        IF NOT FOUND OR cash.obligation_id<>due.id OR cash.environment<>due.environment
            OR cash.received_vnd<>NEW.collected_vnd OR cash.collected_at>=period.ends_at OR cash.collected_at<due.created_at
            OR cash.courier_id=period.actor_id OR NOT cash.cash_confirmed OR cash.method<>'SIMULATED_CASH' THEN
            RAISE EXCEPTION 'RECONCILIATION_COLLECTION_INVALID' USING ERRCODE='23514';
        END IF;
    END IF;
    IF NEW.request_id IS NOT NULL THEN
        SELECT * INTO req FROM finance.cod_remittance_request WHERE id=NEW.request_id;
        IF NOT FOUND OR req.courier_id<>cash.courier_id OR req.environment<>due.environment
            OR req.recorded_at>=period.ends_at OR req.recorded_at<cash.collected_at THEN
            RAISE EXCEPTION 'RECONCILIATION_REQUEST_INVALID' USING ERRCODE='23514';
        END IF;
    END IF;
    IF NEW.count_receipt_id IS NOT NULL THEN
        SELECT * INTO tally FROM finance.cod_count_receipt WHERE id=NEW.count_receipt_id;
        IF NOT FOUND OR tally.request_id<>req.id OR tally.environment<>due.environment
            OR tally.recorded_at>=period.ends_at OR tally.recorded_at<req.recorded_at
            OR tally.cashier_id IN (period.actor_id,req.courier_id) THEN
            RAISE EXCEPTION 'RECONCILIATION_RECEIPT_INVALID' USING ERRCODE='23514';
        END IF;
        SELECT * INTO item FROM finance.cod_count_item
            WHERE request_id=req.id AND collection_id=cash.id;
        IF NOT FOUND OR item.accepted_vnd<>NEW.accepted_vnd OR (NEW.outcome='MATCHED' AND
            (item.discrepancy_id IS NOT NULL OR item.counted_vnd<>due.amount_vnd
             OR item.outstanding_vnd<>0 OR item.excess_vnd<>0)) THEN
            RAISE EXCEPTION 'RECONCILIATION_AMOUNT_INVALID' USING ERRCODE='23514';
        END IF;
    END IF;
    IF NEW.discrepancy_id IS NOT NULL AND NOT EXISTS (
        SELECT FROM finance.cod_discrepancy_revision d WHERE d.id=NEW.discrepancy_id
          AND d.obligation_id=due.id AND d.source_ref=item.discrepancy_id AND d.decision='OPEN') THEN
        RAISE EXCEPTION 'RECONCILIATION_CASE_INVALID' USING ERRCODE='23514';
    END IF;
    IF item.discrepancy_id IS NOT NULL AND NEW.discrepancy_id IS NULL THEN
        RAISE EXCEPTION 'RECONCILIATION_CASE_MISSING' USING ERRCODE='23514';
    END IF;
    IF NEW.outcome='MATCHED' AND EXISTS (SELECT FROM finance.cod_discrepancy_revision
                                        WHERE obligation_id=due.id AND decision='OPEN') THEN
        RAISE EXCEPTION 'RECONCILIATION_CASE_OPEN' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE OR REPLACE FUNCTION finance.guard_cod_settlement() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE
    org uuid;
    fresh boolean;
    batch finance.cod_settlement%ROWTYPE;
    prior finance.cod_settlement_event%ROWTYPE;
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'SETTLEMENT_WRITE_DENIED' USING ERRCODE='23514';
    END IF;
    IF EXISTS (SELECT FROM jsonb_each_text(to_jsonb(NEW)) f
               WHERE f.value='00000000-0000-0000-0000-000000000000') THEN
        RAISE EXCEPTION 'SETTLEMENT_ID_INVALID' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='cod_settlement' THEN
        org:=NEW.organization_id;
    ELSE
        SELECT organization_id INTO org FROM finance.cod_settlement WHERE settlement_id=NEW.settlement_id;
    END IF;
    IF org IS NULL THEN
        RAISE EXCEPTION 'SETTLEMENT_SCOPE_INVALID' USING ERRCODE='23514';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/org/'||org,0));
    IF TG_TABLE_NAME='cod_settlement' THEN
        NEW.prepared_at:=finance.e_test_business_now(org);
        IF NOT EXISTS (SELECT FROM finance.cod_reconciliation_period p
                       WHERE p.id=NEW.period_id AND p.organization_id=org AND p.policy_version='DEC-19'
                         AND p.revision=1 AND p.matched_vnd>=NEW.gross_vnd AND p.closed_at<=NEW.prepared_at
                         AND p.xmin<>pg_current_xact_id()::xid) THEN
            RAISE EXCEPTION 'SETTLEMENT_PERIOD_INVALID' USING ERRCODE='23514';
        END IF;
        RETURN NEW;
    END IF;

    SELECT * INTO STRICT batch FROM finance.cod_settlement WHERE settlement_id=NEW.settlement_id;
    SELECT xmin=pg_current_xact_id()::xid INTO fresh FROM finance.cod_settlement WHERE settlement_id=NEW.settlement_id;
    IF TG_TABLE_NAME='cod_settlement_event' THEN
        NEW.recorded_at:=finance.e_test_business_now(org);
        IF fresh IS DISTINCT FROM (NEW.revision=1)
           OR (NEW.revision=1 AND NEW.content_digest IS DISTINCT FROM batch.source_digest) THEN
            RAISE EXCEPTION 'SETTLEMENT_REVISION_INVALID' USING ERRCODE='23514';
        END IF;
        IF NEW.revision>1 THEN
            SELECT * INTO prior FROM finance.cod_settlement_event
             WHERE settlement_id=batch.settlement_id ORDER BY revision DESC LIMIT 1;
            IF NOT FOUND OR NEW.revision<>prior.revision+1 OR NEW.previous_id IS DISTINCT FROM prior.id
                OR NEW.recorded_at<prior.recorded_at
                OR (NEW.revision=3 AND (batch.net_vnd<=0 OR NEW.actor_id=prior.actor_id))
                OR (NEW.revision=4 AND (NEW.actor_id<>prior.actor_id OR NEW.original_key<>prior.original_key
                                        OR NEW.content_digest<>prior.content_digest)) THEN
                RAISE EXCEPTION 'SETTLEMENT_EVENT_INVALID' USING ERRCODE='23514';
            END IF;
        END IF;
        RETURN NEW;
    END IF;
    IF NOT fresh THEN
        RAISE EXCEPTION 'SETTLEMENT_FROZEN' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='cod_settlement_item' THEN
        IF NOT EXISTS (SELECT FROM finance.cod_reconciliation_line l WHERE l.period_id=batch.period_id
                       AND l.obligation_id=NEW.obligation_id AND l.shipment_id=NEW.shipment_id
                       AND l.outcome='MATCHED' AND l.accepted_vnd=NEW.amount_vnd
                       AND l.expected_vnd=NEW.amount_vnd AND l.collected_vnd=NEW.amount_vnd) THEN
            RAISE EXCEPTION 'SETTLEMENT_LINE_INVALID' USING ERRCODE='23514';
        END IF;
    ELSIF TG_TABLE_NAME='cod_settlement_deduction' THEN
        IF EXISTS (SELECT FROM finance.cod_settlement_deduction d
                    JOIN finance.cod_settlement s USING(settlement_id)
                   WHERE d.charge_id=NEW.charge_id AND (s.organization_id<>org OR d.charge_vnd<>NEW.charge_vnd
                       OR d.deducted_vnd+d.approved_vnd>NEW.deducted_vnd)) THEN
            RAISE EXCEPTION 'SETTLEMENT_DEDUCTION_INVALID' USING ERRCODE='23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE OR REPLACE FUNCTION finance.guard_simulated_payout_receipt() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'PAYOUT_RECEIPT_WRITE_DENIED' USING ERRCODE='23514';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/org/'||NEW.organization_id,0));
    NEW.recorded_at:=finance.e_test_business_now(NEW.organization_id);
    IF NOT EXISTS (
        SELECT FROM finance.cod_settlement s
        JOIN finance.cod_settlement_event e ON e.settlement_id=s.settlement_id
        JOIN finance.cod_settlement_event a ON a.settlement_id=e.settlement_id AND a.id=e.previous_id
        WHERE s.environment='TEST' AND s.currency='VND' AND s.policy_version='DEC-19'
          AND s.organization_id=NEW.organization_id AND s.settlement_id=NEW.settlement_id
          AND s.net_vnd=NEW.amount_vnd AND e.id=NEW.attempt_id
          AND e.revision=3 AND e.kind='PAYOUT_REQUESTED' AND e.content_digest=s.source_digest
          AND e.actor_id=NEW.actor_id AND e.assignment_id=NEW.assignment_id
          AND e.assignment_version=NEW.assignment_version AND e.original_key=NEW.original_key
          AND e.recorded_at<=NEW.recorded_at AND a.revision=2 AND a.kind='APPROVED'
          AND a.actor_id<>e.actor_id AND a.content_digest=e.content_digest
          AND pg_xact_status(e.xmin::text::xid8)='committed'
          AND NOT EXISTS (SELECT FROM finance.cod_settlement_event later
                          WHERE later.settlement_id=s.settlement_id AND later.revision>3)
    ) THEN
        RAISE EXCEPTION 'PAYOUT_INTENT_REQUIRED' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$guard$;
