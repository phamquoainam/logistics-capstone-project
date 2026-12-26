-- M52-COMPOSE-EXCEPTION-COMPATIBILITY-1, Owner approved24/12/2026.
-- Explicit TEST Flyway location only. One atomic forward migration after96.3.
-- No target/grant/flag activation, Site revision, historical backfill or physical Return.
DO $binding$
BEGIN
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR current_user IS DISTINCT FROM (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')
    OR NOT EXISTS(SELECT FROM platform.flyway_schema_history WHERE version='96.3' AND success)
    OR EXISTS(SELECT FROM platform.flyway_schema_history WHERE success AND version::numeric>96.3)
 THEN RAISE EXCEPTION 'M52_EXACT_TEST96_3_REQUIRED' USING ERRCODE='42501'; END IF;
END $binding$;
SET LOCAL ROLE identity_staff_writer;
DO $environment$ BEGIN
 IF identity.local_staff_environment_matches('TEST') IS NOT TRUE
 THEN RAISE EXCEPTION 'M52_TEST_BINDING_REQUIRED' USING ERRCODE='42501'; END IF;
 EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity'));
END $environment$;
-- Preserve the complete current catalog; append only the four approved codes.
DO $check$ DECLARE actual text; BEGIN
 SELECT pg_get_constraintdef(oid) INTO STRICT actual FROM pg_constraint WHERE conrelid='dispatch.operational_site_assignment'::regclass AND conname='operational_site_assignment_permission_check' AND convalidated;
 IF md5(actual)<>'572773f8ba0828311fa0b60a68c1271d' THEN RAISE EXCEPTION 'M52_FROZEN_PERMISSION_CHECK_REQUIRED' USING ERRCODE='23514'; END IF;
END $check$;
ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;
ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK (((permission)::text = ANY ((ARRAY['SITE_READ'::character varying, 'STATION_INTAKE'::character varying, 'STATION_INVENTORY_READ'::character varying, 'STATION_SORT_WRITE'::character varying, 'STATION_MANIFEST_READ'::character varying, 'STATION_MANIFEST_WRITE'::character varying, 'STATION_MANIFEST_SEAL'::character varying, 'TRANSFER_READ'::character varying, 'TRANSFER_PREPARE'::character varying, 'LINEHAUL_TRIP_READ'::character varying, 'TRANSFER_HANDOVER'::character varying, 'LINEHAUL_HANDOVER'::character varying, 'LINEHAUL_TRANSPORT'::character varying, 'RECEIVING_READ'::character varying, 'RECEIVING_CONFIRM'::character varying, 'DELIVERY_ELIGIBILITY_READ'::character varying, 'DELIVERY_ASSIGNMENT_READ'::character varying, 'DELIVERY_ASSIGNMENT_WRITE'::character varying, 'DELIVERY_RELEASE'::character varying, 'DELIVERY_LOAD_CONFIRM'::character varying, 'DELIVERY_CONFIRM'::character varying, 'LINEHAUL_INCIDENT_REPORT'::character varying, 'TRANSFER_INCIDENT_READ'::character varying, 'TRANSFER_INCIDENT_HANDLE'::character varying, 'TRANSFER_REROUTE'::character varying, 'PICKUP_RECEIVING_READ'::character varying, 'PICKUP_RECEIVING_CONFIRM'::character varying, 'PICKUP_ASSIGNMENT_READ'::character varying, 'PICKUP_ASSIGNMENT_WRITE'::character varying, 'PICKUP_TASK_READ'::character varying, 'PICKUP_CONFIRM'::character varying, 'PICKUP_TEAM_READ'::character varying, 'COD_COLLECTION_READ'::character varying, 'COD_COLLECTION_CONFIRM'::character varying, 'COD_REMITTANCE_READ'::character varying, 'COD_REMITTANCE_SUBMIT'::character varying, 'COD_CASHIER_READ'::character varying, 'COD_CASHIER_COUNT'::character varying, 'COD_CASHIER_CLOSE'::character varying, 'COD_CASHIER_ASSIGN','DELIVERY_FAILURE_CONFIRM','DELIVERY_HANDBACK_CONFIRM','STATION_HANDBACK_READ','STATION_HANDBACK_CONFIRM'::character varying])::text[])));
SET LOCAL ROLE dispatch_network_writer;
DO $check$ DECLARE actual text; BEGIN
 SELECT pg_get_constraintdef(oid) INTO STRICT actual FROM pg_constraint WHERE conrelid='dispatch.workforce_assignment_receipt'::regclass AND conname='workforce_assignment_receipt_permission_check' AND convalidated;
 IF md5(actual)<>'126cafa9f4fd9f3bcadb54ec413af4d0' THEN RAISE EXCEPTION 'M52_FROZEN_PERMISSION_CHECK_REQUIRED' USING ERRCODE='23514'; END IF;
END $check$;
ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;
ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK ((permission = ANY (ARRAY['SITE_READ'::text, 'STATION_INTAKE'::text, 'STATION_INVENTORY_READ'::text, 'STATION_SORT_WRITE'::text, 'STATION_MANIFEST_READ'::text, 'STATION_MANIFEST_WRITE'::text, 'STATION_MANIFEST_SEAL'::text, 'TRANSFER_READ'::text, 'TRANSFER_PREPARE'::text, 'LINEHAUL_TRIP_READ'::text, 'TRANSFER_HANDOVER'::text, 'LINEHAUL_HANDOVER'::text, 'LINEHAUL_TRANSPORT'::text, 'RECEIVING_READ'::text, 'RECEIVING_CONFIRM'::text, 'DELIVERY_ELIGIBILITY_READ'::text, 'DELIVERY_ASSIGNMENT_READ'::text, 'DELIVERY_ASSIGNMENT_WRITE'::text, 'DELIVERY_RELEASE'::text, 'DELIVERY_LOAD_CONFIRM'::text, 'DELIVERY_CONFIRM'::text, 'LINEHAUL_INCIDENT_REPORT'::text, 'TRANSFER_INCIDENT_READ'::text, 'TRANSFER_INCIDENT_HANDLE'::text, 'TRANSFER_REROUTE'::text, 'PICKUP_RECEIVING_READ'::text, 'PICKUP_RECEIVING_CONFIRM'::text, 'PICKUP_ASSIGNMENT_READ'::text, 'PICKUP_ASSIGNMENT_WRITE'::text, 'PICKUP_TASK_READ'::text, 'PICKUP_CONFIRM'::text, 'PICKUP_TEAM_READ'::text, 'COD_COLLECTION_READ'::text, 'COD_COLLECTION_CONFIRM'::text, 'COD_REMITTANCE_READ'::text, 'COD_REMITTANCE_SUBMIT'::text, 'COD_CASHIER_READ'::text, 'COD_CASHIER_COUNT'::text, 'COD_CASHIER_CLOSE'::text, 'COD_CASHIER_ASSIGN','DELIVERY_FAILURE_CONFIRM','DELIVERY_HANDBACK_CONFIRM','STATION_HANDBACK_READ','STATION_HANDBACK_CONFIRM'::text])));
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity'));END $$;
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
SET LOCAL ROLE identity_staff_writer;
DO $function$ DECLARE original text; amended text; BEGIN
 SELECT pg_get_functiondef(oid) INTO STRICT original FROM pg_proc WHERE oid='identity.prepare_workforce_site_change(uuid,uuid,bigint,uuid,text,uuid,jsonb)'::regprocedure
   AND md5(replace(prosrc,E'\r',''))='c3b5879f1a289d45865cc876b38b45f3' AND proowner=current_user::regrole
   AND proconfig=ARRAY['search_path=pg_catalog'];
 IF (length(original)-length(replace(original,$a$'COD_CASHIER_ASSIGN')$a$,'')))/length($a$'COD_CASHIER_ASSIGN')$a$)<>4
    OR (length(original)-length(replace(original,$b$'COD_REMITTANCE_SUBMIT')$b$,'')))/length($b$'COD_REMITTANCE_SUBMIT')$b$)<>3
 THEN RAISE EXCEPTION 'M52_FROZEN_PERMISSION_FUNCTION_REQUIRED' USING ERRCODE='23514'; END IF;
 amended:=replace(original,$a$'COD_CASHIER_ASSIGN')$a$,$a$'COD_CASHIER_ASSIGN','DELIVERY_FAILURE_CONFIRM','DELIVERY_HANDBACK_CONFIRM','STATION_HANDBACK_READ','STATION_HANDBACK_CONFIRM')$a$);
 amended:=replace(amended,$b$'COD_REMITTANCE_SUBMIT')$b$,$b$'COD_REMITTANCE_SUBMIT','DELIVERY_FAILURE_CONFIRM','DELIVERY_HANDBACK_CONFIRM')$b$);
 EXECUTE amended;
END $function$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity'));END $$;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;
GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;
SET LOCAL ROLE dispatch_network_writer;
DO $function$ DECLARE original text; amended text; BEGIN
 SELECT pg_get_functiondef(oid) INTO STRICT original FROM pg_proc WHERE oid='dispatch.guard_operational_site_assignment()'::regprocedure
   AND md5(replace(prosrc,E'\r',''))='fe12e9506106b1c2d27cd6923f1aa0e6' AND proowner=current_user::regrole
   AND proconfig=ARRAY['search_path=pg_catalog'];
 IF (length(original)-length(replace(original,$a$'COD_CASHIER_ASSIGN')$a$,'')))/length($a$'COD_CASHIER_ASSIGN')$a$)<>3
    OR (length(original)-length(replace(original,$b$'COD_REMITTANCE_SUBMIT')$b$,'')))/length($b$'COD_REMITTANCE_SUBMIT')$b$)<>0
 THEN RAISE EXCEPTION 'M52_FROZEN_PERMISSION_FUNCTION_REQUIRED' USING ERRCODE='23514'; END IF;
 amended:=replace(original,$a$'COD_CASHIER_ASSIGN')$a$,$a$'COD_CASHIER_ASSIGN','DELIVERY_FAILURE_CONFIRM','DELIVERY_HANDBACK_CONFIRM','STATION_HANDBACK_READ','STATION_HANDBACK_CONFIRM')$a$);
 EXECUTE amended;
END $function$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;
REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;
GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;
SET LOCAL ROLE dispatch_network_writer;
DO $function$ DECLARE original text; amended text; BEGIN
 SELECT pg_get_functiondef(oid) INTO STRICT original FROM pg_proc WHERE oid='dispatch.grant_workforce_site(uuid,uuid,uuid,uuid,uuid,uuid,text,timestamp with time zone,timestamp with time zone)'::regprocedure
   AND md5(replace(prosrc,E'\r',''))='0cf506744ebb541d30ba3a687c9a4135' AND proowner=current_user::regrole
   AND proconfig=ARRAY['search_path=pg_catalog'];
 IF (length(original)-length(replace(original,$a$'COD_CASHIER_ASSIGN')$a$,'')))/length($a$'COD_CASHIER_ASSIGN')$a$)<>2
    OR (length(original)-length(replace(original,$b$'COD_REMITTANCE_SUBMIT')$b$,'')))/length($b$'COD_REMITTANCE_SUBMIT')$b$)<>0
 THEN RAISE EXCEPTION 'M52_FROZEN_PERMISSION_FUNCTION_REQUIRED' USING ERRCODE='23514'; END IF;
 amended:=replace(original,$a$'COD_CASHIER_ASSIGN')$a$,$a$'COD_CASHIER_ASSIGN','DELIVERY_FAILURE_CONFIRM','DELIVERY_HANDBACK_CONFIRM','STATION_HANDBACK_READ','STATION_HANDBACK_CONFIRM')$a$);
 EXECUTE amended;
END $function$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;
REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/failed-delivery-migration/V93__orders_failed_delivery_and_handback.sql
-- Original SHA256: aab7a967114739f28e9c5a7067975f76c97668702b6877776d13506cbec032d6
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

-- Reused reviewed input: app/backend/src/test/resources/reattempt-migration/V94__delivery_reattempt_link.sql
-- Original SHA256: e24e7248f292f3bd604b9e0238a0ea8074ec52caf3447d690c6a63c08107c689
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

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95__station_handback.sql
-- Original SHA256: e70e494dc571ff1d8d12959bd692475e1adfc3f9fbb30c029d810a2a24b5d982
-- BC-077 isolated test location only, after Orders V93 and Dispatch V94.
-- Historical evidence is private. The application cannot write these rows directly.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR to_regclass('orders.handback_request_item') IS NULL
       OR to_regclass('dispatch.delivery_reattempt_link') IS NULL
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- A confirmation binds one immutable V93 designation. It does not move anything.
CREATE TABLE dispatch.handback_courier_confirmation (
    id uuid PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'),
    request_id uuid NOT NULL UNIQUE,
    request_revision bigint NOT NULL CHECK(request_revision=1),
    shipment_id uuid NOT NULL,
    courier_id uuid NOT NULL REFERENCES identity.user_account(id),
    site_id uuid NOT NULL,
    site_version bigint NOT NULL,
    item_count integer NOT NULL CHECK(item_count>0),
    environment text NOT NULL CHECK(environment='TEST'),
    operation_key uuid NOT NULL,
    confirmed_at timestamptz NOT NULL CHECK(isfinite(confirmed_at)),
    UNIQUE(courier_id,site_id,operation_key),
    UNIQUE(id,request_id,shipment_id,courier_id,site_id,site_version),
    FOREIGN KEY(request_id,shipment_id,courier_id)
        REFERENCES orders.handback_request(id,shipment_id,courier_id),
    FOREIGN KEY(site_id,site_version) REFERENCES dispatch.carrier_site_version(site_id,version),
    FOREIGN KEY(courier_id,site_id,operation_key)
        REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);

-- A scan belongs to the receiving clerk. Never persist a raw label or contact data.
CREATE TABLE dispatch.station_handback_scan (
    id uuid PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'),
    confirmation_id uuid NOT NULL,
    request_id uuid NOT NULL,
    shipment_id uuid NOT NULL,
    parcel_id uuid NOT NULL,
    courier_id uuid NOT NULL,
    site_id uuid NOT NULL,
    site_version bigint NOT NULL,
    clerk_id uuid NOT NULL REFERENCES identity.user_account(id) CHECK(clerk_id<>courier_id),
    operation_key uuid NOT NULL,
    label_sha256 text NOT NULL CHECK(label_sha256 ~ '^[0-9a-f]{64}$'),
    scanned_at timestamptz NOT NULL CHECK(isfinite(scanned_at)),
    UNIQUE(clerk_id,site_id,operation_key),
    UNIQUE(confirmation_id,clerk_id,parcel_id),
    UNIQUE(id,confirmation_id,clerk_id,request_id,parcel_id),
    FOREIGN KEY(confirmation_id,request_id,shipment_id,courier_id,site_id,site_version)
        REFERENCES dispatch.handback_courier_confirmation(id,request_id,shipment_id,courier_id,site_id,site_version),
    FOREIGN KEY(request_id,parcel_id) REFERENCES orders.handback_request_item(request_id,parcel_id),
    FOREIGN KEY(clerk_id,site_id,operation_key)
        REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE dispatch.station_handback_receipt (
    id uuid PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'),
    confirmation_id uuid NOT NULL UNIQUE,
    request_id uuid NOT NULL UNIQUE,
    shipment_id uuid NOT NULL,
    courier_id uuid NOT NULL,
    site_id uuid NOT NULL,
    site_version bigint NOT NULL,
    clerk_id uuid NOT NULL REFERENCES identity.user_account(id) CHECK(clerk_id<>courier_id),
    operation_key uuid NOT NULL,
    movement_id uuid NOT NULL UNIQUE REFERENCES dispatch.custody_movement(id) DEFERRABLE INITIALLY DEFERRED,
    confirmed_at timestamptz NOT NULL CHECK(isfinite(confirmed_at)),
    UNIQUE(clerk_id,site_id,operation_key),
    UNIQUE(id,confirmation_id,clerk_id,request_id,movement_id),
    FOREIGN KEY(confirmation_id,request_id,shipment_id,courier_id,site_id,site_version)
        REFERENCES dispatch.handback_courier_confirmation(id,request_id,shipment_id,courier_id,site_id,site_version),
    FOREIGN KEY(clerk_id,site_id,operation_key)
        REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE dispatch.station_handback_item (
    receipt_id uuid NOT NULL,
    confirmation_id uuid NOT NULL,
    request_id uuid NOT NULL,
    clerk_id uuid NOT NULL,
    parcel_id uuid NOT NULL,
    scan_id uuid NOT NULL UNIQUE,
    movement_id uuid NOT NULL,
    previous_version bigint NOT NULL CHECK(previous_version>=2),
    current_version bigint NOT NULL CHECK(current_version=previous_version+1),
    PRIMARY KEY(receipt_id,parcel_id),
    UNIQUE(request_id,parcel_id),
    FOREIGN KEY(receipt_id,confirmation_id,clerk_id,request_id,movement_id)
        REFERENCES dispatch.station_handback_receipt(id,confirmation_id,clerk_id,request_id,movement_id),
    FOREIGN KEY(scan_id,confirmation_id,clerk_id,request_id,parcel_id)
        REFERENCES dispatch.station_handback_scan(id,confirmation_id,clerk_id,request_id,parcel_id),
    FOREIGN KEY(request_id,parcel_id) REFERENCES orders.handback_request_item(request_id,parcel_id),
    FOREIGN KEY(movement_id,parcel_id,current_version)
        REFERENCES dispatch.custody_movement_item(movement_id,parcel_id,current_version)
);

REVOKE ALL ON dispatch.handback_courier_confirmation,dispatch.station_handback_scan,
    dispatch.station_handback_receipt,dispatch.station_handback_item FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER handback_courier_immutable BEFORE UPDATE OR DELETE ON dispatch.handback_courier_confirmation
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER station_handback_scan_immutable BEFORE UPDATE OR DELETE ON dispatch.station_handback_scan
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER station_handback_receipt_immutable BEFORE UPDATE OR DELETE ON dispatch.station_handback_receipt
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER station_handback_item_immutable BEFORE UPDATE OR DELETE ON dispatch.station_handback_item
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_1__station_handback_recovery.sql
-- Original SHA256: 524007d7f71cf949cdb8d2f9e27ba311f2b93c6eaea8ee9c63e7431907b551d7
-- BC-077 isolated TEST only. Do not reapply the earlier V95 storage slice.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR to_regclass('dispatch.station_handback_item') IS NULL
       OR has_table_privilege('${runtimeRole}','dispatch.station_handback_item','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Private admission reused for the command and each subsequent recovery.
-- Take the same Identity and Network locks as V90. No inherited role or site.
CREATE FUNCTION dispatch.handback_admit(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_courier boolean
) RETURNS jsonb LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE
    stamp timestamptz;
    station_version bigint;
    required text[];
    grants jsonb;
    bound boolean;
BEGIN
    IF p_actor IS NULL OR p_session IS NULL OR p_auth IS NULL OR p_auth<1
        OR p_environment IS DISTINCT FROM 'TEST' OR p_site IS NULL OR p_courier IS NULL
        OR current_setting('transaction_isolation')<>'read committed'
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    PERFORM pg_advisory_xact_lock(5279420865908921433);
    IF p_courier THEN
        bound:=identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment);
        required:=ARRAY['SITE_READ','DELIVERY_HANDBACK_CONFIRM'];
    ELSE
        bound:=identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment);
        required:=ARRAY['SITE_READ','STATION_HANDBACK_READ','STATION_HANDBACK_CONFIRM'];
    END IF;
    IF bound IS NOT TRUE THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501'; END IF;
    PERFORM pg_advisory_xact_lock_shared(730021,1);
    stamp:=clock_timestamp();
    SELECT v.version INTO station_version
      FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
     WHERE s.id=p_site AND s.type='STATION' AND v.environment=p_environment AND v.state='ACTIVE'
       AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
       AND (v.effective_to IS NULL OR v.effective_to>stamp)
       AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                      WHERE x.site_id=p_site AND x.effective_from<=stamp);
    SELECT jsonb_agg(jsonb_build_array(g.permission,g.id,g.version) ORDER BY g.permission) INTO grants
      FROM dispatch.operational_site_assignment g
     WHERE g.account_id=p_actor AND g.site_id=p_site AND g.permission=ANY(required)
       AND g.state='ACTIVE' AND isfinite(g.effective_from) AND isfinite(g.effective_to)
       AND g.effective_from<=stamp AND g.effective_to>stamp;
    IF station_version IS NULL OR jsonb_array_length(grants) IS DISTINCT FROM cardinality(required)
       OR (CASE WHEN p_courier THEN identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment)
                ELSE identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) END) IS NOT TRUE
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN jsonb_build_object('stationVersion',station_version,'grants',grants);
END $$;
REVOKE ALL ON FUNCTION dispatch.handback_admit(uuid,uuid,bigint,text,uuid,boolean)
    FROM PUBLIC,"${runtimeRole}";

-- Reconstruct the complete immutable V93 decision. No proof, contact or label data.
-- The attempt carries the effective assignment, the source carries the original movement.
CREATE FUNCTION dispatch.handback_designation(p_request uuid, p_site uuid, p_version bigint, p_courier uuid)
RETURNS jsonb LANGUAGE sql SET search_path=pg_catalog AS $$
    SELECT jsonb_build_object('request',r.id,'requestVersion',r.revision,'stationVersion',r.station_version,
            'shipment',r.shipment_id,'courier',r.courier_id,'confirmed',true,'items',x.items)
    FROM orders.handback_request r
    CROSS JOIN LATERAL (
        SELECT jsonb_agg(jsonb_build_object('parcel',i.parcel_id,'assignment',a.assignment_id,
                   'assignmentVersion',a.assignment_version,'movement',s.movement_id,
                   'custodyVersion',s.custody_version,'attempt',a.id,'attemptVersion',1,
                   'history',s.id,'historyVersion',d.revision) ORDER BY i.parcel_id) AS items,
               count(*) AS total
          FROM orders.handback_request_item i
          JOIN orders.failed_delivery_source s ON (s.id,s.shipment_id,s.parcel_id,s.courier_id)
               =(i.source_id,i.shipment_id,i.parcel_id,i.courier_id)
          JOIN orders.failed_delivery_attempt a ON (a.id,a.source_id,a.shipment_id,a.parcel_id,a.courier_id)
               =(i.attempt_id,s.id,i.shipment_id,i.parcel_id,i.courier_id)
          JOIN orders.failed_delivery_disposition d ON (d.attempt_id,d.source_id,d.request_id,d.attempt_history)
               =(a.id,s.id,r.id,a.history_version)
         WHERE (i.request_id,i.shipment_id,i.courier_id)=(r.id,r.shipment_id,r.courier_id)
           AND d.kind='HANDBACK' AND d.revision=a.history_version+1
           AND s.environment='TEST' AND s.policy_reference='CUR-07' AND s.policy_version='2026-12-15'
           AND i.xmin<>pg_current_xact_id()::xid AND d.xmin<>pg_current_xact_id()::xid
    ) x
    WHERE (r.id,r.revision,r.station_id,r.station_version,r.courier_id)=(p_request,1,p_site,p_version,p_courier)
      AND r.xmin<>pg_current_xact_id()::xid AND r.item_count=x.total AND x.total>0
      AND x.total=(SELECT count(*) FROM orders.handback_request_item item WHERE item.request_id=r.id)
$$;
REVOKE ALL ON FUNCTION dispatch.handback_designation(uuid,uuid,bigint,uuid)
    FROM PUBLIC,"${runtimeRole}";

-- Only the original caller may inspect the receipt. A Courier can also compare the
-- row just inserted in the same transaction. No external publication until commit.

CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    original dispatch.station_command_receipt;
    command_name text;
    command_key uuid;
    command jsonb;
    courier boolean;
    evidence_id uuid;
    designated uuid;
    expected jsonb;
BEGIN
    command_name:=CASE p_mode WHEN 'COURIER_RECEIPT' THEN 'HANDBACK_COURIER_CONFIRM'
        WHEN 'SCAN_RECEIPT' THEN 'HANDBACK_SCAN' WHEN 'STATION_RECEIPT' THEN 'HANDBACK_CONFIRM' END;
    courier:=p_mode='COURIER_RECEIPT';
    IF command_name IS NULL THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,courier);
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object'
       OR jsonb_typeof(p_input->'command') IS DISTINCT FROM 'object'
       OR jsonb_typeof(p_input->'key') IS DISTINCT FROM 'string'
       OR (p_input - 'command' - 'key')<>'{}'::jsonb
       OR octet_length(p_input::text)>65536
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    BEGIN
        command_key:=(p_input->>'key')::uuid;
    EXCEPTION WHEN invalid_text_representation THEN
        RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
    END;
    IF command_key='00000000-0000-0000-0000-000000000000' OR command_key::text<>p_input->>'key'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    command:=p_input->'command';
    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.station_command_receipt/v1:'||
        p_actor::text||':'||p_site::text||':'||command_key::text,0));
    IF courier THEN
        BEGIN
            designated:=(command->>'request')::uuid;
        EXCEPTION WHEN invalid_text_representation THEN
            RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
        END;
        IF designated IS NULL OR designated::text<>command->>'request'
            OR designated='00000000-0000-0000-0000-000000000000'
        THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
        PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.handback_request/v1:'||designated::text,0));
        expected:=dispatch.handback_designation(designated,p_site,(admission->>'stationVersion')::bigint,p_actor);
        IF expected IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514'; END IF;
        IF expected IS DISTINCT FROM command THEN
            RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';
        END IF;
        -- Never deduce unused from the absence of an inner join. Inspect the independent
        -- receipt, audit, unique request and actor/site/key under both transaction locks.
        IF NOT EXISTS(SELECT FROM dispatch.station_command_receipt r
                       WHERE (r.actor_id,r.site_id,r.operation_key)=(p_actor,p_site,command_key))
           AND NOT EXISTS(SELECT FROM dispatch.station_command_audit a
                       WHERE (a.actor_id,a.site_id,a.operation_key)=(p_actor,p_site,command_key))
           AND NOT EXISTS(SELECT FROM dispatch.handback_courier_confirmation c
                       WHERE c.request_id=designated OR
                       (c.courier_id,c.site_id,c.operation_key)=(p_actor,p_site,command_key))
        THEN
            IF admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,true)
            THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
            RETURN jsonb_build_object('state','VERIFIED_UNUSED','observedAt',transaction_timestamp());
        END IF;
        IF EXISTS(SELECT FROM dispatch.handback_courier_confirmation c
                   WHERE (c.request_id=designated AND
                           (c.courier_id,c.site_id,c.operation_key)<>(p_actor,p_site,command_key))
                      OR ((c.courier_id,c.site_id,c.operation_key)=(p_actor,p_site,command_key)
                          AND c.request_id<>designated))
           OR EXISTS(SELECT FROM dispatch.station_command_receipt r
                   WHERE (r.actor_id,r.site_id,r.operation_key)=(p_actor,p_site,command_key)
                     AND (r.operation,r.target_id) IS DISTINCT FROM (command_name,designated))
        THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
    END IF;

    SELECT r.* INTO original FROM dispatch.station_command_receipt r
      JOIN dispatch.station_command_audit a ON a.id=r.audit_id
       AND (a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,
            a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at)
         =(r.actor_id,r.site_id,r.operation_key,r.session_id,r.security_version,r.request_id,
            r.operation,r.target_id,r.result_version,r.input_digest,r.created_at)
     WHERE r.actor_id=p_actor AND r.site_id=p_site AND r.operation_key=command_key
       AND r.operation=command_name AND r.environment=p_environment
       AND r.permission=CASE WHEN courier THEN 'DELIVERY_HANDBACK_CONFIRM' ELSE 'STATION_HANDBACK_CONFIRM' END
       AND (courier OR r.xmin<>pg_current_xact_id()::xid);
    IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514'; END IF;
    IF original.facts->'command' IS DISTINCT FROM command
       OR original.input_digest IS DISTINCT FROM sha256(convert_to(jsonb_build_array(
            'STATION_HANDBACK_1',p_actor,p_site,p_environment,command_name,command)::text,'UTF8'))
    THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
    IF original.facts->'admission'->'stationVersion' IS DISTINCT FROM admission->'stationVersion'
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;

    IF courier THEN
        SELECT c.id INTO evidence_id FROM dispatch.handback_courier_confirmation c
        WHERE c.request_id=designated AND c.site_version=(admission->>'stationVersion')::bigint
          AND c.shipment_id=(expected->>'shipment')::uuid AND c.item_count=jsonb_array_length(expected->'items')
          AND c.request_revision=1 AND c.environment=p_environment
          AND c.confirmed_at=(original.result->>'confirmedAt')::timestamptz
          AND (c.courier_id,c.site_id,c.operation_key,c.request_id,c.confirmed_at)
            =(p_actor,p_site,command_key,original.target_id,original.created_at);
    ELSIF p_mode='SCAN_RECEIPT' THEN
        SELECT s.id INTO evidence_id FROM dispatch.station_handback_scan s
        WHERE (s.clerk_id,s.site_id,s.operation_key,s.request_id,s.scanned_at)
            =(p_actor,p_site,command_key,original.target_id,original.created_at);
    ELSE
        SELECT r.id INTO evidence_id FROM dispatch.station_handback_receipt r
          JOIN dispatch.handback_courier_confirmation c ON c.id=r.confirmation_id
          JOIN dispatch.custody_movement m ON m.id=r.movement_id
         WHERE (r.clerk_id,r.site_id,r.operation_key,r.request_id,r.confirmed_at)
             =(p_actor,p_site,command_key,original.target_id,original.created_at)
           AND m.driver_id=r.courier_id AND m.environment=p_environment
           AND m.movement_kind='STATION_HANDBACK' AND m.occurred_at=r.confirmed_at
           AND c.item_count=(SELECT count(*) FROM dispatch.station_handback_item i WHERE i.receipt_id=r.id)
           AND c.item_count=(SELECT count(*) FROM dispatch.custody_movement_item i WHERE i.movement_id=m.id);
    END IF;
    IF evidence_id IS NULL OR original.result->>'id' IS DISTINCT FROM evidence_id::text
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    IF admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,courier)
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    IF courier THEN RETURN jsonb_build_object('state','RECORDED','result',original.result); END IF;
    RETURN original.result;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_2__courier_handback_command.sql
