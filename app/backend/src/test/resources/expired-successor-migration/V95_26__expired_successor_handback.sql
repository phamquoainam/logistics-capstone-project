-- B273-EXPIRED-SUCCESSOR-TEST-1. Explicit isolated test location only.
-- Preserve the request/parcel and attempt/request keys used by existing receipts.
DO $$
DECLARE owning name; original name;
BEGIN
 SELECT pg_get_userbyid(nspowner) INTO STRICT owning FROM pg_namespace WHERE nspname='orders';
 IF NOT EXISTS(SELECT FROM pg_roles WHERE rolname=owning AND NOT rolcanlogin AND NOT rolsuper
    AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
    OR pg_has_role('${runtimeRole}',owning,'MEMBER')
 THEN RAISE EXCEPTION 'ORDERS_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
 EXECUTE format('SET LOCAL ROLE %I',owning);
 SELECT c.conname INTO STRICT original FROM pg_constraint c
 WHERE c.conrelid='orders.handback_request_item'::regclass AND c.contype='f'
   AND c.confrelid='orders.failed_delivery_disposition'::regclass
   AND (SELECT array_agg(a.attname ORDER BY k.ord) FROM unnest(c.conkey) WITH ORDINALITY k(id,ord)
         JOIN pg_attribute a ON (a.attrelid,a.attnum)=(c.conrelid,k.id))=ARRAY['attempt_id','request_id']::name[];
 EXECUTE format('ALTER TABLE orders.handback_request_item DROP CONSTRAINT %I',original);
END $$;

ALTER TABLE orders.handback_request_item
 ADD COLUMN expired_approval_id uuid REFERENCES orders.failed_delivery_disposition(id),
 ADD COLUMN successor_assignment_id uuid,
 ADD COLUMN legacy_request_id uuid GENERATED ALWAYS AS
   (CASE WHEN expired_approval_id IS NULL AND successor_assignment_id IS NULL THEN request_id END) STORED,
 ADD CONSTRAINT expired_successor_pair CHECK (
   (expired_approval_id IS NULL)=(successor_assignment_id IS NULL)
   AND (successor_assignment_id IS NULL OR successor_assignment_id<>'00000000-0000-0000-0000-000000000000'::uuid)),
 ADD CONSTRAINT original_handback_disposition FOREIGN KEY(attempt_id,legacy_request_id)
   REFERENCES orders.failed_delivery_disposition(attempt_id,request_id);

-- Keep V93's original BEFORE and deferred triggers and function privileges.
-- Assignment and custody are verified separately by Dispatch on the same locked resource.
CREATE OR REPLACE FUNCTION orders.guard_failed_delivery_metadata()
RETURNS trigger LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE root orders.failed_delivery_source; prior orders.failed_delivery_attempt;
BEGIN
 IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'FAILED_DELIVERY_IMMUTABLE' USING ERRCODE='23514'; END IF;
 IF TG_TABLE_NAME='handback_request' THEN
   IF TG_WHEN='AFTER' AND NEW.item_count<>(SELECT count(*) FROM orders.handback_request_item i WHERE i.request_id=NEW.id)
     THEN RAISE EXCEPTION 'HANDBACK_INCOMPLETE' USING ERRCODE='23514'; END IF;
   RETURN NEW;
 END IF;
 IF TG_TABLE_NAME='handback_request_item' THEN
   IF NOT EXISTS(SELECT FROM orders.handback_request r WHERE r.id=NEW.request_id AND r.xmin=pg_current_xact_id()::xid)
     THEN RAISE EXCEPTION 'HANDBACK_FROZEN' USING ERRCODE='23514'; END IF;
   IF NEW.expired_approval_id IS NULL THEN RETURN NEW; END IF;
 END IF;
 IF TG_TABLE_NAME='failed_delivery_source' THEN root:=NEW;
 ELSE SELECT * INTO STRICT root FROM orders.failed_delivery_source WHERE id=NEW.source_id; END IF;
 PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||root.parcel_id::text,0));
 PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||root.parcel_id::text,0));
 IF NOT EXISTS(SELECT FROM orders.pilot_parcel p JOIN orders.pilot_shipment s ON s.id=p.shipment_id
    JOIN orders.terminal_delivery_revision t ON t.parcel_id=p.id AND t.shipment_id=s.id
    JOIN orders.terminal_delivery_source src ON src.reference=t.source_reference
    WHERE p.id=root.parcel_id AND s.id=root.shipment_id AND s.booking_state='CONFIRMED'
      AND s.owner_type IN ('PERSONAL','BUSINESS') AND src.environment=root.environment
      AND src.schema_version='TERMINAL_DELIVERY_SOURCE_1' AND src.revision=1
      AND src.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND src.policy_version='1'
      AND t.revision=1 AND t.observation='NONE')
   OR EXISTS(SELECT FROM orders.terminal_delivery_revision WHERE parcel_id=root.parcel_id AND revision<>1)
   OR EXISTS(SELECT FROM orders.delivery_attempt WHERE parcel_id=root.parcel_id)
   OR EXISTS(SELECT FROM orders.delivery_pod_evidence WHERE parcel_id=root.parcel_id)
   OR NOT EXISTS(SELECT FROM (SELECT * FROM orders.delivery_restriction_revision
             WHERE parcel_id=root.parcel_id AND shipment_id=root.shipment_id ORDER BY revision DESC LIMIT 1) f
      WHERE f.policy_reference='M3-OPS09A-LOCAL-20261204' AND f.policy_version='1'
        AND f.restriction_disposition='CLEAR' AND f.hold_disposition='CLEAR'
        AND f.cancellation_disposition='CLEAR' AND f.return_disposition='CLEAR')
 THEN RAISE EXCEPTION 'FAILED_DELIVERY_SOURCE_UNAVAILABLE' USING ERRCODE='23514'; END IF;
 IF TG_TABLE_NAME='handback_request_item' THEN
   IF root.environment<>'TEST' OR NOT EXISTS(
     SELECT FROM orders.failed_delivery_attempt a
       JOIN orders.failed_delivery_disposition d ON d.attempt_id=a.id AND d.source_id=a.source_id
       JOIN orders.handback_request r ON r.id=NEW.request_id AND r.courier_id=a.courier_id
      WHERE a.id=NEW.attempt_id AND a.source_id=root.id AND a.attempt_number=1
        AND a.history_version=2 AND d.attempt_history=2 AND d.revision=3 AND d.request_id IS NULL
        AND d.kind='REATTEMPT_APPROVED' AND d.id=NEW.expired_approval_id
        AND a.assignment_id=root.assignment_id AND a.assignment_version=root.assignment_version
        AND NEW.successor_assignment_id<>a.assignment_id AND r.item_count=1
        AND r.shipment_id=root.shipment_id AND NEW.parcel_id=root.parcel_id
        AND d.decided_at>=a.failed_at AND d.decided_at<a.failed_at+interval '24 hours'
        AND r.created_at>=a.failed_at+interval '24 hours' AND r.created_at<=clock_timestamp())
     OR EXISTS(SELECT FROM orders.failed_delivery_attempt WHERE source_id=root.id AND attempt_number=2)
     OR EXISTS(SELECT FROM orders.delivery_pod_reservation WHERE parcel_id=root.parcel_id AND expires_at>clock_timestamp())
   THEN RAISE EXCEPTION 'EXPIRED_SUCCESSOR_NOT_VERIFIED' USING ERRCODE='23514'; END IF;
 ELSIF TG_TABLE_NAME='failed_delivery_attempt' THEN
   IF TG_WHEN='BEFORE' THEN NEW.failed_at:=clock_timestamp(); END IF;
   IF NEW.attempt_number=1 THEN
     IF (NEW.assignment_id,NEW.assignment_version) IS DISTINCT FROM (root.assignment_id,root.assignment_version)
       THEN RAISE EXCEPTION 'WRONG_RELEASE' USING ERRCODE='23514'; END IF;
   ELSIF NEW.assignment_id=root.assignment_id OR NOT EXISTS(
     SELECT FROM orders.failed_delivery_attempt a JOIN orders.failed_delivery_disposition d ON d.attempt_id=a.id
     WHERE a.source_id=root.id AND a.attempt_number=1 AND d.kind='REATTEMPT_APPROVED'
       AND NEW.failed_at>=d.decided_at AND NEW.failed_at<a.failed_at+interval '24 hours')
     THEN RAISE EXCEPTION 'REATTEMPT_NOT_APPROVED' USING ERRCODE='23514'; END IF;
 ELSIF TG_TABLE_NAME='failed_delivery_disposition' THEN
   SELECT * INTO STRICT prior FROM orders.failed_delivery_attempt WHERE id=NEW.attempt_id AND source_id=root.id;
   IF TG_WHEN='BEFORE' THEN NEW.decided_at:=clock_timestamp(); END IF;
   IF NEW.kind='REATTEMPT_APPROVED' THEN
     IF prior.attempt_number<>1 OR prior.reason NOT IN ('RECIPIENT_ABSENT','RECIPIENT_RESCHEDULED')
       OR clock_timestamp()>=prior.failed_at+interval '24 hours' OR NEW.actor_id=prior.courier_id
       THEN RAISE EXCEPTION 'REATTEMPT_NOT_ALLOWED' USING ERRCODE='23514'; END IF;
   ELSIF (prior.attempt_number<2 AND prior.reason<>'REFUSED' AND NEW.decided_at<prior.failed_at+interval '24 hours')
     OR NOT EXISTS(SELECT FROM orders.handback_request r WHERE r.id=NEW.request_id AND r.courier_id=NEW.actor_id
       AND r.original_key=NEW.original_key AND r.xmin=pg_current_xact_id()::xid)
     THEN RAISE EXCEPTION 'HANDBACK_NOT_ALLOWED' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END $$;
RESET ROLE;
