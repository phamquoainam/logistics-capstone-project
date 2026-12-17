-- FIN-02, part of the V91 candidate after V88/V89 and the assembled V90.
-- LOCAL/TEST only. Assemble once in Flyway. No policy installation or historical update.
ALTER TABLE pricing.pilot_quote ADD COLUMN cod_selection jsonb;

-- V20 already rejects changes to every column except consumed_by and consumed_at.
-- The accepted policy window is half-open. JSON null is never interpreted as no COD.
CREATE FUNCTION pricing.check_cod_selection() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE v jsonb := NEW.cod_selection;
BEGIN
    IF NEW.owner_type IS DISTINCT FROM 'BUSINESS' OR NEW.drop_off_code IS NULL
       OR NEW.pickup_selection IS NOT NULL OR NEW.consumed_by IS NOT NULL
       OR NOT coalesce(jsonb_typeof(v)='object'
         AND v ?& ARRAY['amountVnd','currency','policyVersion','environment','validFrom','validUntil']
         AND v - ARRAY['amountVnd','currency','policyVersion','environment','validFrom','validUntil']='{}'::jsonb
         AND v->>'policyVersion'='BUSINESS_COD_CASH_V1' AND v->>'currency'='VND'
         AND v->>'environment' IN ('LOCAL','TEST')
         AND jsonb_typeof(v->'amountVnd')='number'
         AND v->>'amountVnd' ~ '^[1-9][0-9]{0,7}$' AND (v->>'amountVnd')::numeric<=10000000
         AND v->>'validFrom' ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}([.][0-9]{1,6})?Z$'
         AND v->>'validUntil' ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}([.][0-9]{1,6})?Z$'
         AND (v->>'validFrom')::timestamptz<=NEW.created_at
         AND NEW.created_at<(v->>'validUntil')::timestamptz,false) THEN
        RAISE EXCEPTION 'COD_QUOTE_INVALID' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION pricing.check_cod_selection() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER cod_quote_guard BEFORE INSERT ON pricing.pilot_quote
    FOR EACH ROW WHEN (NEW.cod_selection IS NOT NULL) EXECUTE FUNCTION pricing.check_cod_selection();

CREATE TABLE finance.cod_obligation (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid() CHECK (id<>'00000000-0000-0000-0000-000000000000'),
    revision bigint NOT NULL CHECK (revision=1),
    shipment_id uuid NOT NULL UNIQUE REFERENCES orders.organization_booking_receipt(target_id),
    quote_id uuid NOT NULL UNIQUE,
    organization_id uuid NOT NULL,
    booking_operation_key uuid NOT NULL,
    environment text NOT NULL CHECK (environment IN ('LOCAL','TEST')),
    policy_version text NOT NULL CHECK (policy_version='BUSINESS_COD_CASH_V1'),
    amount_vnd bigint NOT NULL CHECK (amount_vnd BETWEEN 1 AND 10000000),
    currency text NOT NULL CHECK (currency='VND'),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (shipment_id,organization_id) REFERENCES orders.pilot_shipment(id,organization_id),
    FOREIGN KEY (quote_id,organization_id) REFERENCES pricing.pilot_quote(id,organization_id),
    UNIQUE (id,shipment_id,environment)
);
CREATE INDEX cod_obligation_merchant ON finance.cod_obligation(organization_id,created_at,id);

-- Independent of freight. A newly consumed COD quote requires the entire Booking
-- and all three initial Parcel sources in this transaction, in either insertion order.
CREATE FUNCTION finance.check_cod_booking() RETURNS trigger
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
       OR s.created_at < q.created_at OR s.owner_type IS DISTINCT FROM 'BUSINESS'
       OR s.quote_snapshot->'codSelection' IS DISTINCT FROM q.cod_selection
       OR (o.quote_id,o.organization_id,o.environment,o.policy_version,o.amount_vnd,o.currency)
          IS DISTINCT FROM (q.id,q.organization_id,q.cod_selection->>'environment',
              q.cod_selection->>'policyVersion',(q.cod_selection->>'amountVnd')::bigint,q.cod_selection->>'currency')
       OR NOT EXISTS (SELECT FROM orders.pilot_shipment WHERE id=shipment AND xmin=tx)
       OR NOT EXISTS (SELECT FROM orders.pilot_parcel p WHERE p.shipment_id=shipment AND p.xmin=tx)
       OR NOT EXISTS (SELECT FROM finance.cod_obligation WHERE id=o.id AND xmin=tx)
       OR NOT EXISTS (SELECT FROM orders.organization_booking_receipt b WHERE b.target_id=shipment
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
REVOKE ALL ON FUNCTION finance.check_cod_booking() FROM PUBLIC,"${runtimeRole}";
CREATE CONSTRAINT TRIGGER cod_shipment_required AFTER INSERT ON orders.pilot_shipment
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.check_cod_booking();
-- A parcel appended after Booking must never enlarge a COD load or revive an old quote.
CREATE CONSTRAINT TRIGGER cod_parcel_binding AFTER INSERT ON orders.pilot_parcel
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.check_cod_booking();
CREATE CONSTRAINT TRIGGER cod_consumption_required AFTER UPDATE ON pricing.pilot_quote
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.cod_selection IS NOT NULL)
    EXECUTE FUNCTION finance.check_cod_booking();
