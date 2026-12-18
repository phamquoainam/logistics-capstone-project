-- FIN04-RECON-ISOLATED-1. Finance TEST only, requires the V91 and V96 contracts.
-- The application holds source locks and verifies POD, restrictions and Identity to commit.
CREATE TABLE finance.cod_reconciliation_period (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    business_date date NOT NULL CHECK (isfinite(business_date)),
    zone_id text NOT NULL CHECK (zone_id='Asia/Ho_Chi_Minh'),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    policy_version text NOT NULL CHECK (policy_version='DEC-19'),
    assignment_id uuid NOT NULL,
    assignment_version bigint NOT NULL CHECK (assignment_version>0),
    revision bigint NOT NULL CHECK (revision=1),
    snapshot_digest bytea NOT NULL CHECK (octet_length(snapshot_digest)=32),
    line_count integer NOT NULL CHECK (line_count>0),
    matched_vnd bigint NOT NULL CHECK (matched_vnd>=0),
    actor_id uuid NOT NULL,
    original_key uuid NOT NULL,
    audit_id uuid NOT NULL UNIQUE,
    closed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (organization_id,business_date),
    UNIQUE (actor_id,original_key),
    CHECK (starts_at=business_date::timestamp AT TIME ZONE zone_id
       AND ends_at=(business_date+1)::timestamp AT TIME ZONE zone_id AND ends_at>starts_at
       AND closed_at>=ends_at AND isfinite(closed_at))
);

CREATE TABLE finance.cod_discrepancy_revision (
    id uuid PRIMARY KEY,
    case_id uuid NOT NULL,
    revision bigint NOT NULL CHECK (revision=1),
    obligation_id uuid NOT NULL REFERENCES finance.cod_obligation,
    source_ref uuid NOT NULL,
    source_version bigint NOT NULL CHECK (source_version>0),
    reason_code text NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    decision text NOT NULL CHECK (decision='OPEN'),
    correcting_receipt_id uuid CHECK (correcting_receipt_id IS NULL),
    actor_id uuid NOT NULL,
    original_key uuid NOT NULL,
    audit_id uuid NOT NULL UNIQUE,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (case_id,revision),
    UNIQUE (actor_id,original_key),
    UNIQUE (obligation_id,source_ref,source_version)
);

CREATE TABLE finance.cod_reconciliation_line (
    period_id uuid NOT NULL REFERENCES finance.cod_reconciliation_period,
    obligation_id uuid NOT NULL REFERENCES finance.cod_obligation,
    shipment_id uuid NOT NULL,
    collection_id uuid REFERENCES finance.cod_collection,
    request_id uuid REFERENCES finance.cod_remittance_request,
    count_receipt_id uuid REFERENCES finance.cod_count_receipt,
    discrepancy_id uuid REFERENCES finance.cod_discrepancy_revision,
    evidence_digest bytea NOT NULL CHECK (octet_length(evidence_digest)=32),
    expected_vnd bigint NOT NULL CHECK (expected_vnd>0),
    collected_vnd bigint,
    accepted_vnd bigint,
    outcome text NOT NULL CHECK (outcome IN ('MATCHED','EXCLUDED')),
    exclusion_reason text,
    PRIMARY KEY (period_id,obligation_id),
    FOREIGN KEY (request_id,collection_id) REFERENCES finance.cod_remittance_item,
    CHECK ((collection_id IS NULL)=(collected_vnd IS NULL)),
    CHECK (collected_vnd IS NULL OR collected_vnd>0),
    CHECK (request_id IS NULL OR collection_id IS NOT NULL),
    CHECK (count_receipt_id IS NULL OR request_id IS NOT NULL),
    CHECK ((count_receipt_id IS NULL)=(accepted_vnd IS NULL)),
    CHECK (accepted_vnd IS NULL OR accepted_vnd BETWEEN 0 AND collected_vnd),
    CHECK (CASE WHEN outcome='MATCHED' THEN
         exclusion_reason IS NULL AND discrepancy_id IS NULL AND accepted_vnd IS NOT NULL
         AND expected_vnd=collected_vnd AND collected_vnd=accepted_vnd
      ELSE exclusion_reason IS NOT NULL AND exclusion_reason ~ '^[A-Z][A-Z0-9_]{0,63}$' END)
);
CREATE UNIQUE INDEX cod_matching_once ON finance.cod_reconciliation_line(obligation_id) WHERE outcome='MATCHED';

CREATE FUNCTION finance.guard_reconciliation_write() RETURNS trigger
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
        NEW.closed_at:=clock_timestamp();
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

CREATE FUNCTION finance.check_reconciliation_period() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
BEGIN
    IF NOT (SELECT count(*)=NEW.line_count
            AND coalesce(sum(accepted_vnd) FILTER (WHERE outcome='MATCHED'),0)=NEW.matched_vnd
            FROM finance.cod_reconciliation_line WHERE period_id=NEW.id) THEN
        RAISE EXCEPTION 'RECONCILIATION_INCOMPLETE' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER cod_reconciliation_complete AFTER INSERT ON finance.cod_reconciliation_period
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.check_reconciliation_period();
REVOKE ALL ON FUNCTION finance.guard_reconciliation_write(),finance.check_reconciliation_period()
    FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER cod_reconciliation_period_guard BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_reconciliation_period
    FOR EACH ROW EXECUTE FUNCTION finance.guard_reconciliation_write();
CREATE TRIGGER cod_reconciliation_period_truncate BEFORE TRUNCATE ON finance.cod_reconciliation_period
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_reconciliation_write();
CREATE TRIGGER cod_reconciliation_line_guard BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_reconciliation_line
    FOR EACH ROW EXECUTE FUNCTION finance.guard_reconciliation_write();
CREATE TRIGGER cod_reconciliation_line_truncate BEFORE TRUNCATE ON finance.cod_reconciliation_line
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_reconciliation_write();
CREATE TRIGGER cod_discrepancy_revision_guard BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_discrepancy_revision
    FOR EACH ROW EXECUTE FUNCTION finance.guard_reconciliation_write();
CREATE TRIGGER cod_discrepancy_revision_truncate BEFORE TRUNCATE ON finance.cod_discrepancy_revision
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_reconciliation_write();
REVOKE ALL ON finance.cod_reconciliation_period,finance.cod_reconciliation_line,finance.cod_discrepancy_revision
    FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON finance.cod_reconciliation_period,finance.cod_reconciliation_line,finance.cod_discrepancy_revision
    TO "${runtimeRole}";
