-- Owner-approved bounded three-table Orders SOURCE/TEST delta; intended V74.
-- Assembly OUTSIDE Flyway until canonical V73 and this whole increment qualify.
-- No named-target application, Runtime activation, role/member or new EXECUTE.
-- Apply only inside the existing canonical migrator's transaction/role context.
DO $$ DECLARE owner_name NAME;BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='orders';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper
   AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER')
  OR to_regprocedure('dispatch.delivery_release_courier_read(uuid,uuid,bigint,text,text,jsonb)') IS NULL
  OR NOT has_function_privilege('${runtimeRole}','dispatch.delivery_release_courier_read(uuid,uuid,bigint,text,text,jsonb)','EXECUTE')
  THEN RAISE EXCEPTION 'COURIER_COMPLETION_PREREQUISITE_UNAVAILABLE' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;

CREATE TABLE orders.delivery_pod_reservation (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid() CHECK(id<>'00000000-0000-0000-0000-000000000000'::UUID),
 server_object_id UUID NOT NULL UNIQUE DEFAULT gen_random_uuid() CHECK(server_object_id<>'00000000-0000-0000-0000-000000000000'::UUID),
 reservation_revision BIGINT NOT NULL CHECK(reservation_revision>0),
 declared_mime TEXT NOT NULL CHECK(declared_mime IN('image/jpeg','image/png')),
 declared_bytes BIGINT NOT NULL CHECK(declared_bytes BETWEEN 1 AND 5242880),
 declared_sha256 TEXT NOT NULL CHECK(declared_sha256~'^[a-f0-9]{64}$'),
 expires_at TIMESTAMPTZ NOT NULL,
 operation_id UUID NOT NULL UNIQUE DEFAULT gen_random_uuid(),
 original_key UUID NOT NULL CHECK(original_key<>'00000000-0000-0000-0000-000000000000'::UUID),
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version BETWEEN 1 AND 9007199254740991),
 request_id UUID NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 site_id UUID NOT NULL,assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL CHECK(assignment_version BETWEEN 1 AND 9007199254740991),
 parcel_id UUID NOT NULL REFERENCES orders.pilot_parcel(id),shipment_id UUID NOT NULL REFERENCES orders.pilot_shipment(id),
 release_movement_id UUID NOT NULL,custody_version BIGINT NOT NULL CHECK(custody_version>=2),
 expected_version BIGINT NOT NULL CHECK(expected_version=1),
 source_reference UUID NOT NULL REFERENCES orders.terminal_delivery_source(reference),
 restriction_source_reference UUID NOT NULL REFERENCES orders.delivery_restriction_revision(source_reference),
 restriction_revision BIGINT NOT NULL CHECK(restriction_revision>0),
 authority_fingerprint TEXT NOT NULL CHECK(authority_fingerprint~'^[a-f0-9]{64}$'),
 input_digest TEXT NOT NULL CHECK(input_digest~'^[a-f0-9]{64}$'),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 CHECK(operation_id<>original_key),
 CHECK('00000000-0000-0000-0000-000000000000'::UUID NOT IN(operation_id,actor_id,session_id,request_id,site_id,assignment_id,release_movement_id)),
 UNIQUE(actor_id,environment,original_key)
);
CREATE UNIQUE INDEX delivery_pod_reservation_revision ON orders.delivery_pod_reservation(environment,parcel_id,reservation_revision);
CREATE INDEX delivery_pod_reservation_due ON orders.delivery_pod_reservation(environment,expires_at,id);

