-- Owner-approved bounded LOCAL/TEST assignment increment, 2026-12-06.
-- Native permission compatibility is coordinated with Hoang in PR119.
-- Assignment metadata never moves custody or creates Delivery/POD facts.
CREATE TABLE dispatch.delivery_assignment (
 id UUID NOT NULL CHECK(id<>'00000000-0000-0000-0000-000000000000'::uuid),
 version BIGINT NOT NULL CHECK(version BETWEEN 1 AND 9007199254740991),
 site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 courier_id UUID NOT NULL REFERENCES identity.user_account(id),
 environment TEXT NOT NULL CHECK(environment IN ('LOCAL','TEST')),
 state TEXT NOT NULL CHECK(state IN ('ASSIGNED','REVOKED')),
 operation TEXT NOT NULL CHECK(operation IN ('CREATE','REASSIGN','REVOKE')),
 actor_id UUID NOT NULL REFERENCES identity.user_account(id),
 session_id UUID NOT NULL CHECK(session_id<>'00000000-0000-0000-0000-000000000000'::uuid),
 security_version BIGINT NOT NULL CHECK(security_version BETWEEN 1 AND 9007199254740991),
 operation_key UUID NOT NULL CHECK(operation_key<>'00000000-0000-0000-0000-000000000000'::uuid),
 receipt_id UUID NOT NULL UNIQUE CHECK(receipt_id<>'00000000-0000-0000-0000-000000000000'::uuid),
 payload_digest BYTEA NOT NULL CHECK(octet_length(payload_digest)=32),
 created_at TIMESTAMPTZ NOT NULL,
 PRIMARY KEY(id,version),
 UNIQUE(environment,actor_id,site_id,operation_key)
);
CREATE INDEX delivery_assignment_site_current ON dispatch.delivery_assignment(environment,site_id,id,version DESC);
CREATE TABLE dispatch.delivery_assignment_item (
 assignment_id UUID NOT NULL,
 assignment_version BIGINT NOT NULL,
 parcel_id UUID NOT NULL REFERENCES orders.pilot_parcel(id),
 shipment_id UUID NOT NULL REFERENCES orders.pilot_shipment(id),
 custody_version BIGINT NOT NULL CHECK(custody_version BETWEEN 1 AND 9007199254740991),
 PRIMARY KEY(assignment_id,assignment_version,parcel_id),
 FOREIGN KEY(assignment_id,assignment_version) REFERENCES dispatch.delivery_assignment(id,version)
);
ALTER TABLE dispatch.delivery_assignment_revision
 ADD COLUMN assignment_id UUID,
 ADD COLUMN assignment_version BIGINT,
 ADD CONSTRAINT delivery_assignment_revision_owner_fk FOREIGN KEY(assignment_id,assignment_version)
  REFERENCES dispatch.delivery_assignment(id,version);
ALTER TABLE dispatch.delivery_assignment_revision DROP CONSTRAINT delivery_assignment_revision_revision_check;
ALTER TABLE dispatch.delivery_assignment_revision ADD CONSTRAINT delivery_assignment_revision_revision_check
 CHECK(revision BETWEEN 1 AND 9007199254740991);
ALTER TABLE dispatch.delivery_assignment_revision DROP CONSTRAINT delivery_assignment_revision_observation_check;
ALTER TABLE dispatch.delivery_assignment_revision ADD CONSTRAINT delivery_assignment_revision_observation_check CHECK(
 (assignment_id IS NULL AND assignment_version IS NULL AND observation='NONE')
 OR (assignment_id IS NOT NULL AND assignment_version BETWEEN 1 AND 9007199254740991 AND observation IN ('NONE','ACTIVE')));
CREATE UNIQUE INDEX delivery_assignment_revision_command_parcel
 ON dispatch.delivery_assignment_revision(assignment_id,assignment_version,parcel_id) WHERE assignment_id IS NOT NULL;

