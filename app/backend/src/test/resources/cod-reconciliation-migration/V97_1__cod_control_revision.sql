-- FIN04-CONTROLS-ISOLATED-1. TEST only. The issuer verifies independent, scoped
-- evidence and underlying actors in the same transaction. No implicit first record.
CREATE TABLE finance.cod_control_revision (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES merchant.organization(id),
    obligation_id uuid REFERENCES finance.cod_obligation(id),
    revision bigint NOT NULL CHECK (revision > 0),
    actor_id uuid NOT NULL,
    assignment_id uuid NOT NULL,
    assignment_version bigint NOT NULL CHECK (assignment_version > 0),
    evidence_id uuid NOT NULL,
    evidence_version bigint NOT NULL CHECK (evidence_version > 0),
    policy_version text NOT NULL CHECK (policy_version='DEC-19'),
    environment text NOT NULL CHECK (environment='TEST'),
    disputed boolean NOT NULL,
    held boolean NOT NULL,
    restricted boolean NOT NULL,
    content_digest bytea NOT NULL CHECK (octet_length(content_digest)=32),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    valid_until timestamptz NOT NULL CHECK (isfinite(valid_until) AND valid_until>recorded_at),
    original_key uuid NOT NULL,
    audit_id uuid NOT NULL UNIQUE,
    UNIQUE NULLS NOT DISTINCT (organization_id,obligation_id,revision),
    UNIQUE (actor_id,original_key),
    UNIQUE (evidence_id,evidence_version)
);

CREATE FUNCTION finance.guard_cod_control_revision() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE prior finance.cod_control_revision%ROWTYPE;
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'COD_CONTROL_WRITE_DENIED' USING ERRCODE='23514';
    END IF;
    IF EXISTS (SELECT FROM jsonb_each_text(to_jsonb(NEW)) f
               WHERE f.value='00000000-0000-0000-0000-000000000000') THEN
        RAISE EXCEPTION 'COD_CONTROL_ID_INVALID' USING ERRCODE='23514';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/org/'||NEW.organization_id,0));
    IF NOT EXISTS (SELECT FROM merchant.organization WHERE id=NEW.organization_id AND environment='TEST') THEN
        RAISE EXCEPTION 'COD_CONTROL_ORGANIZATION_INVALID' USING ERRCODE='23514';
    END IF;
    IF NEW.obligation_id IS NOT NULL THEN
        PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/obligation/'||NEW.obligation_id,0));
        IF NOT EXISTS (SELECT FROM finance.cod_obligation
                       WHERE id=NEW.obligation_id AND organization_id=NEW.organization_id AND environment='TEST'
                         AND policy_version='BUSINESS_COD_CASH_V1' AND currency='VND') THEN
            RAISE EXCEPTION 'COD_CONTROL_OBLIGATION_INVALID' USING ERRCODE='23514';
        END IF;
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/evidence/'||NEW.evidence_id,0));
    SELECT * INTO prior FROM finance.cod_control_revision WHERE evidence_id=NEW.evidence_id
      ORDER BY evidence_version DESC LIMIT 1;
    IF FOUND AND ((prior.organization_id,prior.obligation_id) IS DISTINCT FROM
                    (NEW.organization_id,NEW.obligation_id) OR NEW.evidence_version<=prior.evidence_version) THEN
        RAISE EXCEPTION 'COD_CONTROL_EVIDENCE_CONFLICT' USING ERRCODE='23514';
    END IF;
    SELECT * INTO prior FROM finance.cod_control_revision WHERE organization_id=NEW.organization_id
      AND obligation_id IS NOT DISTINCT FROM NEW.obligation_id ORDER BY revision DESC LIMIT 1;
    NEW.recorded_at:=clock_timestamp();
    IF NEW.revision<>coalesce(prior.revision,0)+1 OR NEW.recorded_at<prior.recorded_at THEN
        RAISE EXCEPTION 'COD_CONTROL_REVISION_INVALID' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION finance.guard_cod_control_revision() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER cod_control_revision_write BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_control_revision
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_control_revision();
CREATE TRIGGER cod_control_revision_truncate BEFORE TRUNCATE ON finance.cod_control_revision
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_cod_control_revision();
REVOKE ALL ON finance.cod_control_revision FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON finance.cod_control_revision TO "${runtimeRole}";
