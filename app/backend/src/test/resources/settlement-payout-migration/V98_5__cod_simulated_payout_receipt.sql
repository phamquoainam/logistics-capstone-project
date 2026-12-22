-- FIN05-PAYOUT-RECEIPT-1. Isolated TEST only, after the DEC-19 settlement journal.
-- A committed receipt is independent of the later revision 4 projection.
CREATE TABLE finance.cod_simulated_payout_receipt (
    id uuid PRIMARY KEY CHECK (id<>'00000000-0000-0000-0000-000000000000'),
    organization_id uuid NOT NULL,
    settlement_id uuid NOT NULL UNIQUE,
    attempt_id uuid NOT NULL UNIQUE,
    original_key uuid NOT NULL,
    actor_id uuid NOT NULL,
    assignment_id uuid NOT NULL,
    assignment_version bigint NOT NULL CHECK (assignment_version>0),
    amount_vnd bigint NOT NULL CHECK (amount_vnd>0),
    outcome text NOT NULL CHECK (outcome IN ('SUCCEEDED','FAILED')),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    audit_id uuid NOT NULL UNIQUE CHECK (audit_id<>'00000000-0000-0000-0000-000000000000'),
    UNIQUE (actor_id,original_key),
    FOREIGN KEY (settlement_id,attempt_id)
        REFERENCES finance.cod_settlement_event(settlement_id,id)
);

CREATE FUNCTION finance.guard_simulated_payout_receipt() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'PAYOUT_RECEIPT_WRITE_DENIED' USING ERRCODE='23514';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/org/'||NEW.organization_id,0));
    NEW.recorded_at:=clock_timestamp();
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

REVOKE ALL ON FUNCTION finance.guard_simulated_payout_receipt() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER cod_simulated_payout_write BEFORE INSERT OR UPDATE OR DELETE
    ON finance.cod_simulated_payout_receipt FOR EACH ROW EXECUTE FUNCTION finance.guard_simulated_payout_receipt();
CREATE TRIGGER cod_simulated_payout_truncate BEFORE TRUNCATE
    ON finance.cod_simulated_payout_receipt FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_simulated_payout_receipt();
REVOKE ALL ON finance.cod_simulated_payout_receipt FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON finance.cod_simulated_payout_receipt TO "${runtimeRole}";