CREATE TABLE orders.delivery_pod_evidence (
 id UUID PRIMARY KEY REFERENCES orders.delivery_pod_reservation(id),
 reservation_id UUID NOT NULL UNIQUE REFERENCES orders.delivery_pod_reservation(id) CHECK(id=reservation_id),
 server_object_id UUID NOT NULL UNIQUE,
 actual_mime TEXT NOT NULL CHECK(actual_mime IN('image/jpeg','image/png')),
 actual_bytes BIGINT NOT NULL CHECK(actual_bytes BETWEEN 1 AND 5242880),
 actual_sha256 TEXT NOT NULL CHECK(actual_sha256~'^[a-f0-9]{64}$'),
 screening_status TEXT NOT NULL CHECK(screening_status='CLEAN'),
 screened_at TIMESTAMPTZ NOT NULL,accepted_at TIMESTAMPTZ NOT NULL,retain_until TIMESTAMPTZ NOT NULL,
 operation_id UUID NOT NULL UNIQUE DEFAULT gen_random_uuid(),
 original_key UUID NOT NULL CHECK(original_key<>'00000000-0000-0000-0000-000000000000'::UUID),
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version BETWEEN 1 AND 9007199254740991),
 request_id UUID NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 site_id UUID NOT NULL,assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL CHECK(assignment_version BETWEEN 1 AND 9007199254740991),
 parcel_id UUID NOT NULL REFERENCES orders.pilot_parcel(id),shipment_id UUID NOT NULL REFERENCES orders.pilot_shipment(id),
 release_movement_id UUID NOT NULL,custody_version BIGINT NOT NULL CHECK(custody_version>=2),
 expected_version BIGINT NOT NULL CHECK(expected_version=1),
 source_reference UUID NOT NULL REFERENCES orders.terminal_delivery_source(reference),
 restriction_source_reference UUID NOT NULL REFERENCES orders.delivery_restriction_revision(source_reference),
 restriction_revision BIGINT NOT NULL CHECK(restriction_revision>0),
 authority_fingerprint TEXT NOT NULL CHECK(authority_fingerprint~'^[a-f0-9]{64}$'),
 input_digest TEXT NOT NULL CHECK(input_digest~'^[a-f0-9]{64}$'),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 CHECK(operation_id<>original_key),
 CHECK('00000000-0000-0000-0000-000000000000'::UUID NOT IN(operation_id,actor_id,session_id,request_id,site_id,assignment_id,release_movement_id)),
 UNIQUE(actor_id,environment,original_key)
,CHECK(screened_at<=accepted_at AND retain_until=accepted_at+INTERVAL '7 days')
);
CREATE INDEX delivery_pod_evidence_due ON orders.delivery_pod_evidence(environment,retain_until,id);

CREATE TABLE orders.delivery_attempt (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid() CHECK(id<>'00000000-0000-0000-0000-000000000000'::UUID),
 event_id UUID NOT NULL UNIQUE DEFAULT gen_random_uuid() CHECK(event_id<>'00000000-0000-0000-0000-000000000000'::UUID),
 source_position BIGINT NOT NULL CHECK(source_position BETWEEN 1 AND 9007199254740991),
 source_schema TEXT NOT NULL CHECK(source_schema='DELIVERY_COMPLETED_1'),
 accepted_pod_id UUID NOT NULL UNIQUE REFERENCES orders.delivery_pod_evidence(id),
 result_version BIGINT NOT NULL CHECK(result_version=2),outcome TEXT NOT NULL CHECK(outcome='DELIVERED'),
 delivered_attested BOOLEAN NOT NULL CHECK(delivered_attested),
 occurred_at TIMESTAMPTZ NOT NULL,
 operation_id UUID NOT NULL UNIQUE DEFAULT gen_random_uuid(),
 original_key UUID NOT NULL CHECK(original_key<>'00000000-0000-0000-0000-000000000000'::UUID),
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version BETWEEN 1 AND 9007199254740991),
 request_id UUID NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 site_id UUID NOT NULL,assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL CHECK(assignment_version BETWEEN 1 AND 9007199254740991),
 parcel_id UUID NOT NULL REFERENCES orders.pilot_parcel(id),shipment_id UUID NOT NULL REFERENCES orders.pilot_shipment(id),
 release_movement_id UUID NOT NULL,custody_version BIGINT NOT NULL CHECK(custody_version>=2),
 expected_version BIGINT NOT NULL CHECK(expected_version=1),
 source_reference UUID NOT NULL REFERENCES orders.terminal_delivery_source(reference),
 restriction_source_reference UUID NOT NULL REFERENCES orders.delivery_restriction_revision(source_reference),
 restriction_revision BIGINT NOT NULL CHECK(restriction_revision>0),
 authority_fingerprint TEXT NOT NULL CHECK(authority_fingerprint~'^[a-f0-9]{64}$'),
 input_digest TEXT NOT NULL CHECK(input_digest~'^[a-f0-9]{64}$'),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 CHECK(operation_id<>original_key),
 CHECK('00000000-0000-0000-0000-000000000000'::UUID NOT IN(operation_id,actor_id,session_id,request_id,site_id,assignment_id,release_movement_id)),
 UNIQUE(actor_id,environment,original_key)
