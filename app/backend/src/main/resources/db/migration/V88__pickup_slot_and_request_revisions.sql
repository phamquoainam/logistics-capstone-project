-- CUS-06, isolated SOURCE/TEST. No activation, configuration rows or historical backfill.
CREATE TABLE merchant.pickup_slot_revision (
    slot_id uuid NOT NULL CHECK (slot_id <> '00000000-0000-0000-0000-000000000000'),
    revision bigint NOT NULL CHECK (revision > 0),
    environment text NOT NULL CHECK (environment IN ('LOCAL','TEST')),
    dataset_version varchar(64) NOT NULL,
    area_code varchar(32) NOT NULL,
    service_code varchar(32) NOT NULL CHECK (btrim(service_code) <> ''),
    station_id uuid NOT NULL,
    station_version bigint NOT NULL,
    zone_id text NOT NULL CHECK (length(btrim(zone_id)) BETWEEN 1 AND 80),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    effective_from timestamptz NOT NULL,
    effective_to timestamptz,
    capacity integer NOT NULL CHECK (capacity > 0),
    PRIMARY KEY (slot_id,revision),
    FOREIGN KEY (dataset_version,area_code) REFERENCES merchant.pilot_area(dataset_version,code),
    FOREIGN KEY (station_id,station_version) REFERENCES dispatch.carrier_site_version(site_id,version),
    CHECK (isfinite(starts_at) AND isfinite(ends_at) AND starts_at < ends_at
        AND isfinite(effective_from) AND effective_from <= starts_at
        AND (effective_to IS NULL OR (isfinite(effective_to) AND ends_at <= effective_to)))
);
CREATE INDEX pickup_slots_by_service ON merchant.pickup_slot_revision
    (environment,dataset_version,area_code,service_code,starts_at,slot_id,revision DESC);

ALTER TABLE pricing.pilot_quote
    ALTER COLUMN drop_off_code DROP NOT NULL,
    ADD COLUMN pickup_selection jsonb,
    ADD CONSTRAINT quote_one_sending_method CHECK (
        (drop_off_code IS NULL) = (pickup_selection IS NOT NULL));

-- Compare against a closed snapshot, including JSON types. No text-to-number coercion.
CREATE FUNCTION pricing.guard_pickup_selection() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog AS $$
DECLARE
    selection jsonb := NEW.pickup_selection;
    published jsonb;
    route jsonb;
    slot merchant.pickup_slot_revision;