CREATE FUNCTION dispatch.guard_delivery_assignment()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE previous dispatch.delivery_assignment; stamp TIMESTAMPTZ:=clock_timestamp();BEGIN
 IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_IMMUTABLE' USING ERRCODE='23514';END IF;
 PERFORM pg_advisory_xact_lock(pg_catalog.hashtextextended('dispatch.delivery_assignment_command/v1:'||NEW.environment||':'||NEW.actor_id::text||':'||NEW.site_id::text||':'||NEW.operation_key::text,0));
 PERFORM pg_advisory_xact_lock(pg_catalog.hashtextextended('dispatch.delivery_assignment_site/v1:'||NEW.environment||':'||NEW.site_id::text,0));
 PERFORM pg_advisory_xact_lock(pg_catalog.hashtextextended('dispatch.delivery_assignment/v1:'||NEW.id::text,0));
 IF NEW.created_at>stamp OR NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a
   WHERE a.account_id=NEW.actor_id AND a.site_id=NEW.site_id AND a.permission='SITE_READ' AND a.state='ACTIVE'
    AND a.effective_from<=stamp AND a.effective_to>stamp)
  OR NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a
   WHERE a.account_id=NEW.actor_id AND a.site_id=NEW.site_id AND a.permission='DELIVERY_ASSIGNMENT_WRITE' AND a.state='ACTIVE'
    AND a.effective_from<=stamp AND a.effective_to>stamp) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 SELECT * INTO previous FROM dispatch.delivery_assignment WHERE id=NEW.id ORDER BY version DESC LIMIT 1;
 IF previous.id IS NULL THEN
  IF NEW.version<>1 OR NEW.operation<>'CREATE' OR NEW.state<>'ASSIGNED' THEN
   RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_TRANSITION_INVALID' USING ERRCODE='23514';END IF;
 ELSE
  IF NEW.version<>previous.version+1 OR previous.state<>'ASSIGNED' OR NEW.operation NOT IN('REASSIGN','REVOKE')
   OR NEW.site_id<>previous.site_id OR NEW.environment<>previous.environment OR NEW.created_at<previous.created_at
   OR (NEW.operation='REASSIGN' AND (NEW.state<>'ASSIGNED' OR NEW.courier_id=previous.courier_id))
   OR (NEW.operation='REVOKE' AND (NEW.state<>'REVOKED' OR NEW.courier_id<>previous.courier_id)) THEN
   RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_TRANSITION_INVALID' USING ERRCODE='23514';END IF;
 END IF;
 IF NEW.state='ASSIGNED' AND (NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a
   WHERE a.account_id=NEW.courier_id AND a.site_id=NEW.site_id AND a.permission='SITE_READ' AND a.state='ACTIVE'
    AND a.effective_from<=stamp AND a.effective_to>stamp)
  OR NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a
   WHERE a.account_id=NEW.courier_id AND a.site_id=NEW.site_id AND a.permission='DELIVERY_ASSIGNMENT_READ' AND a.state='ACTIVE'
    AND a.effective_from<=stamp AND a.effective_to>stamp)) THEN
  RAISE EXCEPTION 'DELIVERY_COURIER_SCOPE_REQUIRED' USING ERRCODE='42501';END IF;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION dispatch.guard_delivery_assignment() FROM PUBLIC;
CREATE TRIGGER delivery_assignment_guard BEFORE INSERT OR UPDATE OR DELETE ON dispatch.delivery_assignment
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_delivery_assignment();

CREATE FUNCTION dispatch.guard_delivery_assignment_item()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE header dispatch.delivery_assignment; original dispatch.delivery_assignment_revision;BEGIN
 IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_ITEM_IMMUTABLE' USING ERRCODE='23514';END IF;
 SELECT * INTO header FROM dispatch.delivery_assignment WHERE id=NEW.assignment_id AND version=NEW.assignment_version;
 IF header.id IS NULL OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment h WHERE h.id=header.id AND h.version=header.version
   AND h.xmin=pg_catalog.pg_current_xact_id()::xid) THEN
  RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_ORIGINAL_COMMAND_REQUIRED' USING ERRCODE='23514';END IF;
 SELECT * INTO original FROM dispatch.delivery_assignment_revision WHERE parcel_id=NEW.parcel_id ORDER BY revision DESC LIMIT 1;
 IF original.parcel_id IS NULL OR original.shipment_id<>NEW.shipment_id THEN
  RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_BINDING_REQUIRED' USING ERRCODE='23514';END IF;
 IF header.version>1 AND NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=NEW.assignment_id
   AND i.assignment_version=NEW.assignment_version-1 AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id
   AND i.custody_version=NEW.custody_version) THEN
  RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_SET_CHANGED' USING ERRCODE='23514';END IF;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION dispatch.guard_delivery_assignment_item() FROM PUBLIC;