-- Original SHA256: 51fcfc6c3779f03466cb63d3ba6e4fa42134f27a210a153253e26a3140b5c5be
-- BC-077 isolated TEST. V93 names the exact failed subset, V94 may have replaced
-- the assignment without changing the original Release or the physical holder.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)','EXECUTE')
       OR has_function_privilege('${runtimeRole}',
          'dispatch.handback_designation(uuid,uuid,bigint,uuid)','EXECUTE')
       OR NOT EXISTS (SELECT FROM pg_trigger WHERE tgrelid='dispatch.station_command_receipt'::regclass
           AND tgname='station_command_completion' AND tgdeferrable AND tginitdeferred AND tgqual IS NULL
           AND tgfoid='dispatch.check_station_command_completion()'::regprocedure)
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Private predicate. Never invoked by historical recovery. The existing Orders
-- callbacks still independently witness the exact release, restrictions and failure.
CREATE FUNCTION dispatch.require_handback_possession(p_request uuid,p_site uuid,p_courier uuid,p_stamp timestamptz)
RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE parcels uuid[]; item uuid; shipment uuid; owner_kind text; matched integer;
BEGIN
    SELECT array_agg(i.parcel_id ORDER BY i.parcel_id),r.shipment_id,s.owner_type
      INTO parcels,shipment,owner_kind
      FROM orders.handback_request r
      JOIN orders.handback_request_item i ON i.request_id=r.id
      JOIN orders.pilot_shipment s ON s.id=r.shipment_id AND s.booking_state='CONFIRMED'
     WHERE r.id=p_request AND r.courier_id=p_courier AND r.station_id=p_site AND r.created_at<=p_stamp
     GROUP BY r.shipment_id,s.owner_type,r.item_count HAVING count(*)=r.item_count;
    IF parcels IS NULL OR owner_kind IS NULL OR owner_kind NOT IN ('PERSONAL','BUSINESS')
       OR p_stamp IS NULL OR NOT isfinite(p_stamp)
    THEN RAISE EXCEPTION 'HANDBACK_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    IF owner_kind='BUSINESS' AND NOT EXISTS (
        SELECT FROM orders.pilot_shipment s
        JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.organization_id=s.organization_id
        JOIN orders.organization_booking_receipt b ON b.target_id=s.id AND b.quote_id=q.id
          AND b.organization_id=s.organization_id
        WHERE s.id=shipment AND q.owner_type='BUSINESS' AND q.consumed_by=s.id AND q.consumed_at IS NOT NULL
          AND q.cod_selection IS NULL AND NOT (s.quote_snapshot ? 'codSelection')
    ) OR EXISTS(SELECT FROM finance.cod_obligation f WHERE f.shipment_id=shipment)
    THEN RAISE EXCEPTION 'HANDBACK_NON_COD_REQUIRED' USING ERRCODE='23514'; END IF;

    FOREACH item IN ARRAY parcels LOOP
        PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||item::text,0));
    END LOOP;
    FOREACH item IN ARRAY parcels LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||item::text,0));
    END LOOP;
    FOREACH item IN ARRAY parcels LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment_revision/v1:'||item::text,0));
        PERFORM 1 FROM dispatch.pilot_custody h WHERE h.parcel_id=item FOR UPDATE;
    END LOOP;

    SELECT count(*) INTO matched
      FROM orders.handback_request_item i
      JOIN orders.failed_delivery_source f ON f.id=i.source_id AND f.environment='TEST'
      JOIN orders.failed_delivery_attempt a ON a.id=i.attempt_id AND a.source_id=f.id
        AND a.courier_confirmed AND a.failed_at<=p_stamp
      JOIN orders.failed_delivery_disposition d ON d.attempt_id=a.id AND d.request_id=i.request_id
        AND d.kind='HANDBACK' AND d.decided_at<=p_stamp
      JOIN orders.terminal_delivery_revision t ON t.parcel_id=i.parcel_id AND t.shipment_id=i.shipment_id
        AND t.revision=1 AND t.observation='NONE'
      JOIN orders.terminal_delivery_source ts ON ts.reference=t.source_reference AND ts.environment='TEST'
        AND ts.schema_version='TERMINAL_DELIVERY_SOURCE_1' AND ts.revision=1
        AND ts.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND ts.policy_version='1'
      JOIN LATERAL (SELECT rr.* FROM orders.delivery_restriction_revision rr
          WHERE rr.parcel_id=i.parcel_id AND rr.shipment_id=i.shipment_id
          ORDER BY rr.revision DESC LIMIT 1) restriction ON true
      JOIN dispatch.delivery_assignment_revision ar ON ar.parcel_id=i.parcel_id AND ar.shipment_id=i.shipment_id
        AND ar.assignment_id=a.assignment_id AND ar.assignment_version=a.assignment_version AND ar.observation='ACTIVE'
        AND ar.revision=(SELECT max(x.revision) FROM dispatch.delivery_assignment_revision x WHERE x.parcel_id=i.parcel_id)
      JOIN dispatch.delivery_assignment_source src ON src.reference=ar.source_reference AND src.environment='TEST'
        AND src.schema_version='DELIVERY_ASSIGNMENT_SOURCE_1' AND src.revision=1
        AND src.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND src.policy_version='1'
      JOIN dispatch.delivery_assignment active ON active.id=a.assignment_id AND active.version=a.assignment_version
        AND active.environment='TEST' AND active.state='ASSIGNED' AND active.site_id=p_site AND active.courier_id=p_courier
      JOIN dispatch.delivery_assignment original ON original.id=f.assignment_id AND original.version=f.assignment_version
        AND original.environment='TEST' AND original.state='ASSIGNED' AND original.site_id=p_site AND original.courier_id=p_courier
      JOIN dispatch.delivery_assignment_item load ON load.assignment_id=original.id AND load.assignment_version=original.version
        AND load.parcel_id=i.parcel_id AND load.shipment_id=i.shipment_id
      JOIN dispatch.custody_movement m ON m.id=f.movement_id AND m.delivery_assignment_id=original.id
        AND m.delivery_assignment_version=original.version AND m.movement_kind='STATION_DELIVERY_RELEASE'
        AND m.origin_site_id=p_site AND m.driver_id=p_courier AND m.environment='TEST' AND m.occurred_at<=a.failed_at
      JOIN dispatch.custody_movement_item moved ON moved.movement_id=m.id AND moved.parcel_id=i.parcel_id
        AND moved.shipment_id=i.shipment_id AND moved.previous_version=load.custody_version
        AND moved.current_version=load.custody_version+1 AND moved.current_version=f.custody_version
      JOIN dispatch.pilot_custody held ON held.parcel_id=i.parcel_id AND held.shipment_id=i.shipment_id
        AND held.current_movement_id=m.id AND held.custody_version=moved.current_version
        AND held.current_holder_kind='COURIER' AND held.current_courier_id=p_courier AND held.current_site_code IS NULL
      JOIN dispatch.delivery_release_confirmation o ON o.id=m.release_ops_confirmation_id AND o.side='OPS'
        AND o.assignment_id=original.id AND o.assignment_version=original.version AND o.operation_key=f.release_operation_id
      JOIN dispatch.delivery_release_confirmation c ON c.id=m.release_courier_confirmation_id AND c.side='COURIER'
        AND c.assignment_id=original.id AND c.assignment_version=original.version AND c.actor_id=p_courier
      JOIN dispatch.station_command_receipt r ON r.actor_id=o.actor_id AND r.site_id=p_site
        AND r.operation_key=o.operation_key AND r.operation='RELEASE_OPS_CONFIRM'
        AND r.target_id=original.id AND r.result_version=original.version AND (r.facts->>'movementId')::uuid=m.id
     WHERE i.request_id=p_request AND i.courier_id=p_courier AND i.shipment_id=shipment
       AND restriction.policy_reference='M3-OPS09A-LOCAL-20261204' AND restriction.policy_version='1'
       AND restriction.restriction_disposition='CLEAR' AND restriction.hold_disposition='CLEAR'
       AND restriction.cancellation_disposition='CLEAR' AND restriction.return_disposition='CLEAR'
       AND NOT EXISTS(SELECT FROM orders.terminal_delivery_revision x WHERE x.parcel_id=i.parcel_id AND x.revision<>1)
       AND NOT EXISTS(SELECT FROM orders.delivery_pod_evidence x WHERE x.parcel_id=i.parcel_id)
       AND NOT EXISTS(SELECT FROM orders.delivery_attempt x WHERE x.parcel_id=i.parcel_id)
       AND NOT EXISTS(SELECT FROM dispatch.delivery_assignment x
                       WHERE (x.id=active.id AND x.version>active.version) OR (x.id=original.id AND x.version>original.version))
       AND ((a.attempt_number=1 AND active.id=original.id AND active.version=original.version)
         OR (a.attempt_number=2 AND EXISTS(
             SELECT FROM dispatch.delivery_reattempt_link link
             JOIN orders.failed_delivery_attempt first_failure ON first_failure.id=link.attempt_id
               AND first_failure.attempt_number=1 AND first_failure.source_id=f.id
             JOIN orders.failed_delivery_disposition approval ON approval.id=link.decision_id
               AND approval.attempt_id=first_failure.id AND approval.kind='REATTEMPT_APPROVED'
             WHERE link.assignment_id=active.id AND link.assignment_version=active.version
               AND link.original_id=original.id AND link.original_version=original.version
               AND link.source_id=f.id AND link.parcel_id=i.parcel_id AND link.shipment_id=i.shipment_id
               AND link.movement_id=m.id AND link.custody_version=f.custody_version
               AND link.release_operation_id=f.release_operation_id)));
    IF matched<>cardinality(parcels)
    THEN RAISE EXCEPTION 'HANDBACK_POSSESSION_REQUIRED' USING ERRCODE='23514'; END IF;
END $$;
REVOKE ALL ON FUNCTION dispatch.require_handback_possession(uuid,uuid,uuid,timestamptz)
    FROM PUBLIC,"${runtimeRole}";

-- The existing V90 definitions are preserved for every other operation.
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM',
 'TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM',
 'RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM',
 'LINEHAUL_INCIDENT_REPORT','LINEHAUL_INCIDENT_HANDLE','LINEHAUL_REROUTE_APPROVE',
 'PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM','HANDBACK_COURIER_CONFIRM'));

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER',
 'LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM',
 'LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_CONFIRM',
 'DELIVERY_HANDBACK_CONFIRM'));

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_operation_permission;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_operation_permission CHECK(
 (operation='SORT_CONFIRM' AND permission='STATION_SORT_WRITE') OR
 (operation IN('MANIFEST_CREATE','MANIFEST_REPLACE') AND permission='STATION_MANIFEST_WRITE') OR
 (operation='MANIFEST_SEAL' AND permission='STATION_MANIFEST_SEAL') OR
 (operation IN('TRIP_CREATE','TRIP_REASSIGN') AND permission='TRANSFER_PREPARE') OR
 (operation IN('HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM') AND permission='TRANSFER_HANDOVER') OR
 (operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM') AND permission='LINEHAUL_HANDOVER') OR
 (operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') AND permission='LINEHAUL_TRANSPORT') OR
 (operation IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') AND permission='RECEIVING_CONFIRM') OR
 (operation IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM') AND permission='DELIVERY_RELEASE') OR
 (operation IN('RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') AND permission='DELIVERY_LOAD_CONFIRM') OR
 (operation='LINEHAUL_INCIDENT_REPORT' AND permission='LINEHAUL_INCIDENT_REPORT') OR
 (operation='LINEHAUL_INCIDENT_HANDLE' AND permission='TRANSFER_INCIDENT_HANDLE') OR
 (operation='LINEHAUL_REROUTE_APPROVE' AND permission='TRANSFER_REROUTE') OR
 (operation IN('PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM') AND permission='PICKUP_RECEIVING_CONFIRM') OR
 (operation='HANDBACK_COURIER_CONFIRM' AND permission='DELIVERY_HANDBACK_CONFIRM'));

CREATE FUNCTION dispatch.check_courier_handback_commit() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE recovered jsonb;
BEGIN
    PERFORM dispatch.require_handback_possession(NEW.target_id,NEW.site_id,NEW.actor_id,NEW.created_at);
    recovered:=dispatch.station_handback_read(NEW.actor_id,NEW.session_id,NEW.security_version,
        NEW.environment,NEW.site_id,'COURIER_RECEIPT',
        jsonb_build_object('key',NEW.operation_key,'command',NEW.facts->'command'));
    IF recovered IS DISTINCT FROM jsonb_build_object('state','RECORDED','result',NEW.result)
       OR NEW.result_version<>1 OR NEW.created_at<>transaction_timestamp()
       OR NEW.facts->'admission' IS DISTINCT FROM dispatch.handback_admit(
          NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,NEW.site_id,true)
       OR NOT EXISTS(SELECT FROM dispatch.handback_courier_confirmation c WHERE c.request_id=NEW.target_id
                     AND c.xmin=pg_current_xact_id()::xid AND c.id=(NEW.result->>'id')::uuid)
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.check_courier_handback_commit() FROM PUBLIC,"${runtimeRole}";

DROP TRIGGER station_command_completion ON dispatch.station_command_receipt;
CREATE CONSTRAINT TRIGGER station_command_completion AFTER INSERT ON dispatch.station_command_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.operation<>'HANDBACK_COURIER_CONFIRM')
 EXECUTE FUNCTION dispatch.check_station_command_completion();
CREATE CONSTRAINT TRIGGER courier_handback_completion AFTER INSERT ON dispatch.station_command_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.operation='HANDBACK_COURIER_CONFIRM')
 EXECUTE FUNCTION dispatch.check_courier_handback_commit();

-- Only the Courier arm is admitted in this increment. Scans and Station
-- confirmation remain closed. The holder is untouched.
CREATE FUNCTION dispatch.station_handback_command(p_actor uuid,p_session uuid,p_auth bigint,p_correlation uuid,
    p_environment text,p_site uuid,p_key uuid,p_operation text,p_command jsonb)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    selection jsonb;
    checked jsonb;
    admission jsonb;
    request_id uuid;
    confirmation uuid:=gen_random_uuid();
    audit uuid:=gen_random_uuid();
    stamp timestamptz:=transaction_timestamp();
    result jsonb;
    digest bytea;
BEGIN
    IF p_operation IS DISTINCT FROM 'HANDBACK_COURIER_CONFIRM' OR p_correlation IS NULL
       OR p_correlation='00000000-0000-0000-0000-000000000000'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    selection:=jsonb_build_object('key',p_key,'command',p_command);
    checked:=dispatch.station_handback_read(p_actor,p_session,p_auth,p_environment,p_site,'COURIER_RECEIPT',selection);
    IF checked->>'state'='RECORDED' THEN
        RETURN jsonb_build_object('replayed',true,'entry',checked->'result');
    END IF;
    IF checked->>'state' IS DISTINCT FROM 'VERIFIED_UNUSED'
       OR (checked->>'observedAt')::timestamptz IS DISTINCT FROM stamp
    THEN RAISE EXCEPTION 'HANDBACK_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    request_id:=(p_command->>'request')::uuid;
    PERFORM dispatch.require_handback_possession(request_id,p_site,p_actor,stamp);
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,true);
    IF admission->'stationVersion' IS DISTINCT FROM p_command->'stationVersion'
    THEN RAISE EXCEPTION 'HANDBACK_STATION_CHANGED' USING ERRCODE='23514'; END IF;
    result:=jsonb_build_object('id',confirmation,'confirmedAt',stamp);
    digest:=sha256(convert_to(jsonb_build_array(
         'STATION_HANDBACK_1',p_actor,p_site,p_environment,p_operation,p_command)::text,'UTF8'));
    INSERT INTO dispatch.handback_courier_confirmation(id,request_id,request_revision,shipment_id,courier_id,
        site_id,site_version,item_count,environment,operation_key,confirmed_at)
    VALUES(confirmation,request_id,1,(p_command->>'shipment')::uuid,p_actor,p_site,
        (p_command->>'stationVersion')::bigint,jsonb_array_length(p_command->'items'),p_environment,p_key,stamp);
    INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_correlation,
        p_environment,p_operation,'DELIVERY_HANDBACK_CONFIRM',digest,request_id,1,result,
        jsonb_build_object('command',p_command,'admission',admission),audit,stamp);
    INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,p_site,p_key,p_session,p_auth,p_correlation,
        p_operation,request_id,1,digest,stamp);
    checked:=dispatch.station_handback_read(p_actor,p_session,p_auth,p_environment,p_site,'COURIER_RECEIPT',selection);
    IF checked IS DISTINCT FROM jsonb_build_object('state','RECORDED','result',result)
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN jsonb_build_object('replayed',false,'entry',result);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_3__handback_stored_confirmation.sql
-- Original SHA256: 8e4a9433aab87076c490e01d1bd8668a05200c5d2e3fb7180247f0bced5bdd08
-- Joined TEST only. Preserve the exact response used by V95.2 at commit.
-- The optional stored projection is internal to Courier recovery on the same key.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_checked_receipt;
REVOKE ALL ON FUNCTION dispatch.handback_checked_receipt(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE checked jsonb; stored jsonb;
BEGIN
    IF p_mode IS DISTINCT FROM 'COURIER_RECEIPT' OR NOT (p_input ? 'stored') THEN
        RETURN dispatch.handback_checked_receipt(p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR p_input->'stored' IS DISTINCT FROM 'true'::jsonb
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    checked:=dispatch.handback_checked_receipt(p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input-'stored');
    IF checked->>'state'='VERIFIED_UNUSED' THEN RETURN checked; END IF;
    IF checked->>'state' IS DISTINCT FROM 'RECORDED'
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;

    -- The locked V95.1 comparison already checked the whole V93 subset, audit,
    -- original key and receipt. Do not echo any command fields as stored facts.
    SELECT jsonb_build_object('id',c.id,'request',c.request_id,'requestVersion',c.request_revision,
            'shipment',c.shipment_id,'courier',c.courier_id,'station',c.site_id,'stationVersion',c.site_version,
            'itemCount',c.item_count,'environment',c.environment,'key',c.operation_key,'confirmedAt',c.confirmed_at)
      INTO stored FROM dispatch.handback_courier_confirmation c
     WHERE c.id=(checked#>>'{result,id}')::uuid AND c.site_id=p_site AND c.courier_id=p_actor
       AND c.environment=p_environment AND c.operation_key=(p_input->>'key')::uuid;
    IF stored IS NULL THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN checked||jsonb_build_object('stored',stored);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_4__handback_receipt_non_cod.sql
-- Original SHA256: e39b3a18877924d24dd77ed958d6dea476799c9c0984b21ebee555395e102226
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

CREATE OR REPLACE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE checked jsonb; stored jsonb;
BEGIN
    IF p_mode IS DISTINCT FROM 'COURIER_RECEIPT' OR NOT (p_input ? 'stored') THEN
        RETURN dispatch.handback_checked_receipt(p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR p_input->'stored' IS DISTINCT FROM 'true'::jsonb
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    checked:=dispatch.handback_checked_receipt(p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input-'stored');
    IF checked->>'state'='VERIFIED_UNUSED' THEN RETURN checked; END IF;
    IF checked->>'state' IS DISTINCT FROM 'RECORDED'
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;

    -- The locked V95.1 comparison already checked the whole V93 subset, audit,
    -- original key and receipt. Do not echo any command fields as stored facts.
    SELECT jsonb_build_object('id',c.id,'request',c.request_id,'requestVersion',c.request_revision,
            'shipment',c.shipment_id,'courier',c.courier_id,'station',c.site_id,'stationVersion',c.site_version,
            'itemCount',c.item_count,'environment',c.environment,'key',c.operation_key,'confirmedAt',c.confirmed_at)
      INTO stored FROM dispatch.handback_courier_confirmation c
     WHERE c.id=(checked#>>'{result,id}')::uuid AND c.site_id=p_site AND c.courier_id=p_actor
       AND c.environment=p_environment AND c.operation_key=(p_input->>'key')::uuid;
    IF stored IS NULL THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    -- Independent V91 proof for receipt recovery. Neither possession nor the
    -- current delivery/disposition state is a prerequisite for a historical read.
    IF NOT EXISTS (
        SELECT FROM orders.pilot_shipment s
        JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.owner_type=s.owner_type
          AND q.consumed_by=s.id AND q.consumed_at IS NOT NULL AND q.cod_selection IS NULL
        WHERE s.id=(stored->>'shipment')::uuid AND NOT (s.quote_snapshot ? 'codSelection')
          AND NOT EXISTS(SELECT FROM finance.cod_obligation o WHERE o.shipment_id=s.id)
          AND ((s.owner_type='PERSONAL' AND s.owner_id=q.owner_id)
            OR (s.owner_type='BUSINESS' AND s.organization_id=q.organization_id AND EXISTS(
                SELECT FROM orders.organization_booking_receipt b WHERE b.target_id=s.id
                  AND b.quote_id=q.id AND b.organization_id=s.organization_id)))
    ) THEN RAISE EXCEPTION 'HANDBACK_NON_COD_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN checked||jsonb_build_object('stored',stored,'verifiedNonCod',true);
END $$;
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_5__station_handback_scan.sql
-- Original SHA256: 3cb42f5a26947342284d22b279b2eba9961475f2e399b666e513ea8dae007164
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- TEST only. Scan admission must reuse the saved confirmation, never its current holder as proof.
-- Keep both external signatures. Separate private implementations have no Runtime privileges.
ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_original_read;
REVOKE ALL ON FUNCTION dispatch.handback_original_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
ALTER FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    RENAME TO handback_courier_command;
REVOKE ALL ON FUNCTION dispatch.handback_courier_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    command jsonb;
    operation_id uuid;
    expected jsonb;
    confirmation dispatch.handback_courier_confirmation;
    parcel uuid;
    receipt dispatch.station_command_receipt;
    original dispatch.station_handback_scan;
    result jsonb;
BEGIN
    IF p_mode IS DISTINCT FROM 'SCAN_RECEIPT' THEN
        RETURN dispatch.handback_original_read(p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false);
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR octet_length(p_input::text)>8192
       OR jsonb_typeof(p_input->'command') IS DISTINCT FROM 'object'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    command:=p_input->'command';
    operation_id:=(p_input->>'key')::uuid;
    parcel:=(command->>'parcel')::uuid;
    IF operation_id IS NULL OR operation_id='00000000-0000-0000-0000-000000000000' OR parcel IS NULL
       OR p_input IS DISTINCT FROM jsonb_build_object('key',operation_id,'command',command)
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.station_command_receipt/v1:'||
        p_actor::text||':'||p_site::text||':'||operation_id::text,0));
    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.handback_request/v1:'||
        (command->>'request')::uuid::text,0));
    SELECT c.* INTO confirmation FROM dispatch.handback_courier_confirmation c
      WHERE c.id=(command->>'confirmation')::uuid AND c.request_id=(command->>'request')::uuid
        AND c.courier_id<>p_actor AND c.site_id=p_site AND c.environment=p_environment
        AND c.site_version=(admission->>'stationVersion')::bigint
        AND c.xmin<>pg_current_xact_id()::xid AND c.confirmed_at<=transaction_timestamp();
    IF NOT FOUND THEN RAISE EXCEPTION 'HANDBACK_CONFIRMATION_REQUIRED' USING ERRCODE='23514'; END IF;
    expected:=dispatch.handback_designation(confirmation.request_id,p_site,confirmation.site_version,confirmation.courier_id);
    IF expected IS NULL OR jsonb_array_length(expected->'items')<>confirmation.item_count
       OR expected->>'shipment'<>confirmation.shipment_id::text
       OR NOT EXISTS (SELECT FROM jsonb_array_elements(expected->'items') x WHERE x->>'parcel'=parcel::text)
       OR command IS DISTINCT FROM jsonb_build_object('confirmation',confirmation.id,'request',confirmation.request_id,
            'requestVersion',confirmation.request_revision,'stationVersion',confirmation.site_version,
            'shipment',confirmation.shipment_id,'parcel',parcel,
            'labelSha256',encode(sha256(convert_to('AP-P-'||replace(parcel::text,'-',''),'UTF8')),'hex'))
    THEN RAISE EXCEPTION 'HANDBACK_SCAN_MISMATCH' USING ERRCODE='23514'; END IF;

    SELECT r.* INTO receipt FROM dispatch.station_command_receipt r
     WHERE (r.actor_id,r.site_id,r.operation_key)=(p_actor,p_site,operation_id);
    IF NOT FOUND THEN
        IF EXISTS(SELECT FROM dispatch.station_command_audit a
                  WHERE (a.actor_id,a.site_id,a.operation_key)=(p_actor,p_site,operation_id))
           OR EXISTS(SELECT FROM dispatch.station_handback_scan s WHERE s.clerk_id=p_actor
               AND ((s.site_id=p_site AND s.operation_key=operation_id)
                    OR (s.confirmation_id=confirmation.id AND s.parcel_id=parcel)))
           OR EXISTS(SELECT FROM dispatch.station_handback_receipt r WHERE r.request_id=confirmation.request_id)
        THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
        result:=jsonb_build_object('state','VERIFIED_UNUSED','observedAt',transaction_timestamp());
    ELSE
        IF receipt.operation<>'HANDBACK_SCAN' OR receipt.target_id<>confirmation.request_id
           OR receipt.permission<>'STATION_HANDBACK_CONFIRM' OR receipt.environment<>p_environment
           OR receipt.facts->'command' IS DISTINCT FROM command
           OR receipt.facts->'admission'->'stationVersion' IS DISTINCT FROM admission->'stationVersion'
           OR receipt.input_digest IS DISTINCT FROM sha256(convert_to(jsonb_build_array(
                  'STATION_HANDBACK_1',p_actor,p_site,p_environment,'HANDBACK_SCAN',command)::text,'UTF8'))
        THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
        SELECT s.* INTO original FROM dispatch.station_handback_scan s
          JOIN dispatch.station_command_audit a ON a.id=receipt.audit_id
            AND (a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,
                 a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at)
              =(p_actor,p_site,operation_id,receipt.session_id,receipt.security_version,receipt.request_id,
                receipt.operation,receipt.target_id,receipt.result_version,receipt.input_digest,receipt.created_at)
         WHERE s.clerk_id=p_actor AND s.site_id=p_site AND s.operation_key=operation_id
           AND s.confirmation_id=confirmation.id AND s.parcel_id=parcel AND s.scanned_at=receipt.created_at
           AND s.label_sha256=command->>'labelSha256';
        IF NOT FOUND OR receipt.result->>'id' IS DISTINCT FROM original.id::text
           OR (receipt.result->>'scannedAt')::timestamptz IS DISTINCT FROM original.scanned_at
           OR (receipt.result-'id'-'scannedAt') IS DISTINCT FROM '{}'::jsonb
        THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
        result:=jsonb_build_object('state','RECORDED','result',receipt.result);
    END IF;
    IF admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false)
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN result;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM',
 'TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM',
 'RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM',
 'LINEHAUL_INCIDENT_REPORT','LINEHAUL_INCIDENT_HANDLE','LINEHAUL_REROUTE_APPROVE',
 'PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM','HANDBACK_COURIER_CONFIRM','HANDBACK_SCAN'));

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER',
 'LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM',
 'LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_CONFIRM',
 'DELIVERY_HANDBACK_CONFIRM','STATION_HANDBACK_CONFIRM'));

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_operation_permission;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_operation_permission CHECK(
 (operation='SORT_CONFIRM' AND permission='STATION_SORT_WRITE') OR
 (operation IN('MANIFEST_CREATE','MANIFEST_REPLACE') AND permission='STATION_MANIFEST_WRITE') OR
 (operation='MANIFEST_SEAL' AND permission='STATION_MANIFEST_SEAL') OR
 (operation IN('TRIP_CREATE','TRIP_REASSIGN') AND permission='TRANSFER_PREPARE') OR
 (operation IN('HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM') AND permission='TRANSFER_HANDOVER') OR
 (operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM') AND permission='LINEHAUL_HANDOVER') OR
 (operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') AND permission='LINEHAUL_TRANSPORT') OR
 (operation IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') AND permission='RECEIVING_CONFIRM') OR
 (operation IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM') AND permission='DELIVERY_RELEASE') OR
 (operation IN('RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') AND permission='DELIVERY_LOAD_CONFIRM') OR
 (operation='LINEHAUL_INCIDENT_REPORT' AND permission='LINEHAUL_INCIDENT_REPORT') OR
 (operation='LINEHAUL_INCIDENT_HANDLE' AND permission='TRANSFER_INCIDENT_HANDLE') OR
 (operation='LINEHAUL_REROUTE_APPROVE' AND permission='TRANSFER_REROUTE') OR
 (operation IN('PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM') AND permission='PICKUP_RECEIVING_CONFIRM') OR
 (operation='HANDBACK_COURIER_CONFIRM' AND permission='DELIVERY_HANDBACK_CONFIRM') OR
 (operation='HANDBACK_SCAN' AND permission='STATION_HANDBACK_CONFIRM'));

CREATE FUNCTION dispatch.check_handback_scan_commit() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE recovered jsonb; confirmed_by uuid;
BEGIN
    SELECT courier_id INTO STRICT confirmed_by FROM dispatch.station_handback_scan s
     WHERE s.id=(NEW.result->>'id')::uuid AND s.xmin=pg_current_xact_id()::xid;
    PERFORM dispatch.require_handback_possession(NEW.target_id,NEW.site_id,confirmed_by,NEW.created_at);
    recovered:=dispatch.station_handback_read(NEW.actor_id,NEW.session_id,NEW.security_version,
        NEW.environment,NEW.site_id,'SCAN_RECEIPT',
        jsonb_build_object('key',NEW.operation_key,'command',NEW.facts->'command'));
    IF recovered IS DISTINCT FROM jsonb_build_object('state','RECORDED','result',NEW.result)
       OR NEW.result_version<>1 OR NEW.created_at<>transaction_timestamp()
       OR NEW.facts->'admission' IS DISTINCT FROM dispatch.handback_admit(
          NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,NEW.site_id,false)
       OR EXISTS(SELECT FROM dispatch.station_handback_receipt r WHERE r.request_id=NEW.target_id)
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.check_handback_scan_commit() FROM PUBLIC,"${runtimeRole}";

DROP TRIGGER station_command_completion ON dispatch.station_command_receipt;
CREATE CONSTRAINT TRIGGER station_command_completion AFTER INSERT ON dispatch.station_command_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.operation NOT IN ('HANDBACK_COURIER_CONFIRM','HANDBACK_SCAN'))
 EXECUTE FUNCTION dispatch.check_station_command_completion();
CREATE CONSTRAINT TRIGGER handback_scan_completion AFTER INSERT ON dispatch.station_command_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.operation='HANDBACK_SCAN')
 EXECUTE FUNCTION dispatch.check_handback_scan_commit();

-- Scan ID is generated by StationHandbackScans *after* locking the original key.
-- It is not part of the user's semantic input. The same key always returns the first ID.
CREATE FUNCTION dispatch.station_handback_command(p_actor uuid,p_session uuid,p_auth bigint,p_correlation uuid,
    p_environment text,p_site uuid,p_key uuid,p_operation text,p_command jsonb)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    command jsonb;
    selection jsonb;
    checked jsonb;
    admission jsonb;
    confirmation dispatch.handback_courier_confirmation;
    scan uuid;
    audit uuid:=gen_random_uuid();
    stamp timestamptz:=transaction_timestamp();
    result jsonb;
    digest bytea;
BEGIN
    IF p_operation IS DISTINCT FROM 'HANDBACK_SCAN' THEN
        RETURN dispatch.handback_courier_command(p_actor,p_session,p_auth,p_correlation,
            p_environment,p_site,p_key,p_operation,p_command);
    END IF;
    IF p_correlation IS NULL OR p_correlation='00000000-0000-0000-0000-000000000000'
       OR jsonb_typeof(p_command) IS DISTINCT FROM 'object'
       OR jsonb_typeof(p_command->'scan') IS DISTINCT FROM 'string'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    scan:=(p_command->>'scan')::uuid;
    IF scan='00000000-0000-0000-0000-000000000000' OR scan::text<>p_command->>'scan'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    command:=p_command-'scan';
    selection:=jsonb_build_object('key',p_key,'command',command);
    checked:=dispatch.station_handback_read(p_actor,p_session,p_auth,p_environment,p_site,'SCAN_RECEIPT',selection);
    IF checked->>'state'='RECORDED' THEN
        RETURN jsonb_build_object('replayed',true,'entry',checked->'result');
    END IF;
    IF checked->>'state' IS DISTINCT FROM 'VERIFIED_UNUSED'
       OR (checked->>'observedAt')::timestamptz IS DISTINCT FROM stamp
    THEN RAISE EXCEPTION 'HANDBACK_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    SELECT c.* INTO STRICT confirmation FROM dispatch.handback_courier_confirmation c
     WHERE c.id=(command->>'confirmation')::uuid;
    PERFORM dispatch.require_handback_possession(confirmation.request_id,p_site,confirmation.courier_id,stamp);
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false);
    IF admission->'stationVersion' IS DISTINCT FROM command->'stationVersion'
    THEN RAISE EXCEPTION 'HANDBACK_STATION_CHANGED' USING ERRCODE='23514'; END IF;
    result:=jsonb_build_object('id',scan,'scannedAt',stamp);
    digest:=sha256(convert_to(jsonb_build_array(
        'STATION_HANDBACK_1',p_actor,p_site,p_environment,p_operation,command)::text,'UTF8'));
    INSERT INTO dispatch.station_handback_scan(id,confirmation_id,request_id,shipment_id,parcel_id,courier_id,
        site_id,site_version,clerk_id,operation_key,label_sha256,scanned_at)
    VALUES(scan,confirmation.id,confirmation.request_id,confirmation.shipment_id,(command->>'parcel')::uuid,
        confirmation.courier_id,p_site,confirmation.site_version,p_actor,p_key,command->>'labelSha256',stamp);
    INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_correlation,
        p_environment,p_operation,'STATION_HANDBACK_CONFIRM',digest,confirmation.request_id,1,result,
        jsonb_build_object('command',command,'admission',admission),audit,stamp);
    INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,p_site,p_key,p_session,p_auth,p_correlation,
        p_operation,confirmation.request_id,1,digest,stamp);
    RETURN jsonb_build_object('replayed',false,'entry',result);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_6__station_handback_receipt.sql
