-- TEST only. Revocation is an immutable successor on the existing assignment ledger.
-- No Orders revision, customer slot, custody or IAM mutation.
DO $migration$
DECLARE old_shape text; old_header text; guard text; updated text;
BEGIN
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR '${isolatedRestore}' IS DISTINCT FROM 'true'
    OR current_user::regrole::oid IS DISTINCT FROM (SELECT nspowner FROM pg_namespace WHERE nspname='dispatch')
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
    OR NOT EXISTS (SELECT FROM platform.flyway_schema_history WHERE version='118' AND success)
 THEN RAISE EXCEPTION 'ISOLATED_PICKUP_REVOCATION_REQUIRED' USING ERRCODE='42501'; END IF;

 SELECT pg_get_expr(conbin,conrelid) INTO STRICT old_shape FROM pg_constraint
 WHERE conrelid='dispatch.pickup_assignment'::regclass AND conname='pickup_recovery_shape';
 SELECT pg_get_expr(conbin,conrelid) INTO STRICT old_header FROM pg_constraint
 WHERE conrelid='dispatch.pickup_assignment'::regclass AND conname='pickup_assignment_check';
 ALTER TABLE dispatch.pickup_assignment
   DROP CONSTRAINT pickup_assignment_kind_check,
   DROP CONSTRAINT pickup_recovery_shape,
   DROP CONSTRAINT pickup_assignment_check,
   ADD CONSTRAINT pickup_assignment_kind_check CHECK (kind IN ('BOOK','ASSIGN','CONSENT','CLOSE','REVOKE')),
   ADD COLUMN assignment_cycle bigint NOT NULL DEFAULT 0 CHECK(assignment_cycle>=0),
   ADD CONSTRAINT pickup_revocation_shape CHECK (kind<>'REVOKE' OR (
     assignment_id IS NOT NULL AND previous_assignment_id IS NOT NULL AND assignment_id=previous_assignment_id
     AND assignment_version IS NOT NULL AND assignment_version BETWEEN 2 AND 9007199254740991
     AND dispatcher_id IS NOT NULL AND courier_id IS NOT NULL AND dispatcher_id<>courier_id
     AND operation_key IS NOT NULL AND operation_key<>'00000000-0000-0000-0000-000000000000'
     AND fingerprint IS NOT NULL AND octet_length(fingerprint)=32
     AND reassignment_reason IS NOT NULL AND length(reassignment_reason) BETWEEN 1 AND 250
     AND reassignment_reason !~ '(^[[:space:]]|[[:space:]]$|[[:cntrl:]])'
     AND num_nonnulls(recovery_assignment,recovery_consent,recovery_sender,recovery_slot,recovery_slot_version,
                     recovery_coverage,recovery_coverage_version,recovery_start,recovery_end,recovery_zone)=0));
 EXECUTE 'ALTER TABLE dispatch.pickup_assignment ADD CONSTRAINT pickup_assignment_check CHECK (kind=''REVOKE'' OR ('||old_header||'))';
 EXECUTE 'ALTER TABLE dispatch.pickup_assignment ADD CONSTRAINT pickup_recovery_shape CHECK (kind=''REVOKE'' OR ('||old_shape||'))';

 -- V89 still requires the exact complete load on this header at commit.
 SELECT pg_get_functiondef('dispatch.guard_pickup_write()'::regprocedure) INTO STRICT guard;
 updated:=replace(guard,'WHERE entry_id=NEW.entry_id AND kind IN (''BOOK'',''ASSIGN'') AND xmin=',
                         'WHERE entry_id=NEW.entry_id AND kind IN (''BOOK'',''ASSIGN'',''REVOKE'') AND xmin=');
 IF updated=guard THEN RAISE EXCEPTION 'PICKUP_WRITE_GUARD_CHANGED'; END IF;
 EXECUTE updated;
END $migration$;

DROP INDEX dispatch.pickup_one_header_per_revision;
CREATE UNIQUE INDEX pickup_one_header_per_revision ON dispatch.pickup_assignment(request_id,request_revision,kind)
 WHERE kind IN ('BOOK','CLOSE');
DROP INDEX dispatch.pickup_one_assignment_version;
CREATE UNIQUE INDEX pickup_one_assignment_version ON dispatch.pickup_assignment(request_id,request_revision,assignment_cycle,assignment_version)
 WHERE kind IN ('ASSIGN','REVOKE');

-- Runs after pickup_assignment_write obtains the same request lock as a first scan.
-- Each new assignment after a revocation has a fresh ID and starts at version 1.
CREATE FUNCTION dispatch.guard_pickup_revocation() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE prior dispatch.pickup_assignment;
BEGIN
 SELECT * INTO prior FROM dispatch.pickup_assignment
  WHERE request_id=NEW.request_id AND request_revision=NEW.request_revision AND kind IN ('ASSIGN','REVOKE')
  ORDER BY assignment_cycle DESC,assignment_version DESC LIMIT 1;
 IF NEW.kind='REVOKE' THEN
   IF prior.kind IS DISTINCT FROM 'ASSIGN' OR prior.assignment_id IS DISTINCT FROM NEW.previous_assignment_id
      OR prior.assignment_version+1 IS DISTINCT FROM NEW.assignment_version
      OR prior.courier_id IS DISTINCT FROM NEW.courier_id OR prior.recorded_at>NEW.recorded_at
      OR (SELECT count(DISTINCT g.permission) FROM dispatch.operational_site_assignment g
           WHERE g.account_id=NEW.dispatcher_id AND g.site_id=NEW.station_id
             AND g.permission IN ('SITE_READ','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE')
             AND g.state='ACTIVE' AND g.effective_from<=NEW.recorded_at AND g.effective_to>NEW.recorded_at)<>3
      OR NOT EXISTS (SELECT FROM dispatch.pickup_assignment WHERE entry_id=NEW.previous_assignment_id AND xmin<>pg_current_xact_id()::xid)
      OR EXISTS (SELECT FROM dispatch.pickup_attempt WHERE shipment_id=NEW.shipment_id)
      OR EXISTS (SELECT FROM dispatch.pickup_assignment WHERE recovery_assignment=NEW.previous_assignment_id)
      OR EXISTS (SELECT FROM orders.pilot_tracking_event WHERE shipment_id=NEW.shipment_id)
   THEN RAISE EXCEPTION 'PICKUP_REVOCATION_CONFLICT' USING ERRCODE='23514'; END IF;
 ELSIF prior.kind='REVOKE' THEN
   IF NEW.assignment_version<>1 OR NEW.recorded_at<=prior.recorded_at
      OR NOT EXISTS (SELECT FROM dispatch.pickup_assignment WHERE entry_id=prior.entry_id AND xmin<>pg_current_xact_id()::xid)
   THEN RAISE EXCEPTION 'PICKUP_REVOCATION_UNCOMMITTED' USING ERRCODE='23514'; END IF;
 ELSIF prior.kind='ASSIGN' AND prior.assignment_id IS DISTINCT FROM NEW.previous_assignment_id THEN
   RAISE EXCEPTION 'PICKUP_PREDECESSOR_UNAVAILABLE' USING ERRCODE='23514';
 END IF;
 NEW.assignment_cycle:=coalesce(prior.assignment_cycle,0)+CASE WHEN prior.kind='REVOKE' THEN 1 ELSE 0 END;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION dispatch.guard_pickup_revocation() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER pickup_revocation_order BEFORE INSERT ON dispatch.pickup_assignment
 FOR EACH ROW WHEN (NEW.kind IN ('ASSIGN','REVOKE')) EXECUTE FUNCTION dispatch.guard_pickup_revocation();
