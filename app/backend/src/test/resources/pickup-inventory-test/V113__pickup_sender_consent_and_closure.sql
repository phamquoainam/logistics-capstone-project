-- BL-401. Isolated TEST only. Both consent and closure are immutable events on
-- the existing ledger. No new actor, privilege, booking, receipt or custody.
DO $migration$
DECLARE guard text; updated text; old_check text;
BEGIN
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR '${isolatedRestore}' IS DISTINCT FROM 'true'
    OR current_user::regrole::oid IS DISTINCT FROM (SELECT nspowner FROM pg_namespace WHERE nspname='dispatch')
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
    OR (SELECT max(version::numeric) FROM platform.flyway_schema_history WHERE success) IS DISTINCT FROM 112
 THEN RAISE EXCEPTION 'ISOLATED_PICKUP_RECOVERY_REQUIRED' USING ERRCODE='42501'; END IF;

 -- Preserve the exact V89 shape of every original BOOK/ASSIGN event.
 SELECT pg_get_expr(conbin,conrelid) INTO STRICT old_check FROM pg_constraint
 WHERE conrelid='dispatch.pickup_assignment'::regclass AND conname='pickup_assignment_check';
 ALTER TABLE dispatch.pickup_assignment
   DROP CONSTRAINT pickup_assignment_request_id_kind_key,
   DROP CONSTRAINT pickup_assignment_kind_check,
   DROP CONSTRAINT pickup_assignment_check,
   ADD COLUMN recovery_assignment uuid REFERENCES dispatch.pickup_assignment(entry_id),
   ADD COLUMN recovery_consent uuid REFERENCES dispatch.pickup_assignment(entry_id),
   ADD COLUMN recovery_sender uuid REFERENCES identity.user_account(id),
   ADD COLUMN recovery_slot uuid,
   ADD COLUMN recovery_slot_version bigint,
   ADD COLUMN recovery_coverage uuid,
   ADD COLUMN recovery_coverage_version bigint,
   ADD COLUMN recovery_start timestamptz,
   ADD COLUMN recovery_end timestamptz,
   ADD COLUMN recovery_zone text,
   ADD FOREIGN KEY(recovery_slot,recovery_slot_version) REFERENCES merchant.pickup_slot_revision(slot_id,revision),
   ADD CHECK(kind IN ('BOOK','ASSIGN','CONSENT','CLOSE')),
   ADD CONSTRAINT pickup_recovery_shape CHECK(CASE WHEN kind IN ('BOOK','ASSIGN') THEN
      num_nonnulls(recovery_assignment,recovery_consent,recovery_sender,recovery_slot,recovery_slot_version,
                   recovery_coverage,recovery_coverage_version,recovery_start,recovery_end,recovery_zone)=0
     ELSE assignment_id IS NULL AND assignment_version IS NULL AND courier_id IS NULL
      AND recovery_assignment IS NOT NULL AND recovery_sender IS NOT NULL
      AND recovery_slot IS NOT NULL AND recovery_slot_version IS NOT NULL
      AND recovery_coverage IS NOT NULL AND recovery_coverage_version IS NOT NULL
      AND recovery_start IS NOT NULL AND recovery_end IS NOT NULL AND recovery_zone IS NOT NULL
      AND operation_key IS NOT NULL AND operation_key<>'00000000-0000-0000-0000-000000000000'
      AND fingerprint IS NULL AND (kind='CLOSE')=(dispatcher_id IS NOT NULL)
      AND (kind='CLOSE')=(recovery_consent IS NOT NULL) END);
 EXECUTE 'ALTER TABLE dispatch.pickup_assignment ADD CONSTRAINT pickup_assignment_check CHECK (kind IN (''CONSENT'',''CLOSE'') OR ('||old_check||'))';
 CREATE UNIQUE INDEX pickup_one_header_per_revision ON dispatch.pickup_assignment(request_id,request_revision,kind) WHERE kind<>'CONSENT';
 CREATE UNIQUE INDEX pickup_consent_key ON dispatch.pickup_assignment(recovery_sender,operation_key) WHERE kind='CONSENT';
 CREATE UNIQUE INDEX pickup_closed_assignment ON dispatch.pickup_assignment(recovery_assignment) WHERE kind='CLOSE';
 CREATE UNIQUE INDEX pickup_consumed_consent ON dispatch.pickup_assignment(recovery_consent) WHERE kind='CLOSE';

 -- Only new event types use the recovery guards below. V89 still checks original
 -- headers, item sets, attempts, post-expiry rejection and physical collection.
 FOR guard IN SELECT replace(pg_get_functiondef(oid),E'\r','') FROM pg_proc
              WHERE oid IN ('dispatch.guard_pickup_write()'::regprocedure,'dispatch.require_pickup_load()'::regprocedure)
 LOOP
   updated:=replace(guard,E'BEGIN\n',E'BEGIN\n    IF TG_TABLE_NAME=''pickup_assignment'' AND TG_OP=''INSERT'' THEN\n        IF NEW.kind IN (''CONSENT'',''CLOSE'') THEN RETURN NEW; END IF;\n    END IF;\n');
   IF updated=guard OR cardinality(string_to_array(guard,E'BEGIN\n'))<>2 THEN
     RAISE EXCEPTION 'PICKUP_WRITE_GUARD_CHANGED';
   END IF;
   updated:=replace(updated,'WHERE entry_id=NEW.entry_id AND xmin=',
      'WHERE entry_id=NEW.entry_id AND kind IN (''BOOK'',''ASSIGN'') AND xmin=');
   EXECUTE updated;
 END LOOP;
