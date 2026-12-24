-- FIN03-HOLDER-ISOLATED-1. Isolated test location after V96.1 only.
-- The immutable PK is a single statement revision per original request line and side.
CREATE TABLE finance.cod_pending_holder_statement (
    id uuid PRIMARY KEY,
    environment text NOT NULL CHECK (environment='TEST'),
    request_id uuid NOT NULL,
    collection_id uuid NOT NULL,
    side text NOT NULL CHECK (side IN ('COURIER','CASHIER')),
    actor_id uuid NOT NULL,
    holder text NOT NULL CHECK (holder IN ('COURIER','CASHIER','UNKNOWN')),
    original_key uuid NOT NULL,
    audit_id uuid NOT NULL UNIQUE,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp() CHECK (isfinite(recorded_at)),
    FOREIGN KEY (request_id,collection_id) REFERENCES finance.cod_remittance_item,
    UNIQUE (request_id,collection_id,side),
    UNIQUE (environment,actor_id,original_key)
);

CREATE FUNCTION finance.guard_pending_holder_statement() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE
    req finance.cod_remittance_request%ROWTYPE;
    desk finance.cod_cashier_shift_revision%ROWTYPE;
BEGIN
    IF TG_OP <> 'INSERT' OR current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION 'HOLDER_WRITE_DENIED' USING ERRCODE='23514';
    END IF;
    IF '00000000-0000-0000-0000-000000000000'::uuid IN
        (NEW.id,NEW.request_id,NEW.collection_id,NEW.actor_id,NEW.original_key,NEW.audit_id) THEN
        RAISE EXCEPTION 'HOLDER_ID_INVALID' USING ERRCODE='23514';
    END IF;
    SELECT * INTO req FROM finance.cod_remittance_request WHERE id=NEW.request_id;
    IF NOT FOUND OR req.environment IS DISTINCT FROM NEW.environment THEN
        RAISE EXCEPTION 'HOLDER_REQUEST_INVALID' USING ERRCODE='23514';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.remittance/v1/shift/'||req.shift_id,0));
    SELECT * INTO desk FROM finance.cod_cashier_shift_revision
        WHERE shift_id=req.shift_id ORDER BY revision DESC LIMIT 1;
    NEW.recorded_at:=clock_timestamp();
    IF desk.shift_action IS DISTINCT FROM 'OPEN' OR desk.closed OR desk.revision<>req.shift_version
        OR desk.environment<>req.environment OR req.courier_id=desk.cashier_id
        OR NEW.recorded_at<desk.starts_at OR NEW.recorded_at>=desk.ends_at
        OR NEW.actor_id IS DISTINCT FROM (CASE NEW.side WHEN 'COURIER' THEN req.courier_id
                                                    WHEN 'CASHIER' THEN desk.cashier_id END)
        OR EXISTS (SELECT FROM finance.cod_count_receipt WHERE request_id=req.id)
        OR NOT EXISTS (
            SELECT FROM finance.cod_remittance_item i JOIN finance.cod_collection c ON c.id=i.collection_id
             WHERE i.request_id=req.id AND i.collection_id=NEW.collection_id AND c.environment=req.environment
               AND c.courier_id=req.courier_id AND c.cash_confirmed AND c.method='SIMULATED_CASH'
               AND c.obligation_id IS NOT NULL AND c.received_vnd=i.due_vnd) THEN
        RAISE EXCEPTION 'HOLDER_LINE_UNAVAILABLE' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION finance.guard_pending_holder_statement() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER cod_holder_guard BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_pending_holder_statement
    FOR EACH ROW EXECUTE FUNCTION finance.guard_pending_holder_statement();
CREATE TRIGGER cod_holder_truncate BEFORE TRUNCATE ON finance.cod_pending_holder_statement
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_pending_holder_statement();
REVOKE ALL ON finance.cod_pending_holder_statement FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON finance.cod_pending_holder_statement TO "${runtimeRole}";
