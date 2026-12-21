-- LOCAL/TEST only. Separate test migration location following Orders V93.
-- Keep the original Release untouched. The successor is a new one-item CREATE.
DO $$
DECLARE owner_name name;
BEGIN
 SELECT pg_get_userbyid(nspowner) INTO STRICT owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper
   AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
   OR pg_has_role('${runtimeRole}',owner_name,'MEMBER')
   OR NOT has_table_privilege('${runtimeRole}','orders.failed_delivery_disposition','SELECT')
   OR NOT has_table_privilege('${runtimeRole}','orders.failed_delivery_attempt','SELECT')
   OR NOT has_table_privilege('${runtimeRole}','orders.failed_delivery_source','SELECT')
 THEN RAISE EXCEPTION 'REATTEMPT_SOURCE_REQUIRED' USING ERRCODE='42501'; END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;

CREATE TABLE dispatch.delivery_reattempt_link (
 assignment_id uuid PRIMARY KEY,
 assignment_version bigint NOT NULL CHECK(assignment_version=1),
 original_id uuid NOT NULL CHECK(original_id<>assignment_id),
 original_version bigint NOT NULL,
 shipment_id uuid NOT NULL,
 parcel_id uuid NOT NULL UNIQUE,
 source_id uuid NOT NULL UNIQUE,
 attempt_id uuid NOT NULL UNIQUE,
 decision_id uuid NOT NULL UNIQUE,
 release_operation_id uuid NOT NULL,
 movement_id uuid NOT NULL,
 custody_version bigint NOT NULL CHECK(custody_version>=2),
 FOREIGN KEY(assignment_id,assignment_version) REFERENCES dispatch.delivery_assignment(id,version),
 FOREIGN KEY(original_id,original_version,parcel_id)
    REFERENCES dispatch.delivery_assignment_item(assignment_id,assignment_version,parcel_id)
);

-- Caller rights only. The original Release source and the first failure have already committed.
-- An approval in another transaction or for another actor/key cannot authorize another assignment.
CREATE FUNCTION dispatch.check_reattempt_decision() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE stamp timestamptz:=clock_timestamp(); owner_kind text;
BEGIN
 IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'REATTEMPT_IMMUTABLE' USING ERRCODE='23514'; END IF;
 SELECT s.owner_type INTO owner_kind
 FROM dispatch.delivery_assignment h
 JOIN orders.failed_delivery_source f ON f.id=NEW.source_id AND f.environment=h.environment
 JOIN orders.pilot_shipment s ON s.id=f.shipment_id AND s.booking_state='CONFIRMED'
 JOIN orders.failed_delivery_attempt a ON a.source_id=f.id AND a.id=NEW.attempt_id
 JOIN orders.failed_delivery_disposition d ON d.source_id=f.id AND d.attempt_id=a.id AND d.id=NEW.decision_id
 WHERE h.id=NEW.assignment_id AND h.version=1 AND h.operation='CREATE' AND h.state='ASSIGNED'
   AND h.xmin=pg_current_xact_id()::xid AND d.xmin=pg_current_xact_id()::xid
   AND f.xmin<>pg_current_xact_id()::xid AND a.xmin<>pg_current_xact_id()::xid
   AND f.shipment_id=NEW.shipment_id AND f.parcel_id=NEW.parcel_id AND f.courier_id=h.courier_id
   AND f.assignment_id=NEW.original_id AND f.assignment_version=NEW.original_version
   AND f.release_operation_id=NEW.release_operation_id AND f.movement_id=NEW.movement_id
   AND f.custody_version=NEW.custody_version AND f.policy_reference='CUR-07' AND f.policy_version='2026-12-15'
   AND a.assignment_id=f.assignment_id AND a.assignment_version=f.assignment_version
   AND a.attempt_number=1 AND a.history_version=2 AND a.courier_confirmed
   AND a.reason IN ('RECIPIENT_ABSENT','RECIPIENT_RESCHEDULED')
   AND d.kind='REATTEMPT_APPROVED' AND d.revision=3 AND d.actor_id=h.actor_id
   AND d.original_key=h.operation_key AND d.decided_at>=a.failed_at AND d.decided_at<=h.created_at
   AND h.created_at<=stamp AND stamp<a.failed_at+interval '24 hours'
   AND NOT EXISTS(SELECT FROM orders.failed_delivery_attempt later WHERE later.source_id=f.id AND later.attempt_number<>1)
   AND NOT EXISTS(SELECT FROM orders.handback_request_item x WHERE x.parcel_id=f.parcel_id)
   AND NOT EXISTS(SELECT FROM orders.delivery_pod_evidence p WHERE p.parcel_id=f.parcel_id)
   AND NOT EXISTS(SELECT FROM orders.delivery_attempt t WHERE t.parcel_id=f.parcel_id);
 IF owner_kind IS NULL OR owner_kind NOT IN ('PERSONAL','BUSINESS') THEN
   RAISE EXCEPTION 'REATTEMPT_DECISION_REQUIRED' USING ERRCODE='23514';
 END IF;
 -- Only Business can carry COD. A missing Finance source must never become proof of non-COD.
 IF owner_kind='BUSINESS' THEN
   IF to_regclass('finance.cod_obligation') IS NULL THEN
     RAISE EXCEPTION 'REATTEMPT_COD_SOURCE_REQUIRED' USING ERRCODE='23514';
   END IF;
   -- Match the V91 Booking invariant. A missing obligation alone cannot prove non-COD.
   IF NOT EXISTS (
     SELECT FROM orders.pilot_shipment shipment
     JOIN pricing.pilot_quote quote ON quote.id=shipment.quote_id AND quote.organization_id=shipment.organization_id
     JOIN orders.organization_booking_receipt booking ON booking.target_id=shipment.id
       AND booking.quote_id=quote.id AND booking.organization_id=shipment.organization_id
     WHERE shipment.id=NEW.shipment_id AND quote.owner_type='BUSINESS'
       AND quote.consumed_by=shipment.id AND quote.consumed_at IS NOT NULL
       AND quote.cod_selection IS NULL AND NOT (shipment.quote_snapshot ? 'codSelection')
   ) OR EXISTS(SELECT FROM finance.cod_obligation WHERE shipment_id=NEW.shipment_id) THEN
     RAISE EXCEPTION 'REATTEMPT_NON_COD_REQUIRED' USING ERRCODE='23514';
   END IF;
 END IF;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION dispatch.check_reattempt_decision() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER immutable_reattempt BEFORE UPDATE OR DELETE OR TRUNCATE ON dispatch.delivery_reattempt_link
 FOR EACH STATEMENT EXECUTE FUNCTION dispatch.check_reattempt_decision();