CREATE CONSTRAINT TRIGGER cod_booking_required AFTER INSERT ON finance.cod_obligation
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.check_cod_booking();

-- Preserve the V74 trigger, its ownership and grants. The policy reference
-- now depends on the immutable Quote and its exact Finance obligation.
CREATE OR REPLACE FUNCTION orders.guard_courier_delivery_metadata()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE proof JSONB;snapshot JSONB;member JSONB;baseline orders.terminal_delivery_revision;
 source orders.terminal_delivery_source;restriction orders.delivery_restriction_revision;
 reserved orders.delivery_pod_reservation;accepted orders.delivery_pod_evidence;
 payload JSONB;latest BIGINT;stamp TIMESTAMPTZ;operation TEXT;
BEGIN
 IF TG_OP<>'INSERT' OR TG_TABLE_NAME NOT IN('delivery_pod_reservation','delivery_pod_evidence','delivery_attempt') THEN
  RAISE EXCEPTION 'COURIER_COMPLETION_IMMUTABLE' USING ERRCODE='23514';END IF;
 -- Native/Network -> owning restriction -> terminal -> owning assignment prefix.
 -- The original writer acquires this prefix before entering its issued proof.
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 PERFORM pg_advisory_xact_lock_shared(730021,1);
 PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||NEW.parcel_id::TEXT,0));
 PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||NEW.parcel_id::TEXT,0));
 proof:=dispatch.delivery_release_courier_read(NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,'RELEASED',
  jsonb_build_object('assignmentId',NEW.assignment_id,'assignmentVersion',NEW.assignment_version,'parcelId',NEW.parcel_id,'shipmentId',NEW.shipment_id));
 snapshot:=proof->'snapshot';
 SELECT item INTO member FROM jsonb_array_elements(snapshot->'items')item
  WHERE item->'binding'->>'parcelId'=NEW.parcel_id::TEXT AND item->'binding'->>'shipmentId'=NEW.shipment_id::TEXT;
 IF snapshot->'reference'->>'assignmentId' IS DISTINCT FROM NEW.assignment_id::TEXT
  OR (snapshot->'reference'->>'assignmentVersion')::BIGINT IS DISTINCT FROM NEW.assignment_version
  OR snapshot->>'siteId' IS DISTINCT FROM NEW.site_id::TEXT OR snapshot->>'courierId' IS DISTINCT FROM NEW.actor_id::TEXT
  OR snapshot->>'movementId' IS DISTINCT FROM NEW.release_movement_id::TEXT
  OR (member->>'custodyVersion')::BIGINT IS DISTINCT FROM NEW.custody_version
  OR proof->>'authorityFingerprint' IS NULL OR proof->>'authorityFingerprint' !~ '^[a-f0-9]{64}$' THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 SELECT * INTO source FROM orders.terminal_delivery_source WHERE environment=NEW.environment;
 SELECT * INTO restriction FROM orders.delivery_restriction_revision WHERE parcel_id=NEW.parcel_id AND shipment_id=NEW.shipment_id ORDER BY revision DESC LIMIT 1;
 IF source.reference IS NULL OR source.revision<>1 OR source.schema_version<>'TERMINAL_DELIVERY_SOURCE_1'
  OR source.policy_reference<>'M4-CURRENT-DELIVERY-FACTS-20261206' OR source.policy_version<>'1'
  OR restriction.source_reference IS NULL OR restriction.policy_reference IS DISTINCT FROM (
       SELECT CASE WHEN q.cod_selection IS NULL THEN 'M3-OPS09A-LOCAL-20261204'
                   WHEN o.policy_version='BUSINESS_COD_CASH_V1' AND o.environment=NEW.environment
                       AND q.cod_selection->>'policyVersion'=o.policy_version THEN o.policy_version END
         FROM orders.pilot_shipment s
         JOIN pricing.pilot_quote q ON q.id=s.quote_id
         LEFT JOIN finance.cod_obligation o ON o.shipment_id=s.id AND o.quote_id=q.id
        WHERE s.id=NEW.shipment_id) OR restriction.policy_version<>'1'
  OR restriction.restriction_disposition<>'CLEAR' OR restriction.hold_disposition<>'CLEAR'
  OR restriction.cancellation_disposition<>'CLEAR' OR restriction.return_disposition<>'CLEAR' THEN
  RAISE EXCEPTION 'COURIER_COMPLETION_SOURCE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM orders.pilot_parcel p JOIN orders.pilot_shipment s ON s.id=p.shipment_id
  WHERE p.id=NEW.parcel_id AND p.shipment_id=NEW.shipment_id AND s.booking_state='CONFIRMED' AND s.owner_type IN('PERSONAL','BUSINESS')) THEN
  RAISE EXCEPTION 'COURIER_COMPLETION_BINDING_INVALID' USING ERRCODE='23514';END IF;
 SELECT * INTO baseline FROM orders.terminal_delivery_revision WHERE parcel_id=NEW.parcel_id AND shipment_id=NEW.shipment_id ORDER BY revision DESC LIMIT 1;
 stamp:=clock_timestamp();
 IF TG_WHEN='AFTER' THEN
  IF NEW.source_reference IS DISTINCT FROM source.reference OR NEW.restriction_source_reference IS DISTINCT FROM restriction.source_reference
   OR NEW.restriction_revision IS DISTINCT FROM restriction.revision OR NEW.authority_fingerprint IS DISTINCT FROM proof->>'authorityFingerprint' THEN
   RAISE EXCEPTION 'COURIER_COMPLETION_SOURCE_STALE' USING ERRCODE='23514';END IF;
  IF TG_TABLE_NAME='delivery_attempt' THEN
   IF baseline.revision IS DISTINCT FROM 2 OR baseline.observation IS DISTINCT FROM 'DELIVERED'
    OR baseline.attempt_id IS DISTINCT FROM NEW.id OR baseline.event_id IS DISTINCT FROM NEW.event_id
    OR baseline.occurred_at IS DISTINCT FROM NEW.occurred_at THEN RAISE EXCEPTION 'COURIER_COMPLETION_ATOMIC_RESULT_REQUIRED' USING ERRCODE='23514';END IF;
  ELSE
   IF baseline.revision IS DISTINCT FROM 1 OR baseline.observation IS DISTINCT FROM 'NONE' THEN
    RAISE EXCEPTION 'COURIER_COMPLETION_STATE_CONFLICT' USING ERRCODE='23514';END IF;
   IF TG_TABLE_NAME='delivery_pod_reservation' THEN
    IF NEW.expires_at<=stamp OR NEW.reservation_revision IS DISTINCT FROM(SELECT max(r.reservation_revision) FROM orders.delivery_pod_reservation r WHERE r.environment=NEW.environment AND r.parcel_id=NEW.parcel_id) THEN
     RAISE EXCEPTION 'COURIER_COMPLETION_RESERVATION_STALE' USING ERRCODE='23514';END IF;
   ELSE
    SELECT * INTO reserved FROM orders.delivery_pod_reservation WHERE id=NEW.reservation_id;
    IF reserved.expires_at<=stamp OR reserved.reservation_revision IS DISTINCT FROM(SELECT max(r.reservation_revision) FROM orders.delivery_pod_reservation r WHERE r.environment=NEW.environment AND r.parcel_id=NEW.parcel_id) THEN
     RAISE EXCEPTION 'COURIER_COMPLETION_RESERVATION_STALE' USING ERRCODE='23514';END IF;
   END IF;
  END IF;
  RETURN NULL;
 END IF;
 IF baseline.revision IS DISTINCT FROM 1 OR baseline.observation IS DISTINCT FROM 'NONE' OR baseline.source_reference IS DISTINCT FROM source.reference THEN
  RAISE EXCEPTION 'COURIER_COMPLETION_SOURCE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 NEW.created_at:=stamp;NEW.source_reference:=source.reference;
 NEW.restriction_source_reference:=restriction.source_reference;NEW.restriction_revision:=restriction.revision;
 NEW.authority_fingerprint:=proof->>'authorityFingerprint';
 IF TG_TABLE_NAME='delivery_pod_reservation' THEN
  IF EXISTS(SELECT 1 FROM orders.delivery_pod_evidence e WHERE e.environment=NEW.environment AND e.parcel_id=NEW.parcel_id) THEN
   RAISE EXCEPTION 'COURIER_COMPLETION_STATE_CONFLICT' USING ERRCODE='23514';END IF;
  IF NEW.expires_at<=stamp OR NEW.expires_at>stamp+INTERVAL '5 minutes' THEN RAISE EXCEPTION 'POD_RESERVATION_EXPIRY_INVALID' USING ERRCODE='23514';END IF;
  SELECT coalesce(max(r.reservation_revision),0)+1 INTO NEW.reservation_revision FROM orders.delivery_pod_reservation r WHERE r.environment=NEW.environment AND r.parcel_id=NEW.parcel_id;
  operation:='RESERVE';
  payload:=jsonb_build_array(operation,NEW.actor_id,NEW.environment,NEW.assignment_id,NEW.assignment_version,NEW.parcel_id,NEW.shipment_id,NEW.expected_version,NEW.declared_mime,NEW.declared_bytes,NEW.declared_sha256);
 ELSIF TG_TABLE_NAME='delivery_pod_evidence' THEN
  SELECT * INTO reserved FROM orders.delivery_pod_reservation WHERE id=NEW.id AND id=NEW.reservation_id;
  IF reserved.id IS NULL OR (reserved.actor_id,reserved.environment,reserved.site_id,reserved.assignment_id,reserved.assignment_version,reserved.parcel_id,reserved.shipment_id,reserved.release_movement_id,reserved.custody_version)
   IS DISTINCT FROM(NEW.actor_id,NEW.environment,NEW.site_id,NEW.assignment_id,NEW.assignment_version,NEW.parcel_id,NEW.shipment_id,NEW.release_movement_id,NEW.custody_version)
   OR reserved.server_object_id IS DISTINCT FROM NEW.server_object_id OR reserved.expires_at<=stamp
   OR reserved.reservation_revision IS DISTINCT FROM(SELECT max(r.reservation_revision) FROM orders.delivery_pod_reservation r WHERE r.environment=NEW.environment AND r.parcel_id=NEW.parcel_id)
   OR (reserved.declared_mime,reserved.declared_bytes,reserved.declared_sha256) IS DISTINCT FROM(NEW.actual_mime,NEW.actual_bytes,NEW.actual_sha256)
   OR NEW.screening_status IS DISTINCT FROM 'CLEAN' OR NEW.screened_at<reserved.created_at OR NEW.screened_at>stamp THEN
   RAISE EXCEPTION 'POD_ORIGINAL_INSPECTION_REQUIRED' USING ERRCODE='23514';END IF;
  NEW.accepted_at:=stamp;NEW.retain_until:=stamp+INTERVAL '7 days';operation:='ACCEPT';
  payload:=jsonb_build_array(operation,NEW.actor_id,NEW.environment,NEW.assignment_id,NEW.assignment_version,NEW.parcel_id,NEW.shipment_id,NEW.expected_version,NEW.id,NEW.actual_mime,NEW.actual_bytes,NEW.actual_sha256);
 ELSE
  SELECT * INTO accepted FROM orders.delivery_pod_evidence WHERE id=NEW.accepted_pod_id;
  IF accepted.id IS NULL OR (accepted.actor_id,accepted.environment,accepted.site_id,accepted.assignment_id,accepted.assignment_version,accepted.parcel_id,accepted.shipment_id,accepted.release_movement_id,accepted.custody_version)
   IS DISTINCT FROM(NEW.actor_id,NEW.environment,NEW.site_id,NEW.assignment_id,NEW.assignment_version,NEW.parcel_id,NEW.shipment_id,NEW.release_movement_id,NEW.custody_version)
   OR accepted.retain_until<=stamp OR NEW.delivered_attested IS DISTINCT FROM TRUE OR NEW.result_version IS DISTINCT FROM 2 OR NEW.outcome IS DISTINCT FROM 'DELIVERED' OR NEW.source_schema IS DISTINCT FROM 'DELIVERY_COMPLETED_1' THEN
   RAISE EXCEPTION 'POD_ACCEPTED_ORIGINAL_REQUIRED' USING ERRCODE='23514';END IF;
  -- Last lock in the prefix: fixed owning position lock is retained through COMMIT.
  -- Re-read persisted max after lock; never use sequence allocation or wall time.
  PERFORM pg_advisory_xact_lock(hashtextextended('orders.delivery-completed-position/v1:'||NEW.environment,0));
  SELECT coalesce(max(a.source_position),0)+1 INTO NEW.source_position FROM orders.delivery_attempt a WHERE a.environment=NEW.environment;
  NEW.occurred_at:=stamp;operation:='COMPLETE';
  payload:=jsonb_build_array(operation,NEW.actor_id,NEW.environment,NEW.assignment_id,NEW.assignment_version,NEW.parcel_id,NEW.shipment_id,NEW.expected_version,NEW.accepted_pod_id,NEW.delivered_attested);
 END IF;
 NEW.input_digest:=encode(sha256(convert_to(payload::TEXT,'UTF8')),'hex');
 RETURN NEW;