END $migration$;

CREATE FUNCTION dispatch.guard_pickup_recovery() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE
 req orders.pickup_request_revision;
 assigned dispatch.pickup_assignment;
 consent dispatch.pickup_assignment;
 slot merchant.pickup_slot_revision;
 stamp timestamptz;
BEGIN
 IF current_setting('transaction_isolation')<>'read committed' THEN
    RAISE EXCEPTION 'PICKUP_TRANSACTION_REQUIRED' USING ERRCODE='23514';
 END IF;
 PERFORM pg_advisory_xact_lock(hashtextextended('orders.pickup_request_revision/v1:'||NEW.request_id::text,0));
 SELECT * INTO req FROM orders.pickup_request_revision WHERE request_id=NEW.request_id ORDER BY revision DESC LIMIT 1;
 SELECT * INTO assigned FROM dispatch.pickup_assignment
  WHERE entry_id=NEW.recovery_assignment AND kind='ASSIGN' AND xmin<>pg_current_xact_id()::xid;
 SELECT * INTO slot FROM merchant.pickup_slot_revision WHERE slot_id=NEW.recovery_slot ORDER BY revision DESC LIMIT 1;
 stamp:=clock_timestamp();
 IF req.request_id IS NULL OR req.operation='CANCEL' OR assigned.entry_id IS NULL
    OR (assigned.request_id,assigned.request_revision,assigned.shipment_id,assigned.station_id,assigned.station_version)
         IS DISTINCT FROM (req.request_id,req.revision,req.shipment_id,req.station_id,req.station_version)
    OR (NEW.request_id,NEW.request_revision,NEW.shipment_id,NEW.station_id,NEW.station_version,NEW.recovery_sender)
         IS DISTINCT FROM (req.request_id,req.revision,req.shipment_id,req.station_id,req.station_version,req.actor_id)
    OR slot.slot_id IS NULL OR slot.environment<>'TEST' OR slot.revision<>NEW.recovery_slot_version
    OR (slot.station_id,slot.station_version,slot.starts_at,slot.ends_at,slot.zone_id)
         IS DISTINCT FROM (req.station_id,req.station_version,NEW.recovery_start,NEW.recovery_end,NEW.recovery_zone)
    OR slot.starts_at<=stamp OR slot.effective_from>stamp
    OR NOT EXISTS (SELECT FROM merchant.pickup_slot_revision previous
      WHERE previous.slot_id=req.slot_id AND previous.revision=req.slot_version
       AND previous.environment='TEST' AND previous.service_code=slot.service_code
       AND previous.area_code=slot.area_code AND previous.dataset_version=slot.dataset_version
       AND (previous.starts_at,previous.ends_at) IS DISTINCT FROM (slot.starts_at,slot.ends_at)
       AND (EXISTS (SELECT FROM dispatch.pickup_attempt f WHERE f.assignment_id=assigned.entry_id
                     AND f.kind='FAIL' AND f.xmin<>pg_current_xact_id()::xid)
            OR (previous.ends_at<=stamp AND NOT EXISTS
                (SELECT FROM dispatch.pickup_attempt p WHERE p.assignment_id=assigned.entry_id))))
    OR EXISTS (SELECT FROM dispatch.pickup_attempt p WHERE p.shipment_id=req.shipment_id AND (p.kind='COLLECT' OR p.received))
    OR EXISTS (SELECT FROM dispatch.pilot_custody c WHERE c.shipment_id=req.shipment_id)
    OR EXISTS (SELECT FROM orders.pilot_tracking_event t WHERE t.shipment_id=req.shipment_id)
 THEN RAISE EXCEPTION 'PICKUP_RECOVERY_CONFLICT' USING ERRCODE='23514'; END IF;
 SELECT * INTO consent FROM dispatch.pickup_assignment a WHERE a.recovery_assignment=assigned.entry_id
   AND kind='CONSENT' ORDER BY recorded_at DESC,entry_id DESC LIMIT 1;
 IF NEW.kind='CONSENT' THEN
   IF consent.recorded_at>=stamp THEN RAISE EXCEPTION 'PICKUP_CONSENT_STALE' USING ERRCODE='23514'; END IF;
 ELSIF NEW.recovery_sender=NEW.dispatcher_id OR NEW.dispatcher_id=assigned.courier_id
   OR consent.entry_id IS DISTINCT FROM NEW.recovery_consent
   OR NOT EXISTS (SELECT FROM dispatch.pickup_assignment a WHERE a.entry_id=consent.entry_id AND a.xmin<>pg_current_xact_id()::xid)
   OR (consent.recovery_slot,consent.recovery_slot_version,consent.recovery_coverage,consent.recovery_coverage_version)
        IS DISTINCT FROM (NEW.recovery_slot,NEW.recovery_slot_version,NEW.recovery_coverage,NEW.recovery_coverage_version)
   OR (SELECT count(DISTINCT a.permission) FROM dispatch.operational_site_assignment a WHERE a.account_id=NEW.dispatcher_id
       AND a.site_id=NEW.station_id AND a.permission IN('SITE_READ','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE')
       AND a.state='ACTIVE' AND a.effective_from<=stamp AND a.effective_to>stamp)<>3
 THEN RAISE EXCEPTION 'PICKUP_RECOVERY_DENIED' USING ERRCODE='23514'; END IF;
 NEW.recorded_at:=stamp;
 RETURN NEW;