-- Original SHA256: d84eabe3938447a65964585222b08e3d56bd43b2905f1159d2f7c256df06e9f8
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- BC-077 TEST. V90 guards retain all existing branches. V95 binds the typed cause by unique movement_id.
ALTER TABLE dispatch.custody_movement
    DROP CONSTRAINT custody_movement_movement_kind_check,
    DROP CONSTRAINT custody_movement_typed_cause,
    ADD CONSTRAINT custody_movement_movement_kind_check CHECK(movement_kind IN
        ('OUTBOUND_HANDOVER','DESTINATION_RECEIVING','STATION_DELIVERY_RELEASE','PICKUP_STATION_RECEIVING','STATION_HANDBACK')),
    ADD CONSTRAINT custody_movement_typed_cause CHECK(
        (((movement_kind='PICKUP_STATION_RECEIVING' AND pickup_receipt_id IS NOT NULL)
          OR (movement_kind='STATION_HANDBACK' AND environment='TEST' AND pickup_receipt_id IS NULL))
            AND origin_site_id IS NULL AND trip_id IS NULL AND trip_version IS NULL AND assignment_id IS NULL
            AND ops_confirmation_id IS NULL AND driver_confirmation_id IS NULL AND receiving_receipt_id IS NULL
            AND delivery_assignment_id IS NULL AND delivery_assignment_version IS NULL
            AND release_ops_confirmation_id IS NULL AND release_courier_confirmation_id IS NULL)
        OR (origin_site_id IS NOT NULL AND pickup_receipt_id IS NULL AND (
            (movement_kind IN('OUTBOUND_HANDOVER','DESTINATION_RECEIVING')
                AND trip_id IS NOT NULL AND trip_version IS NOT NULL AND assignment_id IS NOT NULL
                AND ops_confirmation_id IS NOT NULL AND driver_confirmation_id IS NOT NULL
                AND delivery_assignment_id IS NULL AND delivery_assignment_version IS NULL
                AND release_ops_confirmation_id IS NULL AND release_courier_confirmation_id IS NULL
                AND ((movement_kind='OUTBOUND_HANDOVER' AND receiving_receipt_id IS NULL)
                  OR (movement_kind='DESTINATION_RECEIVING' AND receiving_receipt_id IS NOT NULL)))
            OR (movement_kind='STATION_DELIVERY_RELEASE'
                AND trip_id IS NULL AND trip_version IS NULL AND assignment_id IS NULL
                AND ops_confirmation_id IS NULL AND driver_confirmation_id IS NULL AND receiving_receipt_id IS NULL
                AND delivery_assignment_id IS NOT NULL AND delivery_assignment_version IS NOT NULL
                AND delivery_assignment_version BETWEEN 1 AND 9007199254740991
                AND release_ops_confirmation_id IS NOT NULL AND release_courier_confirmation_id IS NOT NULL
                AND release_ops_confirmation_id<>release_courier_confirmation_id)
        )));

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM',
 'TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM',
 'RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM',
 'LINEHAUL_INCIDENT_REPORT','LINEHAUL_INCIDENT_HANDLE','LINEHAUL_REROUTE_APPROVE',
 'PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM','HANDBACK_COURIER_CONFIRM','HANDBACK_SCAN','HANDBACK_CONFIRM'));

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER',
 'LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM',
 'LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_CONFIRM',
 'DELIVERY_HANDBACK_CONFIRM','STATION_HANDBACK_CONFIRM'));

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_operation_permission;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_operation_permission CHECK(
 (operation='SORT_CONFIRM' AND permission='STATION_SORT_WRITE') OR
 (operation IN('MANIFEST_CREATE','MANIFEST_REPLACE') AND permission='STATION_MANIFEST_WRITE') OR
 (operation='MANIFEST_SEAL' AND permission='STATION_MANIFEST_SEAL') OR
 (operation IN('TRIP_CREATE','TRIP_REASSIGN') AND permission='TRANSFER_PREPARE') OR
 (operation IN('HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM') AND permission='TRANSFER_HANDOVER') OR
 (operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM') AND permission='LINEHAUL_HANDOVER') OR
 (operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') AND permission='LINEHAUL_TRANSPORT') OR
 (operation IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') AND permission='RECEIVING_CONFIRM') OR
 (operation IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM') AND permission='DELIVERY_RELEASE') OR
 (operation IN('RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') AND permission='DELIVERY_LOAD_CONFIRM') OR
 (operation='LINEHAUL_INCIDENT_REPORT' AND permission='LINEHAUL_INCIDENT_REPORT') OR
 (operation='LINEHAUL_INCIDENT_HANDLE' AND permission='TRANSFER_INCIDENT_HANDLE') OR
 (operation='LINEHAUL_REROUTE_APPROVE' AND permission='TRANSFER_REROUTE') OR
 (operation IN('PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM') AND permission='PICKUP_RECEIVING_CONFIRM') OR
 (operation='HANDBACK_COURIER_CONFIRM' AND permission='DELIVERY_HANDBACK_CONFIRM') OR
 (operation IN('HANDBACK_SCAN','HANDBACK_CONFIRM') AND permission='STATION_HANDBACK_CONFIRM'));

CREATE OR REPLACE FUNCTION dispatch.guard_linehaul_current_holder() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
BEGIN
 IF TG_OP='UPDATE' AND (NEW.pickup_proof_id,NEW.pickup_scan_id)
    IS DISTINCT FROM (OLD.pickup_proof_id,OLD.pickup_scan_id) THEN
  RAISE EXCEPTION 'CUSTODY_HISTORY_IMMUTABLE' USING ERRCODE='23514';
 END IF;
 IF TG_OP='UPDATE' AND EXISTS(SELECT 1 FROM dispatch.custody_movement m WHERE m.id=NEW.current_movement_id AND m.movement_kind='STATION_DELIVERY_RELEASE') THEN
  IF ROW(NEW.acceptance_id,NEW.parcel_id,NEW.scan_id,NEW.shipment_id,NEW.station_code,NEW.actor_id,NEW.occurred_at)
    IS DISTINCT FROM ROW(OLD.acceptance_id,OLD.parcel_id,OLD.scan_id,OLD.shipment_id,OLD.station_code,OLD.actor_id,OLD.occurred_at)
   OR OLD.current_holder_kind<>'SITE' OR NEW.current_holder_kind<>'COURIER' OR NEW.current_site_code IS NOT NULL
   OR NEW.current_courier_id IS NULL OR NEW.custody_version IS DISTINCT FROM OLD.custody_version+1 THEN
   RAISE EXCEPTION 'TWO_SIDED_STATION_RELEASE_REQUIRED' USING ERRCODE='23514';END IF;
  PERFORM dispatch.station_release_require_movement(NEW.current_movement_id,FALSE);
  IF NOT EXISTS(SELECT 1 FROM dispatch.custody_movement m JOIN dispatch.custody_movement_item i ON i.movement_id=m.id
    JOIN dispatch.carrier_site site ON site.id=m.origin_site_id WHERE m.id=NEW.current_movement_id
    AND site.code=OLD.current_site_code AND m.driver_id=NEW.current_courier_id AND i.parcel_id=NEW.parcel_id
    AND i.shipment_id=NEW.shipment_id AND i.previous_version=OLD.custody_version AND i.current_version=NEW.custody_version) THEN
   RAISE EXCEPTION 'TWO_SIDED_STATION_RELEASE_REQUIRED' USING ERRCODE='23514';END IF;
  RETURN NEW;
 END IF;
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'CUSTODY_HISTORY_IMMUTABLE' USING ERRCODE='23514';END IF;
 IF TG_OP='INSERT' THEN
  IF NEW.current_holder_kind IS NOT NULL OR NEW.current_site_code IS NOT NULL OR NEW.current_courier_id IS NOT NULL
   OR NEW.custody_version IS NOT NULL OR NEW.current_movement_id IS NOT NULL
  THEN RAISE EXCEPTION 'INITIAL_CUSTODY_PROJECTION_REQUIRED' USING ERRCODE='23514';END IF;
  IF NEW.pickup_proof_id IS NOT NULL THEN
   IF NEW.acceptance_id IS NOT NULL OR NEW.scan_id IS NOT NULL OR NOT EXISTS (
     SELECT FROM dispatch.pickup_attempt a
      JOIN dispatch.pickup_attempt_item i ON i.action_id=a.action_id
      JOIN dispatch.pickup_assignment d ON d.assignment_id=a.assignment_id AND d.assignment_version=a.assignment_version
      JOIN dispatch.carrier_site s ON s.id=d.station_id
     WHERE a.action_id=NEW.pickup_proof_id AND a.kind='COLLECT' AND a.received
       AND a.xmin=pg_current_xact_id()::xid AND i.xmin=pg_current_xact_id()::xid
       AND a.courier_id=NEW.actor_id AND s.code=NEW.station_code AND s.type='STATION'
       AND a.recorded_at=NEW.occurred_at AND i.parcel_id=NEW.parcel_id
       AND i.shipment_id=NEW.shipment_id AND i.scan_id=NEW.pickup_scan_id AND i.proof_id=a.action_id)
   THEN RAISE EXCEPTION 'PICKUP_PROOF_REQUIRED' USING ERRCODE='23514';END IF;
   NEW.current_holder_kind:='COURIER';NEW.current_courier_id:=NEW.actor_id;NEW.custody_version:=1;RETURN NEW;
  END IF;
  IF NEW.pickup_scan_id IS NOT NULL OR EXISTS (
    SELECT FROM orders.pilot_shipment sh JOIN pricing.pilot_quote q ON q.id=sh.quote_id
     WHERE sh.id=NEW.shipment_id AND q.pickup_selection IS NOT NULL)
  THEN RAISE EXCEPTION 'PICKUP_CANNOT_USE_INTAKE' USING ERRCODE='23514';END IF;
  NEW.current_holder_kind:='SITE';NEW.current_site_code:=NEW.station_code;NEW.custody_version:=1;RETURN NEW;
 END IF;
 IF ROW(NEW.acceptance_id,NEW.parcel_id,NEW.scan_id,NEW.shipment_id,NEW.station_code,NEW.actor_id,NEW.occurred_at)
  IS DISTINCT FROM ROW(OLD.acceptance_id,OLD.parcel_id,OLD.scan_id,OLD.shipment_id,OLD.station_code,OLD.actor_id,OLD.occurred_at)
  OR NEW.custody_version<>OLD.custody_version+1
 THEN RAISE EXCEPTION 'TWO_SIDED_CUSTODY_MOVEMENT_REQUIRED' USING ERRCODE='23514';END IF;
 IF EXISTS(SELECT FROM dispatch.custody_movement WHERE id=NEW.current_movement_id AND movement_kind='STATION_HANDBACK') THEN
  IF OLD.current_holder_kind IS DISTINCT FROM 'COURIER' OR NEW.current_holder_kind IS DISTINCT FROM 'SITE'
     OR NEW.current_courier_id IS NOT NULL OR NEW.current_site_code IS NULL OR NOT EXISTS(
   SELECT FROM dispatch.station_handback_receipt r
   JOIN dispatch.carrier_site s ON s.id=r.site_id AND s.type='STATION'
   JOIN dispatch.station_handback_item h ON h.receipt_id=r.id
   JOIN orders.handback_request_item q ON q.request_id=r.request_id AND q.parcel_id=h.parcel_id
   JOIN orders.failed_delivery_source f ON f.id=q.source_id AND f.environment='TEST'
   JOIN dispatch.custody_movement m ON m.id=r.movement_id AND m.driver_id=r.courier_id AND m.environment='TEST'
   JOIN dispatch.custody_movement_item i ON i.movement_id=m.id AND i.parcel_id=h.parcel_id
   WHERE r.movement_id=NEW.current_movement_id AND s.code=NEW.current_site_code
     AND r.shipment_id=NEW.shipment_id AND r.courier_id=OLD.current_courier_id
     AND f.movement_id=OLD.current_movement_id AND f.custody_version=OLD.custody_version
     AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id
     AND i.previous_version=OLD.custody_version AND i.current_version=NEW.custody_version
     AND h.previous_version=i.previous_version AND h.current_version=i.current_version
     AND m.xmin=pg_current_xact_id()::xid AND i.xmin=pg_current_xact_id()::xid
     AND r.xmin=pg_current_xact_id()::xid AND h.xmin=pg_current_xact_id()::xid)
  THEN RAISE EXCEPTION 'STATION_HANDBACK_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
  RETURN NEW;
 END IF;
 IF OLD.current_holder_kind='COURIER' AND OLD.custody_version=1 AND OLD.pickup_proof_id IS NOT NULL THEN
  IF NEW.current_holder_kind IS DISTINCT FROM 'SITE' OR NEW.current_courier_id IS NOT NULL
    OR NEW.current_site_code IS DISTINCT FROM OLD.station_code OR NEW.custody_version IS DISTINCT FROM 2
    OR NOT EXISTS (
     SELECT FROM dispatch.custody_movement m
       JOIN dispatch.custody_movement_item i ON i.movement_id=m.id
       JOIN dispatch.pickup_receiving_receipt r ON r.id=m.pickup_receipt_id AND r.movement_id=m.id
       JOIN dispatch.pickup_receiving_item received ON received.receipt_id=r.id AND received.parcel_id=i.parcel_id
      WHERE m.id=NEW.current_movement_id AND m.movement_kind='PICKUP_STATION_RECEIVING'
        AND m.driver_id=OLD.current_courier_id AND r.courier_id=m.driver_id AND r.proof_id=OLD.pickup_proof_id
        AND r.station_code=NEW.current_site_code AND r.environment=m.environment AND r.occurred_at=m.occurred_at
        AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id AND i.previous_version=1 AND i.current_version=2
        AND m.xmin=pg_current_xact_id()::xid AND i.xmin=pg_current_xact_id()::xid
        AND r.xmin=pg_current_xact_id()::xid AND received.xmin=pg_current_xact_id()::xid)
  THEN RAISE EXCEPTION 'PICKUP_STATION_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
  RETURN NEW;
 END IF;
 IF OLD.current_holder_kind='SITE' AND NEW.current_holder_kind='COURIER' THEN
  IF NEW.current_site_code IS NOT NULL OR NEW.current_courier_id IS NULL OR NOT EXISTS(
   SELECT 1 FROM dispatch.custody_movement m JOIN dispatch.custody_movement_item i ON i.movement_id=m.id
   JOIN dispatch.carrier_site site ON site.id=m.origin_site_id
   WHERE m.id=NEW.current_movement_id AND m.movement_kind='OUTBOUND_HANDOVER' AND m.receiving_receipt_id IS NULL
    AND site.code=OLD.current_site_code AND m.driver_id=NEW.current_courier_id
    AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id AND i.previous_version=OLD.custody_version AND i.current_version=NEW.custody_version
    AND m.xmin::TEXT=pg_current_xact_id()::TEXT AND i.xmin::TEXT=pg_current_xact_id()::TEXT)
  THEN RAISE EXCEPTION 'TWO_SIDED_CUSTODY_MOVEMENT_REQUIRED' USING ERRCODE='23514';END IF;
 ELSIF OLD.current_holder_kind='COURIER' AND NEW.current_holder_kind='SITE' THEN
  IF NEW.current_courier_id IS NOT NULL OR NEW.current_site_code IS NULL OR NOT EXISTS(
   SELECT 1 FROM dispatch.custody_movement m JOIN dispatch.custody_movement_item i ON i.movement_id=m.id
   JOIN dispatch.linehaul_receiving_receipt r ON r.id=m.receiving_receipt_id AND r.trip_id=m.trip_id
   JOIN dispatch.linehaul_receiving_item received ON received.receipt_id=r.id AND received.movement_id=m.id AND received.parcel_id=i.parcel_id
   JOIN dispatch.linehaul_transport_event arrival ON arrival.id=r.arrival_id AND arrival.trip_id=r.trip_id AND arrival.kind='ARRIVE'
   JOIN dispatch.carrier_site site ON site.id=r.site_id
   WHERE m.id=NEW.current_movement_id AND m.movement_kind='DESTINATION_RECEIVING' AND m.driver_id=OLD.current_courier_id
    AND arrival.handover_id=OLD.current_movement_id AND site.code=NEW.current_site_code
    AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id AND i.previous_version=OLD.custody_version AND i.current_version=NEW.custody_version
    AND received.shipment_id=i.shipment_id AND received.previous_version=i.previous_version AND received.current_version=i.current_version
    AND m.xmin::TEXT=pg_current_xact_id()::TEXT AND i.xmin::TEXT=pg_current_xact_id()::TEXT AND r.xmin::TEXT=pg_current_xact_id()::TEXT)
  THEN RAISE EXCEPTION 'DESTINATION_RECEIVING_REQUIRED' USING ERRCODE='23514';END IF;
 ELSE RAISE EXCEPTION 'TWO_SIDED_CUSTODY_MOVEMENT_REQUIRED' USING ERRCODE='23514';END IF;
 RETURN NEW;
END $$;


CREATE OR REPLACE FUNCTION dispatch.check_linehaul_handover_rows() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt dispatch.station_command_receipt;confirmation dispatch.linehaul_handover_confirmation;movement UUID;BEGIN
 IF TG_TABLE_NAME IN('custody_movement','custody_movement_item') THEN
  IF TG_TABLE_NAME='custody_movement' THEN movement:=NEW.id;ELSE movement:=NEW.movement_id;END IF;
  IF EXISTS(SELECT FROM dispatch.custody_movement m WHERE m.id=movement AND m.movement_kind='STATION_HANDBACK') THEN
   IF NOT EXISTS(
    SELECT FROM dispatch.station_handback_receipt r
    JOIN dispatch.station_command_receipt c ON (c.actor_id,c.site_id,c.operation_key)=(r.clerk_id,r.site_id,r.operation_key)
    JOIN dispatch.custody_movement m ON m.id=r.movement_id AND m.driver_id=r.courier_id AND m.environment=c.environment
    WHERE r.movement_id=movement AND c.operation='HANDBACK_CONFIRM' AND c.target_id=r.request_id
      AND r.confirmed_at=m.occurred_at AND c.created_at=m.occurred_at
      AND r.xmin=pg_current_xact_id()::xid AND c.xmin=pg_current_xact_id()::xid AND m.xmin=pg_current_xact_id()::xid)
   THEN RAISE EXCEPTION 'STATION_HANDBACK_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
   -- The command's deferred guard verifies the full set once, including final custody.
   RETURN NULL;
  END IF;
  IF EXISTS(SELECT FROM dispatch.custody_movement m WHERE m.id=movement AND m.movement_kind='PICKUP_STATION_RECEIVING') THEN
   IF NOT EXISTS (
    SELECT FROM dispatch.pickup_receiving_receipt r
     JOIN dispatch.custody_movement m ON m.id=r.movement_id AND m.pickup_receipt_id=r.id
     JOIN dispatch.station_command_receipt cmd ON (cmd.actor_id,cmd.site_id,cmd.operation_key)=(r.actor_id,r.site_id,r.operation_key)
     JOIN dispatch.station_command_audit audit ON audit.id=cmd.audit_id
    WHERE m.id=movement AND r.courier_id=m.driver_id AND r.environment=m.environment AND r.occurred_at=m.occurred_at
      AND cmd.operation='PICKUP_RECEIVING_CONFIRM' AND cmd.target_id=r.proof_id
      AND cmd.environment=r.environment AND cmd.created_at=r.occurred_at
      AND cmd.xmin=pg_current_xact_id()::xid AND r.xmin=pg_current_xact_id()::xid AND m.xmin=pg_current_xact_id()::xid
      AND audit.xmin=pg_current_xact_id()::xid
      AND EXISTS (SELECT FROM dispatch.pickup_attempt_item WHERE proof_id=r.proof_id)
      AND NOT EXISTS (
        SELECT FROM dispatch.pickup_attempt_item p
        LEFT JOIN dispatch.pickup_receiving_item ri ON ri.receipt_id=r.id AND ri.parcel_id=p.parcel_id
        LEFT JOIN dispatch.pilot_custody h ON h.parcel_id=p.parcel_id AND h.shipment_id=p.shipment_id
        WHERE p.proof_id=r.proof_id AND (ri.scan_id IS NULL OR h.current_movement_id IS DISTINCT FROM m.id
           OR h.custody_version IS DISTINCT FROM 2 OR h.current_holder_kind IS DISTINCT FROM 'SITE'
           OR h.current_site_code IS DISTINCT FROM r.station_code OR h.pickup_proof_id IS DISTINCT FROM p.proof_id))
      AND NOT EXISTS (
        SELECT FROM dispatch.custody_movement_item i
        LEFT JOIN dispatch.pickup_receiving_item ri ON ri.receipt_id=r.id AND ri.parcel_id=i.parcel_id
        WHERE i.movement_id=m.id AND (ri.scan_id IS NULL OR ri.shipment_id<>i.shipment_id
           OR ri.previous_version<>i.previous_version OR ri.current_version<>i.current_version)))
   THEN RAISE EXCEPTION 'PICKUP_STATION_EXACT_SET_REQUIRED' USING ERRCODE='23514'; END IF;
   RETURN NULL;
  END IF;
  IF EXISTS(SELECT 1 FROM dispatch.custody_movement m WHERE m.id=movement AND m.movement_kind='STATION_DELIVERY_RELEASE') THEN
   PERFORM dispatch.station_release_require_movement(movement,TRUE);RETURN NULL;
  END IF;
 END IF;
 IF TG_TABLE_NAME='linehaul_shipment_occurrence' THEN
 IF NEW.event_type IN('DEPARTED','ARRIVED') THEN
  SELECT r.* INTO receipt FROM dispatch.station_command_receipt r JOIN dispatch.linehaul_transport_event e
   ON e.actor_id=r.actor_id AND e.receipt_site_id=r.site_id AND e.operation_key=r.operation_key
   WHERE e.id=NEW.transport_event_id AND r.xmin::TEXT=pg_current_xact_id()::TEXT;
  IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'TRANSPORT_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
  IF receipt.operation NOT IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') OR receipt.target_id<>NEW.trip_id
   OR(receipt.facts->>'eventId')::UUID IS DISTINCT FROM NEW.transport_event_id THEN RAISE EXCEPTION 'TRANSPORT_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;RETURN NULL;
 ELSIF NEW.event_type='RECEIVING_CONFIRMED' THEN
  SELECT r.* INTO receipt FROM dispatch.station_command_receipt r JOIN dispatch.linehaul_receiving_receipt receiving
   ON receiving.actor_id=r.actor_id AND receiving.site_id=r.site_id AND receiving.operation_key=r.operation_key
   WHERE receiving.id=NEW.receiving_receipt_id AND r.xmin::TEXT=pg_current_xact_id()::TEXT;
  IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
  IF receipt.operation<>'RECEIVING_CONFIRM' OR receipt.target_id<>NEW.trip_id
   OR(receipt.facts->>'receivingReceiptId')::UUID IS DISTINCT FROM NEW.receiving_receipt_id THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;RETURN NULL;
 END IF;
 ELSIF TG_TABLE_NAME IN('custody_movement','custody_movement_item') THEN
  IF TG_TABLE_NAME='custody_movement' THEN movement:=NEW.id;ELSE movement:=NEW.movement_id;END IF;
  IF EXISTS(SELECT 1 FROM dispatch.custody_movement m WHERE m.id=movement AND m.movement_kind='DESTINATION_RECEIVING') THEN
   SELECT r.* INTO receipt FROM dispatch.station_command_receipt r JOIN dispatch.linehaul_receiving_receipt receiving
    ON receiving.actor_id=r.actor_id AND receiving.site_id=r.site_id AND receiving.operation_key=r.operation_key
    WHERE receiving.movement_id=movement AND r.xmin::TEXT=pg_current_xact_id()::TEXT;
   IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
   IF receipt.operation<>'RECEIVING_CONFIRM' OR(receipt.facts->>'movementId')::UUID IS DISTINCT FROM movement
   THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;RETURN NULL;
  END IF;
 END IF;

 IF TG_TABLE_NAME IN('linehaul_handover_scan','linehaul_handover_confirmation') THEN
  SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=NEW.actor_id AND site_id=NEW.site_id AND operation_key=NEW.operation_key AND xmin::TEXT=pg_current_xact_id()::TEXT;
 ELSE
  IF TG_TABLE_NAME='custody_movement' THEN movement:=NEW.id;ELSE movement:=NEW.movement_id;END IF;
  SELECT c.* INTO confirmation FROM dispatch.linehaul_handover_confirmation c JOIN dispatch.custody_movement m ON m.ops_confirmation_id=c.id WHERE m.id=movement;
  SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=confirmation.actor_id AND site_id=confirmation.site_id AND operation_key=confirmation.operation_key AND xmin::TEXT=pg_current_xact_id()::TEXT;
 END IF;
 IF receipt.operation_key IS NULL THEN
  RAISE EXCEPTION 'HANDOVER_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_complete_handover(receipt);RETURN NULL;
END $$;

ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_before_station_read;
REVOKE ALL ON FUNCTION dispatch.handback_before_station_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
ALTER FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    RENAME TO handback_before_station_command;
REVOKE ALL ON FUNCTION dispatch.handback_before_station_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.require_handback_state(p_request uuid,p_site uuid,p_courier uuid,p_stamp timestamptz,p_receipt uuid)
RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE parcels uuid[]; item uuid; shipment uuid; owner_kind text; matched integer;
BEGIN
    SELECT array_agg(i.parcel_id ORDER BY i.parcel_id),r.shipment_id,s.owner_type
      INTO parcels,shipment,owner_kind
      FROM orders.handback_request r
      JOIN orders.handback_request_item i ON i.request_id=r.id
      JOIN orders.pilot_shipment s ON s.id=r.shipment_id AND s.booking_state='CONFIRMED'
     WHERE r.id=p_request AND r.courier_id=p_courier AND r.station_id=p_site AND r.created_at<=p_stamp
     GROUP BY r.shipment_id,s.owner_type,r.item_count HAVING count(*)=r.item_count;
    IF parcels IS NULL OR owner_kind IS NULL OR owner_kind NOT IN ('PERSONAL','BUSINESS')
       OR p_stamp IS NULL OR NOT isfinite(p_stamp)
    THEN RAISE EXCEPTION 'HANDBACK_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    IF owner_kind='BUSINESS' AND NOT EXISTS (
        SELECT FROM orders.pilot_shipment s
        JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.organization_id=s.organization_id
        JOIN orders.organization_booking_receipt b ON b.target_id=s.id AND b.quote_id=q.id
          AND b.organization_id=s.organization_id
        WHERE s.id=shipment AND q.owner_type='BUSINESS' AND q.consumed_by=s.id AND q.consumed_at IS NOT NULL
          AND q.cod_selection IS NULL AND NOT (s.quote_snapshot ? 'codSelection')
    ) OR EXISTS(SELECT FROM finance.cod_obligation f WHERE f.shipment_id=shipment)
    THEN RAISE EXCEPTION 'HANDBACK_NON_COD_REQUIRED' USING ERRCODE='23514'; END IF;

    FOREACH item IN ARRAY parcels LOOP
        PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||item::text,0));
    END LOOP;
    FOREACH item IN ARRAY parcels LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||item::text,0));
    END LOOP;
    FOREACH item IN ARRAY parcels LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment_revision/v1:'||item::text,0));
        PERFORM 1 FROM dispatch.pilot_custody h WHERE h.parcel_id=item FOR UPDATE;
    END LOOP;

    SELECT count(*) INTO matched
      FROM orders.handback_request_item i
      JOIN orders.failed_delivery_source f ON f.id=i.source_id AND f.environment='TEST'
      JOIN orders.failed_delivery_attempt a ON a.id=i.attempt_id AND a.source_id=f.id
        AND a.courier_confirmed AND a.failed_at<=p_stamp
      JOIN orders.failed_delivery_disposition d ON d.attempt_id=a.id AND d.request_id=i.request_id
        AND d.kind='HANDBACK' AND d.decided_at<=p_stamp
      JOIN orders.terminal_delivery_revision t ON t.parcel_id=i.parcel_id AND t.shipment_id=i.shipment_id
        AND t.revision=1 AND t.observation='NONE'
      JOIN orders.terminal_delivery_source ts ON ts.reference=t.source_reference AND ts.environment='TEST'
        AND ts.schema_version='TERMINAL_DELIVERY_SOURCE_1' AND ts.revision=1
        AND ts.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND ts.policy_version='1'
      JOIN LATERAL (SELECT rr.* FROM orders.delivery_restriction_revision rr
          WHERE rr.parcel_id=i.parcel_id AND rr.shipment_id=i.shipment_id
          ORDER BY rr.revision DESC LIMIT 1) restriction ON true
      JOIN dispatch.delivery_assignment_revision ar ON ar.parcel_id=i.parcel_id AND ar.shipment_id=i.shipment_id
        AND ar.assignment_id=a.assignment_id AND ar.assignment_version=a.assignment_version AND ar.observation='ACTIVE'
        AND ar.revision=(SELECT max(x.revision) FROM dispatch.delivery_assignment_revision x WHERE x.parcel_id=i.parcel_id)
      JOIN dispatch.delivery_assignment_source src ON src.reference=ar.source_reference AND src.environment='TEST'
        AND src.schema_version='DELIVERY_ASSIGNMENT_SOURCE_1' AND src.revision=1
        AND src.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND src.policy_version='1'
      JOIN dispatch.delivery_assignment active ON active.id=a.assignment_id AND active.version=a.assignment_version
        AND active.environment='TEST' AND active.state='ASSIGNED' AND active.site_id=p_site AND active.courier_id=p_courier
      JOIN dispatch.delivery_assignment original ON original.id=f.assignment_id AND original.version=f.assignment_version
        AND original.environment='TEST' AND original.state='ASSIGNED' AND original.site_id=p_site AND original.courier_id=p_courier
      JOIN dispatch.delivery_assignment_item load ON load.assignment_id=original.id AND load.assignment_version=original.version
        AND load.parcel_id=i.parcel_id AND load.shipment_id=i.shipment_id
      JOIN dispatch.custody_movement m ON m.id=f.movement_id AND m.delivery_assignment_id=original.id
        AND m.delivery_assignment_version=original.version AND m.movement_kind='STATION_DELIVERY_RELEASE'
        AND m.origin_site_id=p_site AND m.driver_id=p_courier AND m.environment='TEST' AND m.occurred_at<=a.failed_at
      JOIN dispatch.custody_movement_item moved ON moved.movement_id=m.id AND moved.parcel_id=i.parcel_id
        AND moved.shipment_id=i.shipment_id AND moved.previous_version=load.custody_version
        AND moved.current_version=load.custody_version+1 AND moved.current_version=f.custody_version
      JOIN dispatch.pilot_custody held ON held.parcel_id=i.parcel_id AND held.shipment_id=i.shipment_id
        AND ((p_receipt IS NULL AND held.current_movement_id=m.id AND held.custody_version=moved.current_version
          AND held.current_holder_kind='COURIER' AND held.current_courier_id=p_courier AND held.current_site_code IS NULL)
        OR (p_receipt IS NOT NULL AND held.current_holder_kind='SITE' AND held.current_courier_id IS NULL
          AND held.custody_version=moved.current_version+1 AND held.xmin=pg_current_xact_id()::xid
          AND EXISTS (SELECT FROM dispatch.station_handback_receipt r
            JOIN dispatch.station_handback_item hi ON hi.receipt_id=r.id AND hi.parcel_id=held.parcel_id
            JOIN dispatch.carrier_site site ON site.id=r.site_id
           WHERE r.id=p_receipt AND r.request_id=i.request_id AND r.confirmed_at=p_stamp
             AND r.movement_id=held.current_movement_id AND site.code=held.current_site_code
             AND hi.previous_version=moved.current_version AND hi.current_version=held.custody_version)))
      JOIN dispatch.delivery_release_confirmation o ON o.id=m.release_ops_confirmation_id AND o.side='OPS'
        AND o.assignment_id=original.id AND o.assignment_version=original.version AND o.operation_key=f.release_operation_id
      JOIN dispatch.delivery_release_confirmation c ON c.id=m.release_courier_confirmation_id AND c.side='COURIER'
        AND c.assignment_id=original.id AND c.assignment_version=original.version AND c.actor_id=p_courier
      JOIN dispatch.station_command_receipt r ON r.actor_id=o.actor_id AND r.site_id=p_site
        AND r.operation_key=o.operation_key AND r.operation='RELEASE_OPS_CONFIRM'
        AND r.target_id=original.id AND r.result_version=original.version AND (r.facts->>'movementId')::uuid=m.id
     WHERE i.request_id=p_request AND i.courier_id=p_courier AND i.shipment_id=shipment
       AND restriction.policy_reference='M3-OPS09A-LOCAL-20261204' AND restriction.policy_version='1'
       AND restriction.restriction_disposition='CLEAR' AND restriction.hold_disposition='CLEAR'
       AND restriction.cancellation_disposition='CLEAR' AND restriction.return_disposition='CLEAR'
       AND NOT EXISTS(SELECT FROM orders.terminal_delivery_revision x WHERE x.parcel_id=i.parcel_id AND x.revision<>1)
       AND NOT EXISTS(SELECT FROM orders.delivery_pod_evidence x WHERE x.parcel_id=i.parcel_id)
       AND NOT EXISTS(SELECT FROM orders.delivery_attempt x WHERE x.parcel_id=i.parcel_id)
       AND NOT EXISTS(SELECT FROM dispatch.delivery_assignment x
                       WHERE (x.id=active.id AND x.version>active.version) OR (x.id=original.id AND x.version>original.version))
       AND ((a.attempt_number=1 AND active.id=original.id AND active.version=original.version)
         OR (a.attempt_number=2 AND EXISTS(
             SELECT FROM dispatch.delivery_reattempt_link link
             JOIN orders.failed_delivery_attempt first_failure ON first_failure.id=link.attempt_id
               AND first_failure.attempt_number=1 AND first_failure.source_id=f.id
             JOIN orders.failed_delivery_disposition approval ON approval.id=link.decision_id
               AND approval.attempt_id=first_failure.id AND approval.kind='REATTEMPT_APPROVED'
             WHERE link.assignment_id=active.id AND link.assignment_version=active.version
               AND link.original_id=original.id AND link.original_version=original.version
               AND link.source_id=f.id AND link.parcel_id=i.parcel_id AND link.shipment_id=i.shipment_id
               AND link.movement_id=m.id AND link.custody_version=f.custody_version
               AND link.release_operation_id=f.release_operation_id)));
    IF matched<>cardinality(parcels)
    THEN RAISE EXCEPTION 'HANDBACK_POSSESSION_REQUIRED' USING ERRCODE='23514'; END IF;