,UNIQUE(parcel_id),UNIQUE(id,event_id),UNIQUE(environment,source_position),
 FOREIGN KEY(parcel_id,result_version) REFERENCES orders.terminal_delivery_revision(parcel_id,revision) DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX delivery_attempt_shipment_position ON orders.delivery_attempt(environment,shipment_id,source_position);

ALTER TABLE orders.terminal_delivery_revision
 ADD COLUMN attempt_id UUID,ADD COLUMN event_id UUID,ADD COLUMN occurred_at TIMESTAMPTZ,
 DROP CONSTRAINT terminal_delivery_revision_revision_check,
 DROP CONSTRAINT terminal_delivery_revision_observation_check,
 ADD CONSTRAINT terminal_delivery_result CHECK(
  (revision=1 AND observation='NONE' AND attempt_id IS NULL AND event_id IS NULL AND occurred_at IS NULL)
  OR(revision=2 AND observation='DELIVERED' AND attempt_id IS NOT NULL AND event_id IS NOT NULL AND occurred_at IS NOT NULL)),
 ADD CONSTRAINT terminal_delivery_attempt_fk FOREIGN KEY(attempt_id,event_id) REFERENCES orders.delivery_attempt(id,event_id) MATCH FULL DEFERRABLE INITIALLY DEFERRED;

-- INVOKER only: actual caller uses the already-approved closed Courier reader.
-- No generic query, arbitrary environment/actor authority, or direct Dispatch read.
CREATE FUNCTION orders.guard_courier_delivery_metadata()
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
  OR restriction.source_reference IS NULL OR restriction.policy_reference<>'M3-OPS09A-LOCAL-20261204' OR restriction.policy_version<>'1'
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
REVOKE ALL ON FUNCTION orders.guard_courier_delivery_metadata() FROM PUBLIC,"${runtimeRole}";

CREATE TRIGGER delivery_pod_reservation_guard BEFORE INSERT OR UPDATE OR DELETE ON orders.delivery_pod_reservation FOR EACH ROW EXECUTE FUNCTION orders.guard_courier_delivery_metadata();
CREATE TRIGGER delivery_pod_evidence_guard BEFORE INSERT OR UPDATE OR DELETE ON orders.delivery_pod_evidence FOR EACH ROW EXECUTE FUNCTION orders.guard_courier_delivery_metadata();
CREATE TRIGGER delivery_attempt_guard BEFORE INSERT OR UPDATE OR DELETE ON orders.delivery_attempt FOR EACH ROW EXECUTE FUNCTION orders.guard_courier_delivery_metadata();
CREATE CONSTRAINT TRIGGER delivery_pod_reservation_commit AFTER INSERT ON orders.delivery_pod_reservation DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION orders.guard_courier_delivery_metadata();
CREATE CONSTRAINT TRIGGER delivery_pod_evidence_commit AFTER INSERT ON orders.delivery_pod_evidence DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION orders.guard_courier_delivery_metadata();
CREATE CONSTRAINT TRIGGER delivery_attempt_commit AFTER INSERT ON orders.delivery_attempt DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION orders.guard_courier_delivery_metadata();