END $$;
-- One server-confirmed, whole-Shipment delivery. Never group by actor or timestamp.
CREATE TABLE orders.cod_delivery_attempt (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid() CHECK (id<>'00000000-0000-0000-0000-000000000000'),
    revision bigint NOT NULL CHECK (revision=1),
    obligation_id uuid NOT NULL UNIQUE,
    shipment_id uuid NOT NULL UNIQUE,
    environment text NOT NULL,
    site_id uuid NOT NULL,
    courier_id uuid NOT NULL,
    assignment_id uuid NOT NULL,
    assignment_version bigint NOT NULL CHECK (assignment_version>0),
    release_movement_id uuid NOT NULL,
    FOREIGN KEY (obligation_id,shipment_id,environment)
        REFERENCES finance.cod_obligation(id,shipment_id,environment),
    UNIQUE (id,obligation_id,environment,courier_id)
);
CREATE TABLE finance.cod_collection (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid() CHECK (id<>'00000000-0000-0000-0000-000000000000'),
    obligation_id uuid NOT NULL UNIQUE REFERENCES finance.cod_obligation(id),
    attempt_id uuid NOT NULL UNIQUE,
    environment text NOT NULL,
    courier_id uuid NOT NULL,
    original_key uuid NOT NULL CHECK (original_key<>'00000000-0000-0000-0000-000000000000'),
    received_vnd bigint NOT NULL CHECK (received_vnd BETWEEN 1 AND 10000000),
    cash_confirmed boolean NOT NULL CHECK (cash_confirmed),
    method text NOT NULL CHECK (method='SIMULATED_CASH'),
    collected_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK (id NOT IN (original_key,attempt_id)),
    FOREIGN KEY (attempt_id,obligation_id,environment,courier_id)
        REFERENCES orders.cod_delivery_attempt(id,obligation_id,environment,courier_id),
    UNIQUE (courier_id,environment,original_key)
);
CREATE INDEX cod_collection_courier ON finance.cod_collection(courier_id,environment,collected_at,id);