CREATE TRIGGER delivery_assignment_item_guard BEFORE INSERT OR UPDATE OR DELETE ON dispatch.delivery_assignment_item
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_delivery_assignment_item();

CREATE OR REPLACE FUNCTION dispatch.guard_delivery_assignment_revision()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE s orders.pilot_shipment; fresh_receipt BOOLEAN; header dispatch.delivery_assignment; prior dispatch.delivery_assignment_revision;
BEGIN
 IF TG_OP<>'INSERT' THEN
  RAISE EXCEPTION 'CURRENT_DELIVERY_REVISION_IMMUTABLE' USING ERRCODE='23514';
 END IF;
 PERFORM pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended('dispatch.delivery_assignment_revision/v1:'||NEW.parcel_id::text,0));
 IF NEW.assignment_id IS NOT NULL THEN
  SELECT * INTO header FROM dispatch.delivery_assignment WHERE id=NEW.assignment_id AND version=NEW.assignment_version;
  SELECT * INTO prior FROM dispatch.delivery_assignment_revision WHERE parcel_id=NEW.parcel_id ORDER BY revision DESC LIMIT 1;
  IF header.id IS NULL OR prior.parcel_id IS NULL OR prior.shipment_id<>NEW.shipment_id
   OR NEW.revision<>prior.revision+1 OR NEW.source_reference<>prior.source_reference
   OR NEW.booking_operation_key<>prior.booking_operation_key OR NEW.created_at<>header.created_at
   OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment h WHERE h.id=header.id AND h.version=header.version
     AND h.xmin=pg_catalog.pg_current_xact_id()::xid)
   OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment_source c WHERE c.reference=NEW.source_reference AND c.environment=header.environment)
   OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=header.id AND i.assignment_version=header.version
     AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id)
   OR NEW.observation<>(CASE header.state WHEN 'ASSIGNED' THEN 'ACTIVE' ELSE 'NONE' END)
   OR (header.operation='CREATE' AND prior.observation<>'NONE')
   OR (header.operation<>'CREATE' AND (prior.observation<>'ACTIVE' OR prior.assignment_id IS DISTINCT FROM header.id
      OR prior.assignment_version IS DISTINCT FROM header.version-1)) THEN
   RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_SOURCE_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN NEW;
 END IF;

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


CREATE FUNCTION dispatch.require_complete_delivery_assignment()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=NEW.id AND i.assignment_version=NEW.version)
  OR EXISTS(SELECT 1 FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=NEW.id AND i.assignment_version=NEW.version
   AND NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment_revision r WHERE r.parcel_id=i.parcel_id AND r.shipment_id=i.shipment_id
    AND r.assignment_id=NEW.id AND r.assignment_version=NEW.version
    AND r.revision=(SELECT max(x.revision) FROM dispatch.delivery_assignment_revision x WHERE x.parcel_id=i.parcel_id)
    AND r.observation=CASE NEW.state WHEN 'ASSIGNED' THEN 'ACTIVE' ELSE 'NONE' END))
  OR (NEW.version>1 AND (SELECT count(*) FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=NEW.id AND i.assignment_version=NEW.version)
   <>(SELECT count(*) FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=NEW.id AND i.assignment_version=NEW.version-1)) THEN
  RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_SET_INCOMPLETE' USING ERRCODE='23514';END IF;
 RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.require_complete_delivery_assignment() FROM PUBLIC;
CREATE CONSTRAINT TRIGGER delivery_assignment_complete_set AFTER INSERT ON dispatch.delivery_assignment
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.require_complete_delivery_assignment();

REVOKE ALL ON dispatch.delivery_assignment,dispatch.delivery_assignment_item FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON dispatch.delivery_assignment,dispatch.delivery_assignment_item TO "${runtimeRole}";