END $$;

CREATE FUNCTION dispatch.finish_pickup_recovery() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
BEGIN
 IF TG_TABLE_NAME='pickup_request_revision' THEN
   IF EXISTS (SELECT FROM dispatch.pickup_assignment a WHERE a.request_id=NEW.request_id
              AND a.request_revision<NEW.revision AND a.kind='ASSIGN')
      AND (NEW.operation<>'RESCHEDULE' OR NOT EXISTS (
        SELECT FROM dispatch.pickup_assignment e WHERE e.kind='CLOSE' AND e.xmin=pg_current_xact_id()::xid
          AND e.request_id=NEW.request_id AND e.request_revision=NEW.revision-1 AND e.recovery_sender=NEW.actor_id
          AND e.recovery_slot=NEW.slot_id AND e.recovery_slot_version=NEW.slot_version
          AND e.recovery_coverage=NEW.coverage_id AND e.recovery_coverage_version=NEW.coverage_version))
   THEN RAISE EXCEPTION 'PICKUP_CLOSURE_REQUIRED' USING ERRCODE='23514'; END IF;
 ELSIF NEW.kind='CLOSE' THEN
   -- The V88/V109 guard revalidates current service, coverage and shared slot capacity.
   INSERT INTO orders.pickup_request_revision
     (request_id,revision,operation,shipment_id,quote_id,slot_id,slot_version,coverage_id,coverage_version,
      station_id,station_version,actor_id,operation_key,fingerprint)
   SELECT NEW.request_id,NEW.request_revision+1,'RESCHEDULE',NEW.shipment_id,r.quote_id,
     NEW.recovery_slot,NEW.recovery_slot_version,NEW.recovery_coverage,NEW.recovery_coverage_version,
     NEW.station_id,NEW.station_version,NEW.recovery_sender,NEW.entry_id,
     sha256(convert_to(jsonb_build_array('PICKUP_RECOVERY',NEW.recovery_consent,NEW.entry_id)::text,'UTF8'))
   FROM orders.pickup_request_revision r WHERE r.request_id=NEW.request_id AND r.revision=NEW.request_revision;
   IF NOT FOUND THEN RAISE EXCEPTION 'PICKUP_CLOSURE_REQUIRED' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NULL;
END $$;
CREATE FUNCTION dispatch.require_pickup_recovery_window() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
BEGIN
 IF NEW.recovery_start<=clock_timestamp() OR EXISTS (
    SELECT FROM merchant.pickup_slot_revision WHERE slot_id=NEW.recovery_slot AND revision>NEW.recovery_slot_version)
 THEN RAISE EXCEPTION 'PICKUP_RECOVERY_EXPIRED' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.guard_pickup_recovery(),dispatch.finish_pickup_recovery(),
 dispatch.require_pickup_recovery_window() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER pickup_recovery_check BEFORE INSERT ON dispatch.pickup_assignment
 FOR EACH ROW WHEN (NEW.kind IN ('CONSENT','CLOSE')) EXECUTE FUNCTION dispatch.guard_pickup_recovery();
CREATE TRIGGER pickup_recovery_finish AFTER INSERT ON dispatch.pickup_assignment
 FOR EACH ROW WHEN (NEW.kind='CLOSE') EXECUTE FUNCTION dispatch.finish_pickup_recovery();
CREATE CONSTRAINT TRIGGER pickup_recovery_window AFTER INSERT ON dispatch.pickup_assignment
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.kind IN ('CONSENT','CLOSE'))
 EXECUTE FUNCTION dispatch.require_pickup_recovery_window();
CREATE TRIGGER pickup_recovery_bound AFTER INSERT ON orders.pickup_request_revision
 FOR EACH ROW WHEN (NEW.revision>1) EXECUTE FUNCTION dispatch.finish_pickup_recovery();
