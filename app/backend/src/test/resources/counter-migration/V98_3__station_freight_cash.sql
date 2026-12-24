-- Group D. Station walk-in only. No change to the original UNPAID snapshot.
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

CREATE TABLE finance.freight_transaction (
    receipt_id uuid PRIMARY KEY CHECK (receipt_id <> '00000000-0000-0000-0000-000000000000'),
    obligation_id uuid NOT NULL UNIQUE REFERENCES finance.pilot_shipping_obligation(id),
    counter_id uuid NOT NULL UNIQUE,
    counter_version bigint NOT NULL CHECK (counter_version > 0),
    site_id uuid NOT NULL,
    actor_id uuid NOT NULL REFERENCES identity.user_account(id),
    operation_key uuid NOT NULL UNIQUE CHECK (operation_key <> '00000000-0000-0000-0000-000000000000'),
    content_digest bytea NOT NULL CHECK (octet_length(content_digest)=32),
    amount_vnd bigint NOT NULL CHECK (amount_vnd>0),
    currency text NOT NULL CHECK (currency='VND'),
    policy text NOT NULL CHECK (policy='DEC11_STATION_CASH_V1'),
    recorded_at timestamptz NOT NULL CHECK (isfinite(recorded_at)),
    posting_xid xid8 NOT NULL,
    UNIQUE(receipt_id,site_id,amount_vnd)
);

CREATE TABLE finance.freight_entry (
    receipt_id uuid NOT NULL,
    site_id uuid NOT NULL,
    amount_vnd bigint NOT NULL CHECK (amount_vnd>0),
    side text NOT NULL,
    account text NOT NULL,
    PRIMARY KEY(receipt_id,side),
    FOREIGN KEY(receipt_id,site_id,amount_vnd)
        REFERENCES finance.freight_transaction(receipt_id,site_id,amount_vnd),
    CHECK ((side='DEBIT' AND account='STATION_CASH') OR (side='CREDIT' AND account='FREIGHT_OFFSET'))
);

REVOKE ALL ON finance.freight_transaction,finance.freight_entry FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON finance.freight_transaction,finance.freight_entry TO "${runtimeRole}";

CREATE FUNCTION finance.guard_station_payment() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $payment$
DECLARE due finance.pilot_shipping_obligation; proof record;
BEGIN
    SELECT * INTO due FROM finance.pilot_shipping_obligation
     WHERE id=NEW.obligation_id AND owner_type='WALK_IN' AND policy_version='J3-STATION-UNPAID-V1'
       AND state='UNPAID' AND currency='VND' AND payer='SENDER' AND method='CASH_ON_HANDOVER'
       AND counter_transaction_id=NEW.counter_id AND counter_transaction_version=NEW.counter_version
       AND counter_site_id=NEW.site_id AND counter_operator_id=NEW.actor_id AND amount_vnd=NEW.amount_vnd;
    IF NOT FOUND THEN RAISE EXCEPTION 'FREIGHT_OBLIGATION_MISMATCH' USING ERRCODE='23514'; END IF;
    SELECT * INTO STRICT proof FROM dispatch.lock_counter_revision(
        NEW.counter_id,NEW.counter_version,NEW.site_id,due.counter_site_version,NEW.actor_id);
    IF proof.input_fingerprint IS DISTINCT FROM due.counter_input_fingerprint
       OR NEW.content_digest IS DISTINCT FROM sha256(uuid_send(NEW.obligation_id)
            || uuid_send(NEW.operation_key) || int8send(NEW.amount_vnd))
    THEN RAISE EXCEPTION 'FREIGHT_BINDING_MISMATCH' USING ERRCODE='23514'; END IF;
    IF TG_WHEN='BEFORE' THEN
        NEW.recorded_at:=clock_timestamp();
        NEW.posting_xid:=pg_current_xact_id();
        IF NEW.recorded_at<due.created_at THEN
            RAISE EXCEPTION 'FREIGHT_TIME_INVALID' USING ERRCODE='23514';
        END IF;
        RETURN NEW;
    END IF;
    -- The FK and (receipt_id,side) key make two matching rows a balanced pair.
    IF (SELECT count(*) FROM finance.freight_entry WHERE receipt_id=NEW.receipt_id)<>2 THEN
        RAISE EXCEPTION 'FREIGHT_ENTRIES_REQUIRED' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $payment$;
REVOKE ALL ON FUNCTION finance.guard_station_payment() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER verify_station_payment BEFORE INSERT ON finance.freight_transaction
    FOR EACH ROW EXECUTE FUNCTION finance.guard_station_payment();
CREATE CONSTRAINT TRIGGER verify_station_entries AFTER INSERT ON finance.freight_transaction
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.guard_station_payment();

CREATE FUNCTION finance.reject_freight_change() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $immutable$
BEGIN
    RAISE EXCEPTION 'FREIGHT_HISTORY_IMMUTABLE' USING ERRCODE='23514';
END $immutable$;
REVOKE ALL ON FUNCTION finance.reject_freight_change() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER immutable_transaction BEFORE UPDATE OR DELETE OR TRUNCATE ON finance.freight_transaction
    FOR EACH STATEMENT EXECUTE FUNCTION finance.reject_freight_change();
CREATE TRIGGER immutable_entries BEFORE UPDATE OR DELETE OR TRUNCATE ON finance.freight_entry
    FOR EACH STATEMENT EXECUTE FUNCTION finance.reject_freight_change();
