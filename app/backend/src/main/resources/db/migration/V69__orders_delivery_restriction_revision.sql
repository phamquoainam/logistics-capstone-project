-- Owner-approved M3-OPS09A Orders persistence supplement, 04/12/2026.
-- Metadata only. No historical initialization, new principal or SDEF authority.
CREATE TABLE orders.delivery_restriction_revision (
 parcel_id UUID NOT NULL REFERENCES orders.pilot_parcel(id),
 shipment_id UUID NOT NULL REFERENCES orders.pilot_shipment(id),
 revision BIGINT NOT NULL CHECK(revision>0),
 source_reference UUID NOT NULL UNIQUE CHECK(source_reference<>'00000000-0000-0000-0000-000000000000'::UUID),
 source_kind VARCHAR(32) NOT NULL CHECK(source_kind='BOOKING_BASELINE'),
 booking_operation_key UUID NOT NULL CHECK(booking_operation_key<>'00000000-0000-0000-0000-000000000000'::UUID),
 policy_reference VARCHAR(80) NOT NULL CHECK(policy_reference~'^[A-Z0-9][A-Z0-9_.-]{0,79}$'),
 policy_version VARCHAR(32) NOT NULL CHECK(policy_version~'^[A-Za-z0-9][A-Za-z0-9_.-]{0,31}$'),
 restriction_disposition VARCHAR(32) NOT NULL CHECK(restriction_disposition IN('CLEAR','ACTIVE_RESTRICTION','NOT_APPLICABLE')),
 hold_disposition VARCHAR(32) NOT NULL CHECK(hold_disposition IN('CLEAR','ACTIVE_HOLD','NOT_APPLICABLE')),
 cancellation_disposition VARCHAR(32) NOT NULL CHECK(cancellation_disposition IN('CLEAR','EFFECTIVE_CANCELLATION','BLOCKING_PENDING_CANCELLATION','NOT_APPLICABLE')),
 return_disposition VARCHAR(32) NOT NULL CHECK(return_disposition IN('CLEAR','ACTIVE_RETURN','NOT_APPLICABLE')),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(parcel_id,revision)
);
-- The primary B-tree supports an exact-Parcel backward scan with LIMIT 1.

