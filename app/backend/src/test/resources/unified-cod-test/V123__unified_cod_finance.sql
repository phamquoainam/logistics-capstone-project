-- G4.1. One forward transaction, only on an isolated V122 TEST installation.
-- This location is absent from default migrations. No DEC-09, counter or clock activation.
SET LOCAL ROLE identity_staff_writer;
DO $binding$ BEGIN
 IF identity.local_staff_environment_matches('TEST') IS NOT TRUE THEN
    RAISE EXCEPTION 'UNIFIED_TEST_REQUIRED' USING ERRCODE='42501';
 END IF;
 EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='finance'));
END $binding$;

DO $scope$ BEGIN
 IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR current_database() IS DISTINCT FROM '${unifiedCodTestDatabase}'
    OR current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database()='argopost_admin_uat_d3ff333adcef'
    OR '${isolatedRestore}' IS DISTINCT FROM 'true'
    OR (SELECT max(version::numeric) FROM platform.flyway_schema_history WHERE success) IS DISTINCT FROM 122
    OR (SELECT count(*) FROM pg_namespace WHERE nspname IN ('dispatch','pricing','orders','merchant','finance')
            AND nspowner=current_user::regrole)<>5
    OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=current_user AND NOT rolcanlogin AND NOT rolsuper
                      AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
    OR (SELECT count(*) FROM pg_class WHERE relnamespace='finance'::regnamespace AND relkind IN ('r','p','f'))<>11
    OR EXISTS (SELECT FROM finance.cod_obligation WHERE environment<>'TEST')
 THEN RAISE EXCEPTION 'UNIFIED_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
END $scope$;

-- Only the Finance journals carry the legacy organization_id column as the
-- beneficiary key. Orders, pricing and freight keep their original ownership.
CREATE TABLE finance.cod_beneficiary (
    id uuid PRIMARY KEY CHECK (id<>'00000000-0000-0000-0000-000000000000'),
    kind text NOT NULL,
    account_id uuid UNIQUE REFERENCES identity.user_account(id),
    organization_id uuid UNIQUE REFERENCES merchant.organization(id),
    CHECK ((kind='MERCHANT' AND organization_id IS NOT NULL AND id=organization_id AND account_id IS NULL)
        OR (kind='PERSONAL' AND account_id IS NOT NULL AND id<>account_id AND organization_id IS NULL))
);
INSERT INTO finance.cod_beneficiary(id,kind,organization_id)
    SELECT DISTINCT organization_id,'MERCHANT',organization_id FROM finance.cod_obligation;
CREATE FUNCTION finance.guard_cod_beneficiary() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
BEGIN
    IF TG_OP<>'INSERT' OR NOT EXISTS (
        SELECT FROM orders.pilot_shipment s JOIN pricing.pilot_quote q ON q.id=s.quote_id
        WHERE s.xmin=pg_current_xact_id()::xid AND q.consumed_by=s.id
          AND q.cod_selection->>'environment'='TEST'
          AND ((s.owner_type='BUSINESS' AND NEW.kind='MERCHANT' AND s.organization_id=NEW.organization_id)
            OR (s.owner_type='PERSONAL' AND NEW.kind='PERSONAL' AND s.owner_id=NEW.account_id
                AND EXISTS (SELECT FROM identity.user_account u WHERE u.id=s.owner_id AND u.email_verified
                            AND u.status='ACTIVE'))))
    THEN RAISE EXCEPTION 'COD_BENEFICIARY_BINDING_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION finance.guard_cod_beneficiary() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER beneficiary_guard BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_beneficiary
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_beneficiary();
CREATE TRIGGER beneficiary_truncate BEFORE TRUNCATE ON finance.cod_beneficiary
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_cod_beneficiary();
REVOKE ALL ON finance.cod_beneficiary FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON finance.cod_beneficiary TO "${runtimeRole}";

-- Preserve the Business receipt and owner FKs on their original subset.
-- Personal receipt/Quote/Shipment equality is enforced at commit by check_cod_booking.
ALTER TABLE finance.cod_obligation
    DROP CONSTRAINT cod_obligation_shipment_id_fkey,
    DROP CONSTRAINT cod_obligation_shipment_id_organization_id_fkey,
    DROP CONSTRAINT cod_obligation_quote_id_organization_id_fkey,
    DROP CONSTRAINT cod_obligation_policy_version_check,
    ADD COLUMN merchant_id uuid GENERATED ALWAYS AS
        (CASE WHEN policy_version='BUSINESS_COD_CASH_V1' THEN organization_id END) STORED,
    ADD COLUMN merchant_shipment uuid GENERATED ALWAYS AS
        (CASE WHEN policy_version='BUSINESS_COD_CASH_V1' THEN shipment_id END) STORED,
    ADD FOREIGN KEY (organization_id) REFERENCES finance.cod_beneficiary(id),
    ADD FOREIGN KEY (shipment_id) REFERENCES orders.pilot_shipment(id),
    ADD FOREIGN KEY (quote_id) REFERENCES pricing.pilot_quote(id),
    ADD FOREIGN KEY (merchant_shipment) REFERENCES orders.organization_booking_receipt(target_id),
    ADD FOREIGN KEY (shipment_id,merchant_id) REFERENCES orders.pilot_shipment(id,organization_id),
    ADD FOREIGN KEY (quote_id,merchant_id) REFERENCES pricing.pilot_quote(id,organization_id),
    ADD CONSTRAINT cod_policy_owner_limit CHECK (policy_version='BUSINESS_COD_CASH_V1'
       OR (policy_version='PERSONAL_COD_CASH_V1' AND environment='TEST' AND amount_vnd<=5000000));