END $$;
REVOKE ALL ON FUNCTION dispatch.require_handback_state(uuid,uuid,uuid,timestamptz,uuid)
    FROM PUBLIC,"${runtimeRole}";
CREATE OR REPLACE FUNCTION dispatch.require_handback_possession(p_request uuid,p_site uuid,p_courier uuid,p_stamp timestamptz)
RETURNS void LANGUAGE sql SET search_path=pg_catalog AS $$
    SELECT dispatch.require_handback_state(p_request,p_site,p_courier,p_stamp,NULL)
$$;

CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    command jsonb;
    operation_id uuid;
    confirmation dispatch.handback_courier_confirmation;
    scans jsonb;
    expected jsonb;
    recovered jsonb;
    observed timestamptz:=transaction_timestamp();
BEGIN
    IF p_mode IS DISTINCT FROM 'STATION_RECEIPT' THEN
        RETURN dispatch.handback_before_station_read(p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false);
    command:=p_input->'command';
    operation_id:=(p_input->>'key')::uuid;
    IF operation_id IS NULL OR operation_id='00000000-0000-0000-0000-000000000000'
       OR jsonb_typeof(command) IS DISTINCT FROM 'object' OR octet_length(p_input::text)>65536
       OR p_input IS DISTINCT FROM jsonb_build_object('key',operation_id,'command',command)
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.station_command_receipt/v1:'||
        p_actor::text||':'||p_site::text||':'||operation_id::text,0));
    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.handback_request/v1:'||
        (command->>'request')::uuid::text,0));
    SELECT c.* INTO confirmation FROM dispatch.handback_courier_confirmation c
      WHERE c.id=(command->>'confirmation')::uuid AND c.request_id=(command->>'request')::uuid
        AND c.courier_id<>p_actor AND c.site_id=p_site AND c.environment=p_environment
        AND c.site_version=(admission->>'stationVersion')::bigint
        AND c.xmin<>pg_current_xact_id()::xid AND c.confirmed_at<=observed;
    IF NOT FOUND THEN RAISE EXCEPTION 'HANDBACK_CONFIRMATION_REQUIRED' USING ERRCODE='23514'; END IF;
    expected:=dispatch.handback_designation(confirmation.request_id,p_site,confirmation.site_version,confirmation.courier_id);
    SELECT jsonb_agg(s.id ORDER BY s.id) INTO scans FROM dispatch.station_handback_scan s
      WHERE s.confirmation_id=confirmation.id AND s.clerk_id=p_actor AND s.site_id=p_site
        AND s.scanned_at BETWEEN confirmation.confirmed_at AND observed AND s.xmin<>pg_current_xact_id()::xid
        AND s.label_sha256=encode(sha256(convert_to('AP-P-'||replace(s.parcel_id::text,'-',''),'UTF8')),'hex');
    IF expected IS NULL OR jsonb_array_length(expected->'items') IS DISTINCT FROM confirmation.item_count
       OR expected->>'shipment' IS DISTINCT FROM confirmation.shipment_id::text
       OR jsonb_array_length(scans) IS DISTINCT FROM confirmation.item_count
       OR command IS DISTINCT FROM jsonb_build_object('confirmation',confirmation.id,'request',confirmation.request_id,
            'requestVersion',confirmation.request_revision,'stationVersion',confirmation.site_version,
            'shipment',confirmation.shipment_id,'scanIds',scans,'confirmed',true)
    THEN RAISE EXCEPTION 'HANDBACK_EXACT_SET_REQUIRED' USING ERRCODE='23514'; END IF;

    IF NOT EXISTS (SELECT FROM dispatch.station_command_receipt r
                    WHERE (r.actor_id,r.site_id,r.operation_key)=(p_actor,p_site,operation_id)) THEN
        IF EXISTS (SELECT FROM dispatch.station_command_audit a
                    WHERE (a.actor_id,a.site_id,a.operation_key)=(p_actor,p_site,operation_id))
           OR EXISTS (SELECT FROM dispatch.station_handback_receipt r WHERE r.request_id=confirmation.request_id
                    OR (r.clerk_id,r.site_id,r.operation_key)=(p_actor,p_site,operation_id))
        THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
        recovered:=jsonb_build_object('state','VERIFIED_UNUSED','observedAt',observed);
    ELSE
        -- V95.1 historical reads intentionally exclude a Station result from the current transaction.
        -- The internal compare-before-commit path must also bind this write to its live audit.
        SELECT r.result INTO recovered FROM dispatch.station_command_receipt r
          JOIN dispatch.station_command_audit a ON a.id=r.audit_id
           AND (a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,
                a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at)
             =(p_actor,p_site,operation_id,r.session_id,r.security_version,r.request_id,
                r.operation,r.target_id,r.result_version,r.input_digest,r.created_at)
         WHERE (r.actor_id,r.site_id,r.operation_key)=(p_actor,p_site,operation_id)
           AND r.xmin=pg_current_xact_id()::xid AND a.xmin=pg_current_xact_id()::xid
           AND r.operation='HANDBACK_CONFIRM' AND r.environment=p_environment AND r.target_id=confirmation.request_id
           AND r.permission='STATION_HANDBACK_CONFIRM' AND r.result_version=1 AND r.created_at=observed
           AND r.facts=jsonb_build_object('command',command,'admission',admission)
           AND r.input_digest=sha256(convert_to(jsonb_build_array(
                'STATION_HANDBACK_1',p_actor,p_site,p_environment,'HANDBACK_CONFIRM',command)::text,'UTF8'));
        IF NOT FOUND THEN
            recovered:=dispatch.handback_before_station_read(p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
        END IF;
        IF NOT EXISTS (
            SELECT FROM dispatch.station_handback_receipt r
            WHERE r.id=(recovered->>'id')::uuid AND r.confirmation_id=confirmation.id
              AND r.movement_id=(recovered->>'movement')::uuid AND r.confirmed_at=(recovered->>'confirmedAt')::timestamptz
              AND r.request_id=confirmation.request_id AND r.site_version=confirmation.site_version
              AND (r.clerk_id,r.site_id,r.operation_key)=(p_actor,p_site,operation_id)
              AND recovered->'items'=(SELECT jsonb_agg(jsonb_build_object('parcel',h.parcel_id,
                    'scan',h.scan_id,'before',h.previous_version,'after',h.current_version) ORDER BY h.parcel_id)
                  FROM dispatch.station_handback_item h
                  JOIN dispatch.custody_movement_item i ON i.movement_id=h.movement_id AND i.parcel_id=h.parcel_id
                    AND i.shipment_id=r.shipment_id AND i.previous_version=h.previous_version AND i.current_version=h.current_version
                  WHERE h.receipt_id=r.id)
              AND jsonb_array_length(recovered->'items')=confirmation.item_count)
        THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
        recovered:=jsonb_build_object('state','RECORDED','result',recovered);
    END IF;
    IF admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false)
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN recovered;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";

CREATE FUNCTION dispatch.station_handback_command(p_actor uuid,p_session uuid,p_auth bigint,p_correlation uuid,
    p_environment text,p_site uuid,p_key uuid,p_operation text,p_command jsonb)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    checked jsonb;
    admission jsonb;
    confirmation dispatch.handback_courier_confirmation;
    receipt uuid:=gen_random_uuid();
    movement uuid:=gen_random_uuid();
    audit uuid:=gen_random_uuid();
    stamp timestamptz:=transaction_timestamp();
    result jsonb;
    digest bytea;
    affected integer;
