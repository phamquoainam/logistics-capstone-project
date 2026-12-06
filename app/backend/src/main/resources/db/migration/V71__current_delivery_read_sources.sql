-- Owner-approved LOCAL/TEST read-source supplement, 2026-12-06.
-- Explicit fresh Booking absence only. No positive assignment/Delivery writer.

CREATE TABLE dispatch.delivery_assignment_source (
 reference UUID PRIMARY KEY CHECK(reference<>'00000000-0000-0000-0000-000000000000'::uuid),
 revision BIGINT NOT NULL CHECK(revision=1),
 environment TEXT NOT NULL UNIQUE CHECK(environment IN ('LOCAL','TEST')),
 schema_version TEXT NOT NULL CHECK(schema_version='DELIVERY_ASSIGNMENT_SOURCE_1'),
 policy_reference TEXT NOT NULL CHECK(policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206'),
 policy_version TEXT NOT NULL CHECK(policy_version='1')
);
INSERT INTO dispatch.delivery_assignment_source(reference,revision,environment,schema_version,policy_reference,policy_version)
 SELECT gen_random_uuid(),1,e,'DELIVERY_ASSIGNMENT_SOURCE_1','M4-CURRENT-DELIVERY-FACTS-20261206','1'
 FROM (VALUES ('LOCAL'),('TEST')) AS environments(e);

CREATE TABLE dispatch.delivery_assignment_revision (
 parcel_id UUID NOT NULL REFERENCES orders.pilot_parcel(id),
 shipment_id UUID NOT NULL REFERENCES orders.pilot_shipment(id),
 revision BIGINT NOT NULL CHECK(revision=1),
 source_reference UUID NOT NULL REFERENCES dispatch.delivery_assignment_source(reference),
 booking_operation_key UUID NOT NULL CHECK(booking_operation_key<>'00000000-0000-0000-0000-000000000000'::uuid),
 observation TEXT NOT NULL CHECK(observation='NONE'),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(parcel_id,revision)
);

CREATE FUNCTION dispatch.guard_delivery_assignment_source()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
 RAISE EXCEPTION 'CURRENT_DELIVERY_SOURCE_IMMUTABLE' USING ERRCODE='23514';
END $$;
REVOKE ALL ON FUNCTION dispatch.guard_delivery_assignment_source() FROM PUBLIC;
CREATE TRIGGER delivery_assignment_source_immutable BEFORE INSERT OR UPDATE OR DELETE ON dispatch.delivery_assignment_source
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_delivery_assignment_source();

CREATE FUNCTION dispatch.guard_delivery_assignment_revision()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE s orders.pilot_shipment; fresh_receipt BOOLEAN;
BEGIN
 IF TG_OP<>'INSERT' THEN
  RAISE EXCEPTION 'CURRENT_DELIVERY_REVISION_IMMUTABLE' USING ERRCODE='23514';
 END IF;
 PERFORM pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended('dispatch.delivery_assignment_revision/v1:'||NEW.parcel_id::text,0));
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
REVOKE ALL ON FUNCTION dispatch.guard_delivery_assignment_revision() FROM PUBLIC;
CREATE TRIGGER delivery_assignment_revision_guard BEFORE INSERT OR UPDATE OR DELETE ON dispatch.delivery_assignment_revision
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_delivery_assignment_revision();

CREATE FUNCTION dispatch.require_complete_delivery_assignment_set()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
 IF EXISTS(SELECT 1 FROM orders.pilot_parcel p WHERE p.shipment_id=NEW.shipment_id AND NOT EXISTS(
  SELECT 1 FROM dispatch.delivery_assignment_revision r WHERE r.parcel_id=p.id AND r.shipment_id=p.shipment_id
   AND r.source_reference=NEW.source_reference AND r.booking_operation_key=NEW.booking_operation_key AND r.revision=1)) THEN
  RAISE EXCEPTION 'CURRENT_DELIVERY_SET_INCOMPLETE' USING ERRCODE='23514';
 END IF;
 RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.require_complete_delivery_assignment_set() FROM PUBLIC;
CREATE CONSTRAINT TRIGGER delivery_assignment_complete_set AFTER INSERT ON dispatch.delivery_assignment_revision
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.require_complete_delivery_assignment_set();