-- The original immutable obligation remains linked to the genuine voiding receipt.
CREATE VIEW finance.cod_cancellation WITH (security_invoker=true) AS
    SELECT o.id obligation_id,o.shipment_id,a.revision_id,a.recorded_at
    FROM finance.cod_obligation o JOIN orders.shipment_action_revision a ON a.shipment_id=o.shipment_id
    WHERE a.kind='CANCEL' AND a.decision='CANCELLED'
    UNION ALL
    SELECT o.id,o.shipment_id,p.operation_key,p.recorded_at
    FROM finance.cod_obligation o JOIN orders.pickup_request_revision p ON p.shipment_id=o.shipment_id
    WHERE p.operation='CANCEL';
REVOKE ALL ON finance.cod_cancellation FROM PUBLIC,"${runtimeRole}";
GRANT SELECT ON finance.cod_cancellation TO "${runtimeRole}";


CREATE OR REPLACE FUNCTION pricing.check_cod_selection() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE v jsonb := NEW.cod_selection;
BEGIN
    IF NEW.owner_type NOT IN ('BUSINESS','PERSONAL') OR NEW.consumed_by IS NOT NULL
       OR num_nonnulls(NEW.drop_off_code,NEW.pickup_selection)<>1
       OR NOT coalesce(jsonb_typeof(v)='object'
         AND v ?& ARRAY['amountVnd','currency','policyVersion','environment','validFrom','validUntil']
         AND v - ARRAY['amountVnd','currency','policyVersion','environment','validFrom','validUntil']='{}'::jsonb
         AND v->>'policyVersion'=CASE NEW.owner_type WHEN 'PERSONAL' THEN 'PERSONAL_COD_CASH_V1' ELSE 'BUSINESS_COD_CASH_V1' END AND v->>'currency'='VND'
         AND v->>'environment'='TEST'
         AND jsonb_typeof(v->'amountVnd')='number'
         AND v->>'amountVnd' ~ '^[1-9][0-9]{0,7}$' AND (v->>'amountVnd')::numeric<=CASE NEW.owner_type WHEN 'PERSONAL' THEN 5000000 ELSE 10000000 END
         AND v->>'validFrom' ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}([.][0-9]{1,6})?Z$'
         AND v->>'validUntil' ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}([.][0-9]{1,6})?Z$'
         AND (v->>'validFrom')::timestamptz<=NEW.created_at
         AND NEW.created_at<(v->>'validUntil')::timestamptz,false) THEN
        RAISE EXCEPTION 'COD_QUOTE_INVALID' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION finance.check_cod_booking() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE shipment uuid; tx xid := pg_current_xact_id()::xid;
        s orders.pilot_shipment; q pricing.pilot_quote; o finance.cod_obligation;