BEGIN
    IF p_operation IS DISTINCT FROM 'HANDBACK_CONFIRM' THEN
        RETURN dispatch.handback_before_station_command(p_actor,p_session,p_auth,p_correlation,
            p_environment,p_site,p_key,p_operation,p_command);
    END IF;
    IF p_correlation IS NULL OR p_correlation='00000000-0000-0000-0000-000000000000'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    checked:=dispatch.station_handback_read(p_actor,p_session,p_auth,p_environment,p_site,'STATION_RECEIPT',
        jsonb_build_object('key',p_key,'command',p_command));
    IF checked->>'state'='RECORDED' THEN
        RETURN jsonb_build_object('replayed',true,'entry',checked->'result');
    END IF;
    IF checked->>'state' IS DISTINCT FROM 'VERIFIED_UNUSED' OR (checked->>'observedAt')::timestamptz IS DISTINCT FROM stamp
    THEN RAISE EXCEPTION 'HANDBACK_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    SELECT c.* INTO STRICT confirmation FROM dispatch.handback_courier_confirmation c
     WHERE c.id=(p_command->>'confirmation')::uuid;
    PERFORM dispatch.require_handback_possession(confirmation.request_id,p_site,confirmation.courier_id,stamp);
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false);
    IF admission->'stationVersion' IS DISTINCT FROM p_command->'stationVersion'
    THEN RAISE EXCEPTION 'HANDBACK_STATION_CHANGED' USING ERRCODE='23514'; END IF;

    INSERT INTO dispatch.station_handback_receipt(id,confirmation_id,request_id,shipment_id,courier_id,
        site_id,site_version,clerk_id,operation_key,movement_id,confirmed_at)
    VALUES(receipt,confirmation.id,confirmation.request_id,confirmation.shipment_id,
        confirmation.courier_id,p_site,confirmation.site_version,p_actor,p_key,movement,stamp);
    INSERT INTO dispatch.custody_movement(id,movement_kind,driver_id,environment,occurred_at)
    VALUES(movement,'STATION_HANDBACK',confirmation.courier_id,p_environment,stamp);
    INSERT INTO dispatch.custody_movement_item(movement_id,parcel_id,shipment_id,previous_version,current_version)
        SELECT movement,q.parcel_id,q.shipment_id,f.custody_version,f.custody_version+1
          FROM orders.handback_request_item q JOIN orders.failed_delivery_source f ON f.id=q.source_id
         WHERE q.request_id=confirmation.request_id;
    INSERT INTO dispatch.station_handback_item(receipt_id,confirmation_id,request_id,clerk_id,
        parcel_id,scan_id,movement_id,previous_version,current_version)
        SELECT receipt,confirmation.id,confirmation.request_id,p_actor,i.parcel_id,s.id,movement,
               i.previous_version,i.current_version
          FROM dispatch.custody_movement_item i JOIN dispatch.station_handback_scan s
            ON s.confirmation_id=confirmation.id AND s.clerk_id=p_actor AND s.parcel_id=i.parcel_id
         WHERE i.movement_id=movement;
    UPDATE dispatch.pilot_custody h SET current_holder_kind='SITE',current_site_code=s.code,
        current_courier_id=NULL,current_movement_id=movement,custody_version=i.current_version
      FROM dispatch.station_handback_item i, dispatch.carrier_site s
     WHERE s.id=p_site AND i.receipt_id=receipt AND h.parcel_id=i.parcel_id
       AND h.shipment_id=confirmation.shipment_id AND h.current_holder_kind='COURIER'
       AND h.current_courier_id=confirmation.courier_id AND h.custody_version=i.previous_version;
    GET DIAGNOSTICS affected=ROW_COUNT;
    IF affected<>confirmation.item_count THEN RAISE EXCEPTION 'HANDBACK_CUSTODY_CHANGED' USING ERRCODE='23514'; END IF;

    SELECT jsonb_build_object('id',receipt,'movement',movement,'confirmedAt',stamp,
        'items',jsonb_agg(jsonb_build_object('parcel',h.parcel_id,'scan',h.scan_id,
            'before',h.previous_version,'after',h.current_version) ORDER BY h.parcel_id))
      INTO result FROM dispatch.station_handback_item h WHERE h.receipt_id=receipt;
    digest:=sha256(convert_to(jsonb_build_array(
        'STATION_HANDBACK_1',p_actor,p_site,p_environment,p_operation,p_command)::text,'UTF8'));
    INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_correlation,
        p_environment,p_operation,'STATION_HANDBACK_CONFIRM',digest,confirmation.request_id,1,result,
        jsonb_build_object('command',p_command,'admission',admission),audit,stamp);
    INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,p_site,p_key,p_session,p_auth,p_correlation,
        p_operation,confirmation.request_id,1,digest,stamp);
    RETURN jsonb_build_object('replayed',false,'entry',result);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    TO "${runtimeRole}";

CREATE FUNCTION dispatch.check_handback_station_commit() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE recovered jsonb; saved dispatch.station_handback_receipt; expected_count integer;
BEGIN
    SELECT r.* INTO STRICT saved FROM dispatch.station_handback_receipt r
     WHERE r.id=(NEW.result->>'id')::uuid AND r.xmin=pg_current_xact_id()::xid;
    SELECT c.item_count INTO STRICT expected_count FROM dispatch.handback_courier_confirmation c
     WHERE c.id=saved.confirmation_id AND c.request_id=NEW.target_id;
    PERFORM dispatch.require_handback_state(NEW.target_id,NEW.site_id,saved.courier_id,NEW.created_at,saved.id);
    recovered:=dispatch.station_handback_read(NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,
        NEW.site_id,'STATION_RECEIPT',jsonb_build_object('key',NEW.operation_key,'command',NEW.facts->'command'));
    IF recovered IS DISTINCT FROM jsonb_build_object('state','RECORDED','result',NEW.result)
        OR NEW.facts->'admission' IS DISTINCT FROM dispatch.handback_admit(
           NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,NEW.site_id,false)
        OR (SELECT count(*) FROM dispatch.custody_movement_item WHERE movement_id=saved.movement_id)<>expected_count
        OR (SELECT count(*) FROM dispatch.station_handback_item WHERE receipt_id=saved.id)<>expected_count
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.check_handback_station_commit() FROM PUBLIC,"${runtimeRole}";
DROP TRIGGER station_command_completion ON dispatch.station_command_receipt;
CREATE CONSTRAINT TRIGGER station_command_completion AFTER INSERT ON dispatch.station_command_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.operation NOT IN ('HANDBACK_COURIER_CONFIRM','HANDBACK_SCAN','HANDBACK_CONFIRM'))
 EXECUTE FUNCTION dispatch.check_station_command_completion();
CREATE CONSTRAINT TRIGGER handback_station_completion AFTER INSERT ON dispatch.station_command_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.operation='HANDBACK_CONFIRM')
 EXECUTE FUNCTION dispatch.check_handback_station_commit();
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_7__station_handback_original_release.sql
-- Original SHA256: 6db8ca9b08f72e46c6007b351a12c73d59418167d72a6f01551c16147bdaf07d
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_before_release_read;
REVOKE ALL ON FUNCTION dispatch.handback_before_release_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

-- BC-077 TEST. Verify V73 history for a V94 successor under the existing command key.
-- No read of another parcel's live holder. No load or Ops identifiers in the response.
CREATE OR REPLACE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    proof jsonb;
    checked jsonb;
    request_id_arg uuid;
    parcel uuid;