CREATE TABLE finance.cod_collection_item (
    collection_id uuid NOT NULL REFERENCES finance.cod_collection(id),
    parcel_id uuid NOT NULL UNIQUE REFERENCES orders.pilot_parcel(id),
    delivery_attempt_id uuid NOT NULL UNIQUE REFERENCES orders.delivery_attempt(id),
    pod_id uuid NOT NULL UNIQUE REFERENCES orders.delivery_pod_evidence(id),
    PRIMARY KEY (collection_id,parcel_id),
    CHECK (collection_id<>pod_id)
);

-- Keep V74's physical/authorization and scan guards. Also require all V74 outcomes
-- for a COD Shipment to commit with explicit cash confirmation and exactly one receipt.
CREATE FUNCTION finance.check_cod_completion() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE tx xid := pg_current_xact_id()::xid;
        receipt uuid; shipment uuid; expected integer; actual integer;
BEGIN
    IF TG_TABLE_NAME='delivery_attempt' THEN
        SELECT c.id INTO receipt FROM finance.cod_obligation o
            LEFT JOIN finance.cod_collection c ON c.obligation_id=o.id
            WHERE o.shipment_id=NEW.shipment_id;
        IF NOT FOUND THEN RETURN NULL; END IF;
    ELSIF TG_TABLE_NAME='cod_delivery_attempt' THEN
        SELECT id INTO receipt FROM finance.cod_collection WHERE attempt_id=NEW.id;
    ELSIF TG_TABLE_NAME='cod_collection_item' THEN receipt:=NEW.collection_id;
    ELSE receipt:=NEW.id;
    END IF;
    SELECT o.shipment_id,jsonb_array_length(q.parcel_facts)
      INTO shipment,expected FROM finance.cod_collection c
      JOIN orders.cod_delivery_attempt g ON g.id=c.attempt_id
      JOIN finance.cod_obligation o ON o.id=c.obligation_id
      JOIN pricing.pilot_quote q ON q.id=o.quote_id
     WHERE c.id=receipt AND c.xmin=tx AND g.xmin=tx AND c.received_vnd=o.amount_vnd;
    IF NOT FOUND OR expected IS NULL OR expected<1 THEN
        RAISE EXCEPTION 'COD_COLLECTION_REQUIRED' USING ERRCODE='23514';
    END IF;

    -- Separate item count prevents hiding an extra, unrelated association in a filtered join.
    SELECT count(*) INTO actual FROM finance.cod_collection c
      JOIN orders.cod_delivery_attempt g ON g.id=c.attempt_id
      JOIN finance.cod_collection_item i ON i.collection_id=c.id
      JOIN orders.pilot_parcel p ON p.id=i.parcel_id AND p.shipment_id=g.shipment_id
      JOIN orders.delivery_attempt a ON a.id=i.delivery_attempt_id AND a.shipment_id=g.shipment_id
           AND a.parcel_id=i.parcel_id AND a.accepted_pod_id=i.pod_id
      JOIN orders.delivery_pod_evidence e ON e.id=i.pod_id AND e.screening_status='CLEAN'
      JOIN orders.terminal_delivery_revision t ON t.parcel_id=p.id AND t.shipment_id=g.shipment_id
           AND t.attempt_id=a.id AND t.event_id=a.event_id AND t.observation='DELIVERED'
     WHERE c.id=receipt AND i.xmin=tx AND a.xmin=tx AND t.xmin=tx
       AND a.actor_id=g.courier_id AND a.site_id=g.site_id AND a.environment=g.environment
       AND a.assignment_id=g.assignment_id AND a.assignment_version=g.assignment_version
       AND a.release_movement_id=g.release_movement_id AND a.delivered_attested
       AND e.accepted_at<=c.collected_at AND a.occurred_at<=c.collected_at
       AND e.retain_until>c.collected_at;
    IF actual<>expected OR (SELECT count(*) FROM finance.cod_collection_item WHERE collection_id=receipt)<>expected
       OR (SELECT count(*) FROM orders.pilot_parcel WHERE shipment_id=shipment)<>expected THEN
        RAISE EXCEPTION 'COD_COMPLETE_POD_SET_REQUIRED' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION finance.check_cod_completion() FROM PUBLIC,"${runtimeRole}";