REVOKE ALL ON dispatch.delivery_assignment_source,dispatch.delivery_assignment_revision FROM PUBLIC,"${runtimeRole}";
GRANT SELECT ON dispatch.delivery_assignment_source TO "${runtimeRole}";
GRANT SELECT,INSERT ON dispatch.delivery_assignment_revision TO "${runtimeRole}";

CREATE TABLE orders.terminal_delivery_source (
 reference UUID PRIMARY KEY CHECK(reference<>'00000000-0000-0000-0000-000000000000'::uuid),
 revision BIGINT NOT NULL CHECK(revision=1),
 environment TEXT NOT NULL UNIQUE CHECK(environment IN ('LOCAL','TEST')),
 schema_version TEXT NOT NULL CHECK(schema_version='TERMINAL_DELIVERY_SOURCE_1'),
 policy_reference TEXT NOT NULL CHECK(policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206'),
 policy_version TEXT NOT NULL CHECK(policy_version='1')
);
INSERT INTO orders.terminal_delivery_source(reference,revision,environment,schema_version,policy_reference,policy_version)
 SELECT gen_random_uuid(),1,e,'TERMINAL_DELIVERY_SOURCE_1','M4-CURRENT-DELIVERY-FACTS-20261206','1'
 FROM (VALUES ('LOCAL'),('TEST')) AS environments(e);

CREATE TABLE orders.terminal_delivery_revision (
 parcel_id UUID NOT NULL REFERENCES orders.pilot_parcel(id),
 shipment_id UUID NOT NULL REFERENCES orders.pilot_shipment(id),
 revision BIGINT NOT NULL CHECK(revision=1),
 source_reference UUID NOT NULL REFERENCES orders.terminal_delivery_source(reference),
 booking_operation_key UUID NOT NULL CHECK(booking_operation_key<>'00000000-0000-0000-0000-000000000000'::uuid),
 observation TEXT NOT NULL CHECK(observation='NONE'),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(parcel_id,revision)
);

CREATE FUNCTION orders.guard_terminal_delivery_source()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
 RAISE EXCEPTION 'CURRENT_DELIVERY_SOURCE_IMMUTABLE' USING ERRCODE='23514';
END $$;
REVOKE ALL ON FUNCTION orders.guard_terminal_delivery_source() FROM PUBLIC;
CREATE TRIGGER terminal_delivery_source_immutable BEFORE INSERT OR UPDATE OR DELETE ON orders.terminal_delivery_source
 FOR EACH ROW EXECUTE FUNCTION orders.guard_terminal_delivery_source();

CREATE FUNCTION orders.guard_terminal_delivery_revision()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE s orders.pilot_shipment; fresh_receipt BOOLEAN;
BEGIN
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
REVOKE ALL ON FUNCTION orders.guard_terminal_delivery_revision() FROM PUBLIC;
CREATE TRIGGER terminal_delivery_revision_guard BEFORE INSERT OR UPDATE OR DELETE ON orders.terminal_delivery_revision
 FOR EACH ROW EXECUTE FUNCTION orders.guard_terminal_delivery_revision();

CREATE FUNCTION orders.require_complete_terminal_delivery_set()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
 IF EXISTS(SELECT 1 FROM orders.pilot_parcel p WHERE p.shipment_id=NEW.shipment_id AND NOT EXISTS(
  SELECT 1 FROM orders.terminal_delivery_revision r WHERE r.parcel_id=p.id AND r.shipment_id=p.shipment_id
   AND r.source_reference=NEW.source_reference AND r.booking_operation_key=NEW.booking_operation_key AND r.revision=1)) THEN
  RAISE EXCEPTION 'CURRENT_DELIVERY_SET_INCOMPLETE' USING ERRCODE='23514';
 END IF;
 RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION orders.require_complete_terminal_delivery_set() FROM PUBLIC;
CREATE CONSTRAINT TRIGGER terminal_delivery_complete_set AFTER INSERT ON orders.terminal_delivery_revision
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION orders.require_complete_terminal_delivery_set();

REVOKE ALL ON orders.terminal_delivery_source,orders.terminal_delivery_revision FROM PUBLIC,"${runtimeRole}";
GRANT SELECT ON orders.terminal_delivery_source TO "${runtimeRole}";
GRANT SELECT,INSERT ON orders.terminal_delivery_revision TO "${runtimeRole}";