CREATE FUNCTION orders.guard_delivery_restriction_revision()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE s orders.pilot_shipment;p orders.pilot_parcel;fresh_receipt BOOLEAN;BEGIN
 IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'DELIVERY_RESTRICTION_IMMUTABLE' USING ERRCODE='23514';END IF;
 IF NEW.parcel_id IS NULL OR NEW.shipment_id IS NULL THEN
  RAISE EXCEPTION 'DELIVERY_RESTRICTION_BINDING_REQUIRED' USING ERRCODE='23514';END IF;
 -- Resource key is derived here; caller input never selects an arbitrary lock key.
 PERFORM pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended('orders.delivery_restriction_revision/v1:'||NEW.parcel_id::TEXT,0));
 SELECT * INTO s FROM orders.pilot_shipment WHERE id=NEW.shipment_id;
 SELECT * INTO p FROM orders.pilot_parcel WHERE id=NEW.parcel_id AND shipment_id=NEW.shipment_id;
 IF s.id IS NULL OR p.id IS NULL THEN
  RAISE EXCEPTION 'DELIVERY_RESTRICTION_BINDING_REQUIRED' USING ERRCODE='23514';END IF;
 -- Only this first, genuine Booking transaction may initialize the source.
 -- A later receipt, reader, replay or historical cohort is never grandfathered.
 IF NOT EXISTS(SELECT 1 FROM orders.pilot_shipment x WHERE x.id=s.id AND x.xmin=pg_catalog.pg_current_xact_id()::xid)
  OR NOT EXISTS(SELECT 1 FROM orders.pilot_parcel x WHERE x.id=p.id AND x.xmin=pg_catalog.pg_current_xact_id()::xid)
  OR s.booking_state<>'CONFIRMED' OR s.carrier_state<>'NOT_ACCEPTED' THEN
  RAISE EXCEPTION 'DELIVERY_RESTRICTION_FRESH_BOOKING_REQUIRED' USING ERRCODE='23514';END IF;
 IF s.owner_type='PERSONAL' THEN
  SELECT EXISTS(SELECT 1 FROM orders.pilot_booking_receipt r WHERE r.owner_id=s.owner_id
    AND r.shipment_id=s.id AND r.quote_id=s.quote_id AND r.draft_id=s.draft_id AND r.draft_version=s.draft_version
    AND r.operation_key=NEW.booking_operation_key AND r.xmin=pg_catalog.pg_current_xact_id()::xid) INTO fresh_receipt;
 ELSIF s.owner_type='BUSINESS' THEN
  SELECT EXISTS(SELECT 1 FROM orders.organization_booking_receipt r WHERE r.organization_id=s.organization_id
    AND r.actor_account_id=s.creator_account_id AND r.target_id=s.id AND r.quote_id=s.quote_id
    AND r.preparation_id=s.organization_preparation_id AND r.expected_version=s.organization_preparation_version
    AND r.operation_key=NEW.booking_operation_key AND r.xmin=pg_catalog.pg_current_xact_id()::xid) INTO fresh_receipt;
 ELSE fresh_receipt:=FALSE;END IF;
 IF NOT coalesce(fresh_receipt,FALSE) THEN
  RAISE EXCEPTION 'DELIVERY_RESTRICTION_BOOKING_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 -- Current authority initializes only an unrestricted fresh resource under its
 -- active applicable policy. Future M5 revisions require their own amendment.
 IF NEW.revision IS DISTINCT FROM 1 OR NEW.source_kind IS DISTINCT FROM 'BOOKING_BASELINE'
  OR NEW.restriction_disposition IS DISTINCT FROM 'CLEAR' OR NEW.hold_disposition IS DISTINCT FROM 'CLEAR'
  OR NEW.cancellation_disposition IS DISTINCT FROM 'CLEAR' OR NEW.return_disposition IS DISTINCT FROM 'CLEAR'
  OR NEW.created_at<s.created_at OR NEW.created_at>clock_timestamp() THEN
  RAISE EXCEPTION 'DELIVERY_RESTRICTION_INITIAL_POLICY_REQUIRED' USING ERRCODE='23514';END IF;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION orders.guard_delivery_restriction_revision() FROM PUBLIC;
CREATE TRIGGER delivery_restriction_revision_guard
 BEFORE INSERT OR UPDATE OR DELETE ON orders.delivery_restriction_revision
 FOR EACH ROW EXECUTE FUNCTION orders.guard_delivery_restriction_revision();

CREATE FUNCTION orders.require_complete_delivery_restriction_set()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
 IF EXISTS(SELECT 1 FROM orders.pilot_parcel p WHERE p.shipment_id=NEW.shipment_id AND NOT EXISTS(
   SELECT 1 FROM orders.delivery_restriction_revision r WHERE r.parcel_id=p.id AND r.shipment_id=p.shipment_id
    AND r.revision=1 AND r.source_kind=NEW.source_kind AND r.booking_operation_key=NEW.booking_operation_key
    AND r.policy_reference=NEW.policy_reference AND r.policy_version=NEW.policy_version))
  OR EXISTS(SELECT 1 FROM orders.delivery_restriction_revision r WHERE r.shipment_id=NEW.shipment_id
    AND (r.revision<>1 OR r.source_kind<>NEW.source_kind OR r.booking_operation_key<>NEW.booking_operation_key
      OR r.policy_reference<>NEW.policy_reference OR r.policy_version<>NEW.policy_version)) THEN
  RAISE EXCEPTION 'DELIVERY_RESTRICTION_SET_INCOMPLETE' USING ERRCODE='23514';END IF;
 RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION orders.require_complete_delivery_restriction_set() FROM PUBLIC;
CREATE CONSTRAINT TRIGGER delivery_restriction_complete_set
 AFTER INSERT ON orders.delivery_restriction_revision DEFERRABLE INITIALLY DEFERRED
 FOR EACH ROW EXECUTE FUNCTION orders.require_complete_delivery_restriction_set();

-- Exact new-relation boundary only; no old ACL, default privilege or role changes.
REVOKE ALL ON orders.delivery_restriction_revision FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON orders.delivery_restriction_revision TO "${runtimeRole}";