BEGIN
    IF TG_TABLE_NAME='pilot_shipment' THEN shipment:=NEW.id;
    ELSIF TG_TABLE_NAME='pilot_quote' THEN shipment:=NEW.consumed_by;
    ELSE shipment:=NEW.shipment_id;
    END IF;
    SELECT * INTO s FROM orders.pilot_shipment WHERE id=shipment;
    SELECT * INTO q FROM pricing.pilot_quote WHERE id=s.quote_id;
    SELECT * INTO o FROM finance.cod_obligation WHERE shipment_id=shipment;
    IF TG_TABLE_NAME='pilot_quote' AND q.id IS DISTINCT FROM NEW.id THEN
        RAISE EXCEPTION 'COD_CONSUMPTION_MISMATCH' USING ERRCODE='23514';
    END IF;
    IF q.cod_selection IS NULL THEN
        IF o.id IS NOT NULL OR s.quote_snapshot ? 'codSelection' THEN
            RAISE EXCEPTION 'COD_QUOTE_REQUIRED' USING ERRCODE='23514';
        END IF;
        RETURN NULL;
    END IF;
    IF o.id IS NULL OR q.consumed_by IS DISTINCT FROM shipment
       OR NOT EXISTS (SELECT FROM pricing.pilot_quote WHERE id=q.id AND xmin=tx)
       OR q.consumed_at >= (q.cod_selection->>'validUntil')::timestamptz
       OR s.created_at >= (q.cod_selection->>'validUntil')::timestamptz
       OR s.created_at < q.created_at OR s.owner_type IS DISTINCT FROM q.owner_type
       OR s.organization_id IS DISTINCT FROM q.organization_id OR s.owner_id IS DISTINCT FROM q.owner_id
       OR NOT EXISTS (SELECT FROM finance.cod_beneficiary b WHERE b.id=o.organization_id
            AND ((s.owner_type='BUSINESS' AND b.kind='MERCHANT' AND b.organization_id=s.organization_id
                    AND o.policy_version='BUSINESS_COD_CASH_V1')
              OR (s.owner_type='PERSONAL' AND b.kind='PERSONAL' AND b.account_id=s.owner_id
                    AND o.policy_version='PERSONAL_COD_CASH_V1')))
       OR s.quote_snapshot->'codSelection' IS DISTINCT FROM q.cod_selection
       OR (o.quote_id,o.merchant_id,o.environment,o.policy_version,o.amount_vnd,o.currency)
          IS DISTINCT FROM (q.id,q.organization_id,q.cod_selection->>'environment',
              q.cod_selection->>'policyVersion',(q.cod_selection->>'amountVnd')::bigint,q.cod_selection->>'currency')
       OR NOT EXISTS (SELECT FROM orders.pilot_shipment WHERE id=shipment AND xmin=tx)
       OR NOT EXISTS (SELECT FROM orders.pilot_parcel p WHERE p.shipment_id=shipment AND p.xmin=tx)
       OR NOT EXISTS (SELECT FROM finance.cod_obligation WHERE id=o.id AND xmin=tx)
       OR NOT EXISTS (SELECT FROM orders.organization_booking_receipt b WHERE b.target_id=shipment
               AND s.owner_type='BUSINESS' AND b.organization_id=s.organization_id
               AND b.quote_id=q.id AND b.operation_key=o.booking_operation_key AND b.xmin=tx
             UNION ALL SELECT FROM orders.pilot_booking_receipt b WHERE b.shipment_id=shipment
               AND s.owner_type='PERSONAL' AND b.owner_id=s.owner_id
               AND b.quote_id=q.id AND b.operation_key=o.booking_operation_key AND b.xmin=tx)
       OR NOT EXISTS (SELECT FROM finance.pilot_shipping_obligation f WHERE f.shipment_id=shipment
               AND f.quote_id=q.id AND f.amount_vnd=q.total_vnd AND f.state='UNPAID' AND f.xmin=tx)
       OR EXISTS (SELECT FROM orders.pilot_parcel p WHERE p.shipment_id=shipment AND p.xmin<>tx)
       OR (SELECT count(*) FROM orders.pilot_parcel p WHERE p.shipment_id=shipment)
            <>jsonb_array_length(q.parcel_facts)
       OR EXISTS (
          SELECT FROM orders.pilot_parcel p WHERE p.shipment_id=shipment AND NOT EXISTS (
            SELECT FROM orders.delivery_restriction_revision r
              JOIN dispatch.delivery_assignment_revision a USING (shipment_id,parcel_id,booking_operation_key)
              JOIN orders.terminal_delivery_revision t USING (shipment_id,parcel_id,booking_operation_key)
              JOIN dispatch.delivery_assignment_source da ON da.reference=a.source_reference
              JOIN orders.terminal_delivery_source dt ON dt.reference=t.source_reference
             WHERE r.parcel_id=p.id AND r.shipment_id=shipment AND r.booking_operation_key=o.booking_operation_key
               AND da.environment=o.environment AND dt.environment=o.environment
               AND r.revision=1 AND a.revision=1 AND t.revision=1 AND a.observation='NONE' AND t.observation='NONE'
               AND r.policy_reference=o.policy_version AND r.policy_version='1'
               AND r.xmin=tx AND a.xmin=tx AND t.xmin=tx)) THEN
        RAISE EXCEPTION 'COD_ATOMIC_BOOKING_REQUIRED' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $$;

-- Forward adaptation of cod-reconciliation-migration/V97__cod_reconciliation.sql (LF SHA256 97791e03bc921da28a5def404282bcc5e6b10631e63c29d5353a35ef490b0246)

