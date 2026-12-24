-- FIN04-CORRECTION-ISOLATED-1, PG18 TEST only. Original counts and periods stay immutable.
CREATE TABLE finance.cod_discrepancy_correction (
    id uuid PRIMARY KEY,
    case_id uuid NOT NULL,
    source_revision bigint NOT NULL CHECK (source_revision=1),
    request_id uuid NOT NULL,
    collection_id uuid NOT NULL,
    organization_id uuid NOT NULL,
    station_id uuid NOT NULL,
    shift_id uuid NOT NULL,
    shift_version bigint NOT NULL,
    action text NOT NULL CHECK (action IN ('SUBMIT_SHORTAGE','ACCEPT_SHORTAGE','ISSUE_EXCESS','ACK_EXCESS')),
    actor_id uuid NOT NULL,
    amount_vnd bigint NOT NULL CHECK (amount_vnd>0),
    original_key uuid NOT NULL,
    content_digest bytea NOT NULL CHECK (octet_length(content_digest)=32),
    audit_id uuid NOT NULL UNIQUE,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    previous_id uuid UNIQUE REFERENCES finance.cod_discrepancy_correction(id),
    FOREIGN KEY (case_id,source_revision) REFERENCES finance.cod_discrepancy_revision(case_id,revision),
    FOREIGN KEY (request_id,collection_id) REFERENCES finance.cod_count_item(request_id,collection_id),
    FOREIGN KEY (shift_id,shift_version) REFERENCES finance.cod_cashier_shift_revision(shift_id,revision),
    UNIQUE (actor_id,original_key),
    UNIQUE (case_id,action),
    CHECK ((previous_id IS NULL)=(action IN ('SUBMIT_SHORTAGE','ISSUE_EXCESS')))
);

-- Locate the generated V97 names by their exact column sets, even when truncated by PostgreSQL.
DO $$
DECLARE source_key name; matched_check name;
BEGIN
    SELECT conname INTO STRICT source_key FROM pg_constraint k
      WHERE k.conrelid='finance.cod_discrepancy_revision'::regclass AND k.contype='u'
        AND (SELECT array_agg(attname::text ORDER BY attname) FROM pg_attribute
             WHERE attrelid=k.conrelid AND attnum=ANY(k.conkey))
            = ARRAY['obligation_id','source_ref','source_version'];
    SELECT conname INTO STRICT matched_check FROM pg_constraint k
      WHERE k.conrelid='finance.cod_reconciliation_line'::regclass AND k.contype='c'
        AND (SELECT array_agg(attname::text ORDER BY attname) FROM pg_attribute
             WHERE attrelid=k.conrelid AND attnum=ANY(k.conkey))
            = ARRAY['accepted_vnd','collected_vnd','discrepancy_id','exclusion_reason','expected_vnd','outcome'];
    EXECUTE format('ALTER TABLE finance.cod_discrepancy_revision DROP CONSTRAINT %I',source_key);
    EXECUTE format('ALTER TABLE finance.cod_reconciliation_line DROP CONSTRAINT %I',matched_check);
END $$;
ALTER TABLE finance.cod_discrepancy_revision
    DROP CONSTRAINT cod_discrepancy_revision_revision_check,
    DROP CONSTRAINT cod_discrepancy_revision_decision_check,
    DROP CONSTRAINT cod_discrepancy_revision_correcting_receipt_id_check,
    ADD CONSTRAINT discrepancy_lifecycle CHECK (
        (revision=1 AND decision='OPEN' AND correcting_receipt_id IS NULL)
        OR (revision=2 AND decision='RESOLVED' AND correcting_receipt_id IS NOT NULL)),
    ADD UNIQUE (correcting_receipt_id),
    ADD FOREIGN KEY (correcting_receipt_id) REFERENCES finance.cod_discrepancy_correction(id);
CREATE UNIQUE INDEX cod_single_open_source ON finance.cod_discrepancy_revision
    (obligation_id,source_ref,source_version) WHERE decision='OPEN';
ALTER TABLE finance.cod_reconciliation_line ADD CONSTRAINT cod_matched_amounts CHECK (
    CASE WHEN outcome='MATCHED' THEN exclusion_reason IS NULL AND accepted_vnd IS NOT NULL
         AND expected_vnd=collected_vnd AND collected_vnd=accepted_vnd
    ELSE exclusion_reason IS NOT NULL AND exclusion_reason ~ '^[A-Z][A-Z0-9_]{0,63}$' END);