BEGIN
    SELECT * INTO slot FROM merchant.pickup_slot_revision
      WHERE slot_id=(selection->>'slotId')::uuid
      ORDER BY revision DESC LIMIT 1;
    IF slot.slot_id IS NULL OR slot.dataset_version <> NEW.coverage_version
      OR slot.area_code <> NEW.origin_code OR slot.service_code <> 'ROAD_STANDARD'
      OR NEW.created_at < slot.effective_from OR NEW.created_at >= slot.ends_at
      OR (selection->>'coverageId')::uuid IS NULL OR (selection->>'coverageVersion')::bigint IS NULL
      OR (selection->>'coverageVersion')::bigint < 1
      OR (selection->>'coverageId')::uuid='00000000-0000-0000-0000-000000000000'
      OR (length(btrim(selection->>'policyVersion')) BETWEEN 1 AND 64) IS NOT TRUE
      -- This pilot tariff has no surcharge line. A missing amount never implies zero.
      OR selection->'surchargeVnd' IS DISTINCT FROM '0'::jsonb
      OR selection IS DISTINCT FROM jsonb_build_object(
         'slotId',slot.slot_id,'slotVersion',slot.revision,'environment',slot.environment,
         'areaCode',slot.area_code,'serviceCode',slot.service_code,'zoneId',slot.zone_id,
         'startsAt',to_char(slot.starts_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
         'endsAt',to_char(slot.ends_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
         'stationId',slot.station_id,'stationVersion',slot.station_version,
         'coverageId',(selection->>'coverageId')::uuid,'coverageVersion',(selection->>'coverageVersion')::bigint,
         'policyVersion',selection->>'policyVersion','surchargeVnd',selection->'surchargeVnd')
    THEN RAISE EXCEPTION 'PICKUP_SELECTION_MISMATCH' USING ERRCODE='23514'; END IF;
    -- Scope comes from configured slot and immutable quote, never the HTTP caller.
    published := merchant.read_network_coverage(slot.environment,NULL,1,(selection->>'coverageId')::uuid)->'items'->0;
    route := merchant.public_network_coverage(slot.environment,NEW.origin_code,NEW.destination_code,slot.service_code);
    IF published->>'state' IS DISTINCT FROM 'PUBLISHED'
       OR (published->>'id')::uuid IS DISTINCT FROM (selection->>'coverageId')::uuid
       OR (published->>'version')::bigint IS DISTINCT FROM (selection->>'coverageVersion')::bigint
       OR route->'available' IS DISTINCT FROM 'true'::jsonb
       OR route->>'datasetVersion' IS DISTINCT FROM slot.dataset_version
       OR published->'configuration'->>'datasetVersion' IS DISTINCT FROM slot.dataset_version
       OR published->'configuration'->>'serviceCode' IS DISTINCT FROM slot.service_code
       OR published->'configuration'->>'fromAreaCode' IS DISTINCT FROM NEW.origin_code
       OR published->'configuration'->>'toAreaCode' IS DISTINCT FROM NEW.destination_code
       OR published->'configuration'->'linkId' IS DISTINCT FROM route->'linkId'
       OR (published->'configuration'->>'effectiveFrom')::timestamptz > slot.starts_at
       OR (published->'configuration'->>'effectiveTo')::timestamptz < slot.ends_at
    THEN RAISE EXCEPTION 'PICKUP_COVERAGE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION pricing.guard_pickup_selection() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER pickup_quote_binding BEFORE INSERT ON pricing.pilot_quote
    FOR EACH ROW WHEN (NEW.pickup_selection IS NOT NULL) EXECUTE FUNCTION pricing.guard_pickup_selection();

CREATE TABLE orders.pickup_request_revision (
    request_id uuid NOT NULL CHECK (request_id <> '00000000-0000-0000-0000-000000000000'),
    revision bigint NOT NULL CHECK (revision > 0),
    operation text NOT NULL CHECK (operation IN ('BOOK','RESCHEDULE','CANCEL')),
    shipment_id uuid NOT NULL REFERENCES orders.pilot_shipment(id),
    quote_id uuid NOT NULL REFERENCES pricing.pilot_quote(id),
    slot_id uuid NOT NULL,
    slot_version bigint NOT NULL,
    coverage_id uuid NOT NULL,
    coverage_version bigint NOT NULL CHECK (coverage_version > 0),
    station_id uuid NOT NULL,
    station_version bigint NOT NULL,
    actor_id uuid NOT NULL,
    operation_key uuid NOT NULL CHECK (operation_key <> '00000000-0000-0000-0000-000000000000'),
    fingerprint bytea NOT NULL CHECK (octet_length(fingerprint)=32),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (request_id,revision),
    UNIQUE (shipment_id,revision),
    -- Exact Dispatch reference for the selected Pickup Request, never the Assignment version.
    UNIQUE (request_id,revision,shipment_id,station_id,station_version),
    UNIQUE (actor_id,operation_key),
    FOREIGN KEY (slot_id,slot_version) REFERENCES merchant.pickup_slot_revision(slot_id,revision),
    FOREIGN KEY (station_id,station_version) REFERENCES dispatch.carrier_site_version(site_id,version),
    -- V56 keeps Coverage private. The invoker checks the exact published revision
    -- through the existing closed read functions, without REFERENCES on that table.
    CHECK (coverage_id <> '00000000-0000-0000-0000-000000000000'),
    CHECK ((revision = 1) = (operation = 'BOOK'))
);
CREATE INDEX pickup_request_by_slot ON orders.pickup_request_revision(slot_id,request_id,revision DESC);
CREATE INDEX pickup_request_by_station ON orders.pickup_request_revision(station_id,recorded_at,request_id);

CREATE FUNCTION orders.guard_pickup_revision() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog AS $$
DECLARE
    previous orders.pickup_request_revision;
    slot merchant.pickup_slot_revision;
    q pricing.pilot_quote;
    shipment orders.pilot_shipment;
    observed timestamptz;
    published jsonb;
    route jsonb;
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'PICKUP_REVISION_IMMUTABLE' USING ERRCODE='23514';
    END IF;
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION 'PICKUP_TRANSACTION_REQUIRED' USING ERRCODE='23514';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('orders.pickup_request_revision/v1:' || NEW.request_id::text,0));
    SELECT * INTO previous FROM orders.pickup_request_revision
      WHERE request_id=NEW.request_id ORDER BY revision DESC LIMIT 1;
    SELECT * INTO shipment FROM orders.pilot_shipment WHERE id=NEW.shipment_id;
    SELECT * INTO q FROM pricing.pilot_quote WHERE id=NEW.quote_id;
    IF shipment.id IS NULL OR q.pickup_selection IS NULL OR shipment.quote_id <> NEW.quote_id
      OR q.consumed_by IS DISTINCT FROM shipment.id
      OR COALESCE(shipment.owner_id,shipment.creator_account_id) IS DISTINCT FROM NEW.actor_id
      OR NEW.revision <> COALESCE(previous.revision,0)+1 OR previous.operation='CANCEL'
      OR (previous.request_id IS NOT NULL AND
        (previous.shipment_id,previous.quote_id,previous.actor_id,previous.station_id)
        IS DISTINCT FROM (NEW.shipment_id,NEW.quote_id,NEW.actor_id,NEW.station_id))
    THEN RAISE EXCEPTION 'PICKUP_BINDING_REQUIRED' USING ERRCODE='23514'; END IF;
    IF NEW.operation='BOOK' THEN
        IF NOT EXISTS (SELECT FROM orders.pilot_shipment WHERE id=shipment.id AND xmin=pg_current_xact_id()::xid)
          OR (NEW.slot_id,NEW.slot_version,NEW.coverage_id,NEW.coverage_version) IS DISTINCT FROM
             ((q.pickup_selection->>'slotId')::uuid,(q.pickup_selection->>'slotVersion')::bigint,
              (q.pickup_selection->>'coverageId')::uuid,(q.pickup_selection->>'coverageVersion')::bigint)
          OR NOT (EXISTS (SELECT FROM orders.pilot_booking_receipt
               WHERE shipment_id=shipment.id AND owner_id=NEW.actor_id AND quote_id=NEW.quote_id
                 AND operation_key=NEW.operation_key AND xmin=pg_current_xact_id()::xid)
            OR EXISTS (SELECT FROM orders.organization_booking_receipt
               WHERE target_id=shipment.id AND actor_account_id=NEW.actor_id AND quote_id=NEW.quote_id
                 AND operation_key=NEW.operation_key AND xmin=pg_current_xact_id()::xid))
        THEN RAISE EXCEPTION 'PICKUP_BOOKING_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
    ELSIF NEW.operation='CANCEL' THEN
        IF (previous.slot_id,previous.slot_version,previous.coverage_id,previous.coverage_version,previous.station_version)
          IS DISTINCT FROM (NEW.slot_id,NEW.slot_version,NEW.coverage_id,NEW.coverage_version,NEW.station_version)
        THEN RAISE EXCEPTION 'PICKUP_CANCELLATION_MISMATCH' USING ERRCODE='23514'; END IF;
    ELSIF previous.slot_id=NEW.slot_id AND NEW.slot_version<=previous.slot_version THEN
        RAISE EXCEPTION 'PICKUP_SLOT_UNCHANGED' USING ERRCODE='23514';
    END IF;
    IF NEW.operation <> 'CANCEL' THEN
        -- Serialize admissions to a slot, including across configuration revisions.
        PERFORM pg_advisory_xact_lock(hashtextextended('merchant.pickup_slot_revision/v1:' || NEW.slot_id::text,0));
        SELECT * INTO slot FROM merchant.pickup_slot_revision WHERE slot_id=NEW.slot_id ORDER BY revision DESC LIMIT 1;
        observed := clock_timestamp();
        IF slot.revision IS DISTINCT FROM NEW.slot_version OR slot.dataset_version <> q.coverage_version
          OR slot.area_code <> q.origin_code OR slot.service_code <> q.pickup_selection->>'serviceCode'
          OR slot.environment <> q.pickup_selection->>'environment'
          OR (slot.station_id,slot.station_version) IS DISTINCT FROM (NEW.station_id,NEW.station_version)
          OR observed < slot.effective_from OR observed >= slot.ends_at
          OR (SELECT count(*) FROM orders.pickup_request_revision r WHERE r.slot_id=NEW.slot_id
               AND r.request_id<>NEW.request_id AND r.operation <> 'CANCEL'
               AND NOT EXISTS (SELECT FROM orders.pickup_request_revision newer
                 WHERE newer.request_id=r.request_id AND newer.revision>r.revision)) >= slot.capacity
        THEN RAISE EXCEPTION 'PICKUP_SLOT_UNAVAILABLE' USING ERRCODE='23514'; END IF;
        -- Scope comes from configured slot and immutable quote, never the HTTP caller.
        published := merchant.read_network_coverage(slot.environment,NULL,1,NEW.coverage_id)->'items'->0;
        route := merchant.public_network_coverage(slot.environment,q.origin_code,q.destination_code,slot.service_code);
        IF published->>'state' IS DISTINCT FROM 'PUBLISHED'
           OR (published->>'id')::uuid IS DISTINCT FROM NEW.coverage_id
           OR (published->>'version')::bigint IS DISTINCT FROM NEW.coverage_version
           OR route->'available' IS DISTINCT FROM 'true'::jsonb
           OR route->>'datasetVersion' IS DISTINCT FROM slot.dataset_version
           OR published->'configuration'->>'datasetVersion' IS DISTINCT FROM slot.dataset_version
           OR published->'configuration'->>'serviceCode' IS DISTINCT FROM slot.service_code
           OR published->'configuration'->>'fromAreaCode' IS DISTINCT FROM q.origin_code
           OR published->'configuration'->>'toAreaCode' IS DISTINCT FROM q.destination_code
           OR published->'configuration'->'linkId' IS DISTINCT FROM route->'linkId'
           OR (published->'configuration'->>'effectiveFrom')::timestamptz > slot.starts_at
           OR (published->'configuration'->>'effectiveTo')::timestamptz < slot.ends_at
        THEN RAISE EXCEPTION 'PICKUP_COVERAGE_REQUIRED' USING ERRCODE='23514'; END IF;
    END IF;
    NEW.recorded_at := clock_timestamp();
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION orders.guard_pickup_revision() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER pickup_revision_guard BEFORE INSERT OR UPDATE OR DELETE ON orders.pickup_request_revision
    FOR EACH ROW EXECUTE FUNCTION orders.guard_pickup_revision();
CREATE TRIGGER pickup_slot_immutable BEFORE UPDATE OR DELETE ON merchant.pickup_slot_revision
    FOR EACH ROW EXECUTE FUNCTION orders.guard_pickup_revision();

-- Applies to Personal and Business. An existing Drop-off never gains a Pickup request.
CREATE FUNCTION orders.require_pickup_booking() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog AS $$
DECLARE selection jsonb;
BEGIN
    SELECT pickup_selection INTO selection FROM pricing.pilot_quote WHERE id=NEW.quote_id;
    IF (selection IS NOT NULL AND (
        NEW.quote_snapshot->'pickupSelection' IS DISTINCT FROM selection OR NOT EXISTS (
          SELECT FROM orders.pickup_request_revision
          WHERE shipment_id=NEW.id AND quote_id=NEW.quote_id AND revision=1)))
       OR (selection IS NULL AND NEW.quote_snapshot ? 'pickupSelection')
    THEN RAISE EXCEPTION 'PICKUP_SNAPSHOT_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION orders.require_pickup_booking() FROM PUBLIC,"${runtimeRole}";
CREATE CONSTRAINT TRIGGER pickup_booking_required AFTER INSERT ON orders.pilot_shipment
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION orders.require_pickup_booking();

REVOKE ALL ON merchant.pickup_slot_revision,orders.pickup_request_revision FROM PUBLIC,"${runtimeRole}";
GRANT SELECT ON merchant.pickup_slot_revision TO "${runtimeRole}";
GRANT SELECT,INSERT ON orders.pickup_request_revision TO "${runtimeRole}";

CREATE OR REPLACE FUNCTION orders.check_business_booking() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE q pricing.pilot_quote; d orders.organization_preparation_version; b orders.organization_booking_receipt;
BEGIN
 IF NEW.owner_type<>'BUSINESS' THEN RETURN NULL; END IF;
 SELECT * INTO q FROM pricing.pilot_quote WHERE id=NEW.quote_id AND owner_type='BUSINESS';
 SELECT * INTO d FROM orders.organization_preparation_version WHERE id=NEW.organization_preparation_id AND organization_id=NEW.organization_id AND version=NEW.organization_preparation_version;
 SELECT * INTO b FROM orders.organization_booking_receipt WHERE target_id=NEW.id AND organization_id=NEW.organization_id;
 IF q.id IS NULL OR d.id IS NULL OR b.target_id IS NULL OR q.consumed_by IS DISTINCT FROM NEW.id OR q.organization_id<>NEW.organization_id
 OR q.facility_id IS DISTINCT FROM NEW.facility_id OR q.creator_account_id<>NEW.creator_account_id OR q.organization_preparation_id<>d.id OR q.organization_preparation_version<>d.version
 -- Keep this inside the already Owner-approved Business-only booking guard.
 -- The separate deferred Pickup check below the application boundary covers both owner types.
 OR q.total_vnd<>NEW.total_vnd OR NEW.draft_snapshot IS DISTINCT FROM d.snapshot->'input'
 OR NEW.quote_snapshot->'feeLines' IS DISTINCT FROM q.fee_lines OR NEW.quote_snapshot->'parcels' IS DISTINCT FROM q.parcel_facts
 OR (NEW.quote_snapshot->>'contractId')::uuid IS DISTINCT FROM q.contract_id OR (NEW.quote_snapshot->>'contractVersion')::bigint IS DISTINCT FROM q.contract_version
 OR (NEW.quote_snapshot->>'creatorAccountId')::uuid IS DISTINCT FROM q.creator_account_id OR (NEW.quote_snapshot->>'facilityId')::uuid IS DISTINCT FROM q.facility_id
 OR NEW.quote_snapshot->>'tariffVersion' IS DISTINCT FROM q.tariff_version OR NEW.quote_snapshot->>'taxTreatment' IS DISTINCT FROM 'SIMULATION_NOT_TAX_INVOICE'
 OR (NEW.quote_snapshot->>'createdAt')::timestamptz IS DISTINCT FROM q.created_at OR (NEW.quote_snapshot->>'expiresAt')::timestamptz IS DISTINCT FROM q.expires_at OR (NEW.quote_snapshot->>'consumedBy')::uuid IS DISTINCT FROM NEW.id
 OR NEW.quote_snapshot->'route' IS DISTINCT FROM jsonb_build_object('datasetVersion',q.coverage_version,'originCode',q.origin_code,'destinationCode',q.destination_code,'classification',q.classification,'dropOffCode',q.drop_off_code)
 OR q.parcel_facts IS DISTINCT FROM (SELECT jsonb_agg(jsonb_build_object('weightGrams',p->'weightGrams','lengthMm',p->'lengthMm','widthMm',p->'widthMm','heightMm',p->'heightMm') ORDER BY n) FROM jsonb_array_elements(NEW.draft_snapshot->'parcels') WITH ORDINALITY a(p,n))
 OR NOT EXISTS(SELECT 1 FROM pricing.organization_pilot_contract c WHERE c.id=q.contract_id AND c.version=q.contract_version AND c.organization_id=NEW.organization_id AND c.state='ACTIVE' AND c.tariff_version=q.tariff_version AND c.effective_from<=NEW.created_at AND (c.effective_to IS NULL OR NEW.created_at<c.effective_to) AND NOT EXISTS(SELECT 1 FROM pricing.organization_pilot_contract newer WHERE newer.organization_id=c.organization_id AND newer.version>c.version))
 OR NOT EXISTS(SELECT 1 FROM merchant.pilot_route r JOIN merchant.pilot_area a ON (a.dataset_version,a.code)=(r.dataset_version,r.origin_code) WHERE r.dataset_version=q.coverage_version AND r.origin_code=q.origin_code AND r.destination_code=q.destination_code AND r.classification=q.classification AND r.service_code='ROAD_STANDARD' AND (a.drop_off_code=q.drop_off_code OR q.pickup_selection IS NOT NULL))
 OR b.actor_account_id<>NEW.creator_account_id OR b.facility_id IS DISTINCT FROM NEW.facility_id OR b.quote_id<>q.id OR b.preparation_id<>d.id OR b.expected_version<>d.version
 OR NOT EXISTS(SELECT 1 FROM finance.pilot_shipping_obligation f WHERE f.owner_type='BUSINESS' AND f.shipment_id=NEW.id AND f.organization_id=NEW.organization_id AND f.facility_id IS NOT DISTINCT FROM NEW.facility_id AND f.creator_account_id=NEW.creator_account_id AND f.quote_id=q.id AND f.amount_vnd=q.total_vnd)
 OR EXISTS(SELECT 1 FROM orders.pilot_parcel p WHERE p.shipment_id=NEW.id AND jsonb_build_object('description',p.description,'quantity',p.quantity,'weightGrams',p.weight_grams,'lengthMm',p.length_mm,'widthMm',p.width_mm,'heightMm',p.height_mm,'declaredValueVnd',p.declared_value_vnd) IS DISTINCT FROM NEW.draft_snapshot->'parcels'->(p.parcel_number-1))
 THEN RAISE EXCEPTION 'BUSINESS_BOOKING_ATOMIC_BINDING_REQUIRED' USING ERRCODE='23514'; END IF; RETURN NULL;
END $$;
