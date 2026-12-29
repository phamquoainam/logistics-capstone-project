-- DEC-09 isolated TEST only. No executable authority is installed here.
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

-- One full reversal per original Station collection. This pilot has no
-- partial cash payments or independent adjustments. Never include DEC-19.
CREATE TABLE finance.freight_refund (
    receipt_id uuid PRIMARY KEY,
    operation_key uuid NOT NULL UNIQUE,
    payment_id uuid NOT NULL UNIQUE,
    obligation_id uuid NOT NULL REFERENCES finance.pilot_shipping_obligation(id),
    site_id uuid NOT NULL,
    amount_vnd bigint NOT NULL CHECK (amount_vnd > 0),
    approval_id uuid NOT NULL UNIQUE,
    approver_id uuid NOT NULL REFERENCES identity.user_account(id),
    executor_id uuid NOT NULL REFERENCES identity.user_account(id),
    cancellation_id uuid NOT NULL,
    execution_proof uuid NOT NULL UNIQUE,
    reason_code text NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp() CHECK (isfinite(recorded_at)),
    FOREIGN KEY (payment_id,site_id,amount_vnd)
        REFERENCES finance.freight_transaction(receipt_id,site_id,amount_vnd),
    CHECK (executor_id <> approver_id AND receipt_id <> payment_id),
    CHECK ('00000000-0000-0000-0000-000000000000'::uuid <> ALL
        (ARRAY[receipt_id,operation_key,approval_id,cancellation_id,execution_proof,approver_id,executor_id]))
);

CREATE FUNCTION finance.check_freight_refund() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
BEGIN
    NEW.recorded_at := clock_timestamp();
    IF NOT EXISTS (
        SELECT FROM finance.freight_transaction t
         WHERE t.receipt_id=NEW.payment_id AND t.obligation_id=NEW.obligation_id
           AND t.policy='DEC11_STATION_CASH_V1' AND t.currency='VND'
           AND t.posting_xid<>pg_current_xact_id() AND t.recorded_at<=NEW.recorded_at
           AND (SELECT count(*) FROM finance.freight_entry e WHERE e.receipt_id=t.receipt_id)=2
    ) THEN RAISE EXCEPTION 'ORIGINAL_CASH_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END $guard$;
REVOKE ALL ON FUNCTION finance.check_freight_refund() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER verify_refund BEFORE INSERT ON finance.freight_refund
    FOR EACH ROW EXECUTE FUNCTION finance.check_freight_refund();
CREATE TRIGGER immutable_refund BEFORE UPDATE OR DELETE OR TRUNCATE ON finance.freight_refund
    FOR EACH STATEMENT EXECUTE FUNCTION finance.reject_freight_change();

-- A single immutable fact represents both sides. No second writable balance.
CREATE VIEW finance.freight_refund_entry WITH (security_invoker=true) AS
    SELECT r.receipt_id,r.payment_id,r.site_id,r.amount_vnd,e.account,
           CASE e.side WHEN 'DEBIT' THEN 'CREDIT' ELSE 'DEBIT' END AS side
      FROM finance.freight_refund r JOIN finance.freight_entry e ON e.receipt_id=r.payment_id;
REVOKE ALL ON finance.freight_refund,finance.freight_refund_entry FROM PUBLIC,"${runtimeRole}";
