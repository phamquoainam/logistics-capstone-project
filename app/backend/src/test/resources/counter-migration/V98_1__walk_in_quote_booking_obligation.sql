-- J3 Station only. Isolated PG18 after the Dispatch V98 producer.
DO $check$
BEGIN
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=current_user AND NOT rolcanlogin
                      AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb
                      AND NOT rolreplication AND NOT rolbypassrls)
       OR EXISTS (SELECT FROM pg_namespace WHERE nspname IN ('orders','pricing','finance','dispatch')
                  AND pg_get_userbyid(nspowner)<>current_user)
       OR pg_has_role('${runtimeRole}', current_user, 'MEMBER')
       OR to_regclass('dispatch.counter_transaction_revision') IS NULL
       OR to_regprocedure('dispatch.lock_counter_revision(uuid,bigint,uuid,bigint,uuid)') IS NULL
    THEN RAISE EXCEPTION 'COUNTER_TEST_PREREQUISITES_REQUIRED'; END IF;
    IF NOT has_function_privilege('${runtimeRole}',
            'dispatch.lock_counter_revision(uuid,bigint,uuid,bigint,uuid)', 'EXECUTE')
       OR has_table_privilege('${runtimeRole}', 'dispatch.counter_transaction_revision',
            'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
       OR has_any_column_privilege('${runtimeRole}', 'dispatch.counter_transaction_revision',
            'SELECT,INSERT,UPDATE,REFERENCES')
    THEN RAISE EXCEPTION 'COUNTER_SOURCE_PRIVILEGES_INVALID'; END IF;
END $check$;

-- Retain V26 and V48 predicates verbatim for historical variants. The six
-- fields are an all-or-nothing key, including on legacy rows.
ALTER TABLE pricing.pilot_quote
    ADD COLUMN counter_transaction_id uuid,
    ADD COLUMN counter_transaction_version bigint,
    ADD COLUMN counter_site_id uuid,
    ADD COLUMN counter_site_version bigint,
    ADD COLUMN counter_operator_id uuid,
    ADD COLUMN counter_input_fingerprint bytea,
    DROP CONSTRAINT quote_owner_variant,
    ADD CONSTRAINT quote_owner_variant CHECK ((
        (((owner_type='PERSONAL' AND owner_id IS NOT NULL AND draft_id IS NOT NULL AND organization_id IS NULL AND facility_id IS NULL AND creator_account_id IS NULL AND organization_preparation_id IS NULL AND organization_preparation_version IS NULL AND contract_id IS NULL AND contract_version IS NULL)
  OR (owner_type='BUSINESS' AND owner_id IS NULL AND draft_id IS NULL AND organization_id IS NOT NULL AND creator_account_id IS NOT NULL AND organization_preparation_id IS NOT NULL AND organization_preparation_version IS NOT NULL AND draft_version=organization_preparation_version AND contract_id IS NOT NULL AND contract_version IS NOT NULL))
         AND num_nonnulls(counter_transaction_id, counter_transaction_version, counter_site_id,
                    counter_site_version, counter_operator_id, counter_input_fingerprint)=0)
        OR (owner_type='WALK_IN'
            AND num_nonnulls(owner_id, organization_id, facility_id, creator_account_id,
                    draft_id, organization_preparation_id, organization_preparation_version, contract_id, contract_version)=0
            AND num_nulls(counter_transaction_id, counter_transaction_version, counter_site_id,
                    counter_site_version, counter_operator_id, counter_input_fingerprint)=0
            AND counter_transaction_version>0 AND counter_site_version>0
            AND octet_length(counter_input_fingerprint)=32
            AND draft_version=counter_transaction_version
            AND drop_off_code IS NOT NULL AND btrim(fingerprint_key_id)<>''
            AND operation_key<>'00000000-0000-0000-0000-000000000000')
    ) IS TRUE);

ALTER TABLE orders.pilot_shipment
    ADD COLUMN counter_transaction_id uuid,
    ADD COLUMN counter_transaction_version bigint,
    ADD COLUMN counter_site_id uuid,
    ADD COLUMN counter_site_version bigint,
    ADD COLUMN counter_operator_id uuid,
    ADD COLUMN counter_input_fingerprint bytea,
    ADD COLUMN counter_operation_key uuid,
    ADD COLUMN counter_command_digest bytea,
    DROP CONSTRAINT shipment_owner_variant,
    ADD CONSTRAINT shipment_owner_variant CHECK ((
        (((owner_type='PERSONAL' AND owner_id IS NOT NULL AND draft_id IS NOT NULL AND organization_id IS NULL AND facility_id IS NULL AND creator_account_id IS NULL AND organization_preparation_id IS NULL AND organization_preparation_version IS NULL)
  OR (owner_type='BUSINESS' AND owner_id IS NULL AND draft_id IS NULL AND organization_id IS NOT NULL AND creator_account_id IS NOT NULL AND organization_preparation_id IS NOT NULL AND organization_preparation_version IS NOT NULL AND draft_version=organization_preparation_version))
         AND num_nonnulls(counter_transaction_id, counter_transaction_version, counter_site_id,
                    counter_site_version, counter_operator_id, counter_input_fingerprint,
                    counter_operation_key, counter_command_digest)=0)
        OR (owner_type='WALK_IN'
            AND num_nonnulls(owner_id, organization_id, facility_id, creator_account_id,
                    draft_id, organization_preparation_id, organization_preparation_version)=0
            AND num_nulls(counter_transaction_id, counter_transaction_version, counter_site_id,
                    counter_site_version, counter_operator_id, counter_input_fingerprint,
                    counter_operation_key, counter_command_digest)=0
            AND counter_transaction_version>0 AND counter_site_version>0
            AND octet_length(counter_input_fingerprint)=32
            AND draft_version=counter_transaction_version
            AND octet_length(counter_command_digest)=32
            AND counter_operation_key<>'00000000-0000-0000-0000-000000000000')
    ) IS TRUE);

ALTER TABLE finance.pilot_shipping_obligation
    ADD COLUMN counter_transaction_id uuid,
    ADD COLUMN counter_transaction_version bigint,
    ADD COLUMN counter_site_id uuid,
    ADD COLUMN counter_site_version bigint,
    ADD COLUMN counter_operator_id uuid,
    ADD COLUMN counter_input_fingerprint bytea,
    DROP CONSTRAINT obligation_owner_variant,
    ADD CONSTRAINT obligation_owner_variant CHECK ((
        (((owner_type='PERSONAL' AND owner_id IS NOT NULL AND organization_id IS NULL AND facility_id IS NULL AND creator_account_id IS NULL AND policy_version='BR13-LOCAL-PILOT-01')
 OR (owner_type='BUSINESS' AND owner_id IS NULL AND organization_id IS NOT NULL AND creator_account_id IS NOT NULL AND policy_version='BR13-BUSINESS-LOCAL-01'))
         AND num_nonnulls(counter_transaction_id, counter_transaction_version, counter_site_id,
                    counter_site_version, counter_operator_id, counter_input_fingerprint)=0)
        OR (owner_type='WALK_IN'
            AND num_nonnulls(owner_id, organization_id, facility_id, creator_account_id)=0
            AND num_nulls(counter_transaction_id, counter_transaction_version, counter_site_id,
                    counter_site_version, counter_operator_id, counter_input_fingerprint)=0
            AND counter_transaction_version>0 AND counter_site_version>0
            AND octet_length(counter_input_fingerprint)=32
            AND policy_version='J3-STATION-UNPAID-V1')
    ) IS TRUE);

ALTER TABLE pricing.pilot_quote
    ADD CONSTRAINT counter_quote_source FOREIGN KEY
        (counter_transaction_id, counter_transaction_version, counter_site_id,
         counter_site_version, counter_operator_id, counter_input_fingerprint)
        REFERENCES dispatch.counter_transaction_revision
        (transaction_id, transaction_version, site_id, site_version, operator_id, input_fingerprint) MATCH FULL,
    ADD CONSTRAINT counter_consumed_quote UNIQUE
        (id, consumed_by, total_vnd, counter_transaction_id, counter_transaction_version,
         counter_site_id, counter_site_version, counter_operator_id, counter_input_fingerprint);
CREATE UNIQUE INDEX counter_quote_command ON pricing.pilot_quote(counter_operator_id, operation_key)
    WHERE owner_type='WALK_IN';

-- MATCH SIMPLE skips the composite references only for legacy variants.
-- The owner checks above require every component on a Station row.
ALTER TABLE orders.pilot_shipment
    ADD CONSTRAINT counter_one_booking UNIQUE (counter_transaction_id),
    ADD CONSTRAINT counter_shipment_receipt UNIQUE
        (id, quote_id, total_vnd, counter_transaction_id, counter_transaction_version,
         counter_site_id, counter_site_version, counter_operator_id, counter_input_fingerprint),
    ADD CONSTRAINT counter_shipment_quote FOREIGN KEY
        (quote_id, id, total_vnd, counter_transaction_id, counter_transaction_version,
         counter_site_id, counter_site_version, counter_operator_id, counter_input_fingerprint)
        REFERENCES pricing.pilot_quote
        (id, consumed_by, total_vnd, counter_transaction_id, counter_transaction_version,
         counter_site_id, counter_site_version, counter_operator_id, counter_input_fingerprint)
        DEFERRABLE INITIALLY DEFERRED,
    DROP CONSTRAINT pilot_shipment_quote_binding,
    ADD CONSTRAINT pilot_shipment_quote_binding CHECK (
        (owner_type<>'WALK_IN' AND ((quote_snapshot->>'id'=quote_id::text AND (quote_snapshot->>'totalVnd')::bigint=total_vnd AND
 CASE owner_type WHEN 'PERSONAL' THEN quote_snapshot->>'accountId'=owner_id::text AND quote_snapshot->>'draftId'=draft_id::text AND (quote_snapshot->>'draftVersion')::bigint=draft_version
 ELSE quote_snapshot->>'organizationId'=organization_id::text AND quote_snapshot->>'preparationId'=organization_preparation_id::text AND (quote_snapshot->>'preparationVersion')::bigint=organization_preparation_version END) IS TRUE))
        OR (owner_type='WALK_IN' AND (
            quote_snapshot->>'id'=quote_id::text AND quote_snapshot->'totalVnd'=to_jsonb(total_vnd)
            AND quote_snapshot->>'consumedBy'=id::text
            AND jsonb_typeof(quote_snapshot)='object'
            AND NOT quote_snapshot ?| ARRAY['accountId','draftId','organizationId','facilityId',
                                           'preparationId','contractId','creatorAccountId']
        ) IS TRUE));
CREATE UNIQUE INDEX counter_booking_command ON orders.pilot_shipment(counter_operator_id, counter_operation_key)
    WHERE owner_type='WALK_IN';

ALTER TABLE finance.pilot_shipping_obligation
    ADD CONSTRAINT counter_obligation_booking FOREIGN KEY
        (shipment_id, quote_id, amount_vnd, counter_transaction_id, counter_transaction_version,
         counter_site_id, counter_site_version, counter_operator_id, counter_input_fingerprint)
        REFERENCES orders.pilot_shipment
        (id, quote_id, total_vnd, counter_transaction_id, counter_transaction_version,
         counter_site_id, counter_site_version, counter_operator_id, counter_input_fingerprint);

ALTER TABLE orders.pilot_tracking_event
    DROP CONSTRAINT tracking_owner_variant,
    ADD CONSTRAINT tracking_owner_variant CHECK (
        (owner_type='PERSONAL' AND owner_id IS NOT NULL AND organization_id IS NULL AND facility_id IS NULL) OR
        (owner_type='BUSINESS' AND owner_id IS NULL AND organization_id IS NOT NULL) OR
        (owner_type='WALK_IN' AND owner_id IS NULL AND organization_id IS NULL AND facility_id IS NULL));

-- The caller obtains current admission and the Dispatch lock before touching
-- a Quote. Recheck under the same transaction lock, in a separate statement.
CREATE FUNCTION orders.guard_counter_revision() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
DECLARE proof record;
BEGIN
    IF current_setting('transaction_isolation')<>'read committed'
       OR NEW.counter_transaction_id IS NULL THEN
        RAISE EXCEPTION 'COUNTER_TRANSACTION_REQUIRED' USING ERRCODE='23514';
    END IF;
    -- Dispatch acquires the V45 Network lock before the per-transaction lock.
    SELECT * INTO STRICT proof FROM dispatch.lock_counter_revision(
        NEW.counter_transaction_id, NEW.counter_transaction_version, NEW.counter_site_id,
        NEW.counter_site_version, NEW.counter_operator_id);
    IF proof.verified_at IS NULL OR NOT isfinite(proof.verified_at) OR proof.verified_at>NEW.created_at
       OR proof.input_fingerprint IS DISTINCT FROM NEW.counter_input_fingerprint
       OR nullif(btrim(proof.input_fingerprint_key_id),'') IS NULL
       OR NEW.created_at>clock_timestamp()
    THEN RAISE EXCEPTION 'COUNTER_PROOF_MISMATCH' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END $guard$;
REVOKE ALL ON FUNCTION orders.guard_counter_revision() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER counter_quote_revision BEFORE INSERT OR UPDATE ON pricing.pilot_quote
    FOR EACH ROW WHEN (NEW.owner_type='WALK_IN') EXECUTE FUNCTION orders.guard_counter_revision();
CREATE TRIGGER counter_booking_revision BEFORE INSERT ON orders.pilot_shipment
    FOR EACH ROW WHEN (NEW.owner_type='WALK_IN') EXECUTE FUNCTION orders.guard_counter_revision();

CREATE FUNCTION pricing.guard_counter_quote() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
BEGIN
    IF TG_OP='INSERT' THEN
        IF NEW.consumed_by IS NOT NULL OR NEW.expires_at<=clock_timestamp()
           OR NOT isfinite(NEW.created_at) OR to_jsonb(NEW)->>'pickup_selection' IS NOT NULL
           OR to_jsonb(NEW)->>'cod_selection' IS NOT NULL
           OR EXISTS (SELECT FROM orders.pilot_shipment s WHERE s.counter_transaction_id=NEW.counter_transaction_id)
        THEN RAISE EXCEPTION 'COUNTER_QUOTE_ISSUE_INVALID' USING ERRCODE='23514'; END IF;
    ELSIF EXISTS (SELECT FROM pricing.pilot_quote q WHERE q.id=NEW.id AND q.xmin=pg_current_xact_id()::xid)
       OR NEW.consumed_at>clock_timestamp() OR clock_timestamp()>=NEW.expires_at THEN
        RAISE EXCEPTION 'COUNTER_COMMITTED_CURRENT_QUOTE_REQUIRED' USING ERRCODE='23514';
    END IF;
    IF NOT EXISTS (
        SELECT FROM merchant.pilot_route r
        JOIN merchant.pilot_area a ON (a.dataset_version,a.code)=(r.dataset_version,r.origin_code)
        JOIN merchant.pilot_coverage_dataset d ON d.version=r.dataset_version
        JOIN pricing.pilot_tariff_version t ON t.version=NEW.tariff_version AND t.service_code=r.service_code
        JOIN dispatch.carrier_site s ON s.id=NEW.counter_site_id AND s.code=a.drop_off_code AND s.type='STATION'
        JOIN dispatch.carrier_site_version v ON v.site_id=s.id AND v.version=NEW.counter_site_version
            AND v.area_code=a.code AND v.environment='TEST' AND v.state='ACTIVE'
            AND v.effective_from<=NEW.created_at AND (v.effective_to IS NULL OR v.effective_to>clock_timestamp())
            AND v.capabilities @> ARRAY['SITE_READ','STATION_INTAKE']::text[]
        WHERE r.dataset_version=NEW.coverage_version AND r.origin_code=NEW.origin_code
          AND r.destination_code=NEW.destination_code AND r.classification=NEW.classification
          AND a.drop_off_code=NEW.drop_off_code AND t.effective_from<=NEW.created_at
          AND d.effective_from<=NEW.created_at
          AND (t.effective_to IS NULL OR t.effective_to>clock_timestamp())
          AND (d.effective_to IS NULL OR d.effective_to>clock_timestamp())
    ) THEN RAISE EXCEPTION 'COUNTER_QUOTE_ROUTE_INVALID' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END $guard$;
REVOKE ALL ON FUNCTION pricing.guard_counter_quote() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER counter_validate_quote BEFORE INSERT OR UPDATE ON pricing.pilot_quote
    FOR EACH ROW WHEN (NEW.owner_type='WALK_IN') EXECUTE FUNCTION pricing.guard_counter_quote();

-- Consumption and the complete Booking must commit together. V20 and V26
-- continue to check the legacy parcel count and Business evidence respectively.
CREATE FUNCTION pricing.require_counter_consumer() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
BEGIN
    IF NOT EXISTS (SELECT FROM orders.pilot_shipment s WHERE s.id=NEW.consumed_by
                   AND s.owner_type='WALK_IN' AND s.quote_id=NEW.id AND s.created_at=NEW.consumed_at)
    THEN RAISE EXCEPTION 'COUNTER_BOOKING_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN NULL;
END $guard$;
REVOKE ALL ON FUNCTION pricing.require_counter_consumer() FROM PUBLIC,"${runtimeRole}";
CREATE CONSTRAINT TRIGGER counter_consumer AFTER UPDATE ON pricing.pilot_quote
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.owner_type='WALK_IN')
    EXECUTE FUNCTION pricing.require_counter_consumer();

