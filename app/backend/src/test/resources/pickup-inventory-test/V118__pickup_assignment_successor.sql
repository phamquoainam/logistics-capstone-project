-- Forward amendment for the isolated, versioned Pickup composition. No backfill.
DO $migration$
BEGIN
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR '${isolatedRestore}' IS DISTINCT FROM 'true'
    OR current_user::regrole::oid IS DISTINCT FROM (SELECT nspowner FROM pg_namespace WHERE nspname='dispatch')
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
    OR NOT EXISTS (SELECT FROM platform.flyway_schema_history WHERE version='113' AND success)
 THEN RAISE EXCEPTION 'ISOLATED_PICKUP_REASSIGNMENT_REQUIRED' USING ERRCODE='42501'; END IF;
END $migration$;

-- Keep the V89 header shape, extending only ASSIGN. V113 still enforces consent and closure.
ALTER TABLE dispatch.pickup_assignment
 ADD COLUMN previous_assignment_id uuid UNIQUE REFERENCES dispatch.pickup_assignment(entry_id),
 ADD COLUMN reassignment_reason text,
 DROP CONSTRAINT pickup_assignment_check,
 ADD CONSTRAINT pickup_assignment_check CHECK (
   CASE WHEN kind='ASSIGN' THEN
     assignment_id IS NOT NULL AND assignment_id=entry_id AND assignment_version IS NOT NULL
     AND dispatcher_id IS NOT NULL AND courier_id IS NOT NULL
     AND operation_key IS NOT NULL AND operation_key<>'00000000-0000-0000-0000-000000000000'
     AND fingerprint IS NOT NULL AND octet_length(fingerprint)=32
     AND ((assignment_version=1 AND previous_assignment_id IS NULL AND reassignment_reason IS NULL)
          OR (assignment_version BETWEEN 2 AND 9007199254740991 AND previous_assignment_id IS NOT NULL
              AND reassignment_reason IS NOT NULL AND length(reassignment_reason) BETWEEN 1 AND 250
              AND reassignment_reason !~ '(^[[:space:]]|[[:space:]]$|[[:cntrl:]])'))
   ELSE previous_assignment_id IS NULL AND reassignment_reason IS NULL AND
     (kind IN ('CONSENT','CLOSE') OR (kind='BOOK' AND request_revision=1 AND assignment_id IS NULL
       AND assignment_version IS NULL AND dispatcher_id IS NULL AND courier_id IS NULL
       AND operation_key IS NULL AND fingerprint IS NULL))
   END);
DROP INDEX dispatch.pickup_one_header_per_revision;
CREATE UNIQUE INDEX pickup_one_header_per_revision ON dispatch.pickup_assignment(request_id,request_revision,kind)
 WHERE kind NOT IN ('CONSENT','ASSIGN');
CREATE UNIQUE INDEX pickup_one_assignment_version ON dispatch.pickup_assignment(request_id,request_revision,assignment_version)
 WHERE kind='ASSIGN';

-- V89 takes the shared request writer lock in its BEFORE trigger, including for a first scan.
CREATE FUNCTION dispatch.guard_pickup_successor() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
BEGIN
 IF TG_TABLE_NAME='pickup_attempt' THEN
   IF EXISTS(SELECT FROM dispatch.pickup_assignment WHERE previous_assignment_id=NEW.assignment_id)
   THEN RAISE EXCEPTION 'PICKUP_ASSIGNMENT_REPLACED' USING ERRCODE='23514'; END IF;
 ELSIF NEW.kind='ASSIGN' AND NEW.previous_assignment_id IS NOT NULL THEN
   IF NOT EXISTS (
       SELECT FROM dispatch.pickup_assignment p
       WHERE p.assignment_id=NEW.previous_assignment_id AND p.kind='ASSIGN'
         AND p.xmin<>pg_current_xact_id()::xid AND p.assignment_version=NEW.assignment_version-1
         AND (p.request_id,p.request_revision,p.shipment_id,p.station_id,p.station_version)
           =(NEW.request_id,NEW.request_revision,NEW.shipment_id,NEW.station_id,NEW.station_version)
         AND p.courier_id<>NEW.courier_id AND p.recorded_at<=NEW.recorded_at)
     OR EXISTS(SELECT FROM dispatch.pickup_attempt WHERE assignment_id=NEW.previous_assignment_id)
     OR EXISTS(SELECT FROM dispatch.pickup_assignment WHERE recovery_assignment=NEW.previous_assignment_id)
   THEN RAISE EXCEPTION 'PICKUP_PREDECESSOR_UNAVAILABLE' USING ERRCODE='23514'; END IF;
 ELSIF NEW.kind IN ('CLOSE','CONSENT') AND EXISTS(
    SELECT FROM dispatch.pickup_assignment WHERE previous_assignment_id=NEW.recovery_assignment)
 THEN RAISE EXCEPTION 'PICKUP_ASSIGNMENT_REPLACED' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION dispatch.guard_pickup_successor() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER pickup_assignment_successor AFTER INSERT ON dispatch.pickup_assignment
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_pickup_successor();
CREATE TRIGGER pickup_attempt_current AFTER INSERT ON dispatch.pickup_attempt
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_pickup_successor();