CREATE FUNCTION finance.guard_cod_correction() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE
    duty finance.cod_cashier_shift_revision%ROWTYPE;
    issue finance.cod_discrepancy_revision%ROWTYPE;
    tally finance.cod_count_item%ROWTYPE;
    courier uuid;
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'COD_CORRECTION_WRITE_DENIED' USING ERRCODE='23514';
    END IF;
    IF EXISTS (SELECT FROM jsonb_each_text(to_jsonb(NEW)) f
               WHERE f.value='00000000-0000-0000-0000-000000000000') THEN
        RAISE EXCEPTION 'COD_CORRECTION_ID_INVALID' USING ERRCODE='23514';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/org/'||NEW.organization_id,0));
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.remittance/v1/shift/'||NEW.shift_id,0));
    SELECT d.* INTO issue FROM finance.cod_discrepancy_revision d
      JOIN finance.cod_obligation o ON o.id=d.obligation_id
      WHERE d.case_id=NEW.case_id AND d.revision=1 AND d.decision='OPEN'
        AND o.organization_id=NEW.organization_id AND o.environment='TEST'
        AND d.xmin<>pg_current_xact_id()::xid;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'COD_CORRECTION_CASE_INVALID' USING ERRCODE='23514';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/obligation/'||issue.obligation_id,0));
    PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/case/'||NEW.case_id,0));
    SELECT * INTO duty FROM finance.cod_cashier_shift_revision
        WHERE shift_id=NEW.shift_id ORDER BY revision DESC LIMIT 1;
    NEW.recorded_at:=clock_timestamp();
    IF NOT FOUND OR duty.environment<>'TEST' OR duty.station_id<>NEW.station_id
       OR duty.revision<>NEW.shift_version OR duty.shift_action IS DISTINCT FROM 'OPEN'
       OR duty.closed OR NEW.recorded_at<duty.starts_at OR NEW.recorded_at>=duty.ends_at
       OR EXISTS (SELECT FROM finance.cod_discrepancy_revision
                   WHERE case_id=NEW.case_id AND revision>1) THEN
        RAISE EXCEPTION 'COD_CORRECTION_NOT_CURRENT' USING ERRCODE='23514';
    END IF;
    SELECT r.courier_id INTO courier FROM finance.cod_remittance_request r
      JOIN finance.cod_cashier_shift_revision s ON (s.shift_id,s.revision)=(r.shift_id,r.shift_version)
      JOIN finance.cod_collection c ON c.id=NEW.collection_id AND c.courier_id=r.courier_id
      WHERE r.id=NEW.request_id AND r.environment='TEST' AND s.environment='TEST'
        AND s.station_id=NEW.station_id AND c.obligation_id=issue.obligation_id AND c.environment='TEST';
    IF NOT FOUND OR courier=duty.cashier_id OR NEW.actor_id IS DISTINCT FROM
        (CASE WHEN NEW.action IN ('SUBMIT_SHORTAGE','ACK_EXCESS') THEN courier ELSE duty.cashier_id END) THEN
        RAISE EXCEPTION 'COD_CORRECTION_ACTOR_INVALID' USING ERRCODE='23514';
    END IF;
    SELECT t.* INTO tally FROM finance.cod_count_item t JOIN finance.cod_remittance_item i USING(request_id,collection_id)
      WHERE t.request_id=NEW.request_id AND t.collection_id=NEW.collection_id
        AND t.discrepancy_id=issue.source_ref AND i.declared_vnd=i.due_vnd
        AND t.accepted_vnd=least(i.due_vnd,t.counted_vnd);
    IF NOT FOUND OR NEW.amount_vnd IS DISTINCT FROM
        (CASE WHEN NEW.action IN ('SUBMIT_SHORTAGE','ACCEPT_SHORTAGE')
              THEN tally.outstanding_vnd ELSE tally.excess_vnd END) THEN
        RAISE EXCEPTION 'COD_CORRECTION_AMOUNT_INVALID' USING ERRCODE='23514';
    END IF;
    IF NEW.previous_id IS NOT NULL AND NOT EXISTS (
        SELECT FROM finance.cod_discrepancy_correction p
         WHERE p.id=NEW.previous_id AND p.case_id=NEW.case_id AND p.actor_id<>NEW.actor_id
           AND p.xmin<>pg_current_xact_id()::xid AND p.recorded_at<=NEW.recorded_at
           AND p.amount_vnd=NEW.amount_vnd AND p.shift_id=NEW.shift_id AND p.shift_version=NEW.shift_version
           AND p.request_id=NEW.request_id AND p.collection_id=NEW.collection_id
           AND (p.action,NEW.action) IN (('SUBMIT_SHORTAGE','ACCEPT_SHORTAGE'),('ISSUE_EXCESS','ACK_EXCESS'))) THEN
        RAISE EXCEPTION 'COD_CORRECTION_PREDECESSOR_INVALID' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION finance.guard_cod_correction() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER cod_correction_write BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_discrepancy_correction
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_correction();
CREATE TRIGGER cod_correction_truncate BEFORE TRUNCATE ON finance.cod_discrepancy_correction
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_cod_correction();
REVOKE ALL ON finance.cod_discrepancy_correction FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON finance.cod_discrepancy_correction TO "${runtimeRole}";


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
        IF NEW.decision='RESOLVED' AND NOT EXISTS (
            SELECT FROM finance.cod_discrepancy_revision origin
              JOIN finance.cod_discrepancy_correction b ON b.case_id=origin.case_id
              JOIN finance.cod_discrepancy_correction a ON a.id=b.previous_id
              JOIN finance.cod_count_receipt r ON r.request_id=b.request_id
              JOIN finance.cod_collection c ON c.id=b.collection_id
             WHERE origin.case_id=NEW.case_id AND origin.revision=1
               AND (origin.obligation_id,origin.source_ref,origin.source_version)=
                   (NEW.obligation_id,NEW.source_ref,NEW.source_version)
               AND b.id=NEW.correcting_receipt_id AND b.action IN ('ACCEPT_SHORTAGE','ACK_EXCESS')
               AND b.xmin<>pg_current_xact_id()::xid AND b.recorded_at<=NEW.recorded_at
               AND NEW.actor_id NOT IN (a.actor_id,b.actor_id,r.cashier_id,c.courier_id)) THEN
            RAISE EXCEPTION 'COD_RESOLUTION_UNVERIFIED' USING ERRCODE='23514';
        END IF;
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
        IF NOT FOUND THEN
            RAISE EXCEPTION 'RECONCILIATION_ITEM_MISSING' USING ERRCODE='23514';
        END IF;
    END IF;
    IF (item.discrepancy_id IS NULL)<>(NEW.discrepancy_id IS NULL) THEN
        RAISE EXCEPTION 'RECONCILIATION_CASE_MISSING' USING ERRCODE='23514';
    END IF;
    IF NEW.outcome='MATCHED' AND item.discrepancy_id IS NOT NULL THEN
        -- V96 remains unchanged. A later period can use an exact, committed correction only once.
        IF NOT EXISTS (
            SELECT FROM finance.cod_discrepancy_revision d
            JOIN finance.cod_discrepancy_correction b ON b.id=d.correcting_receipt_id
            JOIN finance.cod_discrepancy_correction a ON a.id=b.previous_id
            WHERE d.id=NEW.discrepancy_id AND d.source_ref=item.discrepancy_id
              AND d.obligation_id=due.id AND d.decision='RESOLVED'
              AND d.xmin<>pg_current_xact_id()::xid AND d.recorded_at<period.ends_at
              AND b.case_id=d.case_id AND b.request_id=req.id AND b.collection_id=cash.id
              AND period.actor_id NOT IN (a.actor_id,b.actor_id)
              AND ((b.action='ACCEPT_SHORTAGE' AND b.amount_vnd=item.outstanding_vnd
                    AND item.accepted_vnd+b.amount_vnd=NEW.accepted_vnd)
                OR (b.action='ACK_EXCESS' AND b.amount_vnd=item.excess_vnd
                    AND item.accepted_vnd=NEW.accepted_vnd))) THEN
            RAISE EXCEPTION 'RECONCILIATION_CORRECTION_INVALID' USING ERRCODE='23514';
        END IF;
    ELSE
        IF item.accepted_vnd IS DISTINCT FROM NEW.accepted_vnd OR (NEW.outcome='MATCHED' AND
            (item.counted_vnd<>due.amount_vnd OR item.outstanding_vnd<>0 OR item.excess_vnd<>0)) THEN
            RAISE EXCEPTION 'RECONCILIATION_AMOUNT_INVALID' USING ERRCODE='23514';
        END IF;
        IF NEW.discrepancy_id IS NOT NULL AND NOT EXISTS (
            SELECT FROM finance.cod_discrepancy_revision d WHERE d.id=NEW.discrepancy_id
              AND d.obligation_id=due.id AND d.source_ref=item.discrepancy_id AND d.decision='OPEN') THEN
            RAISE EXCEPTION 'RECONCILIATION_CASE_INVALID' USING ERRCODE='23514';
        END IF;
    END IF;
    IF NEW.outcome='MATCHED' THEN
        IF EXISTS (SELECT FROM finance.cod_discrepancy_revision d
                    WHERE d.obligation_id=due.id AND d.decision='OPEN'
                      AND NOT EXISTS (SELECT FROM finance.cod_discrepancy_revision r
                          WHERE r.case_id=d.case_id AND r.id=NEW.discrepancy_id AND r.decision='RESOLVED')) THEN
            RAISE EXCEPTION 'RECONCILIATION_CASE_OPEN' USING ERRCODE='23514';
        END IF;
        -- No missing or expired control is a clearance, even after the period cutoff.
        IF 2<>(SELECT count(*) FROM (
                 SELECT DISTINCT ON (obligation_id) *, xmin AS source_xid FROM finance.cod_control_revision
                  WHERE organization_id=due.organization_id AND (obligation_id IS NULL OR obligation_id=due.id)
                  ORDER BY obligation_id,revision DESC) controls
                WHERE NOT (disputed OR held OR restricted)
                  AND controls.recorded_at<period.ends_at AND controls.valid_until>clock_timestamp()
                  AND controls.actor_id NOT IN (period.actor_id,cash.courier_id,tally.cashier_id)
                  AND controls.source_xid<>pg_current_xact_id()::xid) THEN
            RAISE EXCEPTION 'RECONCILIATION_CONTROL_INVALID' USING ERRCODE='23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