CREATE FUNCTION orders.require_counter_booking() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
DECLARE q pricing.pilot_quote;
BEGIN
    IF NEW.owner_type<>'WALK_IN' THEN
        IF EXISTS (SELECT FROM pricing.pilot_quote WHERE id=NEW.quote_id AND owner_type='WALK_IN')
        THEN RAISE EXCEPTION 'COUNTER_OWNER_MISMATCH' USING ERRCODE='23514'; END IF;
        RETURN NULL;
    END IF;
    SELECT * INTO STRICT q FROM pricing.pilot_quote WHERE id=NEW.quote_id AND owner_type='WALK_IN';
    IF q.consumed_by IS DISTINCT FROM NEW.id OR q.consumed_at IS DISTINCT FROM NEW.created_at
       OR NEW.quote_snapshot->'feeLines' IS DISTINCT FROM q.fee_lines
       OR NEW.quote_snapshot->'parcels' IS DISTINCT FROM q.parcel_facts
       OR NEW.quote_snapshot->>'tariffVersion' IS DISTINCT FROM q.tariff_version
       OR NEW.quote_snapshot->>'taxTreatment' IS DISTINCT FROM 'SIMULATION_NOT_TAX_INVOICE'
       OR (NEW.quote_snapshot->>'createdAt')::timestamptz IS DISTINCT FROM q.created_at
       OR (NEW.quote_snapshot->>'expiresAt')::timestamptz IS DISTINCT FROM q.expires_at
       OR NEW.quote_snapshot->'route' IS DISTINCT FROM jsonb_build_object(
           'datasetVersion',q.coverage_version,'originCode',q.origin_code,'destinationCode',q.destination_code,
           'classification',q.classification,'dropOffCode',q.drop_off_code)
       OR NOT EXISTS (SELECT FROM finance.pilot_shipping_obligation f WHERE f.shipment_id=NEW.id
                      AND f.owner_type='WALK_IN' AND f.created_at=NEW.created_at)
       OR NEW.draft_snapshot->'parcels' IS DISTINCT FROM (
           SELECT jsonb_agg(jsonb_build_object('description',p.description,'quantity',p.quantity,
                     'weightGrams',p.weight_grams,'lengthMm',p.length_mm,'widthMm',p.width_mm,
                     'heightMm',p.height_mm,'declaredValueVnd',p.declared_value_vnd) ORDER BY p.parcel_number)
             FROM orders.pilot_parcel p WHERE p.shipment_id=NEW.id)
       OR EXISTS (
           SELECT FROM orders.pilot_parcel p
            WHERE p.shipment_id=NEW.id AND q.parcel_facts->(p.parcel_number-1) IS DISTINCT FROM
                jsonb_build_object('weightGrams',p.weight_grams,'lengthMm',p.length_mm,
                                   'widthMm',p.width_mm,'heightMm',p.height_mm))
       OR jsonb_array_length(q.parcel_facts)<>jsonb_array_length(NEW.draft_snapshot->'parcels')
    THEN RAISE EXCEPTION 'COUNTER_BOOKING_EVIDENCE_INVALID' USING ERRCODE='23514'; END IF;
    RETURN NULL;
END $guard$;
REVOKE ALL ON FUNCTION orders.require_counter_booking() FROM PUBLIC,"${runtimeRole}";
CREATE CONSTRAINT TRIGGER counter_booking_evidence AFTER INSERT ON orders.pilot_shipment
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION orders.require_counter_booking();

-- V20 checks completeness once. Refuse extra parcels even after that
-- constraint has fired, without changing the legacy insertion protocol.
CREATE FUNCTION orders.guard_counter_parcel() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
BEGIN
    IF EXISTS (SELECT FROM orders.pilot_shipment s WHERE s.id=NEW.shipment_id
               AND s.owner_type='WALK_IN' AND NEW.parcel_number>jsonb_array_length(s.draft_snapshot->'parcels'))
    THEN RAISE EXCEPTION 'COUNTER_PARCEL_OUT_OF_RANGE' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END $guard$;
REVOKE ALL ON FUNCTION orders.guard_counter_parcel() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER counter_parcel_range BEFORE INSERT ON orders.pilot_parcel
    FOR EACH ROW EXECUTE FUNCTION orders.guard_counter_parcel();