CREATE TRIGGER validate_reattempt BEFORE INSERT ON dispatch.delivery_reattempt_link
 FOR EACH ROW EXECUTE FUNCTION dispatch.check_reattempt_decision();
CREATE CONSTRAINT TRIGGER commit_reattempt AFTER INSERT ON dispatch.delivery_reattempt_link
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_reattempt_decision();

-- Owner-only proof of the immutable two-sided release and this parcel's CURRENT holder.
-- Other members of the released load may already have been delivered or handed back.
CREATE FUNCTION dispatch.check_reattempt_possession() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE header dispatch.delivery_assignment; stamp timestamptz:=clock_timestamp();
BEGIN
 SELECT * INTO STRICT header FROM dispatch.delivery_assignment WHERE id=NEW.assignment_id AND version=1;
 PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment_revision/v1:'||NEW.parcel_id::text,0));
 IF NOT EXISTS (
   SELECT FROM dispatch.delivery_assignment original_header
   JOIN dispatch.delivery_assignment_item i ON i.assignment_id=original_header.id AND i.assignment_version=original_header.version
   JOIN dispatch.custody_movement m ON m.id=NEW.movement_id AND m.delivery_assignment_id=original_header.id
     AND m.delivery_assignment_version=original_header.version AND m.movement_kind='STATION_DELIVERY_RELEASE'
     AND m.origin_site_id=original_header.site_id AND m.driver_id=original_header.courier_id AND m.environment=original_header.environment
   JOIN dispatch.custody_movement_item moved ON moved.movement_id=m.id AND moved.parcel_id=i.parcel_id
     AND moved.shipment_id=i.shipment_id AND moved.previous_version=i.custody_version
     AND moved.current_version=i.custody_version+1 AND moved.current_version=NEW.custody_version
   JOIN dispatch.pilot_custody held ON held.parcel_id=i.parcel_id AND held.shipment_id=i.shipment_id
     AND held.current_movement_id=m.id AND held.custody_version=moved.current_version
     AND held.current_holder_kind='COURIER' AND held.current_courier_id=original_header.courier_id AND held.current_site_code IS NULL
   JOIN dispatch.delivery_release_confirmation o ON o.id=m.release_ops_confirmation_id AND o.side='OPS'
     AND o.assignment_id=original_header.id AND o.assignment_version=original_header.version AND o.operation_key=NEW.release_operation_id
   JOIN dispatch.delivery_release_confirmation c ON c.id=m.release_courier_confirmation_id AND c.side='COURIER'
     AND c.assignment_id=original_header.id AND c.assignment_version=original_header.version AND c.actor_id=original_header.courier_id
   JOIN dispatch.station_command_receipt r ON r.actor_id=o.actor_id AND r.site_id=o.site_id
     AND r.operation_key=o.operation_key AND r.operation='RELEASE_OPS_CONFIRM'
     AND r.target_id=original_header.id AND r.result_version=original_header.version AND (r.facts->>'movementId')::uuid=m.id
   WHERE original_header.id=NEW.original_id AND original_header.version=NEW.original_version AND original_header.state='ASSIGNED'
     AND original_header.site_id=header.site_id AND original_header.courier_id=header.courier_id AND original_header.environment=header.environment
     AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id
     AND NOT EXISTS(SELECT FROM dispatch.delivery_assignment x WHERE x.id=original_header.id AND x.version>original_header.version)
     AND NOT EXISTS(SELECT FROM dispatch.delivery_reattempt_link x WHERE x.assignment_id=original_header.id)
 ) OR NOT EXISTS (
   SELECT FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
   WHERE s.id=header.site_id AND s.type='STATION' AND v.environment=header.environment
     AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=stamp)
     AND v.state='ACTIVE' AND (v.effective_to IS NULL OR v.effective_to>stamp)
     AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
 ) OR NOT EXISTS (
   SELECT FROM dispatch.operational_site_assignment g WHERE g.site_id=header.site_id AND g.account_id=header.actor_id
     AND g.permission='DELIVERY_ASSIGNMENT_READ' AND g.state='ACTIVE' AND g.effective_from<=stamp AND g.effective_to>stamp
 ) THEN RAISE EXCEPTION 'REATTEMPT_POSSESSION_REQUIRED' USING ERRCODE='23514'; END IF;
 IF TG_WHEN='BEFORE' THEN
   IF EXISTS(SELECT FROM dispatch.delivery_assignment_item WHERE assignment_id=NEW.assignment_id) THEN
     RAISE EXCEPTION 'REATTEMPT_LINK_MUST_PRECEDE_ITEM' USING ERRCODE='23514';
   END IF;
 ELSE
   IF (SELECT count(*) FROM dispatch.delivery_assignment_item WHERE assignment_id=NEW.assignment_id)<>1
     OR NOT EXISTS(SELECT FROM dispatch.delivery_assignment_revision r
       WHERE r.assignment_id=NEW.assignment_id AND r.assignment_version=1 AND r.observation='ACTIVE'
       AND r.parcel_id=NEW.parcel_id AND r.shipment_id=NEW.shipment_id
       AND r.revision=(SELECT max(x.revision) FROM dispatch.delivery_assignment_revision x WHERE x.parcel_id=r.parcel_id))
   THEN RAISE EXCEPTION 'REATTEMPT_SET_INCOMPLETE' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION dispatch.check_reattempt_possession() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER verify_reattempt_possession BEFORE INSERT ON dispatch.delivery_reattempt_link
 FOR EACH ROW EXECUTE FUNCTION dispatch.check_reattempt_possession();