BEGIN
    IF p_mode IS DISTINCT FROM 'COURIER_RECEIPT' OR NOT (p_input ? 'originalRelease') THEN
        RETURN dispatch.handback_before_release_read(p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    IF jsonb_typeof(p_input->'originalRelease') IS DISTINCT FROM 'object'
        OR p_input->'stored' IS DISTINCT FROM 'true'::jsonb OR octet_length((p_input->'originalRelease')::text)>4096
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    checked:=dispatch.handback_before_release_read(p_actor,p_session,p_auth,p_environment,p_site,p_mode,
        p_input-'originalRelease');
    request_id_arg:=(p_input#>>'{command,request}')::uuid;
    proof:=p_input->'originalRelease';
    parcel:=(proof->>'parcel')::uuid;
    IF checked->>'state' IS DISTINCT FROM 'VERIFIED_UNUSED' AND NOT (
        checked->>'state'='RECORDED' AND EXISTS (
            SELECT FROM dispatch.handback_courier_confirmation c WHERE c.request_id=request_id_arg
              AND c.courier_id=p_actor AND c.site_id=p_site AND c.operation_key=(p_input->>'key')::uuid
              AND c.xmin=pg_current_xact_id()::xid))
    THEN RAISE EXCEPTION 'HANDBACK_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    PERFORM dispatch.require_handback_possession(request_id_arg,p_site,p_actor,transaction_timestamp());
    IF NOT EXISTS (
        SELECT FROM orders.handback_request_item q
        JOIN orders.failed_delivery_source f ON f.id=q.source_id AND f.parcel_id=q.parcel_id
        JOIN orders.failed_delivery_attempt second_try ON second_try.id=q.attempt_id
          AND second_try.source_id=f.id AND second_try.attempt_number=2
        JOIN dispatch.delivery_reattempt_link l ON l.assignment_id=second_try.assignment_id
          AND l.assignment_version=second_try.assignment_version AND l.source_id=f.id
          AND l.original_id=f.assignment_id AND l.original_version=f.assignment_version
          AND l.parcel_id=q.parcel_id AND l.shipment_id=q.shipment_id
          AND l.movement_id=f.movement_id AND l.release_operation_id=f.release_operation_id
          AND l.custody_version=f.custody_version
        JOIN dispatch.delivery_assignment successor ON successor.id=l.assignment_id AND successor.version=l.assignment_version
          AND successor.site_id=p_site AND successor.courier_id=p_actor AND successor.environment=p_environment
        JOIN orders.failed_delivery_attempt first_try ON first_try.id=l.attempt_id AND first_try.source_id=f.id
          AND first_try.attempt_number=1 AND first_try.courier_confirmed
          AND first_try.assignment_id=l.original_id AND first_try.assignment_version=l.original_version
        JOIN orders.failed_delivery_disposition d ON d.id=l.decision_id AND d.kind='REATTEMPT_APPROVED'
          AND d.attempt_id=first_try.id AND d.attempt_history=first_try.history_version
          AND d.decided_at<=successor.created_at AND successor.created_at<=second_try.failed_at
        JOIN dispatch.custody_movement m ON m.id=l.movement_id AND m.occurred_at<=first_try.failed_at
          AND m.movement_kind='STATION_DELIVERY_RELEASE' AND m.origin_site_id=p_site AND m.driver_id=p_actor
        JOIN dispatch.delivery_release_confirmation o ON o.id=m.release_ops_confirmation_id AND o.side='OPS'
          AND o.operation_key=l.release_operation_id AND o.actor_id<>p_actor AND o.site_id=p_site
        JOIN dispatch.station_command_receipt r ON r.actor_id=o.actor_id AND r.site_id=p_site
          AND r.operation_key=o.operation_key AND r.operation='RELEASE_OPS_CONFIRM' AND r.environment=p_environment
          AND r.target_id=l.original_id AND r.result_version=l.original_version AND r.created_at=m.occurred_at
          AND r.session_id=o.session_id AND r.security_version=o.security_version
        JOIN dispatch.station_command_audit a ON a.id=r.audit_id
          AND (a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,
              a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at)
            =(r.actor_id,r.site_id,r.operation_key,r.session_id,r.security_version,r.request_id,
              r.operation,r.target_id,r.result_version,r.input_digest,r.created_at)
        JOIN LATERAL (
            SELECT jsonb_agg(jsonb_build_object('binding',jsonb_build_object('parcelId',i.parcel_id,
                'shipmentId',i.shipment_id),'custodyVersion',i.custody_version) ORDER BY i.parcel_id) AS items,
                jsonb_agg(i.parcel_id ORDER BY i.parcel_id) AS parcels, count(*) AS total
              FROM dispatch.delivery_assignment_item i
              JOIN dispatch.custody_movement_item mi ON mi.movement_id=m.id AND mi.parcel_id=i.parcel_id
                AND mi.shipment_id=i.shipment_id AND mi.previous_version=i.custody_version
                AND mi.current_version=i.custody_version+1
             WHERE i.assignment_id=l.original_id AND i.assignment_version=l.original_version
        ) load ON load.total>0
         WHERE q.request_id=request_id_arg AND q.parcel_id=parcel AND q.courier_id=p_actor
           AND load.total=(SELECT count(*) FROM dispatch.delivery_assignment_item i
                WHERE i.assignment_id=l.original_id AND i.assignment_version=l.original_version)
           AND load.total=(SELECT count(*) FROM dispatch.custody_movement_item i WHERE i.movement_id=m.id)
           AND r.result->'receipt'=jsonb_build_object('operationId',l.release_operation_id,
                'assignmentId',l.original_id,'assignmentVersion',l.original_version,'operation','CONFIRM','replayed',false)
           AND r.result#>'{workspace,load}'=jsonb_build_object('reference',jsonb_build_object(
                'assignmentId',l.original_id,'assignmentVersion',l.original_version),
                'siteId',p_site,'courierId',p_actor,'items',load.items)
           AND r.result#>>'{workspace,side}'='OPS' AND r.result#>'{workspace,scans,parcelIds}'=load.parcels
           AND r.result#>'{workspace,courierConfirmed}'='true'::jsonb AND r.result#>'{workspace,opsConfirmed}'='true'::jsonb
           AND (r.result#>>'{workspace,completed,movementId}')::uuid=m.id
           AND (r.result#>>'{workspace,completed,confirmedAt}')::timestamptz=m.occurred_at
           AND proof=jsonb_build_object('parcel',q.parcel_id,'original',l.original_id,'version',l.original_version,
              'releaseKey',l.release_operation_id,'firstAttempt',first_try.id,'approval',d.id,'revision',d.revision,
              'firstReason',first_try.reason,'secondReason',second_try.reason,
              'firstAt',proof->>'firstAt','assignedAt',proof->>'assignedAt','secondAt',proof->>'secondAt')
           AND (proof->>'firstAt')::timestamptz=first_try.failed_at
           AND (proof->>'assignedAt')::timestamptz=successor.created_at
           AND (proof->>'secondAt')::timestamptz=second_try.failed_at
    ) THEN RAISE EXCEPTION 'HANDBACK_ORIGINAL_RELEASE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN checked;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_8__station_handback_history_non_cod.sql
-- Original SHA256: 7677624e4564fca758c568a84db17068bd163b9a07627bb7a00b933571c82436
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_before_station_history_read;
REVOKE ALL ON FUNCTION dispatch.handback_before_station_history_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

-- Original clerk recovery only. V95.6 verifies the actor, original command,
-- shipment, scan set and movement first. Never require current possession here.
CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE checked jsonb;
BEGIN
    IF p_mode IS DISTINCT FROM 'STATION_RECEIPT' OR NOT (p_input ? 'stored') THEN
        RETURN dispatch.handback_before_station_history_read(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR p_input->'stored' IS DISTINCT FROM 'true'::jsonb
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    checked:=dispatch.handback_before_station_history_read(
        p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input-'stored');
    IF checked->>'state'='VERIFIED_UNUSED' THEN RETURN checked; END IF;
    IF checked->>'state' IS DISTINCT FROM 'RECORDED'
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    IF NOT EXISTS (
        SELECT FROM orders.pilot_shipment s
        JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.owner_type=s.owner_type
          AND q.consumed_by=s.id AND q.consumed_at IS NOT NULL AND q.cod_selection IS NULL
        WHERE s.id=(p_input#>>'{command,shipment}')::uuid AND NOT (s.quote_snapshot ? 'codSelection')
          AND NOT EXISTS(SELECT FROM finance.cod_obligation o WHERE o.shipment_id=s.id)
          AND ((s.owner_type='PERSONAL' AND s.owner_id=q.owner_id)
            OR (s.owner_type='BUSINESS' AND s.organization_id=q.organization_id AND EXISTS(
                SELECT FROM orders.organization_booking_receipt b WHERE b.target_id=s.id
                  AND b.quote_id=q.id AND b.organization_id=s.organization_id)))
    ) THEN RAISE EXCEPTION 'HANDBACK_NON_COD_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN checked;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_9__station_history_committed_only.sql
-- Original SHA256: adbdf2a53edf87d2e8d424bb42bd80d4b0ea33abda5c578dbab9d41226167766
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Original clerk recovery only. V95.6 verifies the actor, original command,
-- shipment, scan set and movement first. Never require current possession here.
CREATE OR REPLACE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE checked jsonb;
BEGIN
    IF p_mode IS DISTINCT FROM 'STATION_RECEIPT' OR NOT (p_input ? 'stored') THEN
        RETURN dispatch.handback_before_station_history_read(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR p_input->'stored' IS DISTINCT FROM 'true'::jsonb
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    checked:=dispatch.handback_before_station_history_read(
        p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input-'stored');
    IF checked->>'state'='VERIFIED_UNUSED' THEN RETURN checked; END IF;
    IF checked->>'state' IS DISTINCT FROM 'RECORDED'
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    -- The write path needs its own provisional result for the deferred integrity
    -- check. Historical lookup must not issue an Orders proof for that result.
    -- V95.6 binds confirmedAt to the server transaction timestamp. This also
    -- excludes a provisional row inserted under a savepoint with a distinct xmin.
    IF (checked#>>'{result,confirmedAt}')::timestamptz IS NULL
       OR (checked#>>'{result,confirmedAt}')::timestamptz >= transaction_timestamp()
    THEN RAISE EXCEPTION 'HANDBACK_COMMITTED_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
    IF NOT EXISTS (
        SELECT FROM orders.pilot_shipment s
        JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.owner_type=s.owner_type
          AND q.consumed_by=s.id AND q.consumed_at IS NOT NULL AND q.cod_selection IS NULL
        WHERE s.id=(p_input#>>'{command,shipment}')::uuid AND NOT (s.quote_snapshot ? 'codSelection')
          AND NOT EXISTS(SELECT FROM finance.cod_obligation o WHERE o.shipment_id=s.id)
          AND ((s.owner_type='PERSONAL' AND s.owner_id=q.owner_id)
            OR (s.owner_type='BUSINESS' AND s.organization_id=q.organization_id AND EXISTS(
                SELECT FROM orders.organization_booking_receipt b WHERE b.target_id=s.id
                  AND b.quote_id=q.id AND b.organization_id=s.organization_id)))
    ) THEN RAISE EXCEPTION 'HANDBACK_NON_COD_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN checked;
END $$;
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_10__station_handback_queue.sql
-- Original SHA256: b0e0e5170efe68d3d5a9ddf0cb48e1a69716ac72c74fe08b0aeb7d4e73bf66b7
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_before_station_queue_read;
REVOKE ALL ON FUNCTION dispatch.handback_before_station_queue_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

-- BC077-STATION-WEB-1. No new Runtime privilege. The existing actor and Station
-- gates precede pagination. Keep the historical receipt path after transfer.
CREATE INDEX handback_pending_station_idx ON dispatch.handback_courier_confirmation
    (site_id,site_version,id);

CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    v_site bigint;
    sought uuid;
    cursor_id uuid:='00000000-0000-0000-0000-000000000000';
    page_size integer:=1;
    candidate dispatch.handback_courier_confirmation;
    designation jsonb;
    items jsonb:='[]';
    parcels jsonb;
    summary jsonb;
    last_id uuid;
    next_id uuid;
BEGIN
    IF p_mode IS NULL OR p_mode NOT IN ('STATION_PENDING','STATION_DETAIL') THEN
        RETURN dispatch.handback_before_station_queue_read(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false);
    v_site:=(admission->>'stationVersion')::bigint;
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR octet_length(p_input::text)>512
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    IF p_mode='STATION_DETAIL' THEN
        sought:=(p_input->>'confirmation')::uuid;
        IF sought IS NULL OR sought=cursor_id
            OR p_input IS DISTINCT FROM jsonb_build_object('confirmation',sought)
        THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    ELSE
        page_size:=(p_input->>'limit')::integer;
        IF page_size IS NULL OR page_size NOT BETWEEN 1 AND 20
        THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
        IF p_input ? 'after' THEN
            cursor_id:=(p_input->>'after')::uuid;
            IF cursor_id IS NULL OR cursor_id='00000000-0000-0000-0000-000000000000'
                OR p_input IS DISTINCT FROM jsonb_build_object('limit',page_size,'after',cursor_id,'stationVersion',v_site)
                OR NOT EXISTS (SELECT FROM dispatch.handback_courier_confirmation c
                    WHERE c.id=cursor_id AND c.site_id=p_site AND c.site_version=v_site
                      AND c.environment=p_environment AND c.courier_id<>p_actor
                      AND c.confirmed_at<transaction_timestamp())
            THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
        ELSIF p_input IS DISTINCT FROM jsonb_build_object('limit',page_size)
        THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    END IF;

    FOR candidate IN
        SELECT c.* FROM dispatch.handback_courier_confirmation c
         WHERE c.site_id=p_site AND c.site_version=v_site AND c.environment=p_environment
           AND c.courier_id<>p_actor AND c.id>cursor_id AND (sought IS NULL OR c.id=sought)
           AND NOT EXISTS (SELECT FROM dispatch.station_handback_receipt r WHERE r.confirmation_id=c.id)
         ORDER BY c.id LIMIT page_size+1
    LOOP
        IF candidate.confirmed_at>=transaction_timestamp()
        THEN RAISE EXCEPTION 'HANDBACK_COMMITTED_CONFIRMATION_REQUIRED' USING ERRCODE='23514'; END IF;
        PERFORM pg_advisory_xact_lock(hashtextextended(
            'dispatch.handback_request/v1:'||candidate.request_id::text,0));
        IF EXISTS (SELECT FROM dispatch.station_handback_receipt r WHERE r.confirmation_id=candidate.id)
        THEN RAISE EXCEPTION 'HANDBACK_SCOPE_CHANGED' USING ERRCODE='23514'; END IF;
        PERFORM dispatch.require_handback_possession(candidate.request_id,p_site,candidate.courier_id,transaction_timestamp());
        designation:=dispatch.handback_designation(candidate.request_id,p_site,v_site,candidate.courier_id);
        IF designation IS NULL OR jsonb_array_length(designation->'items') IS DISTINCT FROM candidate.item_count
           OR designation->>'shipment' IS DISTINCT FROM candidate.shipment_id::text
           OR NOT EXISTS (
                SELECT FROM orders.pilot_shipment s
                JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.owner_type=s.owner_type
                 AND q.consumed_by=s.id AND q.consumed_at IS NOT NULL AND q.cod_selection IS NULL
                WHERE s.id=candidate.shipment_id AND NOT (s.quote_snapshot ? 'codSelection')
                 AND ((s.owner_type='PERSONAL' AND s.owner_id=q.owner_id)
                   OR (s.owner_type='BUSINESS' AND s.organization_id=q.organization_id)))
        THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
        IF jsonb_array_length(items)=page_size THEN next_id:=last_id; EXIT; END IF;
        summary:=jsonb_build_object('confirmation',candidate.id,'request',candidate.request_id,
                'requestVersion',candidate.request_revision,'shipment',candidate.shipment_id,
                'confirmedAt',candidate.confirmed_at,'count',candidate.item_count);
        IF sought IS NOT NULL THEN
            SELECT jsonb_agg(jsonb_build_object('parcel',p->>'parcel','scan',s.id,
                        'scannedAt',s.scanned_at) ORDER BY p->>'parcel')
              INTO parcels FROM jsonb_array_elements(designation->'items') p
              LEFT JOIN dispatch.station_handback_scan s
                ON s.confirmation_id=candidate.id AND s.parcel_id=(p->>'parcel')::uuid
               AND s.clerk_id=p_actor AND s.scanned_at<transaction_timestamp();
            IF jsonb_array_length(parcels) IS DISTINCT FROM candidate.item_count
            THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
            summary:=summary||jsonb_build_object('parcels',parcels);
        END IF;
        items:=items||jsonb_build_array(summary);
        last_id:=candidate.id;
    END LOOP;

    IF admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false)
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    IF sought IS NOT NULL AND last_id IS NULL
    THEN RAISE EXCEPTION 'HANDBACK_CONFIRMATION_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN jsonb_build_object('stationVersion',v_site,'items',items,'next',next_id);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_11__courier_handback_pending.sql
-- Original SHA256: 0143cb54455262fdfe0e2433bf7ae3a19a6a714a84f6fddffdc43310baa2ac45
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_before_courier_pending;
REVOKE ALL ON FUNCTION dispatch.handback_before_courier_pending(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

-- BC077-COURIER-PENDING-1. One Orders revision in the authenticated Courier's
-- Station. The only new projection is a boolean. Keep receipt keys private.
CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    wanted uuid;
    designation jsonb;
    confirmed dispatch.handback_courier_confirmation;
    proof jsonb;
    pending boolean;
BEGIN
    IF p_mode IS DISTINCT FROM 'COURIER_PENDING' THEN
        RETURN dispatch.handback_before_courier_pending(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,true);
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR octet_length(p_input::text)>256
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    BEGIN
        wanted:=(p_input->>'request')::uuid;
    EXCEPTION WHEN invalid_text_representation THEN
        RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
    END;
    IF wanted IS NULL OR wanted='00000000-0000-0000-0000-000000000000'
       OR p_input IS DISTINCT FROM jsonb_build_object('request',wanted,'requestVersion',1)
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.handback_request/v1:'||wanted::text,0));
    designation:=dispatch.handback_designation(wanted,p_site,(admission->>'stationVersion')::bigint,p_actor);
    IF designation IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514'; END IF;
    SELECT * INTO confirmed FROM dispatch.handback_courier_confirmation WHERE request_id=wanted;
    pending:=NOT FOUND;
    IF pending THEN
        IF NOT EXISTS (
            SELECT FROM orders.pilot_shipment s
            JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.owner_type=s.owner_type
              AND q.consumed_by=s.id AND q.consumed_at IS NOT NULL AND q.cod_selection IS NULL
            WHERE s.id=(designation->>'shipment')::uuid AND NOT (s.quote_snapshot ? 'codSelection')
              AND NOT EXISTS(SELECT FROM finance.cod_obligation o WHERE o.shipment_id=s.id)
              AND ((s.owner_type='PERSONAL' AND s.owner_id=q.owner_id)
                OR (s.owner_type='BUSINESS' AND s.organization_id=q.organization_id AND EXISTS(
                    SELECT FROM orders.organization_booking_receipt b WHERE b.target_id=s.id
                      AND b.quote_id=q.id AND b.organization_id=s.organization_id)))
        ) THEN RAISE EXCEPTION 'HANDBACK_NON_COD_REQUIRED' USING ERRCODE='23514'; END IF;
        PERFORM dispatch.require_handback_possession(wanted,p_site,p_actor,transaction_timestamp());
    ELSE
        IF confirmed.confirmed_at>=transaction_timestamp()
        THEN RAISE EXCEPTION 'HANDBACK_COMMITTED_CONFIRMATION_REQUIRED' USING ERRCODE='23514'; END IF;
        -- Reuse the historical non-COD, audit and receipt checks even after Station receipt.
        proof:=dispatch.handback_before_courier_pending(
            p_actor,p_session,p_auth,p_environment,p_site,'COURIER_RECEIPT',
            jsonb_build_object('key',confirmed.operation_key,'command',designation,'stored',true));
        IF proof->>'state' IS DISTINCT FROM 'RECORDED' OR proof->'verifiedNonCod' IS DISTINCT FROM 'true'::jsonb
           OR proof#>>'{stored,id}' IS DISTINCT FROM confirmed.id::text
        THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    END IF;
    IF admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,true)
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN to_jsonb(pending);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_12__station_handback_receipt_locator.sql
-- Original SHA256: 87e823d94e593b169ad798ca44bd8e454b42d4735e40cfc138f3aa7e726e00eb
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_before_station_locator;
REVOKE ALL ON FUNCTION dispatch.handback_before_station_locator(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

-- Resolve only the missing internal revision for a recorded command of this clerk.
-- Use the historical verifier for exact scans, command, audit, movement and non-COD.
CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    operation_id uuid;
    confirmation dispatch.handback_courier_confirmation;
    command jsonb;
    checked jsonb;
BEGIN
    IF p_mode IS DISTINCT FROM 'STATION_LOCATOR' THEN
        RETURN dispatch.handback_before_station_locator(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false);
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR octet_length(p_input::text)>65536
       OR jsonb_typeof(p_input->'scanIds') IS DISTINCT FROM 'array'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    BEGIN
        operation_id:=(p_input->>'key')::uuid;
    EXCEPTION WHEN invalid_text_representation THEN
        RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
    END;
    IF operation_id IS NULL OR operation_id='00000000-0000-0000-0000-000000000000'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.station_command_receipt/v1:'||
        p_actor::text||':'||p_site::text||':'||operation_id::text,0));
    SELECT c.* INTO confirmation FROM dispatch.station_handback_receipt r
      JOIN dispatch.handback_courier_confirmation c ON c.id=r.confirmation_id
     WHERE r.clerk_id=p_actor AND r.site_id=p_site AND r.operation_key=operation_id
       AND r.site_version=(admission->>'stationVersion')::bigint AND c.environment=p_environment
       AND r.confirmed_at<transaction_timestamp();
    IF NOT FOUND OR p_input IS DISTINCT FROM jsonb_build_object(
        'key',operation_id,'stationVersion',confirmation.site_version,'confirmation',confirmation.id,
        'shipment',confirmation.shipment_id,'scanIds',p_input->'scanIds','confirmed',true)
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    command:=(p_input-'key')||jsonb_build_object(
        'request',confirmation.request_id,'requestVersion',confirmation.request_revision);
    checked:=dispatch.handback_before_station_locator(p_actor,p_session,p_auth,p_environment,p_site,
        'STATION_RECEIPT',jsonb_build_object('key',operation_id,'command',command,'stored',true));
    IF checked->>'state' IS DISTINCT FROM 'RECORDED'
       OR admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false)
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN jsonb_build_object('stationVersion',confirmation.site_version,
        'request',confirmation.request_id,'requestVersion',confirmation.request_revision);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_13__station_handback_original_proof.sql
-- Original SHA256: 8733edc73d4591075d6efed9f16957382a8a799bc612ffe20455148f125a1e3b
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_before_station_proof;
REVOKE ALL ON FUNCTION dispatch.handback_before_station_proof(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

-- V95.10 admits the receiving clerk, locks the pending request and verifies
-- non-COD, current assignment, terminal absence and Courier possession.
-- Verify V73 release and V94 lineage privately. No release credentials in the request or result.
CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    pending jsonb;
    confirmed dispatch.handback_courier_confirmation;
    wanted uuid;
    matches boolean;
BEGIN
    IF p_mode IS DISTINCT FROM 'STATION_ORIGINAL_PROOF' THEN
        RETURN dispatch.handback_before_station_proof(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR octet_length(p_input::text)>2048
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    pending:=dispatch.handback_before_station_proof(p_actor,p_session,p_auth,p_environment,p_site,
        'STATION_DETAIL',jsonb_build_object('confirmation',p_input->'confirmation'));
    SELECT * INTO STRICT confirmed FROM dispatch.handback_courier_confirmation c
     WHERE c.id=(pending#>>'{items,0,confirmation}')::uuid AND c.site_id=p_site
       AND c.site_version=(pending->>'stationVersion')::bigint AND c.environment=p_environment;
    wanted:=(p_input->>'parcel')::uuid;
    SELECT EXISTS (
        SELECT FROM orders.handback_request_item q
        JOIN orders.failed_delivery_source f ON f.id=q.source_id AND f.parcel_id=q.parcel_id
        JOIN orders.failed_delivery_attempt second_try ON second_try.id=q.attempt_id
          AND second_try.source_id=f.id AND second_try.attempt_number=2
        JOIN dispatch.delivery_reattempt_link l ON l.assignment_id=second_try.assignment_id
          AND l.assignment_version=second_try.assignment_version AND l.source_id=f.id
          AND l.original_id=f.assignment_id AND l.original_version=f.assignment_version
          AND l.parcel_id=q.parcel_id AND l.shipment_id=q.shipment_id
          AND l.movement_id=f.movement_id AND l.release_operation_id=f.release_operation_id
          AND l.custody_version=f.custody_version
        JOIN dispatch.delivery_assignment successor ON successor.id=l.assignment_id AND successor.version=l.assignment_version
          AND successor.site_id=p_site AND successor.courier_id=confirmed.courier_id AND successor.environment=p_environment
        JOIN orders.failed_delivery_attempt first_try ON first_try.id=l.attempt_id AND first_try.source_id=f.id
          AND first_try.attempt_number=1 AND first_try.courier_confirmed
          AND first_try.assignment_id=l.original_id AND first_try.assignment_version=l.original_version
        JOIN orders.failed_delivery_disposition d ON d.id=l.decision_id AND d.kind='REATTEMPT_APPROVED'
          AND d.attempt_id=first_try.id AND d.attempt_history=first_try.history_version
          AND first_try.reason IN ('RECIPIENT_ABSENT','RECIPIENT_RESCHEDULED')
          AND successor.created_at>=first_try.failed_at AND successor.created_at<first_try.failed_at+interval '24 hours'
          AND d.decided_at<=successor.created_at AND successor.created_at<=second_try.failed_at
        JOIN dispatch.custody_movement m ON m.id=l.movement_id AND m.occurred_at<=first_try.failed_at
          AND m.movement_kind='STATION_DELIVERY_RELEASE' AND m.origin_site_id=p_site AND m.driver_id=confirmed.courier_id
        JOIN dispatch.delivery_release_confirmation o ON o.id=m.release_ops_confirmation_id AND o.side='OPS'
          AND o.operation_key=l.release_operation_id AND o.actor_id<>confirmed.courier_id AND o.site_id=p_site
        JOIN dispatch.station_command_receipt r ON r.actor_id=o.actor_id AND r.site_id=p_site
          AND r.operation_key=o.operation_key AND r.operation='RELEASE_OPS_CONFIRM' AND r.environment=p_environment
          AND r.target_id=l.original_id AND r.result_version=l.original_version AND r.created_at=m.occurred_at
          AND r.session_id=o.session_id AND r.security_version=o.security_version
        JOIN dispatch.station_command_audit a ON a.id=r.audit_id
          AND (a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,
              a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at)
            =(r.actor_id,r.site_id,r.operation_key,r.session_id,r.security_version,r.request_id,
              r.operation,r.target_id,r.result_version,r.input_digest,r.created_at)
        JOIN LATERAL (
            SELECT jsonb_agg(jsonb_build_object('binding',jsonb_build_object('parcelId',i.parcel_id,
                'shipmentId',i.shipment_id),'custodyVersion',i.custody_version) ORDER BY i.parcel_id) AS items,
                jsonb_agg(i.parcel_id ORDER BY i.parcel_id) AS parcels, count(*) AS total
              FROM dispatch.delivery_assignment_item i
              JOIN dispatch.custody_movement_item mi ON mi.movement_id=m.id AND mi.parcel_id=i.parcel_id
                AND mi.shipment_id=i.shipment_id AND mi.previous_version=i.custody_version
                AND mi.current_version=i.custody_version+1
             WHERE i.assignment_id=l.original_id AND i.assignment_version=l.original_version
        ) load ON load.total>0
         WHERE q.request_id=confirmed.request_id AND q.parcel_id=wanted AND q.courier_id=confirmed.courier_id
           AND load.total=(SELECT count(*) FROM dispatch.delivery_assignment_item i
                WHERE i.assignment_id=l.original_id AND i.assignment_version=l.original_version)
           AND load.total=(SELECT count(*) FROM dispatch.custody_movement_item i WHERE i.movement_id=m.id)
           AND r.result->'receipt'=jsonb_build_object('operationId',l.release_operation_id,
                'assignmentId',l.original_id,'assignmentVersion',l.original_version,'operation','CONFIRM','replayed',false)
           AND r.result#>'{workspace,load}'=jsonb_build_object('reference',jsonb_build_object(
                'assignmentId',l.original_id,'assignmentVersion',l.original_version),
                'siteId',p_site,'courierId',confirmed.courier_id,'items',load.items)
           AND r.result#>>'{workspace,side}'='OPS' AND r.result#>'{workspace,scans,parcelIds}'=load.parcels
           AND r.result#>'{workspace,courierConfirmed}'='true'::jsonb AND r.result#>'{workspace,opsConfirmed}'='true'::jsonb
           AND (r.result#>>'{workspace,completed,movementId}')::uuid=m.id
           AND (r.result#>>'{workspace,completed,confirmedAt}')::timestamptz=m.occurred_at
           AND NOT EXISTS(SELECT FROM finance.cod_obligation b WHERE b.shipment_id=q.shipment_id)
           AND p_input=jsonb_build_object('confirmation',confirmed.id,'stationVersion',confirmed.site_version,
               'parcel',q.parcel_id,'shipment',q.shipment_id,'movement',m.id,'custodyVersion',l.custody_version,
               'original',l.original_id,'version',l.original_version,'successor',l.assignment_id,
               'successorVersion',l.assignment_version,'source',l.source_id,'firstAttempt',first_try.id,
               'approval',d.id,'revision',d.revision,'secondAttempt',second_try.id)
    ) INTO matches;
    IF pending->'stationVersion' IS DISTINCT FROM
        (dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false)->'stationVersion')
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN to_jsonb(matches);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_14__return_decision_assignment.sql
-- Original SHA256: 00223cdf118ae7bfbb15e4b8336134585003f271acf53195db44bb3a0c72991a
-- Isolated T14 fixture only. No Runtime entry point and no seeded authority.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='identity';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_namespace WHERE nspname='dispatch' AND pg_get_userbyid(nspowner)=writer)
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege(writer,'identity.station_operations_session_bound(uuid,uuid,bigint,text)','EXECUTE')
       OR to_regprocedure('dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)') IS NULL
    THEN RAISE EXCEPTION 'T14_TEST_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Only the fixture owner manages assignments. One row per principal and action revision
-- prevents a concurrent second assignment appearing under a READ COMMITTED reader.
CREATE TABLE identity.return_decision_assignment (
    id uuid PRIMARY KEY CHECK(id <> '00000000-0000-0000-0000-000000000000'),
    version bigint NOT NULL CHECK(version > 0),
    realm_id uuid NOT NULL REFERENCES identity.realm(id),
    actor_id uuid NOT NULL REFERENCES identity.user_account(id),
    action_id uuid NOT NULL CHECK(action_id <> '00000000-0000-0000-0000-000000000000'),
    action_revision bigint NOT NULL CHECK(action_revision > 0),
    permission text NOT NULL CHECK(permission='ORDER_RETURN_DECIDE'),
    valid_from timestamptz NOT NULL CHECK(isfinite(valid_from)),
    valid_until timestamptz NOT NULL CHECK(isfinite(valid_until) AND valid_from < valid_until),
    revoked_at timestamptz CHECK(isfinite(revoked_at)),
    UNIQUE(realm_id,actor_id,action_id,action_revision)
);
REVOKE ALL ON identity.return_decision_assignment FROM PUBLIC,"${runtimeRole}";

-- The existing Dispatch DEFINER and this INVOKER share the verified NOLOGIN owner.
-- Recheck time after taking the locks, including on the caller's final pre-commit read.
CREATE FUNCTION identity.require_current_return_decider(
    p_actor uuid, p_session uuid, p_auth bigint, p_environment text, p_action uuid, p_revision bigint
) RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE
    duty identity.return_decision_assignment;
    stamp timestamptz;
BEGIN
    IF p_environment IS DISTINCT FROM 'TEST'
       OR identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) IS NOT TRUE
    THEN RETURN false; END IF;

    PERFORM 1 FROM identity.user_account a
      JOIN identity.local_staff_principal p ON p.account_id=a.id
      JOIN identity.auth_session s ON s.account_id=a.id
     WHERE a.id=p_actor AND a.auth_version=p_auth AND p.purpose='OPERATIONS'
       AND p.environment='TEST' AND p.state='ACTIVE' AND s.id=p_session
       AND s.audience='OPS' AND s.auth_version=p_auth AND s.revoked_at IS NULL
       AND s.last_activity_at<=clock_timestamp()
       FOR SHARE OF a,p,s;
    IF NOT FOUND THEN RETURN false; END IF;

    -- V59 verifies the Staff environment's physical database binding. Require that
    -- same database and system identifier on the active TEST realm.
    SELECT d.* INTO duty FROM identity.return_decision_assignment d
      JOIN identity.local_admin_environment e ON e.realm_id=d.realm_id
      JOIN identity.realm r ON r.id=e.realm_id
      JOIN identity.local_staff_environment f ON f.singleton AND f.enabled
       AND f.environment=e.environment AND f.database_oid=e.database_oid
       AND f.database_name=e.database_name AND f.system_identifier::text=e.system_identifier
     WHERE e.singleton AND e.environment='TEST' AND e.state='ACTIVE' AND r.status='ACTIVE'
       AND d.actor_id=p_actor AND d.action_id=p_action AND d.action_revision=p_revision
       AND d.permission='ORDER_RETURN_DECIDE' AND d.revoked_at IS NULL
       FOR SHARE OF d,e,r,f;
    IF NOT FOUND THEN RETURN false; END IF;
    stamp:=clock_timestamp();
    RETURN duty.valid_from<=stamp AND stamp<duty.valid_until
       AND identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) IS TRUE;
END $$;
REVOKE ALL ON FUNCTION identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)
    FROM PUBLIC,"${runtimeRole}";
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/return-action-migration/V95_15__shipment_action_and_return_check.sql
-- Original SHA256: 335476eb85d507d6b777db29cd0faa358ac7ddeccadea3af2fd79b82a0ee83d3
-- Group E / T14-CURRENT-ISOLATED-1. Test-only Orders prerequisites for
-- Dispatch's T14_CURRENT mode. Never a Station receipt or a Return approval.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='orders';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR writer IS DISTINCT FROM (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR to_regclass('orders.handback_request_item') IS NULL
       OR NOT has_function_privilege('${runtimeRole}','pg_catalog.pg_advisory_xact_lock(bigint)','EXECUTE')
    THEN RAISE EXCEPTION 'RETURN_ACTION_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

CREATE TABLE orders.shipment_action_revision (
    revision_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    action_id uuid NOT NULL,
    revision bigint NOT NULL CHECK (revision>0),
    kind text NOT NULL CHECK (kind IN ('CANCEL','RETURN')),
    shipment_id uuid NOT NULL REFERENCES orders.pilot_shipment(id),
    current_booking_ref uuid NOT NULL,
    source_ref uuid NOT NULL,
    source_version bigint NOT NULL CHECK (source_version>0),
    reason_code text NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    decision text NOT NULL,
    origin_kind text,
    origin_ref uuid,
    origin_version bigint,
    requester_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    original_key uuid NOT NULL,
    content_digest bytea NOT NULL CHECK (octet_length(content_digest)=32),
    audit_id uuid NOT NULL UNIQUE,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (action_id,revision),
    UNIQUE (revision_id,shipment_id),
    UNIQUE (actor_id,original_key),
    CHECK ('00000000-0000-0000-0000-000000000000'::uuid NOT IN
        (revision_id,action_id,shipment_id,current_booking_ref,source_ref,requester_id,actor_id,original_key,audit_id)),
    CHECK (((kind='CANCEL' AND num_nonnulls(origin_kind,origin_ref,origin_version)=0)
        OR (kind='RETURN' AND origin_kind IN ('DROP_OFF','PICKUP') AND origin_ref IS NOT NULL
            AND origin_ref<>'00000000-0000-0000-0000-000000000000'::uuid AND origin_version>0)) IS TRUE)
);

CREATE TABLE orders.shipment_action_item (
    revision_id uuid NOT NULL,
    shipment_id uuid NOT NULL,
    parcel_id uuid NOT NULL,
    restriction_revision bigint NOT NULL,
    previous_decision_ref uuid REFERENCES orders.shipment_action_revision(revision_id),
    handback_receipt_ref uuid,
    PRIMARY KEY (revision_id,parcel_id),
    FOREIGN KEY (revision_id,shipment_id) REFERENCES orders.shipment_action_revision(revision_id,shipment_id),
    FOREIGN KEY (parcel_id,shipment_id) REFERENCES orders.pilot_parcel(id,shipment_id),
    FOREIGN KEY (parcel_id,restriction_revision) REFERENCES orders.delivery_restriction_revision(parcel_id,revision)
);
CREATE INDEX action_item_parcel ON orders.shipment_action_item(parcel_id,revision_id);

-- Only a request may be staged in this increment. No caller can append a
-- decision, claim a physical receipt, or add items after the request commits.
CREATE FUNCTION orders.guard_shipment_action() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
DECLARE item record;
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'ACTION_IMMUTABLE' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='shipment_action_item' THEN
        IF NEW.previous_decision_ref IS NOT NULL OR NEW.handback_receipt_ref IS NOT NULL OR NOT EXISTS (
            SELECT FROM orders.shipment_action_revision a
            WHERE a.revision_id=NEW.revision_id AND a.shipment_id=NEW.shipment_id
              AND a.xmin=pg_current_xact_id()::xid)
        THEN RAISE EXCEPTION 'ACTION_ITEM_NOT_CURRENT' USING ERRCODE='23514'; END IF;
        RETURN NEW;
    END IF;
    IF TG_WHEN='BEFORE' THEN
        IF NEW.revision<>1 OR NEW.decision<>'REQUESTED' OR NEW.actor_id<>NEW.requester_id
        THEN RAISE EXCEPTION 'ACTION_REQUEST_ONLY' USING ERRCODE='23514'; END IF;
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||NEW.action_id::text,0));
        IF NOT EXISTS (
            SELECT FROM orders.pilot_shipment s JOIN pricing.pilot_quote q ON q.id=s.quote_id
            WHERE s.id=NEW.shipment_id AND s.booking_state='CONFIRMED' AND q.consumed_by=s.id
              AND NEW.source_ref=coalesce(s.draft_id,s.organization_preparation_id)
              AND NEW.source_version=s.draft_version AND q.owner_type=s.owner_type AND to_jsonb(q)->>'cod_selection' IS NULL
              AND ((s.owner_type='PERSONAL' AND s.owner_id=NEW.requester_id AND EXISTS (
                    SELECT FROM orders.pilot_booking_receipt b WHERE b.shipment_id=s.id
                      AND b.owner_id=s.owner_id AND b.quote_id=q.id AND b.operation_key=NEW.current_booking_ref))
                OR (s.owner_type='BUSINESS' AND EXISTS (
                    SELECT FROM orders.organization_booking_receipt b WHERE b.target_id=s.id
                      AND b.organization_id=s.organization_id AND b.quote_id=q.id AND b.operation_key=NEW.current_booking_ref))))
        THEN RAISE EXCEPTION 'ACTION_BOOKING_REQUIRED' USING ERRCODE='23514'; END IF;
        NEW.recorded_at:=clock_timestamp();
        RETURN NEW;
    END IF;
    IF NOT EXISTS (SELECT FROM orders.shipment_action_item WHERE revision_id=NEW.revision_id)
    THEN RAISE EXCEPTION 'ACTION_ITEMS_REQUIRED' USING ERRCODE='23514'; END IF;
    FOR item IN SELECT * FROM orders.shipment_action_item WHERE revision_id=NEW.revision_id ORDER BY parcel_id LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.delivery_restriction_revision/v1:'||item.parcel_id::text,0));
        IF NOT EXISTS (SELECT FROM orders.delivery_restriction_revision r WHERE r.shipment_id=NEW.shipment_id
                AND r.parcel_id=item.parcel_id AND r.revision=item.restriction_revision
                AND r.booking_operation_key=NEW.current_booking_ref)
           OR EXISTS (SELECT FROM orders.delivery_restriction_revision r WHERE r.parcel_id=item.parcel_id
                AND r.revision>item.restriction_revision)
           OR EXISTS (SELECT FROM orders.shipment_action_item i
                JOIN orders.shipment_action_revision a ON a.revision_id=i.revision_id
                WHERE i.parcel_id=item.parcel_id AND i.revision_id<>NEW.revision_id AND a.decision='REQUESTED'
                  AND NOT EXISTS (SELECT FROM orders.shipment_action_revision b
                                  WHERE b.action_id=a.action_id AND b.revision>a.revision))
        THEN RAISE EXCEPTION 'ACTION_PARCEL_CONFLICT' USING ERRCODE='23514'; END IF;
    END LOOP;
    RETURN NULL;
END $guard$;
REVOKE ALL ON FUNCTION orders.guard_shipment_action() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER action_request BEFORE INSERT ON orders.shipment_action_revision
    FOR EACH ROW EXECUTE FUNCTION orders.guard_shipment_action();
CREATE TRIGGER action_item BEFORE INSERT ON orders.shipment_action_item
    FOR EACH ROW EXECUTE FUNCTION orders.guard_shipment_action();
CREATE CONSTRAINT TRIGGER action_complete AFTER INSERT ON orders.shipment_action_revision
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION orders.guard_shipment_action();
CREATE TRIGGER immutable_action BEFORE UPDATE OR DELETE OR TRUNCATE ON orders.shipment_action_revision
    FOR EACH STATEMENT EXECUTE FUNCTION orders.guard_shipment_action();
CREATE TRIGGER immutable_action_item BEFORE UPDATE OR DELETE OR TRUNCATE ON orders.shipment_action_item
    FOR EACH STATEMENT EXECUTE FUNCTION orders.guard_shipment_action();

REVOKE ALL ON orders.shipment_action_revision,orders.shipment_action_item FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON orders.shipment_action_revision,orders.shipment_action_item TO "${runtimeRole}";

-- Identity must lock the session and the exact duty first. This function
-- proves only the Orders prerequisite. Dispatch independently verifies
-- committed receipt, Station, movement and current physical custody next.
CREATE FUNCTION orders.require_current_return_action(
    p_actor uuid, p_action uuid, p_revision bigint, p_shipment uuid, p_expected jsonb
) RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $check$
DECLARE
    a orders.shipment_action_revision;
    item record;
    actual jsonb;
    matches integer;
    n integer:=0;
BEGIN
    IF current_setting('transaction_isolation')<>'read committed'
       OR num_nulls(p_actor,p_action,p_revision,p_shipment,p_expected)<>0
       OR p_actor='00000000-0000-0000-0000-000000000000'::uuid
       OR jsonb_typeof(p_expected)<>'array' THEN RETURN FALSE; END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||p_action::text,0));
    SELECT * INTO a FROM orders.shipment_action_revision r
        WHERE r.action_id=p_action AND r.xmin<>pg_current_xact_id()::xid
        ORDER BY r.revision DESC LIMIT 1;
    IF NOT FOUND OR a.revision<>p_revision OR a.shipment_id<>p_shipment
       OR a.kind<>'RETURN' OR a.decision<>'REQUESTED' OR a.requester_id=p_actor
       OR EXISTS (SELECT FROM orders.shipment_action_revision r
                  WHERE r.action_id=p_action AND r.revision>p_revision)
    THEN RETURN FALSE; END IF;

    -- Never pick a return destination from the most recent Station.
    IF a.origin_kind='DROP_OFF' THEN
        IF NOT EXISTS (
            SELECT FROM dispatch.pilot_intake_acceptance i
            JOIN dispatch.carrier_site_version v ON (v.id,v.site_id)=(i.site_version_id,i.site_id)
            JOIN orders.pilot_shipment s ON s.id=i.shipment_id
            JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.consumed_by=s.id
            WHERE i.shipment_id=p_shipment AND i.site_id=a.origin_ref AND v.version=a.origin_version
              AND i.station_code=q.drop_off_code AND i.environment='TEST' AND i.inspection='MATCHED'
        ) THEN RETURN FALSE; END IF;
    ELSIF a.origin_kind='PICKUP' THEN
        IF to_regclass('orders.pickup_request_revision') IS NULL THEN RETURN FALSE; END IF;
        IF NOT EXISTS (SELECT FROM orders.pickup_request_revision r WHERE r.shipment_id=p_shipment
            AND r.operation='BOOK' AND r.request_id=a.origin_ref AND r.revision=a.origin_version
            AND r.revision=1 AND r.operation_key=a.current_booking_ref)
        THEN RETURN FALSE; END IF;
    ELSE RETURN FALSE;
    END IF;

    -- Read the actual set first. Never take keys or lock order from the supplied array.
    FOR item IN SELECT parcel_id FROM orders.shipment_action_item
                WHERE revision_id=a.revision_id ORDER BY parcel_id LOOP
        n:=n+1;
        PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||item.parcel_id::text,0));
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||item.parcel_id::text,0));
    END LOOP;
    IF n=0 OR n<>jsonb_array_length(p_expected) THEN RETURN FALSE; END IF;

    SELECT count(*),jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'designationId',h.id,
            'designationVersion',h.revision) ORDER BY i.parcel_id)
    INTO matches,actual
    FROM orders.shipment_action_item i
    JOIN orders.handback_request_item b ON (b.shipment_id,b.parcel_id)=(i.shipment_id,i.parcel_id)
    JOIN orders.handback_request h ON h.id=b.request_id AND h.shipment_id=i.shipment_id
    JOIN orders.failed_delivery_disposition d ON d.request_id=h.id AND d.attempt_id=b.attempt_id
           AND d.source_id=b.source_id AND d.kind='HANDBACK'
    JOIN orders.failed_delivery_source f ON f.id=b.source_id AND f.environment='TEST'
    JOIN orders.delivery_restriction_revision r ON (r.parcel_id,r.revision)=(i.parcel_id,i.restriction_revision)
    JOIN orders.terminal_delivery_revision t ON (t.shipment_id,t.parcel_id)=(i.shipment_id,i.parcel_id)
    JOIN orders.terminal_delivery_source ts ON ts.reference=t.source_reference
        AND ts.environment='TEST' AND ts.schema_version='TERMINAL_DELIVERY_SOURCE_1'
        AND ts.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND ts.policy_version='1'
    WHERE i.revision_id=a.revision_id AND i.shipment_id=p_shipment AND r.shipment_id=p_shipment
      AND h.xmin<>pg_current_xact_id()::xid AND d.xmin<>pg_current_xact_id()::xid
      AND r.booking_operation_key=a.current_booking_ref AND t.booking_operation_key=a.current_booking_ref
      AND r.policy_reference='M3-OPS09A-LOCAL-20261204' AND r.policy_version='1'
      AND r.restriction_disposition='CLEAR' AND r.hold_disposition='CLEAR'
      AND r.cancellation_disposition='CLEAR' AND r.return_disposition='CLEAR'
      AND t.observation='NONE' AND t.revision=1
      AND NOT EXISTS (SELECT FROM orders.delivery_restriction_revision newer
                      WHERE newer.parcel_id=i.parcel_id AND newer.revision>r.revision)
      AND NOT EXISTS (SELECT FROM orders.terminal_delivery_revision newer
                      WHERE newer.parcel_id=i.parcel_id AND newer.revision>t.revision)
      AND NOT EXISTS (SELECT FROM orders.delivery_attempt complete WHERE complete.parcel_id=i.parcel_id)
      AND NOT EXISTS (SELECT FROM orders.delivery_pod_evidence pod WHERE pod.parcel_id=i.parcel_id);
    RETURN matches=n AND (actual=p_expected) IS TRUE;
END $check$;
REVOKE ALL ON FUNCTION orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)
    FROM PUBLIC,"${runtimeRole}";

