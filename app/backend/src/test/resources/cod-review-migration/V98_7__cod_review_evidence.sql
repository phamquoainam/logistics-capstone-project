-- FIN-E-EVIDENCE-TEST-1. Opt-in only, after the V91 Booking contract.
-- One chain per obligation. COVERAGE attests the scope, never a clear result.
CREATE TABLE finance.cod_review_evidence (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    shipment_id uuid NOT NULL,
    obligation_id uuid NOT NULL,
    environment text NOT NULL CHECK (environment='TEST'),
    policy_version text NOT NULL CHECK (policy_version='DEC-19'),
    revision bigint NOT NULL CHECK (revision>0),
    kind text NOT NULL CHECK (kind IN ('COVERAGE','CONTROL','BALANCE','REVOKE')),
    source_id uuid NOT NULL UNIQUE,
    source_version bigint NOT NULL CHECK (source_version>0),
    source_digest bytea NOT NULL CHECK (octet_length(source_digest)=32 AND source_digest<>decode(repeat('00',32),'hex')),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    actor_id uuid,
    assignment_id uuid,
    assignment_version bigint CHECK (assignment_version>0),
    case_id uuid,
    case_version bigint CHECK (case_version>0),
    original_key uuid,
    business_date date CHECK (isfinite(business_date)),
    valid_until timestamptz CHECK (isfinite(valid_until) AND valid_until>recorded_at),
    disputed boolean,
    held boolean,
    restricted boolean,
    charge_vnd bigint CHECK (charge_vnd>0),
    paid_vnd bigint CHECK (paid_vnd>=0),
    deducted_vnd bigint CHECK (deducted_vnd>=0),
    UNIQUE(obligation_id,revision),
    UNIQUE(actor_id,original_key),
    FOREIGN KEY(obligation_id,shipment_id,environment) REFERENCES finance.cod_obligation(id,shipment_id,environment),
    CHECK (num_nonnulls(actor_id,assignment_id,assignment_version,case_id,case_version,original_key,business_date)
           = CASE WHEN kind='COVERAGE' THEN 0 ELSE 7 END),
    CHECK ((valid_until IS NOT NULL) = (kind IN ('CONTROL','BALANCE'))),
    CHECK (num_nonnulls(disputed,held,restricted) = CASE WHEN kind='CONTROL' THEN 3 ELSE 0 END),
    CHECK (num_nonnulls(charge_vnd,paid_vnd,deducted_vnd) = CASE WHEN kind='BALANCE' THEN 3 ELSE 0 END),
    CHECK (paid_vnd<=charge_vnd AND deducted_vnd<=charge_vnd-paid_vnd)
);

CREATE FUNCTION finance.guard_cod_review_evidence() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE prior finance.cod_review_evidence%ROWTYPE;
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'COD_REVIEW_IMMUTABLE' USING ERRCODE='23514';
    END IF;
    IF EXISTS (SELECT FROM jsonb_each_text(to_jsonb(NEW)) f
               WHERE f.value='00000000-0000-0000-0000-000000000000') THEN
        RAISE EXCEPTION 'COD_REVIEW_INVALID' USING ERRCODE='23514';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/org/'||NEW.organization_id,0));
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/obligation/'||NEW.obligation_id,0));
    IF NOT EXISTS (SELECT FROM finance.cod_obligation o WHERE o.id=NEW.obligation_id
          AND o.organization_id=NEW.organization_id AND o.shipment_id=NEW.shipment_id
          AND o.environment='TEST' AND o.policy_version='BUSINESS_COD_CASH_V1' AND o.currency='VND'
          AND (NEW.kind<>'COVERAGE' OR o.xmin=pg_current_xact_id()::xid)
          AND (NEW.kind<>'BALANCE' OR EXISTS (
              SELECT FROM finance.pilot_shipping_obligation f
              WHERE f.shipment_id=o.shipment_id AND f.organization_id=o.organization_id
                AND f.quote_id=o.quote_id AND f.owner_type='BUSINESS' AND f.currency='VND'
                AND f.amount_vnd=NEW.charge_vnd AND f.payer='SENDER'
                AND f.policy_version='BR13-BUSINESS-LOCAL-01' AND f.method='CASH_ON_HANDOVER'
                AND f.xmin<>pg_current_xact_id()::xid))) THEN
        RAISE EXCEPTION 'COD_REVIEW_BINDING' USING ERRCODE='23514';
    END IF;
    SELECT * INTO prior FROM finance.cod_review_evidence WHERE obligation_id=NEW.obligation_id
      ORDER BY revision DESC LIMIT 1;
    NEW.recorded_at:=clock_timestamp();
    IF NEW.revision<>coalesce(prior.revision,0)+1 OR NEW.recorded_at<prior.recorded_at
       OR (CASE NEW.kind
          WHEN 'COVERAGE' THEN prior.id IS NULL
          WHEN 'CONTROL' THEN prior.kind IN ('COVERAGE','REVOKE')
          WHEN 'BALANCE' THEN prior.kind='CONTROL' AND prior.business_date=NEW.business_date
               AND prior.actor_id=NEW.actor_id AND prior.valid_until>NEW.recorded_at
               AND NOT (prior.disputed OR prior.held OR prior.restricted)
               AND prior.source_digest<>NEW.source_digest
          WHEN 'REVOKE' THEN prior.kind IN ('CONTROL','BALANCE') AND prior.business_date=NEW.business_date
          ELSE false END) IS NOT TRUE THEN
        RAISE EXCEPTION 'COD_REVIEW_SEQUENCE' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION finance.guard_cod_review_evidence() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER cod_review_write BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_review_evidence
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_review_evidence();
CREATE TRIGGER cod_review_truncate BEFORE TRUNCATE ON finance.cod_review_evidence
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_cod_review_evidence();
REVOKE ALL ON finance.cod_review_evidence FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON finance.cod_review_evidence TO "${runtimeRole}";