CREATE CONSTRAINT TRIGGER cod_completion_required AFTER INSERT ON orders.delivery_attempt
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.check_cod_completion();
CREATE CONSTRAINT TRIGGER cod_attempt_required AFTER INSERT ON orders.cod_delivery_attempt
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.check_cod_completion();
CREATE CONSTRAINT TRIGGER cod_collection_required AFTER INSERT ON finance.cod_collection
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.check_cod_completion();
CREATE CONSTRAINT TRIGGER cod_item_required AFTER INSERT ON finance.cod_collection_item
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION finance.check_cod_completion();

CREATE FUNCTION finance.guard_cod_record() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
BEGIN
    IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'COD_IMMUTABLE' USING ERRCODE='23514'; END IF;
    IF TG_TABLE_NAME='cod_collection' THEN NEW.collected_at:=clock_timestamp();
    ELSIF TG_TABLE_NAME='cod_obligation' THEN NEW.created_at:=clock_timestamp();
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION finance.guard_cod_record() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER cod_obligation_guard BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_obligation
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_record();
CREATE TRIGGER cod_delivery_attempt_guard BEFORE UPDATE OR DELETE ON orders.cod_delivery_attempt
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_record();
CREATE TRIGGER cod_collection_guard BEFORE INSERT OR UPDATE OR DELETE ON finance.cod_collection
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_record();
CREATE TRIGGER cod_collection_item_guard BEFORE UPDATE OR DELETE ON finance.cod_collection_item
    FOR EACH ROW EXECUTE FUNCTION finance.guard_cod_record();

REVOKE ALL ON finance.cod_obligation,orders.cod_delivery_attempt,finance.cod_collection,finance.cod_collection_item
    FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON finance.cod_obligation,orders.cod_delivery_attempt,finance.cod_collection,finance.cod_collection_item
    TO "${runtimeRole}";