-- Reused reviewed input: app/backend/src/test/resources/handback-migration/V95_16__station_handback_current_return.sql
-- Original SHA256: 72eff5f12a7507ee4977f8c78d5a89472b4eb67c87858a3240fdd1d40cc95967
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege(writer,'identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)','EXECUTE')
       OR NOT has_function_privilege(writer,'orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)','EXECUTE')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_before_current_return;
REVOKE ALL ON FUNCTION dispatch.handback_before_current_return(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

-- Read only the complete, committed proof. Other modes retain their own admission.
CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    action_id uuid;
    action_revision bigint;
    shipment uuid;
    expected jsonb;
    parcel uuid;
    stamp timestamptz;
    proof jsonb;
BEGIN
    IF p_mode IS DISTINCT FROM 'T14_CURRENT' THEN
        RETURN dispatch.handback_before_current_return(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    IF current_setting('transaction_isolation')<>'read committed'
       OR p_environment IS DISTINCT FROM 'TEST' OR p_site IS NULL
       OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
       OR jsonb_typeof(p_input->'expected') IS DISTINCT FROM 'array'
       OR jsonb_array_length(p_input->'expected')=0
    THEN RAISE EXCEPTION 'RETURN_SELECTION_REQUIRED' USING ERRCODE='42501'; END IF;
    action_id:=(p_input->>'actionId')::uuid;
    action_revision:=(p_input->>'revision')::bigint;
    shipment:=(p_input->>'shipmentId')::uuid;
    expected:=p_input->'expected';
    IF p_input IS DISTINCT FROM jsonb_build_object('actionId',action_id,'revision',action_revision,
            'shipmentId',shipment,'expected',expected)
       OR identity.require_current_return_decider(p_actor,p_session,p_auth,p_environment,
            action_id,action_revision) IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    IF orders.require_current_return_action(p_actor,action_id,action_revision,shipment,expected) IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_ACTION_REQUIRED' USING ERRCODE='42501'; END IF;

    -- Orders holds restriction and terminal locks. Take assignment and custody
    -- locks in PostgreSQL UUID order, then take a fresh snapshot for the proof.
    PERFORM pg_advisory_xact_lock_shared(730021,1);
    FOR parcel IN SELECT (item->>'parcelId')::uuid FROM jsonb_array_elements(expected) item ORDER BY 1
    LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment_revision/v1:'||parcel::text,0));
        PERFORM 1 FROM dispatch.pilot_custody c WHERE c.parcel_id=parcel AND c.shipment_id=shipment FOR UPDATE;
        IF NOT FOUND THEN RAISE EXCEPTION 'RETURN_CUSTODY_REQUIRED' USING ERRCODE='42501'; END IF;
    END LOOP;

    stamp:=clock_timestamp();
    SELECT jsonb_agg(jsonb_build_object(
        'shipmentId',r.shipment_id,'parcelId',i.parcel_id,'designationId',r.request_id,
        'designationVersion',c.request_revision,'receiptId',r.id,'stationId',r.site_id,
        'stationVersion',r.site_version,'movementId',r.movement_id,'custodyVersion',i.current_version,
        'confirmedAt',r.confirmed_at) ORDER BY i.parcel_id) INTO proof
    FROM jsonb_array_elements(expected) e
    JOIN dispatch.station_handback_item i ON i.parcel_id=(e->>'parcelId')::uuid
        AND i.request_id=(e->>'designationId')::uuid
    JOIN dispatch.station_handback_receipt r ON r.id=i.receipt_id AND r.shipment_id=shipment
        AND r.site_id=p_site AND r.confirmed_at<=stamp
    JOIN dispatch.handback_courier_confirmation c ON c.id=r.confirmation_id
        AND c.environment='TEST' AND c.request_revision=(e->>'designationVersion')::bigint
        AND c.confirmed_at<=r.confirmed_at
    JOIN dispatch.carrier_site s ON s.id=r.site_id AND s.type='STATION'
    JOIN dispatch.carrier_site_version v ON v.site_id=s.id AND v.version=r.site_version
        AND v.state='ACTIVE' AND v.environment='TEST' AND v.effective_from<=stamp
        AND (v.effective_to IS NULL OR v.effective_to>stamp)
        AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                        WHERE x.site_id=s.id AND x.effective_from<=stamp)
    JOIN dispatch.custody_movement m ON m.id=r.movement_id AND m.movement_kind='STATION_HANDBACK'
        AND m.driver_id=r.courier_id AND m.environment='TEST' AND m.occurred_at=r.confirmed_at
    JOIN dispatch.custody_movement_item b ON b.movement_id=m.id AND b.parcel_id=i.parcel_id
        AND b.shipment_id=shipment AND b.previous_version=i.previous_version AND b.current_version=i.current_version
    JOIN dispatch.pilot_custody h ON h.parcel_id=i.parcel_id AND h.shipment_id=shipment
        AND h.current_holder_kind='SITE' AND h.current_site_code=s.code AND h.current_courier_id IS NULL
        AND h.current_movement_id=r.movement_id AND h.custody_version=i.current_version
    WHERE pg_current_xact_id()::xid NOT IN (r.xmin,i.xmin,c.xmin,m.xmin,b.xmin,h.xmin);
    IF jsonb_array_length(proof) IS DISTINCT FROM jsonb_array_length(expected)
       OR identity.require_current_return_decider(p_actor,p_session,p_auth,p_environment,
            action_id,action_revision) IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_PROOF_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN proof;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/return-action-migration/V95_17__orders_return_routing_proof.sql
-- Original SHA256: 5c111929b272d2d8dcd9577bb8c80b9e66bcd70ebe88807c0299a31aa6b300c1
-- TEST composition for the existing Dispatch owner. No new entry point for the runtime.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='orders';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR writer IS DISTINCT FROM (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR to_regclass('orders.shipment_action_item') IS NULL
       OR to_regprocedure('orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)') IS NULL
    THEN RAISE EXCEPTION 'RETURN_ROUTE_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Dispatch must first authorize the live planner, then check its own physical facts
-- against this selection. This predicate does not authorize a trip or issue a movement.
CREATE FUNCTION orders.require_current_return_routing(
    p_planner uuid, p_action uuid, p_revision bigint, p_shipment uuid, p_expected jsonb
) RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $route$
DECLARE
    a orders.shipment_action_revision;
    parent_id uuid;
    item record;
    n integer:=0;
    actual jsonb;
    matched integer;
    tx xid:=pg_current_xact_id()::xid;
BEGIN
    IF current_setting('transaction_isolation')<>'read committed'
       OR num_nulls(p_planner,p_action,p_revision,p_shipment,p_expected)<>0 OR p_revision<>2
       OR p_planner='00000000-0000-0000-0000-000000000000'::uuid
       OR jsonb_typeof(p_expected) IS DISTINCT FROM 'array' THEN RETURN FALSE; END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||p_action::text,0));
    SELECT * INTO a FROM orders.shipment_action_revision r
      WHERE r.action_id=p_action AND r.shipment_id=p_shipment AND r.revision=p_revision
        AND r.kind='RETURN' AND r.decision='APPROVED' AND r.xmin<>tx
        AND r.actor_id NOT IN (p_planner,r.requester_id)
        AND NOT EXISTS (SELECT FROM orders.shipment_action_revision nwr
                        WHERE nwr.action_id=r.action_id AND nwr.revision>r.revision);
    IF NOT FOUND THEN RETURN FALSE; END IF;

    SELECT p.revision_id INTO parent_id FROM orders.shipment_action_revision p
      JOIN orders.pilot_shipment s ON s.id=p.shipment_id AND s.booking_state='CONFIRMED'
        AND coalesce(s.draft_id,s.organization_preparation_id)=p.source_ref AND s.draft_version=p.source_version
      WHERE p.action_id=a.action_id AND p.revision=1 AND p.xmin<>tx AND p.kind='RETURN'
        AND p.decision='REQUESTED' AND p.reason_code='FAILED_DELIVERY' AND p.actor_id=p.requester_id
        AND (p.shipment_id,p.requester_id,p.current_booking_ref,p.source_ref,p.source_version,
             p.origin_kind,p.origin_ref,p.origin_version) =
            (a.shipment_id,a.requester_id,a.current_booking_ref,a.source_ref,a.source_version,
             a.origin_kind,a.origin_ref,a.origin_version);
    IF NOT FOUND THEN RETURN FALSE; END IF;

    -- Derive lock keys from the stored decision, never from the proposed handbacks.
    FOR item IN SELECT parcel_id FROM orders.shipment_action_item
                WHERE revision_id=a.revision_id ORDER BY parcel_id LOOP
        n:=n+1;
        PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||item.parcel_id::text,0));
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||item.parcel_id::text,0));
    END LOOP;
    IF n=0 OR n<>jsonb_array_length(p_expected)
       OR n<>(SELECT count(*) FROM orders.shipment_action_item WHERE revision_id=parent_id)
    THEN RETURN FALSE; END IF;

    SELECT count(DISTINCT i.parcel_id),jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'designationId',h.id,
             'designationVersion',h.revision,'receiptId',i.handback_receipt_ref) ORDER BY i.parcel_id)
      INTO matched,actual
      FROM orders.shipment_action_item i
      JOIN orders.shipment_action_item j ON j.revision_id=parent_id AND i.previous_decision_ref=j.revision_id
           AND j.parcel_id=i.parcel_id AND j.restriction_revision=i.restriction_revision
      JOIN orders.handback_request_item b ON (b.shipment_id,b.parcel_id)=(i.shipment_id,i.parcel_id)
      JOIN orders.handback_request h ON h.id=b.request_id AND h.shipment_id=i.shipment_id
      JOIN orders.failed_delivery_disposition d ON d.request_id=h.id AND d.attempt_id=b.attempt_id
           AND d.source_id=b.source_id AND d.kind='HANDBACK'
      JOIN orders.failed_delivery_source f ON f.id=b.source_id AND f.environment='TEST'
      JOIN orders.delivery_restriction_revision r ON (r.parcel_id,r.revision)=(i.parcel_id,i.restriction_revision)
      JOIN orders.terminal_delivery_revision t ON (t.shipment_id,t.parcel_id)=(i.shipment_id,i.parcel_id)
      JOIN orders.terminal_delivery_source ts ON ts.reference=t.source_reference
           AND ts.environment='TEST' AND ts.schema_version='TERMINAL_DELIVERY_SOURCE_1'
           AND ts.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND ts.policy_version='1'
     WHERE i.revision_id=a.revision_id AND i.shipment_id=p_shipment AND r.shipment_id=p_shipment
       AND tx NOT IN (i.xmin,j.xmin,b.xmin,h.xmin,d.xmin,f.xmin,r.xmin,t.xmin,ts.xmin)
       AND i.handback_receipt_ref<>'00000000-0000-0000-0000-000000000000'::uuid
       AND r.booking_operation_key=a.current_booking_ref AND t.booking_operation_key=a.current_booking_ref
       AND r.policy_reference='M3-OPS09A-LOCAL-20261204' AND r.policy_version='1'
       AND r.restriction_disposition='CLEAR' AND r.hold_disposition='CLEAR'
       AND r.cancellation_disposition='CLEAR' AND r.return_disposition='CLEAR'
       AND t.observation='NONE' AND t.revision=1
       AND NOT EXISTS (SELECT FROM orders.delivery_restriction_revision newer
                       WHERE newer.parcel_id=i.parcel_id AND newer.revision>r.revision)
       AND NOT EXISTS (SELECT FROM orders.terminal_delivery_revision newer
                       WHERE newer.parcel_id=i.parcel_id AND newer.revision>t.revision)
       AND NOT EXISTS (SELECT FROM orders.delivery_attempt finished WHERE finished.parcel_id=i.parcel_id)
       AND NOT EXISTS (SELECT FROM orders.delivery_pod_evidence pod WHERE pod.parcel_id=i.parcel_id);
    RETURN matched=n AND (actual=p_expected) IS TRUE;
END $route$;
REVOKE ALL ON FUNCTION orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)
    FROM PUBLIC,"${runtimeRole}";
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/return-decision-migration/V95_19__orders_return_decision_guards.sql
-- Original SHA256: 88da87845ed0ccce68719f6d35a407a1eae54b19409ca27b9145e5bcac83caca
-- TEST only. Keep the existing INVOKER signatures and table privileges.
-- There is no Orders-side authority to produce a physical handback.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='orders';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR writer IS DISTINCT FROM (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR to_regprocedure('orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)') IS NULL
       OR NOT has_function_privilege('${runtimeRole}','pg_catalog.set_config(text,text,boolean)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','orders.guard_shipment_action()','EXECUTE')
    THEN RAISE EXCEPTION 'RETURN_DECISION_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

CREATE OR REPLACE FUNCTION orders.guard_shipment_action() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
DECLARE
    item record;
    parent orders.shipment_action_revision;
    station uuid;
    session_ref uuid;
    auth_version bigint;
    expected jsonb;
    proof jsonb;
    supplied jsonb;
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'ACTION_IMMUTABLE' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='shipment_action_item' THEN
        SELECT * INTO parent FROM orders.shipment_action_revision a
         WHERE a.revision_id=NEW.revision_id AND a.shipment_id=NEW.shipment_id
           AND a.xmin=pg_current_xact_id()::xid;
        IF NOT FOUND OR NOT (
            (parent.decision='REQUESTED' AND NEW.previous_decision_ref IS NULL AND NEW.handback_receipt_ref IS NULL)
            OR (parent.decision='APPROVED' AND NEW.handback_receipt_ref IS NOT NULL
                AND NEW.handback_receipt_ref<>'00000000-0000-0000-0000-000000000000'::uuid AND EXISTS (
                SELECT FROM orders.shipment_action_revision p
                JOIN orders.shipment_action_item j ON j.revision_id=p.revision_id
                WHERE p.action_id=parent.action_id AND p.revision=1 AND p.decision='REQUESTED'
                  AND j.revision_id=NEW.previous_decision_ref AND j.parcel_id=NEW.parcel_id
                  AND j.restriction_revision=NEW.restriction_revision))
        ) THEN RAISE EXCEPTION 'ACTION_ITEM_NOT_CURRENT' USING ERRCODE='23514'; END IF;
        RETURN NEW;
    END IF;

    IF NEW.decision='APPROVED' THEN
        IF NEW.revision<>2 OR NEW.kind<>'RETURN' OR NEW.actor_id=NEW.requester_id
           OR NEW.reason_code<>'FAILED_DELIVERY'
        THEN RAISE EXCEPTION 'RETURN_APPROVAL_INVALID' USING ERRCODE='23514'; END IF;
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||NEW.action_id::text,0));
        SELECT * INTO parent FROM orders.shipment_action_revision p
          WHERE p.action_id=NEW.action_id AND p.revision=1 AND p.decision='REQUESTED'
            AND p.xmin<>pg_current_xact_id()::xid AND p.actor_id=p.requester_id
            AND (p.kind,p.shipment_id,p.requester_id,p.current_booking_ref,p.reason_code,p.source_ref,
                 p.source_version,p.origin_kind,p.origin_ref,p.origin_version) =
                (NEW.kind,NEW.shipment_id,NEW.requester_id,NEW.current_booking_ref,NEW.reason_code,NEW.source_ref,
                 NEW.source_version,NEW.origin_kind,NEW.origin_ref,NEW.origin_version);
        IF NOT FOUND OR EXISTS (
              SELECT FROM orders.shipment_action_revision a WHERE a.action_id=NEW.action_id
               AND a.revision>1 AND (TG_WHEN='BEFORE' OR a.revision_id<>NEW.revision_id))
        THEN RAISE EXCEPTION 'RETURN_REQUEST_STALE' USING ERRCODE='23514'; END IF;

        -- The local settings carry references only. T14_CURRENT verifies the real Identity session,
        -- current assignment to this case, original point, V69/V71, Station, movement and custody.
        session_ref:=nullif(current_setting('argopost.return_session',true),'')::uuid;
        auth_version:=nullif(current_setting('argopost.return_auth',true),'')::bigint;
        IF session_ref IS NULL OR auth_version IS NULL OR auth_version<1
           OR to_regprocedure('dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)') IS NULL
           OR to_regprocedure('identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)') IS NULL
        THEN RAISE EXCEPTION 'RETURN_PROOF_REQUIRED' USING ERRCODE='42501'; END IF;

        SELECT h.station_id,jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'designationId',h.id,
               'designationVersion',h.revision) ORDER BY i.parcel_id)
          INTO STRICT station,expected
          FROM orders.shipment_action_item i
          JOIN orders.handback_request_item b ON b.parcel_id=i.parcel_id AND b.shipment_id=i.shipment_id
          JOIN orders.handback_request h ON h.id=b.request_id AND h.shipment_id=b.shipment_id
         WHERE i.revision_id=parent.revision_id GROUP BY h.station_id;
        proof:=dispatch.station_handback_read(NEW.actor_id,session_ref,auth_version,'TEST',station,'T14_CURRENT',
                jsonb_build_object('actionId',parent.action_id,'revision',parent.revision,
                                   'shipmentId',parent.shipment_id,'expected',expected));
        IF jsonb_typeof(proof) IS DISTINCT FROM 'array'
           OR jsonb_array_length(proof)<>(SELECT count(*) FROM orders.shipment_action_item
                                         WHERE revision_id=parent.revision_id)
           OR jsonb_array_length(proof)=0
        THEN RAISE EXCEPTION 'RETURN_PROOF_REQUIRED' USING ERRCODE='42501'; END IF;
        IF TG_WHEN='BEFORE' THEN
            NEW.recorded_at:=clock_timestamp();
            RETURN NEW;
        END IF;

        -- Matching just receipt count is insufficient: one genuine receipt may cover many parcels.
        SELECT jsonb_agg(jsonb_build_array(i.parcel_id,i.handback_receipt_ref) ORDER BY i.parcel_id)
          INTO supplied FROM orders.shipment_action_item i WHERE i.revision_id=NEW.revision_id;
        IF supplied IS DISTINCT FROM (
            SELECT jsonb_agg(jsonb_build_array((e->>'parcelId')::uuid,(e->>'receiptId')::uuid)
                             ORDER BY (e->>'parcelId')::uuid) FROM jsonb_array_elements(proof) e)
        THEN RAISE EXCEPTION 'RETURN_RECEIPT_MISMATCH' USING ERRCODE='23514'; END IF;
        RETURN NULL;
    END IF;
    IF TG_WHEN='BEFORE' THEN
        IF NEW.revision<>1 OR NEW.decision<>'REQUESTED' OR NEW.actor_id<>NEW.requester_id
        THEN RAISE EXCEPTION 'ACTION_REQUEST_ONLY' USING ERRCODE='23514'; END IF;
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||NEW.action_id::text,0));
        IF NOT EXISTS (
            SELECT FROM orders.pilot_shipment s JOIN pricing.pilot_quote q ON q.id=s.quote_id
            WHERE s.id=NEW.shipment_id AND s.booking_state='CONFIRMED' AND q.consumed_by=s.id
              AND NEW.source_ref=coalesce(s.draft_id,s.organization_preparation_id)
              AND NEW.source_version=s.draft_version AND q.owner_type=s.owner_type AND to_jsonb(q)->>'cod_selection' IS NULL
              AND ((s.owner_type='PERSONAL' AND s.owner_id=NEW.requester_id AND EXISTS (
                    SELECT FROM orders.pilot_booking_receipt b WHERE b.shipment_id=s.id
                      AND b.owner_id=s.owner_id AND b.quote_id=q.id AND b.operation_key=NEW.current_booking_ref))
                OR (s.owner_type='BUSINESS' AND EXISTS (
                    SELECT FROM orders.organization_booking_receipt b WHERE b.target_id=s.id
                      AND b.organization_id=s.organization_id AND b.quote_id=q.id AND b.operation_key=NEW.current_booking_ref))))
        THEN RAISE EXCEPTION 'ACTION_BOOKING_REQUIRED' USING ERRCODE='23514'; END IF;
        NEW.recorded_at:=clock_timestamp();
        RETURN NEW;
    END IF;
    IF NOT EXISTS (SELECT FROM orders.shipment_action_item WHERE revision_id=NEW.revision_id)
    THEN RAISE EXCEPTION 'ACTION_ITEMS_REQUIRED' USING ERRCODE='23514'; END IF;
    FOR item IN SELECT * FROM orders.shipment_action_item WHERE revision_id=NEW.revision_id ORDER BY parcel_id LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.delivery_restriction_revision/v1:'||item.parcel_id::text,0));
        IF NOT EXISTS (SELECT FROM orders.delivery_restriction_revision r WHERE r.shipment_id=NEW.shipment_id
                AND r.parcel_id=item.parcel_id AND r.revision=item.restriction_revision
                AND r.booking_operation_key=NEW.current_booking_ref)
           OR EXISTS (SELECT FROM orders.delivery_restriction_revision r WHERE r.parcel_id=item.parcel_id
                AND r.revision>item.restriction_revision)
           OR EXISTS (SELECT FROM orders.shipment_action_item i
                JOIN orders.shipment_action_revision a ON a.revision_id=i.revision_id
                WHERE i.parcel_id=item.parcel_id AND i.revision_id<>NEW.revision_id AND a.decision IN ('REQUESTED','APPROVED')
                  AND NOT EXISTS (SELECT FROM orders.shipment_action_revision b
                                  WHERE b.action_id=a.action_id AND b.revision>a.revision))
        THEN RAISE EXCEPTION 'ACTION_PARCEL_CONFLICT' USING ERRCODE='23514'; END IF;
    END LOOP;
    RETURN NULL;
END $guard$;

-- Through commit, only this decider may recheck the original request while
-- its guarded approval is being staged. Committed decisions always close it.
CREATE OR REPLACE FUNCTION orders.require_current_return_action(
    p_actor uuid, p_action uuid, p_revision bigint, p_shipment uuid, p_expected jsonb
) RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $check$
DECLARE
    a orders.shipment_action_revision;
    item record;
    actual jsonb;
    matches integer;
    n integer:=0;
BEGIN
    IF current_setting('transaction_isolation')<>'read committed'
       OR num_nulls(p_actor,p_action,p_revision,p_shipment,p_expected)<>0
       OR p_actor='00000000-0000-0000-0000-000000000000'::uuid
       OR jsonb_typeof(p_expected)<>'array' THEN RETURN FALSE; END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||p_action::text,0));
    SELECT * INTO a FROM orders.shipment_action_revision r
        WHERE r.action_id=p_action AND r.xmin<>pg_current_xact_id()::xid
        ORDER BY r.revision DESC LIMIT 1;
    IF NOT FOUND OR a.revision<>p_revision OR a.shipment_id<>p_shipment
       OR a.kind<>'RETURN' OR a.decision<>'REQUESTED' OR a.requester_id=p_actor
       OR EXISTS (SELECT FROM orders.shipment_action_revision r
                  WHERE r.action_id=p_action AND r.revision>p_revision
                    AND NOT (r.xmin=pg_current_xact_id()::xid AND r.actor_id=p_actor
                             AND r.shipment_id=a.shipment_id AND r.requester_id=a.requester_id
                             AND r.revision=2 AND r.kind='RETURN' AND r.decision='APPROVED'))
    THEN RETURN FALSE; END IF;

    -- Never pick a return destination from the most recent Station.
    IF a.origin_kind='DROP_OFF' THEN
        IF NOT EXISTS (
            SELECT FROM dispatch.pilot_intake_acceptance i
            JOIN dispatch.carrier_site_version v ON (v.id,v.site_id)=(i.site_version_id,i.site_id)
            JOIN orders.pilot_shipment s ON s.id=i.shipment_id
            JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.consumed_by=s.id
            WHERE i.shipment_id=p_shipment AND i.site_id=a.origin_ref AND v.version=a.origin_version
              AND i.station_code=q.drop_off_code AND i.environment='TEST' AND i.inspection='MATCHED'
        ) THEN RETURN FALSE; END IF;
    ELSIF a.origin_kind='PICKUP' THEN
        IF to_regclass('orders.pickup_request_revision') IS NULL THEN RETURN FALSE; END IF;
        IF NOT EXISTS (SELECT FROM orders.pickup_request_revision r WHERE r.shipment_id=p_shipment
            AND r.operation='BOOK' AND r.request_id=a.origin_ref AND r.revision=a.origin_version
            AND r.revision=1 AND r.operation_key=a.current_booking_ref)
        THEN RETURN FALSE; END IF;
    ELSE RETURN FALSE;
    END IF;

    -- Read the actual set first. Never take keys or lock order from the supplied array.
    FOR item IN SELECT parcel_id FROM orders.shipment_action_item
                WHERE revision_id=a.revision_id ORDER BY parcel_id LOOP
        n:=n+1;
        PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||item.parcel_id::text,0));
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||item.parcel_id::text,0));
    END LOOP;
    IF n=0 OR n<>jsonb_array_length(p_expected) THEN RETURN FALSE; END IF;

    SELECT count(*),jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'designationId',h.id,
            'designationVersion',h.revision) ORDER BY i.parcel_id)
    INTO matches,actual
    FROM orders.shipment_action_item i
    JOIN orders.handback_request_item b ON (b.shipment_id,b.parcel_id)=(i.shipment_id,i.parcel_id)
    JOIN orders.handback_request h ON h.id=b.request_id AND h.shipment_id=i.shipment_id
    JOIN orders.failed_delivery_disposition d ON d.request_id=h.id AND d.attempt_id=b.attempt_id
           AND d.source_id=b.source_id AND d.kind='HANDBACK'
    JOIN orders.failed_delivery_source f ON f.id=b.source_id AND f.environment='TEST'
    JOIN orders.delivery_restriction_revision r ON (r.parcel_id,r.revision)=(i.parcel_id,i.restriction_revision)
    JOIN orders.terminal_delivery_revision t ON (t.shipment_id,t.parcel_id)=(i.shipment_id,i.parcel_id)
    JOIN orders.terminal_delivery_source ts ON ts.reference=t.source_reference
        AND ts.environment='TEST' AND ts.schema_version='TERMINAL_DELIVERY_SOURCE_1'
        AND ts.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND ts.policy_version='1'
    WHERE i.revision_id=a.revision_id AND i.shipment_id=p_shipment AND r.shipment_id=p_shipment
      AND h.xmin<>pg_current_xact_id()::xid AND d.xmin<>pg_current_xact_id()::xid
      AND r.booking_operation_key=a.current_booking_ref AND t.booking_operation_key=a.current_booking_ref
      AND r.policy_reference='M3-OPS09A-LOCAL-20261204' AND r.policy_version='1'
      AND r.restriction_disposition='CLEAR' AND r.hold_disposition='CLEAR'
      AND r.cancellation_disposition='CLEAR' AND r.return_disposition='CLEAR'
      AND t.observation='NONE' AND t.revision=1
      AND NOT EXISTS (SELECT FROM orders.delivery_restriction_revision newer
                      WHERE newer.parcel_id=i.parcel_id AND newer.revision>r.revision)
      AND NOT EXISTS (SELECT FROM orders.terminal_delivery_revision newer
                      WHERE newer.parcel_id=i.parcel_id AND newer.revision>t.revision)
      AND NOT EXISTS (SELECT FROM orders.delivery_attempt complete WHERE complete.parcel_id=i.parcel_id)
      AND NOT EXISTS (SELECT FROM orders.delivery_pod_evidence pod WHERE pod.parcel_id=i.parcel_id);
    RETURN matches=n AND (actual=p_expected) IS TRUE;