CREATE OR REPLACE FUNCTION orders.guard_terminal_delivery_revision()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE s orders.pilot_shipment; fresh_receipt BOOLEAN;
BEGIN
 IF TG_OP='INSERT' AND NEW.observation='DELIVERED' THEN
  PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||NEW.parcel_id::TEXT,0));
  IF NEW.revision IS DISTINCT FROM 2 OR NOT EXISTS(
   SELECT 1 FROM orders.delivery_attempt a JOIN orders.terminal_delivery_revision baseline
    ON baseline.parcel_id=a.parcel_id AND baseline.shipment_id=a.shipment_id AND baseline.revision=1 AND baseline.observation='NONE'
   WHERE a.id=NEW.attempt_id AND a.event_id=NEW.event_id AND a.parcel_id=NEW.parcel_id AND a.shipment_id=NEW.shipment_id
    AND a.source_reference=NEW.source_reference AND baseline.source_reference=NEW.source_reference
    AND baseline.booking_operation_key=NEW.booking_operation_key AND a.result_version=NEW.revision
    AND a.outcome='DELIVERED' AND a.occurred_at=NEW.occurred_at
    AND a.xmin=pg_current_xact_id()::XID) THEN
   RAISE EXCEPTION 'COURIER_COMPLETION_ATOMIC_RESULT_REQUIRED' USING ERRCODE='23514';END IF;
  NEW.created_at:=clock_timestamp();
  RETURN NEW;
 END IF;
 IF TG_OP<>'INSERT' THEN
  RAISE EXCEPTION 'CURRENT_DELIVERY_REVISION_IMMUTABLE' USING ERRCODE='23514';
 END IF;
 PERFORM pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended('orders.terminal_delivery_revision/v1:'||NEW.parcel_id::text,0));
 SELECT * INTO s FROM orders.pilot_shipment WHERE id=NEW.shipment_id;
 IF s.id IS NULL OR s.booking_state<>'CONFIRMED' OR s.carrier_state<>'NOT_ACCEPTED'
  OR NOT EXISTS(SELECT 1 FROM orders.pilot_shipment x WHERE x.id=s.id AND x.xmin=pg_catalog.pg_current_xact_id()::xid)
  OR NOT EXISTS(SELECT 1 FROM orders.pilot_parcel p WHERE p.id=NEW.parcel_id AND p.shipment_id=s.id
    AND p.xmin=pg_catalog.pg_current_xact_id()::xid) THEN
  RAISE EXCEPTION 'CURRENT_DELIVERY_FRESH_BOOKING_REQUIRED' USING ERRCODE='23514';
 END IF;
 IF s.owner_type='PERSONAL' THEN
  SELECT EXISTS(SELECT 1 FROM orders.pilot_booking_receipt r WHERE r.owner_id=s.owner_id
   AND r.shipment_id=s.id AND r.quote_id=s.quote_id AND r.draft_id=s.draft_id AND r.draft_version=s.draft_version
   AND r.operation_key=NEW.booking_operation_key AND r.xmin=pg_catalog.pg_current_xact_id()::xid) INTO fresh_receipt;
 ELSIF s.owner_type='BUSINESS' THEN
  SELECT EXISTS(SELECT 1 FROM orders.organization_booking_receipt r WHERE r.organization_id=s.organization_id
   AND r.actor_account_id=s.creator_account_id AND r.target_id=s.id AND r.quote_id=s.quote_id
   AND r.preparation_id=s.organization_preparation_id AND r.expected_version=s.organization_preparation_version
   AND r.operation_key=NEW.booking_operation_key AND r.xmin=pg_catalog.pg_current_xact_id()::xid) INTO fresh_receipt;
 ELSE fresh_receipt:=FALSE;
 END IF;
 IF NOT coalesce(fresh_receipt,FALSE) OR NEW.revision IS DISTINCT FROM 1 OR NEW.observation IS DISTINCT FROM 'NONE'
  OR NEW.created_at<s.created_at OR NEW.created_at>clock_timestamp() THEN
  RAISE EXCEPTION 'CURRENT_DELIVERY_BOOKING_BASELINE_REQUIRED' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
-- CREATE OR REPLACE preserves the exact existing terminal function OID/owner/ACL.
REVOKE ALL ON orders.delivery_pod_reservation,orders.delivery_pod_evidence,orders.delivery_attempt FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON orders.delivery_pod_reservation,orders.delivery_pod_evidence,orders.delivery_attempt TO "${runtimeRole}";
-- No existing table ACL, Runtime EXECUTE, owner, role or membership is changed.