-- FIN04-RECON-ISOLATED-1. Finance TEST only, requires the V91 and V96 contracts.
-- The application holds source locks and verifies POD, restrictions and Identity to commit.
CREATE TABLE finance.cod_reconciliation_period (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES finance.cod_beneficiary(id),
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
    IF NOT FOUND OR due.environment<>'TEST' OR due.policy_version NOT IN ('BUSINESS_COD_CASH_V1','PERSONAL_COD_CASH_V1')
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

-- Forward adaptation of cod-reconciliation-migration/V97_1__cod_control_revision.sql (LF SHA256 e2ebbb42ef57c5804a7ba7bd9e933de19af61447a4335ec3377166bcf0cff856)

-- FIN04-CONTROLS-ISOLATED-1. TEST only. The issuer verifies independent, scoped
-- evidence and underlying actors in the same transaction. No implicit first record.
CREATE TABLE finance.cod_control_revision (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES finance.cod_beneficiary(id),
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
    IF NOT EXISTS (SELECT FROM finance.cod_beneficiary b WHERE b.id=NEW.organization_id
        AND ((b.kind='MERCHANT' AND EXISTS (SELECT FROM merchant.organization WHERE id=b.id AND environment='TEST'))
          OR (b.kind='PERSONAL' AND EXISTS (SELECT FROM identity.user_account WHERE id=b.account_id AND email_verified AND status='ACTIVE')))) THEN
        RAISE EXCEPTION 'COD_CONTROL_ORGANIZATION_INVALID' USING ERRCODE='23514';
    END IF;
    IF NEW.obligation_id IS NOT NULL THEN
        PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/obligation/'||NEW.obligation_id,0));
        IF NOT EXISTS (SELECT FROM finance.cod_obligation
                       WHERE id=NEW.obligation_id AND organization_id=NEW.organization_id AND environment='TEST'
                         AND policy_version IN ('BUSINESS_COD_CASH_V1','PERSONAL_COD_CASH_V1') AND currency='VND') THEN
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

-- Forward adaptation of cod-reconciliation-migration/V97_2__cod_discrepancy_correction.sql (LF SHA256 5ce6ba8bd0cfb68f7ef3c24fa30560bb1e87acba2b8d2836891dd48ffa124de2)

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

-- Forward adaptation of cod-settlement-migration/V97_3__cod_settlement.sql (LF SHA256 9cc821e92df90a674fd99ecccd8beb988f49233d72dc8943d6e69d8f012bf5a3)

-- DEC-19, combined TEST classpath only (requires V97.2). The owner verifies
-- signed Finance access, control versions and charge evidence through commit.
CREATE TABLE finance.cod_settlement (
    settlement_id uuid PRIMARY KEY,
    period_id uuid NOT NULL REFERENCES finance.cod_reconciliation_period,
    organization_id uuid NOT NULL,
    merchant_control_id uuid NOT NULL REFERENCES finance.cod_control_revision,
    policy_version text NOT NULL CHECK (policy_version='DEC-19'),
    currency text NOT NULL CHECK (currency='VND'),
    environment text NOT NULL CHECK (environment='TEST'),
    source_digest bytea NOT NULL CHECK (octet_length(source_digest)=32),
    item_count integer NOT NULL CHECK (item_count>0),
    deduction_count integer NOT NULL CHECK (deduction_count>=0),
    gross_vnd bigint NOT NULL CHECK (gross_vnd>0),
    deductions_vnd bigint NOT NULL CHECK (deductions_vnd BETWEEN 0 AND gross_vnd),
    net_vnd bigint GENERATED ALWAYS AS (gross_vnd-deductions_vnd) STORED,
    prepared_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (settlement_id,period_id),
    UNIQUE (organization_id,period_id,source_digest)
);
CREATE INDEX settlement_history ON finance.cod_settlement(organization_id,prepared_at DESC,settlement_id);

CREATE TABLE finance.cod_settlement_item (
    settlement_id uuid NOT NULL,
    period_id uuid NOT NULL,
    obligation_id uuid NOT NULL,
    shipment_id uuid NOT NULL,
    control_id uuid NOT NULL REFERENCES finance.cod_control_revision,
    amount_vnd bigint NOT NULL CHECK (amount_vnd>0),
    included boolean NOT NULL,
    PRIMARY KEY (settlement_id,obligation_id),
    FOREIGN KEY (settlement_id,period_id) REFERENCES finance.cod_settlement(settlement_id,period_id),
    FOREIGN KEY (period_id,obligation_id) REFERENCES finance.cod_reconciliation_line(period_id,obligation_id)
);

-- Held amounts are reviewed evidence only. Never mark them as allocated.
CREATE UNIQUE INDEX settlement_obligation_once ON finance.cod_settlement_item(obligation_id) WHERE included;
CREATE UNIQUE INDEX settlement_shipment_once ON finance.cod_settlement_item(shipment_id) WHERE included;

CREATE TABLE finance.cod_settlement_deduction (
    settlement_id uuid NOT NULL REFERENCES finance.cod_settlement,
    charge_id uuid NOT NULL,
    evidence_id uuid NOT NULL UNIQUE,
    evidence_version bigint NOT NULL CHECK (evidence_version>0),
    charge_vnd bigint NOT NULL CHECK (charge_vnd>0),
    paid_vnd bigint NOT NULL CHECK (paid_vnd BETWEEN 0 AND charge_vnd),
    deducted_vnd bigint NOT NULL CHECK (deducted_vnd BETWEEN 0 AND charge_vnd-paid_vnd),
    approved_vnd bigint NOT NULL CHECK (approved_vnd BETWEEN 1 AND charge_vnd-paid_vnd-deducted_vnd),
    PRIMARY KEY (settlement_id,charge_id),
    UNIQUE (charge_id,deducted_vnd)
);

-- Revision 1 explicitly establishes the journal. A missing journal is never an unattempted payment.
CREATE TABLE finance.cod_settlement_event (
    id uuid PRIMARY KEY,
    settlement_id uuid NOT NULL REFERENCES finance.cod_settlement,
    revision bigint NOT NULL,
    kind text NOT NULL,
    actor_id uuid NOT NULL,
    assignment_id uuid NOT NULL,
    assignment_version bigint NOT NULL CHECK (assignment_version>0),
    original_key uuid NOT NULL,
    content_digest bytea NOT NULL CHECK (octet_length(content_digest)=32),
    previous_id uuid,
    result_receipt_id uuid UNIQUE,
    audit_id uuid NOT NULL UNIQUE,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (settlement_id,revision),
    UNIQUE (settlement_id,id),
    FOREIGN KEY (settlement_id,previous_id) REFERENCES finance.cod_settlement_event(settlement_id,id),
    CHECK ((revision=1)=(previous_id IS NULL)),
    CHECK ((revision=4)=(result_receipt_id IS NOT NULL)),
    CHECK ((revision=1 AND kind='PREPARED') OR (revision=2 AND kind='APPROVED')
        OR (revision=3 AND kind='PAYOUT_REQUESTED') OR (revision=4 AND kind IN ('FAILED','SUCCEEDED')))
);
CREATE UNIQUE INDEX settlement_command_once ON finance.cod_settlement_event(actor_id,original_key)
    WHERE revision<4;

CREATE FUNCTION finance.guard_cod_settlement() RETURNS trigger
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
        NEW.prepared_at:=clock_timestamp();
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
        NEW.recorded_at:=clock_timestamp();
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

-- At commit the immutable batch must contain exactly the still-clear matched set.
-- Validate each current revision, including held rows that must stay out of this batch.
CREATE FUNCTION finance.check_cod_settlement() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
BEGIN
    IF NOT EXISTS (SELECT FROM finance.cod_settlement_event e
                    WHERE e.settlement_id=NEW.settlement_id AND e.revision=1)
       OR (SELECT count(*) FROM finance.cod_settlement_item WHERE settlement_id=NEW.settlement_id AND included)<>NEW.item_count
       OR (SELECT sum(amount_vnd) FROM finance.cod_settlement_item WHERE settlement_id=NEW.settlement_id AND included)
            IS DISTINCT FROM NEW.gross_vnd
       OR (SELECT count(*) FROM finance.cod_settlement_deduction WHERE settlement_id=NEW.settlement_id)<>NEW.deduction_count
       OR (SELECT coalesce(sum(approved_vnd),0) FROM finance.cod_settlement_deduction WHERE settlement_id=NEW.settlement_id)
            <>NEW.deductions_vnd THEN
        RAISE EXCEPTION 'SETTLEMENT_INCOMPLETE' USING ERRCODE='23514';
    END IF;
    IF EXISTS (
        WITH scopes AS (
            SELECT NULL::uuid AS obligation_id
            UNION ALL SELECT obligation_id FROM finance.cod_reconciliation_line
                       WHERE period_id=NEW.period_id AND outcome='MATCHED'
        )
        SELECT FROM scopes s
        LEFT JOIN LATERAL (
            SELECT x.*,x.xmin AS control_xid FROM finance.cod_control_revision x
             WHERE x.organization_id=NEW.organization_id AND x.obligation_id IS NOT DISTINCT FROM s.obligation_id
             ORDER BY revision DESC LIMIT 1
        ) c ON true
        LEFT JOIN finance.cod_settlement_item i ON i.settlement_id=NEW.settlement_id AND i.obligation_id=s.obligation_id
        WHERE c.id IS NULL OR c.control_xid=pg_current_xact_id()::xid
           OR c.recorded_at>clock_timestamp() OR c.valid_until<=clock_timestamp()
           OR CASE WHEN s.obligation_id IS NULL THEN
                   c.id<>NEW.merchant_control_id OR c.disputed OR c.held OR c.restricted
              ELSE i.control_id IS DISTINCT FROM c.id OR i.included IS DISTINCT FROM
                   (NOT c.disputed AND NOT c.held AND NOT c.restricted) END
    ) THEN
        RAISE EXCEPTION 'SETTLEMENT_CONTROL_CHANGED' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END;
$$;
REVOKE ALL ON FUNCTION finance.guard_cod_settlement(),finance.check_cod_settlement()
    FROM PUBLIC,"${runtimeRole}";
CREATE CONSTRAINT TRIGGER settlement_complete AFTER INSERT ON finance.cod_settlement
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.check_cod_settlement();
CREATE TRIGGER cod_settlement_write BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_settlement
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_truncate BEFORE TRUNCATE ON finance.cod_settlement
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_item_write BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_settlement_item
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_item_truncate BEFORE TRUNCATE ON finance.cod_settlement_item
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_deduction_write BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_settlement_deduction
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_deduction_truncate BEFORE TRUNCATE ON finance.cod_settlement_deduction
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_event_write BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_settlement_event
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_settlement();
CREATE TRIGGER cod_settlement_event_truncate BEFORE TRUNCATE ON finance.cod_settlement_event
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_cod_settlement();
REVOKE ALL ON finance.cod_settlement,finance.cod_settlement_item,finance.cod_settlement_deduction,
    finance.cod_settlement_event FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON finance.cod_settlement,finance.cod_settlement_item,finance.cod_settlement_deduction,
    finance.cod_settlement_event TO "${runtimeRole}";

-- Forward adaptation of settlement-freight-migration/V98_4__settlement_freight_approval.sql (LF SHA256 d5f504de1c7d0eb1ee5bb653eed42cdff44cdab2574414d8bc8ff7a439b2e6ef)

-- V98.3 / V98.4 DEC-19 subset. This profile has no counter, cash writer or DEC-09.
CREATE TABLE finance.freight_transaction (
    receipt_id uuid PRIMARY KEY CHECK (receipt_id <> '00000000-0000-0000-0000-000000000000'),
    obligation_id uuid NOT NULL REFERENCES finance.pilot_shipping_obligation(id),
    actor_id uuid NOT NULL REFERENCES identity.user_account(id),
    operation_key uuid NOT NULL UNIQUE CHECK (operation_key <> '00000000-0000-0000-0000-000000000000'),
    content_digest bytea NOT NULL CHECK (octet_length(content_digest)=32),
    amount_vnd bigint NOT NULL CHECK (amount_vnd>0),
    currency text NOT NULL CHECK (currency='VND'),
    policy text NOT NULL CHECK (policy='DEC-19'),
    recorded_at timestamptz NOT NULL CHECK (isfinite(recorded_at)),
    posting_xid xid8 NOT NULL,
    organization_id uuid NOT NULL REFERENCES finance.cod_beneficiary(id),
    shipment_id uuid NOT NULL REFERENCES finance.cod_obligation(shipment_id),
    revision bigint NOT NULL CHECK (revision>0),
    charge_vnd bigint NOT NULL CHECK (charge_vnd>0),
    paid_vnd bigint NOT NULL CHECK (paid_vnd BETWEEN 0 AND charge_vnd),
    deducted_vnd bigint NOT NULL CHECK (deducted_vnd BETWEEN 0 AND charge_vnd-paid_vnd),
    assignment_id uuid NOT NULL,
    assignment_version bigint NOT NULL CHECK (assignment_version>0),
    audit_id uuid NOT NULL UNIQUE,
    source_receipt_ref uuid NOT NULL UNIQUE,
    reason_code text NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    CHECK (amount_vnd=charge_vnd-paid_vnd-deducted_vnd),
    UNIQUE(obligation_id,revision),
    UNIQUE(receipt_id,obligation_id,revision,amount_vnd,charge_vnd,paid_vnd,deducted_vnd)
);
REVOKE ALL ON finance.freight_transaction FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON finance.freight_transaction TO "${runtimeRole}";
CREATE TRIGGER freight_immutable BEFORE UPDATE OR DELETE ON finance.freight_transaction
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_record();
CREATE TRIGGER freight_no_truncate BEFORE TRUNCATE ON finance.freight_transaction
    FOR EACH STATEMENT EXECUTE FUNCTION finance.guard_cod_record();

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
    IF NOT EXISTS (SELECT FROM finance.pilot_shipping_obligation f
        WHERE f.id=NEW.obligation_id AND f.shipment_id=NEW.shipment_id
          AND EXISTS (SELECT FROM finance.cod_obligation o JOIN finance.cod_beneficiary b ON b.id=o.organization_id
              WHERE o.organization_id=NEW.organization_id AND o.shipment_id=f.shipment_id AND o.quote_id=f.quote_id
                AND NOT EXISTS (SELECT FROM finance.cod_cancellation c WHERE c.obligation_id=o.id)
                AND ((b.kind='MERCHANT' AND f.owner_type='BUSINESS' AND f.organization_id=b.id
                        AND f.policy_version='BR13-BUSINESS-LOCAL-01')
                  OR (b.kind='PERSONAL' AND f.owner_type='PERSONAL' AND f.owner_id=b.account_id
                        AND f.policy_version='BR13-LOCAL-PILOT-01')))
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

-- Forward adaptation of settlement-payout-migration/V98_5__cod_simulated_payout_receipt.sql (LF SHA256 6943951a0e986dc253574e4f005c9fe92f207ca537b91e3e87d9094d7c102aac)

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

-- Forward adaptation of merchant-statement-migration/V98_6__merchant_statement_read_scope.sql (LF SHA256 e6b20e3f97630a706252b673d6b9cfdec513c11009a0b1de4a32160b7b06ae77)

-- FIN05-STATEMENT-SCOPE-TEST-1. Explicit isolated fixture only.
-- Keep the V35 permission list, preparation_scope_check, authority-version
-- and team guards unchanged. This permission is outside every role ceiling.
ALTER TABLE merchant.member_grant DROP CONSTRAINT member_grant_permission_check;
ALTER TABLE merchant.member_grant ADD CONSTRAINT member_grant_permission_check CHECK (
    permission = ANY(merchant.team_role_ceiling('OWNER') || ARRAY[
        'team.read','team.invite','team.access.manage','team.membership.manage','team.audit.read',
        'support.read','support.write','support.assign','support.reports.read','support.notifications.manage'])
    OR (permission = 'cod.statement.read' AND scope = 'ORGANIZATION' AND facility_id IS NULL)
);

-- Forward adaptation of cod-review-migration/V98_7__cod_review_evidence.sql (LF SHA256 1aca425c935a31e65b87c945abeb0c1dc86e85ceb73402736f72ed038a01642f)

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
          AND o.environment='TEST' AND o.policy_version IN ('BUSINESS_COD_CASH_V1','PERSONAL_COD_CASH_V1') AND o.currency='VND'
          AND (NEW.kind<>'COVERAGE' OR o.xmin=pg_current_xact_id()::xid)
          AND (NEW.kind<>'BALANCE' OR EXISTS (
              SELECT FROM finance.pilot_shipping_obligation f
              WHERE f.shipment_id=o.shipment_id AND EXISTS (SELECT FROM finance.cod_beneficiary b
                  WHERE b.id=o.organization_id AND
                     ((b.kind='MERCHANT' AND f.owner_type='BUSINESS' AND f.organization_id=b.id
                       AND f.policy_version='BR13-BUSINESS-LOCAL-01')
                       OR (b.kind='PERSONAL' AND f.owner_type='PERSONAL' AND f.owner_id=b.account_id
                       AND f.policy_version='BR13-LOCAL-PILOT-01')))
                AND f.quote_id=o.quote_id AND f.currency='VND'
                AND f.amount_vnd=NEW.charge_vnd AND f.payer='SENDER'
                AND f.method='CASH_ON_HANDOVER'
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

-- Pickup adds one custody movement. The local Pickup receipt is never an
-- inbound line-haul receipt. Require the same exact chain and current movement.
DO $path$
DECLARE change record; definition text; original jsonb;
BEGIN
 FOR change IN SELECT * FROM (VALUES
   ('pricing.require_service_booking()'::regprocedure,
     $old$IF (NEW.pickup_selection IS NOT NULL AND NEW.cod_selection IS NOT NULL)
    OR (NEW.cod_selection IS NOT NULL AND NEW.owner_type IS DISTINCT FROM 'BUSINESS')$old$,
     $new$IF NEW.cod_selection IS NOT NULL AND (NEW.owner_type NOT IN ('PERSONAL','BUSINESS')
        OR NEW.cod_selection->>'environment' IS DISTINCT FROM 'TEST')$new$),
   ('dispatch.destination_delivery_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure,
     'CASE WHEN local_receipt IS NULL AND c.pickup_proof_id IS NULL THEN receiving END',
     $new$CASE WHEN local_receipt IS NULL AND (c.pickup_proof_id IS NULL OR
         (p_environment='TEST' AND c.custody_version>=4 AND c.custody_version%2=0
          AND (receiving->>'movementId')::uuid=c.current_movement_id)) THEN receiving END$new$),
   ('dispatch.station_release_pending_snapshot(uuid,uuid,bigint,text,uuid,text,uuid)'::regprocedure,
     'held.custody_version<3 OR held.custody_version%2<>1',
     $new$held.custody_version<3 OR held.custody_version%2<>(CASE WHEN held.pickup_proof_id IS NULL THEN 1 ELSE 0 END)
   OR (held.pickup_proof_id IS NOT NULL AND (p_environment<>'TEST' OR held.custody_version<4
       OR (recorded->'receiving'->>'movementId')::uuid IS DISTINCT FROM held.current_movement_id))$new$),
   ('orders.guard_courier_delivery_metadata()'::regprocedure,
     $old$WHEN o.policy_version='BUSINESS_COD_CASH_V1' AND o.environment=NEW.environment$old$,
     $new$WHEN o.policy_version IN ('BUSINESS_COD_CASH_V1','PERSONAL_COD_CASH_V1') AND o.environment=NEW.environment
                       AND NOT EXISTS (SELECT FROM finance.cod_cancellation v WHERE v.obligation_id=o.id)$new$)
 ) AS edits(fn,anchor,replacement) LOOP
   SELECT replace(pg_get_functiondef(oid),E'\r',''),jsonb_build_array(proowner,proacl,prosecdef,proconfig)
    INTO STRICT definition,original FROM pg_proc WHERE oid=change.fn AND proowner=current_user::regrole
       AND proconfig=ARRAY['search_path=pg_catalog'];
   IF cardinality(string_to_array(definition,change.anchor))<>2
   THEN RAISE EXCEPTION 'COD_GUARD_BASELINE_MISMATCH %',change.fn; END IF;
   EXECUTE replace(definition,change.anchor,change.replacement);
   IF original IS DISTINCT FROM (SELECT jsonb_build_array(proowner,proacl,prosecdef,proconfig) FROM pg_proc WHERE oid=change.fn)
   THEN RAISE EXCEPTION 'COD_GUARD_AUTHORITY_CHANGED'; END IF;
 END LOOP;
END $path$;

-- Preserve the V99 admission cohort across CREATE OR REPLACE. New COD
-- cancellations additionally require a fresh, atomically persisted coverage receipt.
DO $cancel$
DECLARE old text; revised text; before_xid bigint; edit record;
BEGIN
 SELECT replace(pg_get_functiondef(p.oid),E'\r',''),p.xmin::text::bigint INTO STRICT old,before_xid
 FROM pg_proc p WHERE p.oid='orders.guard_shipment_action()'::regprocedure
    AND p.proowner=current_user::regrole AND NOT p.prosecdef AND p.proconfig=ARRAY['search_path=pg_catalog']
    AND obj_description(p.oid,'pg_proc')='V95.21 PRE_INTAKE_CANCEL_TEST'
    AND NOT has_function_privilege('${runtimeRole}',p.oid,'EXECUTE');
 IF before_xid<=2 OR pg_current_xact_id()::text::bigint>=4294967296 THEN
    RAISE EXCEPTION 'CANCELLATION_COHORT_UNAVAILABLE';
 END IF;
 revised:=old;
 FOR edit IN SELECT * FROM (VALUES
   ('s.xmin::text::bigint>g.xmin::text::bigint','s.xmin::text::bigint>'||before_xid::text),
   ('SELECT count(*)=11 AND bool_and','SELECT count(*)=24 AND bool_and'),
   ($a$'cod_remittance_request','cod_shift_close_item'))$a$,
    $b$'cod_remittance_request','cod_shift_close_item','cod_beneficiary','cod_review_evidence',
      'cod_reconciliation_period','cod_discrepancy_revision','cod_reconciliation_line','cod_control_revision',
      'cod_discrepancy_correction','cod_settlement','cod_settlement_item','cod_settlement_deduction',
      'cod_settlement_event','freight_transaction','cod_simulated_payout_receipt'))$b$),
   ('253dfe61666268774373813be559d80e','89f875f8c71daa14025618309e224d21'),
   ('a9510743493481141797e7b816a4ed36','268d8d8e07ed769d0f4da44be62cf3ff'),
   ($a$'orders.pilot_shipment','{shipment_id,organization_id}'$a$,$b$'orders.pilot_shipment','{shipment_id,merchant_id}'$b$),
   ($a$'pricing.pilot_quote','{quote_id,organization_id}'$a$,$b$'pricing.pilot_quote','{quote_id,merchant_id}'$b$),
   ($a$OR EXISTS (SELECT FROM finance.cod_obligation WHERE shipment_id=NEW.shipment_id)$a$,
    $b$OR EXISTS (SELECT FROM finance.freight_transaction a JOIN finance.pilot_shipping_obligation f
                       ON f.id=a.obligation_id WHERE f.shipment_id=NEW.shipment_id)
           OR EXISTS (SELECT FROM finance.cod_review_evidence e WHERE e.shipment_id=NEW.shipment_id AND e.kind<>'COVERAGE')
           OR EXISTS (SELECT FROM finance.cod_reconciliation_line l WHERE l.shipment_id=NEW.shipment_id)
           OR EXISTS (SELECT FROM finance.cod_control_revision c JOIN finance.cod_obligation o
                       ON o.organization_id=c.organization_id AND (c.obligation_id IS NULL OR c.obligation_id=o.id)
                       WHERE o.shipment_id=NEW.shipment_id AND (c.disputed OR c.held OR c.restricted)
                         AND c.valid_until>clock_timestamp())$b$),
   ($a$AND to_jsonb(q)->>'cod_selection' IS NULL AND to_jsonb(q)->>'pickup_selection' IS NULL$a$,
    $b$AND q.pickup_selection IS NULL
              AND ((q.cod_selection IS NULL AND NOT EXISTS (SELECT FROM finance.cod_obligation o WHERE o.shipment_id=s.id))
                OR (q.cod_selection IS NOT NULL AND EXISTS (
                    SELECT FROM finance.cod_obligation o JOIN finance.cod_review_evidence e ON e.obligation_id=o.id
                    WHERE o.shipment_id=s.id AND o.quote_id=q.id AND o.booking_operation_key=NEW.current_booking_ref
                      AND o.policy_version=q.cod_selection->>'policyVersion' AND o.environment='TEST'
                      AND e.kind='COVERAGE' AND e.revision=1 AND e.shipment_id=s.id AND e.organization_id=o.organization_id)))$b$),
   ($a$AND q.owner_type=s.owner_type AND to_jsonb(q)->>'cod_selection' IS NULL$a$,
    $b$AND q.owner_type=s.owner_type AND (q.cod_selection IS NULL OR NEW.decision='CANCELLED')$b$),
   ($a$AND r.policy_reference='M3-OPS09A-LOCAL-20261204' AND r.policy_version='1'$a$,
    $b$AND r.policy_reference=coalesce((SELECT o.policy_version FROM finance.cod_obligation o
                        WHERE o.shipment_id=NEW.shipment_id),'M3-OPS09A-LOCAL-20261204') AND r.policy_version='1'$b$)
 ) AS changes(anchor,replacement) LOOP
   IF cardinality(string_to_array(revised,edit.anchor))<>2 THEN
     RAISE EXCEPTION 'CANCELLATION_BASELINE_MISMATCH %',edit.anchor;
   END IF;
   revised:=replace(revised,edit.anchor,edit.replacement);
 END LOOP;
 EXECUTE revised;
 EXECUTE format('COMMENT ON FUNCTION orders.guard_shipment_action() IS %L','V123 PRE_INTAKE_CANCEL_TEST '||before_xid);
END $cancel$;
RESET ROLE;