END $check$;
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/cancellation-migration/V95_21__pre_intake_cancellation.sql
-- Original SHA256: 54c50b758e44bded8b9fbb80b7e9fe5b557cc8819063c96ef1759499a8253275
-- TEST only. Keep the existing INVOKER signatures and table privileges.
-- There is no Orders-side authority to produce a physical handback.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='orders';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR writer IS DISTINCT FROM (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR to_regprocedure('orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)') IS NULL
       OR NOT has_function_privilege('${runtimeRole}','pg_catalog.set_config(text,text,boolean)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','orders.guard_shipment_action()','EXECUTE')
    THEN RAISE EXCEPTION 'RETURN_DECISION_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    IF NOT has_function_privilege('${runtimeRole}','pg_catalog.pg_advisory_xact_lock(integer,integer)','EXECUTE')
    THEN RAISE EXCEPTION 'CANCEL_LOCK_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

CREATE OR REPLACE FUNCTION orders.guard_shipment_action() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
DECLARE
    item record;
    parent orders.shipment_action_revision;
    station uuid;
    session_ref uuid;
    auth_version bigint;
    expected jsonb;
    proof jsonb;
    supplied jsonb;
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'ACTION_IMMUTABLE' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='shipment_action_item' THEN
        SELECT * INTO parent FROM orders.shipment_action_revision a
         WHERE a.revision_id=NEW.revision_id AND a.shipment_id=NEW.shipment_id
           AND a.xmin=pg_current_xact_id()::xid;
        IF NOT FOUND OR NOT (
            (parent.decision IN ('REQUESTED','CANCELLED') AND NEW.previous_decision_ref IS NULL AND NEW.handback_receipt_ref IS NULL)
            OR (parent.decision='APPROVED' AND NEW.handback_receipt_ref IS NOT NULL
                AND NEW.handback_receipt_ref<>'00000000-0000-0000-0000-000000000000'::uuid AND EXISTS (
                SELECT FROM orders.shipment_action_revision p
                JOIN orders.shipment_action_item j ON j.revision_id=p.revision_id
                WHERE p.action_id=parent.action_id AND p.revision=1 AND p.decision='REQUESTED'
                  AND j.revision_id=NEW.previous_decision_ref AND j.parcel_id=NEW.parcel_id
                  AND j.restriction_revision=NEW.restriction_revision))
        ) THEN RAISE EXCEPTION 'ACTION_ITEM_NOT_CURRENT' USING ERRCODE='23514'; END IF;
        RETURN NEW;
    END IF;

    -- Cancellation is effective for the whole fresh Drop-off shipment only.
    -- Intake takes the same transaction lock. Re-read after waiting and at commit.
    IF NEW.decision='CANCELLED' THEN
        IF NEW.kind<>'CANCEL' OR NEW.revision<>1 OR NEW.requester_id<>NEW.actor_id
           OR NEW.reason_code<>'CUSTOMER_REQUEST'
        THEN RAISE EXCEPTION 'CANCEL_COMMAND_INVALID' USING ERRCODE='23514'; END IF;
        session_ref:=nullif(current_setting('argopost.cancel_session',true),'')::uuid;
        IF session_ref IS NULL OR NOT EXISTS (
            SELECT FROM identity.customer_auth_session c
            JOIN identity.user_account u ON u.id=c.account_id AND u.auth_version=c.auth_version
            JOIN identity.customer_identifier i ON i.account_id=u.id AND i.exact_email=u.email
            WHERE c.id=session_ref AND u.id=NEW.actor_id AND u.status='ACTIVE' AND u.email_verified
              AND i.status='ACTIVE' AND c.revoked_at IS NULL AND c.created_at<=clock_timestamp()
              AND least(c.absolute_expires_at,c.idle_expires_at)>clock_timestamp()
            FOR SHARE OF c,u,i)
        THEN RAISE EXCEPTION 'CANCEL_SESSION_REQUIRED' USING ERRCODE='42501'; END IF;
        IF EXISTS (SELECT FROM orders.pilot_shipment WHERE id=NEW.shipment_id AND owner_type='BUSINESS') THEN
            PERFORM pg_advisory_xact_lock(730023,1);
            PERFORM pg_advisory_xact_lock(730022,1);
            PERFORM pg_advisory_xact_lock(730035,1);
        END IF;
        PERFORM pg_advisory_xact_lock(730021,1);
        -- Disposable PG only. Reject older, same-transaction and wrapped transaction
        -- IDs. The isolated pilot admits no other payment or adjustment ledger.
        IF pg_current_xact_id()::text::bigint>=4294967296
           OR EXISTS (SELECT FROM pg_class c WHERE c.relnamespace='finance'::regnamespace
                       AND c.relkind IN ('r','p','f') AND c.relname<>'pilot_shipping_obligation')
           OR NOT EXISTS (
            SELECT FROM orders.pilot_shipment s
            JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.consumed_by=s.id
            JOIN finance.pilot_shipping_obligation f ON f.shipment_id=s.id AND f.quote_id=q.id
            JOIN pg_proc g ON g.oid='orders.guard_shipment_action()'::regprocedure
            WHERE s.id=NEW.shipment_id AND s.booking_state='CONFIRMED' AND s.carrier_state='NOT_ACCEPTED'
              AND g.xmin::text::bigint>2 AND s.xmin::text::bigint>g.xmin::text::bigint
              AND s.xmin<>pg_current_xact_id()::xid
              AND nullif(btrim(q.drop_off_code),'') IS NOT NULL
              AND to_jsonb(q)->>'cod_selection' IS NULL AND to_jsonb(q)->>'pickup_selection' IS NULL
              AND f.state='UNPAID' AND f.currency='VND' AND f.amount_vnd=s.total_vnd AND f.amount_vnd=q.total_vnd
              AND f.owner_type=s.owner_type AND f.owner_id IS NOT DISTINCT FROM s.owner_id
              AND f.organization_id IS NOT DISTINCT FROM s.organization_id
              AND f.facility_id IS NOT DISTINCT FROM s.facility_id
              AND ((s.owner_type='PERSONAL' AND s.owner_id=NEW.actor_id)
                OR (s.owner_type='BUSINESS' AND EXISTS (
                    SELECT FROM merchant.facility m WHERE m.organization_id=s.organization_id
                      AND m.id=s.facility_id AND m.state='ACTIVE')
                    AND merchant.contact_scope(s.organization_id,NEW.actor_id,s.facility_id,'shipment.actions.manage')
                    AND NOT EXISTS (SELECT FROM orders.organization_claim_intake
                        WHERE organization_id=s.organization_id AND shipment_id=s.id)))
              AND NOT EXISTS (SELECT FROM dispatch.pilot_intake_acceptance WHERE shipment_id=s.id)
              AND NOT EXISTS (SELECT FROM dispatch.pilot_custody WHERE shipment_id=s.id))
        THEN RAISE EXCEPTION 'CANCEL_NOT_ELIGIBLE' USING ERRCODE='23514'; END IF;
        IF TG_WHEN='AFTER' AND EXISTS (
            SELECT FROM orders.pilot_parcel p WHERE p.shipment_id=NEW.shipment_id AND NOT EXISTS (
                SELECT FROM orders.shipment_action_item i
                JOIN orders.delivery_restriction_revision r ON r.parcel_id=i.parcel_id
                    AND r.shipment_id=i.shipment_id AND r.revision=i.restriction_revision
                WHERE i.revision_id=NEW.revision_id AND i.parcel_id=p.id
                  AND r.revision=1 AND r.source_kind='BOOKING_BASELINE'
                  AND r.policy_reference='M3-OPS09A-LOCAL-20261204' AND r.policy_version='1'
                  AND r.restriction_disposition='CLEAR' AND r.hold_disposition='CLEAR'
                  AND r.cancellation_disposition='CLEAR' AND r.return_disposition='CLEAR'))
        THEN RAISE EXCEPTION 'CANCEL_EXACT_CLEAR_PARCELS_REQUIRED' USING ERRCODE='23514'; END IF;
    END IF;
    IF NEW.decision='APPROVED' THEN
        IF NEW.revision<>2 OR NEW.kind<>'RETURN' OR NEW.actor_id=NEW.requester_id
           OR NEW.reason_code<>'FAILED_DELIVERY'
        THEN RAISE EXCEPTION 'RETURN_APPROVAL_INVALID' USING ERRCODE='23514'; END IF;
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||NEW.action_id::text,0));
        SELECT * INTO parent FROM orders.shipment_action_revision p
          WHERE p.action_id=NEW.action_id AND p.revision=1 AND p.decision='REQUESTED'
            AND p.xmin<>pg_current_xact_id()::xid AND p.actor_id=p.requester_id
            AND (p.kind,p.shipment_id,p.requester_id,p.current_booking_ref,p.reason_code,p.source_ref,
                 p.source_version,p.origin_kind,p.origin_ref,p.origin_version) =
                (NEW.kind,NEW.shipment_id,NEW.requester_id,NEW.current_booking_ref,NEW.reason_code,NEW.source_ref,
                 NEW.source_version,NEW.origin_kind,NEW.origin_ref,NEW.origin_version);
        IF NOT FOUND OR EXISTS (
              SELECT FROM orders.shipment_action_revision a WHERE a.action_id=NEW.action_id
               AND a.revision>1 AND (TG_WHEN='BEFORE' OR a.revision_id<>NEW.revision_id))
        THEN RAISE EXCEPTION 'RETURN_REQUEST_STALE' USING ERRCODE='23514'; END IF;

        -- The local settings carry references only. T14_CURRENT verifies the real Identity session,
        -- current assignment to this case, original point, V69/V71, Station, movement and custody.
        session_ref:=nullif(current_setting('argopost.return_session',true),'')::uuid;
        auth_version:=nullif(current_setting('argopost.return_auth',true),'')::bigint;
        IF session_ref IS NULL OR auth_version IS NULL OR auth_version<1
           OR to_regprocedure('dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)') IS NULL
           OR to_regprocedure('identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)') IS NULL
        THEN RAISE EXCEPTION 'RETURN_PROOF_REQUIRED' USING ERRCODE='42501'; END IF;

        SELECT h.station_id,jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'designationId',h.id,
               'designationVersion',h.revision) ORDER BY i.parcel_id)
          INTO STRICT station,expected
          FROM orders.shipment_action_item i
          JOIN orders.handback_request_item b ON b.parcel_id=i.parcel_id AND b.shipment_id=i.shipment_id
          JOIN orders.handback_request h ON h.id=b.request_id AND h.shipment_id=b.shipment_id
         WHERE i.revision_id=parent.revision_id GROUP BY h.station_id;
        proof:=dispatch.station_handback_read(NEW.actor_id,session_ref,auth_version,'TEST',station,'T14_CURRENT',
                jsonb_build_object('actionId',parent.action_id,'revision',parent.revision,
                                   'shipmentId',parent.shipment_id,'expected',expected));
        IF jsonb_typeof(proof) IS DISTINCT FROM 'array'
           OR jsonb_array_length(proof)<>(SELECT count(*) FROM orders.shipment_action_item
                                         WHERE revision_id=parent.revision_id)
           OR jsonb_array_length(proof)=0
        THEN RAISE EXCEPTION 'RETURN_PROOF_REQUIRED' USING ERRCODE='42501'; END IF;
        IF TG_WHEN='BEFORE' THEN
            NEW.recorded_at:=clock_timestamp();
            RETURN NEW;
        END IF;

        -- Matching just receipt count is insufficient: one genuine receipt may cover many parcels.
        SELECT jsonb_agg(jsonb_build_array(i.parcel_id,i.handback_receipt_ref) ORDER BY i.parcel_id)
          INTO supplied FROM orders.shipment_action_item i WHERE i.revision_id=NEW.revision_id;
        IF supplied IS DISTINCT FROM (
            SELECT jsonb_agg(jsonb_build_array((e->>'parcelId')::uuid,(e->>'receiptId')::uuid)
                             ORDER BY (e->>'parcelId')::uuid) FROM jsonb_array_elements(proof) e)
        THEN RAISE EXCEPTION 'RETURN_RECEIPT_MISMATCH' USING ERRCODE='23514'; END IF;
        RETURN NULL;
    END IF;
    IF TG_WHEN='BEFORE' THEN
        IF NEW.revision<>1 OR NEW.decision NOT IN ('REQUESTED','CANCELLED') OR NEW.actor_id<>NEW.requester_id
        THEN RAISE EXCEPTION 'ACTION_REQUEST_ONLY' USING ERRCODE='23514'; END IF;
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||NEW.action_id::text,0));
        IF NOT EXISTS (
            SELECT FROM orders.pilot_shipment s JOIN pricing.pilot_quote q ON q.id=s.quote_id
            WHERE s.id=NEW.shipment_id AND s.booking_state='CONFIRMED' AND q.consumed_by=s.id
              AND NEW.source_ref=coalesce(s.draft_id,s.organization_preparation_id)
              AND NEW.source_version=s.draft_version AND q.owner_type=s.owner_type AND to_jsonb(q)->>'cod_selection' IS NULL
              AND ((s.owner_type='PERSONAL' AND s.owner_id=NEW.requester_id AND EXISTS (
                    SELECT FROM orders.pilot_booking_receipt b WHERE b.shipment_id=s.id
                      AND b.owner_id=s.owner_id AND b.quote_id=q.id AND b.operation_key=NEW.current_booking_ref))
                OR (s.owner_type='BUSINESS' AND EXISTS (
                    SELECT FROM orders.organization_booking_receipt b WHERE b.target_id=s.id
                      AND b.organization_id=s.organization_id AND b.quote_id=q.id AND b.operation_key=NEW.current_booking_ref))))
        THEN RAISE EXCEPTION 'ACTION_BOOKING_REQUIRED' USING ERRCODE='23514'; END IF;
        NEW.recorded_at:=clock_timestamp();
        RETURN NEW;
    END IF;
    IF NOT EXISTS (SELECT FROM orders.shipment_action_item WHERE revision_id=NEW.revision_id)
    THEN RAISE EXCEPTION 'ACTION_ITEMS_REQUIRED' USING ERRCODE='23514'; END IF;
    FOR item IN SELECT * FROM orders.shipment_action_item WHERE revision_id=NEW.revision_id ORDER BY parcel_id LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.delivery_restriction_revision/v1:'||item.parcel_id::text,0));
        IF NOT EXISTS (SELECT FROM orders.delivery_restriction_revision r WHERE r.shipment_id=NEW.shipment_id
                AND r.parcel_id=item.parcel_id AND r.revision=item.restriction_revision
                AND r.booking_operation_key=NEW.current_booking_ref)
           OR EXISTS (SELECT FROM orders.delivery_restriction_revision r WHERE r.parcel_id=item.parcel_id
                AND r.revision>item.restriction_revision)
           OR EXISTS (SELECT FROM orders.shipment_action_item i
                JOIN orders.shipment_action_revision a ON a.revision_id=i.revision_id
                WHERE i.parcel_id=item.parcel_id AND i.revision_id<>NEW.revision_id AND a.decision IN ('REQUESTED','APPROVED','CANCELLED')
                  AND NOT EXISTS (SELECT FROM orders.shipment_action_revision b
                                  WHERE b.action_id=a.action_id AND b.revision>a.revision))
        THEN RAISE EXCEPTION 'ACTION_PARCEL_CONFLICT' USING ERRCODE='23514'; END IF;
    END LOOP;
    RETURN NULL;
END $guard$;
COMMENT ON FUNCTION orders.guard_shipment_action() IS 'V95.21 PRE_INTAKE_CANCEL_TEST';
RESET ROLE;

-- Reused reviewed input: app/backend/src/test/resources/cancellation-migration/V95_22__non_cod_finance_source_coverage.sql
-- Original SHA256: e5191aaa4e1b46bf0cb4bb5b2188f1c9b5b2614493411ac1d1e753def12b4db1
-- D-NONCOD-FREIGHT-COVERAGE-COMPAT-TEST-1, Owner approved22/12/2026.
-- Isolated NEW D cohort only. No table/permission/HTTP or shared-target activation.
-- V95.21 remains byte-identical. Its exact INVOKER body is amended once, in place;
-- no other eligibility, scope, custody, session, lock or receipt clause changes.
-- The admitted freight source remains pilot_shipping_obligation. COD is excluded
-- by exact V91 writers, enabled commit guards, FKs AND target-row rejection;
-- an unknown Finance relation or missing/changed proof still fails closed.
DO $amendment$
DECLARE writer name; original text; amended text;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='orders';
    IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR has_function_privilege('${runtimeRole}','orders.guard_shipment_action()','EXECUTE')
    THEN RAISE EXCEPTION 'D_FINANCE_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    SELECT p.prosrc INTO STRICT original FROM pg_proc p
     WHERE p.oid='orders.guard_shipment_action()'::regprocedure AND NOT p.prosecdef
       AND p.proowner=(SELECT nspowner FROM pg_namespace WHERE nspname='orders')
       AND p.proconfig=ARRAY['search_path=pg_catalog'];
    IF md5(replace(original,E'\r',''))<>'4bc431a2b0d62b22697c1f69402ac0d5'
    THEN RAISE EXCEPTION 'D_ORIGINAL95_21_GUARD_REQUIRED' USING ERRCODE='23514'; END IF;
    amended:=replace(original,$old$EXISTS (SELECT FROM pg_class c WHERE c.relnamespace='finance'::regnamespace
                       AND c.relkind IN ('r','p','f') AND c.relname<>'pilot_shipping_obligation')$old$,$new$NOT (/* D_FINANCE_COVERAGE_BEGIN */
        (current_database()='${persistentTestDatabase}'
         AND (SELECT count(*)=11 AND bool_and(c.relkind='r' AND NOT c.relispartition
                    AND c.relowner=n.nspowner AND NOT r.rolcanlogin AND NOT r.rolsuper
                    AND NOT r.rolcreaterole AND NOT r.rolcreatedb AND NOT r.rolbypassrls
                    AND NOT pg_has_role(current_user,c.relowner,'MEMBER'))
                FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                JOIN pg_roles r ON r.oid=c.relowner
               WHERE n.nspname='finance' AND c.relkind IN ('r','p','f'))
         AND NOT EXISTS (SELECT FROM pg_class c WHERE c.relnamespace='finance'::regnamespace
                 AND c.relkind IN ('r','p','f') AND c.relname NOT IN
                    ('pilot_shipping_obligation','cod_obligation','cod_collection','cod_collection_item','cod_cashier_shift_revision','cod_count_item','cod_count_receipt','cod_pending_holder_statement','cod_remittance_item','cod_remittance_request','cod_shift_close_item'))
         AND NOT EXISTS (SELECT FROM (VALUES
            ('pricing.check_cod_selection()','253dfe61666268774373813be559d80e'),
            ('finance.check_cod_booking()','a9510743493481141797e7b816a4ed36'),
            ('finance.check_cod_completion()','fceeb9400df61396b0bfc177f572b46a'),
            ('finance.guard_cod_record()','6f65ce63d6844d3423ff1b5ab627c6ab')
         ) expected(signature,body_hash) WHERE NOT EXISTS (
             SELECT FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
              WHERE p.oid=to_regprocedure(expected.signature) AND NOT p.prosecdef
                AND p.proowner=n.nspowner AND p.proconfig=ARRAY['search_path=pg_catalog']
                AND p.prolang=(SELECT oid FROM pg_language WHERE lanname='plpgsql')
                AND p.prorettype='trigger'::regtype AND p.prokind='f' AND p.provolatile='v'
                AND md5(replace(p.prosrc,E'\r',''))=expected.body_hash))
         AND NOT EXISTS (SELECT FROM (VALUES
            ('pricing.pilot_quote','cod_quote_guard','pricing.check_cod_selection()',7,false),
            ('orders.pilot_shipment','cod_shipment_required','finance.check_cod_booking()',5,true),
            ('orders.pilot_parcel','cod_parcel_binding','finance.check_cod_booking()',5,true),
            ('pricing.pilot_quote','cod_consumption_required','finance.check_cod_booking()',17,true),
            ('finance.cod_obligation','cod_booking_required','finance.check_cod_booking()',5,true),
            ('orders.delivery_attempt','cod_completion_required','finance.check_cod_completion()',5,true),
            ('orders.cod_delivery_attempt','cod_attempt_required','finance.check_cod_completion()',5,true),
            ('finance.cod_collection','cod_collection_required','finance.check_cod_completion()',5,true),
            ('finance.cod_collection_item','cod_item_required','finance.check_cod_completion()',5,true),
            ('finance.cod_obligation','cod_obligation_guard','finance.guard_cod_record()',31,false),
            ('orders.cod_delivery_attempt','cod_delivery_attempt_guard','finance.guard_cod_record()',27,false),
            ('finance.cod_collection','cod_collection_guard','finance.guard_cod_record()',31,false),
            ('finance.cod_collection_item','cod_collection_item_guard','finance.guard_cod_record()',27,false)
         ) expected(relation,name,signature,kind,deferred) WHERE NOT EXISTS (
             SELECT FROM pg_trigger t WHERE t.tgrelid=to_regclass(expected.relation)
               AND t.tgname=expected.name AND t.tgfoid=to_regprocedure(expected.signature)
               AND t.tgenabled='O' AND t.tgtype=expected.kind
               AND t.tgdeferrable=expected.deferred AND t.tginitdeferred=expected.deferred
               AND t.tgattr=''::int2vector AND t.tgnargs=0 AND t.tgparentid=0
               AND t.tgoldtable IS NULL AND t.tgnewtable IS NULL
               AND CASE expected.name
                 WHEN 'cod_quote_guard' THEN pg_get_triggerdef(t.oid,true)=
                   'CREATE TRIGGER cod_quote_guard BEFORE INSERT ON pricing.pilot_quote FOR EACH ROW WHEN (new.cod_selection IS NOT NULL) EXECUTE FUNCTION pricing.check_cod_selection()'
                 WHEN 'cod_consumption_required' THEN pg_get_triggerdef(t.oid,true)=
                   'CREATE CONSTRAINT TRIGGER cod_consumption_required AFTER UPDATE ON pricing.pilot_quote DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (new.cod_selection IS NOT NULL) EXECUTE FUNCTION finance.check_cod_booking()'
                 ELSE t.tgqual IS NULL END
               AND (NOT expected.deferred OR t.tgconstraint<>0)))
         AND NOT EXISTS (SELECT FROM (VALUES
            ('finance.cod_obligation','orders.pilot_shipment','{shipment_id,organization_id}'::text[],'{id,organization_id}'::text[]),
            ('finance.cod_obligation','pricing.pilot_quote','{quote_id,organization_id}'::text[],'{id,organization_id}'::text[]),
            ('finance.cod_collection','finance.cod_obligation','{obligation_id}'::text[],'{id}'::text[]),
            ('finance.cod_collection_item','finance.cod_collection','{collection_id}'::text[],'{id}'::text[]),
            ('finance.cod_collection_item','orders.pilot_parcel','{parcel_id}'::text[],'{id}'::text[])
         ) expected(relation,parent,columns,parent_columns) WHERE NOT EXISTS (
             SELECT FROM pg_constraint c WHERE c.contype='f' AND c.convalidated
               AND c.confupdtype='a' AND c.confdeltype='a' AND c.confmatchtype='s'
               AND NOT c.condeferrable AND c.conrelid=to_regclass(expected.relation)
               AND c.confrelid=to_regclass(expected.parent)
               AND (SELECT array_agg(a.attname::text ORDER BY k.ord)
                      FROM unnest(c.conkey) WITH ORDINALITY k(number,ord)
                      JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=k.number)=expected.columns
               AND (SELECT array_agg(a.attname::text ORDER BY k.ord)
                      FROM unnest(c.confkey) WITH ORDINALITY k(number,ord)
                      JOIN pg_attribute a ON a.attrelid=c.confrelid AND a.attnum=k.number)=expected.parent_columns)))
        AND NOT EXISTS (SELECT FROM (VALUES
 ('cod_cashier_shift_revision','89910499066732016011ee66511a5b37'),
 ('cod_count_item','f9d7c6cbdeb4c8c738da549b58fa7a17'),
 ('cod_count_receipt','9cd077d653b26cbf53e760dc339930d7'),
 ('cod_pending_holder_statement','f50d0cb1b95d9f0e59e45e7e234bfe77'),
 ('cod_remittance_item','b5f58e5902a82f6dbaba6f75fef8a3f4'),
 ('cod_remittance_request','9374e483174af777b852275500e2d120'),
 ('cod_shift_close_item','4fea6e5b27152a817bc4cffab51e099c')
 ) approved(name,digest) WHERE NOT EXISTS (
 SELECT FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
 WHERE n.nspname='finance' AND c.relname=approved.name
   AND md5(jsonb_build_object(
 'columns',(SELECT jsonb_agg(jsonb_build_array(a.attname,format_type(a.atttypid,a.atttypmod),a.attnotnull,a.attgenerated,pg_get_expr(v.adbin,v.adrelid)) ORDER BY a.attnum) FROM pg_attribute a LEFT JOIN pg_attrdef v ON v.adrelid=a.attrelid AND v.adnum=a.attnum WHERE a.attrelid=c.oid AND a.attnum>0 AND NOT a.attisdropped),
 'constraints',(SELECT jsonb_agg(jsonb_build_array(k.conname,k.contype,k.convalidated,pg_get_constraintdef(k.oid,true)) ORDER BY k.conname) FROM pg_constraint k WHERE k.conrelid=c.oid),
 'triggers',(SELECT jsonb_agg(jsonb_build_array(t.tgname,t.tgenabled,pg_get_triggerdef(t.oid,true),md5(replace(p.prosrc,E'\r','')),p.prosecdef,p.proconfig,p.proowner=n.nspowner,NOT EXISTS(SELECT FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee<>p.proowner)) ORDER BY t.tgname) FROM pg_trigger t JOIN pg_proc p ON p.oid=t.tgfoid WHERE t.tgrelid=c.oid AND NOT t.tgisinternal)
)::text)=approved.digest))
        /* D_FINANCE_COVERAGE_END */)
           OR EXISTS (SELECT FROM finance.cod_obligation WHERE shipment_id=NEW.shipment_id)
           OR EXISTS (SELECT FROM finance.cod_collection c JOIN finance.cod_obligation o ON o.id=c.obligation_id
                      WHERE o.shipment_id=NEW.shipment_id)
           OR EXISTS (SELECT FROM finance.cod_collection_item i JOIN orders.pilot_parcel p ON p.id=i.parcel_id
                      WHERE p.shipment_id=NEW.shipment_id)$new$);
    IF amended=original THEN RAISE EXCEPTION 'D_EXACT_GUARD_AMENDMENT_REQUIRED' USING ERRCODE='23514'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
    EXECUTE 'CREATE OR REPLACE FUNCTION orders.guard_shipment_action() RETURNS trigger '
        ||'LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS '||quote_literal(amended);
END $amendment$;
