-- SOURCE/TEST only. Never included in the application's migration locations.
DO $$
DECLARE owner_name name;
BEGIN
 SELECT pg_get_userbyid(nspowner) INTO STRICT owner_name FROM pg_namespace WHERE nspname='orders';
 IF NOT EXISTS(SELECT FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper
   AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
   OR pg_has_role('${runtimeRole}',owner_name,'MEMBER')
   OR NOT has_function_privilege('${runtimeRole}','pg_catalog.pg_advisory_xact_lock(bigint)','EXECUTE')
   OR NOT has_function_privilege('${runtimeRole}','pg_catalog.pg_advisory_xact_lock_shared(bigint)','EXECUTE')
 THEN RAISE EXCEPTION 'ORDERS_FAILURE_AUTHORITY_INVALID' USING ERRCODE='42501'; END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;

-- The release is the single root for the new non-COD cohort. There is no reader-side initialization.
CREATE TABLE orders.failed_delivery_source (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 shipment_id uuid NOT NULL REFERENCES orders.pilot_shipment(id),
 parcel_id uuid NOT NULL UNIQUE REFERENCES orders.pilot_parcel(id),
 environment text NOT NULL CHECK(environment IN ('LOCAL','TEST')),
 assignment_id uuid NOT NULL,
 assignment_version bigint NOT NULL CHECK(assignment_version>0),
 courier_id uuid NOT NULL,
 release_operation_id uuid NOT NULL,
 movement_id uuid NOT NULL,
 custody_version bigint NOT NULL CHECK(custody_version>=2),
 policy_reference text NOT NULL CHECK(policy_reference='CUR-07'),
 policy_version text NOT NULL CHECK(policy_version='2026-12-15'),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 UNIQUE(id,shipment_id,parcel_id,courier_id),
 UNIQUE(release_operation_id,parcel_id),
 CHECK('00000000-0000-0000-0000-000000000000'::uuid NOT IN
   (id,assignment_id,courier_id,release_operation_id,movement_id))
);

CREATE TABLE orders.failed_delivery_attempt (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 receipt_id uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
 original_key uuid NOT NULL,
 source_id uuid NOT NULL,
 shipment_id uuid NOT NULL,
 parcel_id uuid NOT NULL,
 courier_id uuid NOT NULL,
 assignment_id uuid NOT NULL,
 assignment_version bigint NOT NULL CHECK(assignment_version>0),
 attempt_number smallint NOT NULL CHECK(attempt_number IN (1,2)),
 history_version bigint NOT NULL CHECK(history_version=attempt_number*2),
 completion_version bigint NOT NULL CHECK(completion_version=1),
 reason text NOT NULL,
 contact_outcome text NOT NULL CHECK(contact_outcome IN ('NO_ANSWER','CONNECTION_FAILED',
   'REACHED_WITHOUT_CONFIRMATION','RECIPIENT_CONFIRMED_ABSENCE','RECIPIENT_REQUESTED_RESCHEDULE','RECIPIENT_REFUSED')),
 site_verification text NOT NULL CHECK(site_verification IN ('NOT_VERIFIED','CLOSED_DOOR_ONLY',
   'WRONG_ADDRESS','INACCESSIBLE','VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT')),
 courier_confirmed boolean NOT NULL CHECK(courier_confirmed),
 failed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 FOREIGN KEY(source_id,shipment_id,parcel_id,courier_id)
   REFERENCES orders.failed_delivery_source(id,shipment_id,parcel_id,courier_id),
 UNIQUE(courier_id,original_key),
 UNIQUE(source_id,attempt_number),
 UNIQUE(parcel_id,assignment_id),
 UNIQUE(id,source_id,history_version),
 UNIQUE(id,source_id,shipment_id,parcel_id,courier_id),
 CHECK('00000000-0000-0000-0000-000000000000'::uuid NOT IN (id,original_key,receipt_id,assignment_id)),
 CHECK(NOT (contact_outcome IN ('RECIPIENT_CONFIRMED_ABSENCE','RECIPIENT_REQUESTED_RESCHEDULE','RECIPIENT_REFUSED')
            AND site_verification IN ('WRONG_ADDRESS','INACCESSIBLE'))),
 CHECK(reason = CASE
   WHEN contact_outcome='RECIPIENT_REFUSED' THEN 'REFUSED'
   WHEN contact_outcome='RECIPIENT_REQUESTED_RESCHEDULE' THEN 'RECIPIENT_RESCHEDULED'
   WHEN contact_outcome='RECIPIENT_CONFIRMED_ABSENCE' OR site_verification='VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT'
     THEN 'RECIPIENT_ABSENT'
   WHEN site_verification='WRONG_ADDRESS' THEN 'WRONG_ADDRESS'
   WHEN site_verification='INACCESSIBLE' THEN 'SITE_INACCESSIBLE'
   ELSE 'UNREACHABLE' END),
 CHECK(reason<>'UNREACHABLE' OR contact_outcome IN ('NO_ANSWER','CONNECTION_FAILED'))
);

CREATE TABLE orders.handback_request (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 revision bigint NOT NULL CHECK(revision=1),
 original_key uuid NOT NULL,
 shipment_id uuid NOT NULL REFERENCES orders.pilot_shipment(id),
 courier_id uuid NOT NULL,
 station_id uuid NOT NULL,
 station_version bigint NOT NULL CHECK(station_version>0),
 item_count integer NOT NULL CHECK(item_count>0),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 UNIQUE(courier_id,original_key),
 UNIQUE(id,shipment_id,courier_id),
 CHECK('00000000-0000-0000-0000-000000000000'::uuid NOT IN (id,original_key,courier_id,station_id))
);

-- An immutable winner per Attempt. A designation is neither a Return nor a custody receipt.
CREATE TABLE orders.failed_delivery_disposition (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 source_id uuid NOT NULL,
 attempt_id uuid NOT NULL UNIQUE,
 attempt_history bigint NOT NULL,
 revision bigint NOT NULL CHECK(revision=attempt_history+1),
 kind text NOT NULL CHECK(kind IN ('REATTEMPT_APPROVED','HANDBACK')),
 actor_id uuid NOT NULL,
 original_key uuid NOT NULL,
 request_id uuid REFERENCES orders.handback_request(id),
 decided_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 FOREIGN KEY(attempt_id,source_id,attempt_history)
   REFERENCES orders.failed_delivery_attempt(id,source_id,history_version),
 CHECK((kind='HANDBACK')=(request_id IS NOT NULL)),
 CHECK('00000000-0000-0000-0000-000000000000'::uuid NOT IN (id,actor_id,original_key)),
 UNIQUE(source_id,revision),
 UNIQUE(attempt_id,request_id)
);
CREATE UNIQUE INDEX failed_delivery_dispatcher_key ON orders.failed_delivery_disposition(actor_id,original_key)
 WHERE kind='REATTEMPT_APPROVED';

CREATE TABLE orders.handback_request_item (
 request_id uuid NOT NULL,
 shipment_id uuid NOT NULL,
 courier_id uuid NOT NULL,
 parcel_id uuid NOT NULL UNIQUE,
 attempt_id uuid NOT NULL UNIQUE,
 source_id uuid NOT NULL,
 PRIMARY KEY(request_id,parcel_id),
 FOREIGN KEY(request_id,shipment_id,courier_id) REFERENCES orders.handback_request(id,shipment_id,courier_id),
 FOREIGN KEY(attempt_id,source_id,shipment_id,parcel_id,courier_id)
   REFERENCES orders.failed_delivery_attempt(id,source_id,shipment_id,parcel_id,courier_id),
 FOREIGN KEY(attempt_id,request_id) REFERENCES orders.failed_delivery_disposition(attempt_id,request_id),
 UNIQUE(attempt_id,request_id)
);
ALTER TABLE orders.failed_delivery_disposition ADD FOREIGN KEY(attempt_id,request_id)
 REFERENCES orders.handback_request_item(attempt_id,request_id) DEFERRABLE INITIALLY DEFERRED;

CREATE FUNCTION orders.guard_failed_delivery_metadata()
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
   RETURN NEW;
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
 IF TG_TABLE_NAME='failed_delivery_attempt' THEN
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
REVOKE ALL ON FUNCTION orders.guard_failed_delivery_metadata() FROM PUBLIC,"${runtimeRole}";
DO $$
DECLARE rel name;
BEGIN
 FOREACH rel IN ARRAY ARRAY['failed_delivery_source','failed_delivery_attempt','failed_delivery_disposition',
     'handback_request','handback_request_item'] LOOP
   EXECUTE format('CREATE TRIGGER immutable_failure BEFORE UPDATE OR DELETE OR TRUNCATE ON orders.%I
     FOR EACH STATEMENT EXECUTE FUNCTION orders.guard_failed_delivery_metadata()',rel);
   EXECUTE format('CREATE TRIGGER validate_failure BEFORE INSERT ON orders.%I
     FOR EACH ROW EXECUTE FUNCTION orders.guard_failed_delivery_metadata()',rel);
   EXECUTE format('CREATE CONSTRAINT TRIGGER commit_failure AFTER INSERT ON orders.%I
     DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION orders.guard_failed_delivery_metadata()',rel);
   EXECUTE format('REVOKE ALL ON orders.%I FROM PUBLIC,%I',rel,'${runtimeRole}');
   EXECUTE format('GRANT SELECT,INSERT ON orders.%I TO %I',rel,'${runtimeRole}');
 END LOOP;
END $$;
RESET ROLE;