CREATE CONSTRAINT TRIGGER recheck_reattempt_possession AFTER INSERT ON dispatch.delivery_reattempt_link
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_reattempt_possession();

-- Preserve V72 for every unlinked assignment, including Booking initialization.
CREATE OR REPLACE FUNCTION dispatch.guard_delivery_assignment_item()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE header dispatch.delivery_assignment; original dispatch.delivery_assignment_revision; page JSONB;held JSONB;BEGIN
 IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_ITEM_IMMUTABLE' USING ERRCODE='23514';END IF;
 SELECT * INTO header FROM dispatch.delivery_assignment WHERE id=NEW.assignment_id AND version=NEW.assignment_version;
 IF header.id IS NULL OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment h WHERE h.id=header.id AND h.version=header.version
   AND h.xmin=pg_catalog.pg_current_xact_id()::xid) THEN
  RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_ORIGINAL_COMMAND_REQUIRED' USING ERRCODE='23514';END IF;
 SELECT * INTO original FROM dispatch.delivery_assignment_revision WHERE parcel_id=NEW.parcel_id ORDER BY revision DESC LIMIT 1;
 IF original.parcel_id IS NULL OR original.shipment_id<>NEW.shipment_id THEN
  RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_BINDING_REQUIRED' USING ERRCODE='23514';END IF;
 -- A linked successor never competes with the original Station eligibility path.
 IF EXISTS(SELECT FROM dispatch.delivery_reattempt_link l WHERE l.assignment_id=header.id) THEN
  SELECT jsonb_build_object('decisionId',l.decision_id,'movementId',l.movement_id)
    INTO NEW.physical_source FROM dispatch.delivery_reattempt_link l
   WHERE l.assignment_id=header.id AND l.assignment_version=header.version
     AND l.parcel_id=NEW.parcel_id AND l.shipment_id=NEW.shipment_id AND l.custody_version=NEW.custody_version
     AND original.observation='ACTIVE' AND original.assignment_id=l.original_id AND original.assignment_version=l.original_version;
  IF NOT FOUND THEN RAISE EXCEPTION 'REATTEMPT_ITEM_REQUIRED' USING ERRCODE='23514'; END IF;
  RETURN NEW;
 END IF;
 -- Reuse the complete owning V70 physical proof, never a copied eligibility page.
 page:=dispatch.destination_delivery_read(header.actor_id,header.session_id,header.security_version,header.environment,
   header.site_id,'DETAIL',jsonb_build_object('parcelId',NEW.parcel_id));
 held:=page->'items'->0;
 IF page->'site'->>'type' IS DISTINCT FROM 'STATION' OR jsonb_array_length(page->'items') IS DISTINCT FROM 1
  OR (held->>'parcelId')::UUID IS DISTINCT FROM NEW.parcel_id OR (held->>'shipmentId')::UUID IS DISTINCT FROM NEW.shipment_id
  OR (held->>'custodyVersion')::BIGINT IS DISTINCT FROM NEW.custody_version OR held->'receiving' IS NULL
  OR held->'receiving'='null'::JSONB OR jsonb_array_length(held->'discrepancies') IS DISTINCT FROM 0 THEN
  RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_PHYSICAL_SOURCE_REQUIRED' USING ERRCODE='23514';END IF;
 NEW.physical_source:=page;
 IF header.version>1 AND NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=NEW.assignment_id
   AND i.assignment_version=NEW.assignment_version-1 AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id
   AND i.custody_version=NEW.custody_version) THEN
  RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_SET_CHANGED' USING ERRCODE='23514';END IF;
 RETURN NEW;
END $$;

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
   OR (header.operation='CREATE' AND prior.observation<>'NONE' AND NOT EXISTS(
     SELECT FROM dispatch.delivery_reattempt_link l WHERE l.assignment_id=header.id AND l.assignment_version=header.version
       AND prior.observation='ACTIVE' AND prior.assignment_id=l.original_id AND prior.assignment_version=l.original_version
       AND l.parcel_id=NEW.parcel_id AND l.shipment_id=NEW.shipment_id))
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

CREATE OR REPLACE FUNCTION dispatch.require_complete_delivery_assignment()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE item dispatch.delivery_assignment_item; stamp TIMESTAMPTZ:=clock_timestamp();
BEGIN
 IF (SELECT count(DISTINCT a.permission) FROM dispatch.operational_site_assignment a WHERE a.account_id=NEW.actor_id
     AND a.site_id=NEW.site_id AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_WRITE') AND a.state='ACTIVE'
     AND a.effective_from<=stamp AND a.effective_to>stamp)<>2
  OR (NEW.state='ASSIGNED' AND (SELECT count(DISTINCT a.permission) FROM dispatch.operational_site_assignment a WHERE a.account_id=NEW.courier_id
     AND a.site_id=NEW.site_id AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ') AND a.state='ACTIVE'
     AND a.effective_from<=stamp AND a.effective_to>stamp)<>2) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF NOT coalesce(identity.station_operations_session_bound(NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment),FALSE)
  OR (NEW.state='ASSIGNED' AND NEW.courier_truth IS DISTINCT FROM identity.linehaul_driver_snapshot(NEW.courier_id,NEW.environment)) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 FOR item IN SELECT * FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=NEW.id AND i.assignment_version=NEW.version ORDER BY i.parcel_id LOOP
  IF EXISTS(SELECT FROM dispatch.delivery_reattempt_link l WHERE l.assignment_id=NEW.id) THEN
   IF NOT EXISTS(SELECT FROM dispatch.delivery_reattempt_link l WHERE l.assignment_id=NEW.id AND l.assignment_version=NEW.version
     AND l.parcel_id=item.parcel_id AND l.shipment_id=item.shipment_id AND l.custody_version=item.custody_version
     AND item.physical_source=jsonb_build_object('decisionId',l.decision_id,'movementId',l.movement_id)) THEN
    RAISE EXCEPTION 'REATTEMPT_ITEM_REQUIRED' USING ERRCODE='23514'; END IF;
  ELSIF item.physical_source IS DISTINCT FROM dispatch.destination_delivery_read(NEW.actor_id,NEW.session_id,NEW.security_version,
    NEW.environment,NEW.site_id,'DETAIL',jsonb_build_object('parcelId',item.parcel_id)) THEN
   RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_PHYSICAL_SOURCE_CHANGED' USING ERRCODE='23514';END IF;
 END LOOP;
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

REVOKE ALL ON dispatch.delivery_reattempt_link FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON dispatch.delivery_reattempt_link TO "${runtimeRole}";
RESET ROLE;
