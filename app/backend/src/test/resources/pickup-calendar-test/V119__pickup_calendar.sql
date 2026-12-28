-- Isolated TEST only. No seed, grant to an account, or rewrite of V88/V109 history.
DO $$
BEGIN
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR '${isolatedRestore}' IS DISTINCT FROM 'true'
    OR current_user::regrole::oid IS DISTINCT FROM (SELECT nspowner FROM pg_namespace WHERE nspname='merchant')
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
    OR pg_has_role('${runtimeRole}','merchant_coverage_reader','MEMBER')
    OR pg_has_role('${runtimeRole}','identity_admin_writer','MEMBER')
    OR has_schema_privilege('identity_admin_writer','identity','CREATE')
    OR has_schema_privilege('merchant_coverage_reader','merchant','CREATE')
    OR NOT EXISTS (SELECT FROM platform.flyway_schema_history WHERE version='109' AND success)
 THEN RAISE EXCEPTION 'ISOLATED_PICKUP_CALENDAR_REQUIRED' USING ERRCODE='42501'; END IF;
END $$;

-- A read requires both entry and Network. The command path also checks V56.
GRANT CREATE ON SCHEMA identity TO identity_admin_writer;
SET LOCAL ROLE identity_admin_writer;
CREATE FUNCTION identity.pickup_calendar_reader(a uuid,s uuid,v bigint,r uuid) RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT identity.local_admin_environment_matches('TEST') AND identity.local_staff_environment_matches('TEST')
 AND identity.local_admin_eligible(a,r)
 AND EXISTS (SELECT FROM identity.user_account u JOIN identity.auth_session t ON t.account_id=u.id
    WHERE u.id=a AND u.status='ACTIVE' AND u.email_verified AND u.password_hash IS NOT NULL AND u.auth_version=v
    AND t.id=s AND t.audience='SYSTEM' AND t.auth_version=v AND t.revoked_at IS NULL
    AND t.created_at<=clock_timestamp() AND t.absolute_expires_at>clock_timestamp() AND t.idle_expires_at>clock_timestamp())
 AND NOT EXISTS (SELECT FROM identity.account_grant g WHERE g.account_id=a AND
    (g.scope_type<>'IDENTITY' OR g.scope_id<>r OR g.role_code NOT IN ('ADMIN_DASHBOARD_READ','ADMIN_MERCHANT_READ',
     'ADMIN_NETWORK_READ','ADMIN_SHIPMENT_READ','ADMIN_FINANCE_READ','ADMIN_TECHNICAL_READ','ADMIN_NETWORK_WRITE')))
 AND (SELECT count(DISTINCT g.role_code)=2 FROM identity.account_grant g WHERE g.account_id=a
    AND g.scope_type='IDENTITY' AND g.scope_id=r AND g.role_code IN ('ADMIN_DASHBOARD_READ','ADMIN_NETWORK_READ'))
$$;
REVOKE ALL ON FUNCTION identity.pickup_calendar_reader(uuid,uuid,bigint,uuid) FROM PUBLIC,"${runtimeRole}";
DO $$ DECLARE owner_name name:=(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='merchant');
BEGIN
 EXECUTE format('GRANT EXECUTE ON FUNCTION identity.pickup_calendar_reader(uuid,uuid,bigint,uuid) TO %I',owner_name);
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;
REVOKE CREATE ON SCHEMA identity FROM identity_admin_writer;

-- Keep published coverage private to its existing owner.
GRANT CREATE ON SCHEMA merchant TO merchant_coverage_reader;
SET LOCAL ROLE merchant_coverage_reader;
CREATE FUNCTION merchant.pickup_route_bound(station uuid,dataset text,area text,service text,
    starts timestamptz,ends timestamptz) RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT EXISTS (SELECT FROM merchant.network_coverage_version c
    WHERE c.environment='TEST' AND c.state='PUBLISHED' AND c.origin_site_id=station
      AND c.dataset_version=dataset AND c.from_area_code=area AND c.service_code=service
      AND c.effective_from<=starts AND (c.effective_to IS NULL OR ends<=c.effective_to)
      AND dispatch.coverage_link_reference(c.configuration,'TEST',starts)=c.link_fact_id
      AND dispatch.coverage_link_reference(c.configuration,'TEST',ends-interval '1 microsecond')=c.link_fact_id)
$$;
REVOKE ALL ON FUNCTION merchant.pickup_route_bound(uuid,text,text,text,timestamptz,timestamptz) FROM PUBLIC,"${runtimeRole}";
DO $$ DECLARE owner_name name:=(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='merchant');
BEGIN
 EXECUTE format('GRANT EXECUTE ON FUNCTION merchant.pickup_route_bound(uuid,text,text,text,timestamptz,timestamptz) TO %I',owner_name);
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;
REVOKE CREATE ON SCHEMA merchant FROM merchant_coverage_reader;

-- The journal doubles as immutable receipt and the versioned station closure ledger.
CREATE TABLE merchant.pickup_calendar_change (
 actor_id uuid NOT NULL, realm_id uuid NOT NULL, session_id uuid NOT NULL, auth_version bigint NOT NULL,
 operation_key uuid NOT NULL, station_id uuid NOT NULL, station_version bigint NOT NULL,
 local_day date NOT NULL, target_id uuid NOT NULL, revision bigint NOT NULL CHECK(revision>0),
 closed boolean, reason text NOT NULL, payload_digest bytea NOT NULL CHECK(octet_length(payload_digest)=32),
 recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(actor_id,realm_id,operation_key), UNIQUE(target_id,revision),
 FOREIGN KEY(station_id,station_version) REFERENCES dispatch.carrier_site_version(site_id,version)
);
CREATE UNIQUE INDEX pickup_calendar_closure ON merchant.pickup_calendar_change(station_id,local_day,revision DESC)
 WHERE closed IS NOT NULL;
CREATE INDEX pickup_calendar_slots ON merchant.pickup_slot_revision(station_id,starts_at) WHERE environment='TEST';
REVOKE ALL ON merchant.pickup_calendar_change FROM PUBLIC,"${runtimeRole}";
CREATE FUNCTION merchant.keep_pickup_calendar_history() RETURNS trigger LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN RAISE EXCEPTION 'PICKUP_CALENDAR_IMMUTABLE' USING ERRCODE='23514'; END $$;
REVOKE ALL ON FUNCTION merchant.keep_pickup_calendar_history() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER immutable_calendar BEFORE UPDATE OR DELETE OR TRUNCATE ON merchant.pickup_calendar_change
 FOR EACH STATEMENT EXECUTE FUNCTION merchant.keep_pickup_calendar_history();

CREATE FUNCTION merchant.pickup_day_open(p_slot uuid,p_revision bigint) RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT EXISTS (SELECT FROM merchant.pickup_slot_revision s
    WHERE s.slot_id=p_slot AND s.revision=p_revision AND s.environment='TEST'
      AND NOT EXISTS (SELECT FROM merchant.pickup_slot_revision x WHERE x.slot_id=p_slot AND x.revision>p_revision)
      AND NOT coalesce((SELECT c.closed FROM merchant.pickup_calendar_change c
           WHERE c.station_id=s.station_id AND c.local_day=(s.starts_at AT TIME ZONE s.zone_id)::date
             AND c.closed IS NOT NULL ORDER BY c.revision DESC LIMIT 1),false))
$$;

-- V88/V109 serialize reservations by slot. Recheck after any lock wait, including
-- direct inserts. Cancellations and fulfillment of existing bookings stay valid.
CREATE FUNCTION merchant.guard_pickup_day() RETURNS trigger LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE target uuid; revision_no bigint;
BEGIN
 IF TG_TABLE_SCHEMA='pricing' THEN
    target:=(NEW.pickup_selection->>'slotId')::uuid;
    revision_no:=(NEW.pickup_selection->>'slotVersion')::bigint;
 ELSE
    target:=NEW.slot_id; revision_no:=NEW.slot_version;
 END IF;
 PERFORM pg_advisory_xact_lock(hashtextextended('merchant.pickup_slot_revision/v1:'||target::text,0));
 IF current_setting('transaction_isolation')<>'read committed' OR NOT merchant.pickup_day_open(target,revision_no)
 THEN RAISE EXCEPTION 'PICKUP_SLOT_UNAVAILABLE' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION merchant.guard_pickup_day() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER pickup_calendar_quote BEFORE INSERT ON pricing.pilot_quote FOR EACH ROW
 WHEN (NEW.pickup_selection IS NOT NULL) EXECUTE FUNCTION merchant.guard_pickup_day();
CREATE TRIGGER pickup_calendar_request BEFORE INSERT ON orders.pickup_request_revision FOR EACH ROW
 WHEN (NEW.operation<>'CANCEL') EXECUTE FUNCTION merchant.guard_pickup_day();

CREATE FUNCTION merchant.pickup_calendar_slots_for_day(station uuid,day_date date)
RETURNS SETOF merchant.pickup_slot_revision LANGUAGE sql STABLE SET search_path=pg_catalog AS $$
 SELECT s.* FROM merchant.pickup_slot_revision s WHERE s.station_id=station AND s.environment='TEST'
 AND s.starts_at >= (day_date-1)::timestamp AT TIME ZONE 'UTC'
 AND s.starts_at < (day_date+2)::timestamp AT TIME ZONE 'UTC'
 AND (s.starts_at AT TIME ZONE s.zone_id)::date=day_date
 AND NOT EXISTS (SELECT FROM merchant.pickup_slot_revision x WHERE x.slot_id=s.slot_id AND x.revision>s.revision)
$$;
CREATE FUNCTION orders.pickup_window_count(station uuid,area text,starts timestamptz,ends timestamptz)
RETURNS bigint LANGUAGE sql STABLE SET search_path=pg_catalog AS $$
 SELECT count(*) FROM orders.pickup_request_revision r JOIN merchant.pickup_slot_revision w
 ON (w.slot_id,w.revision)=(r.slot_id,r.slot_version)
 WHERE (w.station_id,w.area_code,w.starts_at,w.ends_at)=(station,area,starts,ends)
 AND r.operation<>'CANCEL' AND NOT EXISTS (SELECT FROM orders.pickup_request_revision newer
   WHERE newer.request_id=r.request_id AND newer.revision>r.revision)
$$;
REVOKE ALL ON FUNCTION merchant.pickup_calendar_slots_for_day(uuid,date),
 orders.pickup_window_count(uuid,text,timestamptz,timestamptz) FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION merchant.read_pickup_calendar(a uuid,s uuid,v bigint,r uuid,env text,station uuid,day_date date)
RETURNS jsonb LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE site dispatch.carrier_site_version; closure merchant.pickup_calendar_change; slots jsonb;
BEGIN
 IF env IS DISTINCT FROM 'TEST' OR identity.pickup_calendar_reader(a,s,v,r) IS NOT TRUE
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
 SELECT x.* INTO site FROM dispatch.carrier_site_version x JOIN dispatch.carrier_site t ON t.id=x.site_id
 WHERE x.site_id=station AND t.type='STATION' AND x.environment='TEST' AND x.effective_from<=statement_timestamp()
 ORDER BY x.version DESC LIMIT 1;
 IF NOT FOUND OR site.state<>'ACTIVE' OR site.effective_to<=statement_timestamp() OR NOT ('SITE_READ'=ANY(site.capabilities))
 THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND'; END IF;
 SELECT * INTO closure FROM merchant.pickup_calendar_change WHERE station_id=station AND local_day=day_date
 AND closed IS NOT NULL ORDER BY revision DESC LIMIT 1;
 SELECT jsonb_agg(jsonb_build_object('id',w.slot_id,'version',w.revision,'datasetVersion',w.dataset_version,
   'areaCode',w.area_code,'serviceCode',w.service_code,'startsAt',w.starts_at,'endsAt',w.ends_at,
   'capacity',w.capacity,'booked',orders.pickup_window_count(station,w.area_code,w.starts_at,w.ends_at))
   ORDER BY w.starts_at,w.service_code,w.slot_id) INTO slots FROM merchant.pickup_calendar_slots_for_day(station,day_date) w;
 RETURN jsonb_build_object('stationId',station,'stationVersion',site.version,'date',day_date,'zoneId',site.timezone,
   'closureVersion',coalesce(closure.revision,0),'closed',coalesce(closure.closed,false),'slots',coalesce(slots,'[]'::jsonb));
END $$;

CREATE FUNCTION merchant.write_pickup_calendar(a uuid,s uuid,v bigint,r uuid,env text,k uuid,station uuid,body jsonb)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
 receipt merchant.pickup_calendar_change; previous merchant.pickup_slot_revision; site dispatch.carrier_site_version;
 closure merchant.pickup_calendar_change; target uuid; digest bytea; day_date date; expected bigint;
 op text:=body->>'operation'; reason_text text:=body->>'reason'; closed_flag boolean;
 dataset text:=body->>'datasetVersion'; area text:=body->>'areaCode'; service text:=body->>'serviceCode';
 starts timestamptz; ends timestamptz; places integer; stamp timestamptz; slot_key uuid;
BEGIN
 IF env IS DISTINCT FROM 'TEST' OR current_setting('transaction_isolation')<>'read committed'
    OR identity.network_actor_bound(a,s,v,r,env) IS NOT TRUE
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
 -- Follow V56's lock order. Re-read actor and physical site after waiting.
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 PERFORM pg_advisory_xact_lock(730021,1);
 IF identity.network_actor_bound(a,s,v,r,env) IS NOT TRUE
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
 IF k IS NULL OR k='00000000-0000-0000-0000-000000000000' OR station IS NULL
    OR jsonb_typeof(body) IS DISTINCT FROM 'object' OR octet_length(body::text)>8192
    OR op IS NULL OR op NOT IN ('SLOT','CLOSURE') OR reason_text IS NULL OR length(reason_text) NOT BETWEEN 1 AND 500
    OR reason_text~'(^[[:space:]]|[[:space:]]$|[[:cntrl:]])'
    OR (body->>'date'~'^[0-9]{4}-[0-9]{2}-[0-9]{2}$') IS NOT TRUE
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
 day_date:=(body->>'date')::date;
 expected:=(body->>'expectedVersion')::bigint;
 IF expected IS NULL OR expected<0 OR (body->>'stationVersion')::bigint IS NULL
    OR (body-ARRAY['closed','slotId','datasetVersion','areaCode','serviceCode','startsAt','endsAt','capacity'])
       IS DISTINCT FROM jsonb_build_object('operation',op,'stationVersion',(body->>'stationVersion')::bigint,
          'expectedVersion',expected,'reason',reason_text,'date',day_date)
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
 digest:=sha256(convert_to(jsonb_build_array(station,body)::text,'UTF8'));
 SELECT * INTO receipt FROM merchant.pickup_calendar_change WHERE actor_id=a AND realm_id=r AND operation_key=k;
 IF FOUND THEN
    IF receipt.payload_digest<>digest THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT'; END IF;
    RETURN jsonb_build_object('operationId',k,'targetId',receipt.target_id,'committedVersion',receipt.revision,'replayed',true);
 END IF;
 PERFORM merchant.read_pickup_calendar(a,s,v,r,env,station,day_date);
 SELECT * INTO site FROM dispatch.carrier_site_version WHERE site_id=station AND environment='TEST'
 AND effective_from<=clock_timestamp() ORDER BY version DESC LIMIT 1;
 IF site.version IS DISTINCT FROM (body->>'stationVersion')::bigint THEN RAISE EXCEPTION 'PRECONDITION_STALE'; END IF;
 SELECT * INTO closure FROM merchant.pickup_calendar_change WHERE station_id=station AND local_day=day_date
 AND closed IS NOT NULL ORDER BY revision DESC LIMIT 1;

 FOR slot_key IN SELECT w.slot_id FROM merchant.pickup_calendar_slots_for_day(station,day_date) w ORDER BY w.slot_id LOOP
    PERFORM pg_advisory_xact_lock(hashtextextended('merchant.pickup_slot_revision/v1:'||slot_key::text,0));
 END LOOP;
 stamp:=clock_timestamp();
 IF op='CLOSURE' THEN
    closed_flag:=(body->>'closed')::boolean;
    IF closed_flag IS NULL OR body-ARRAY['operation','date','reason','stationVersion','expectedVersion']
       IS DISTINCT FROM jsonb_build_object('closed',closed_flag)
       OR day_date<=(stamp AT TIME ZONE site.timezone)::date
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    IF expected<>coalesce(closure.revision,0) THEN RAISE EXCEPTION 'PRECONDITION_STALE'; END IF;
    IF closed_flag=coalesce(closure.closed,false) THEN RAISE EXCEPTION 'STATE_CONFLICT'; END IF;
    IF closed_flag AND EXISTS (SELECT FROM merchant.pickup_calendar_slots_for_day(station,day_date) w
        WHERE orders.pickup_window_count(station,w.area_code,w.starts_at,w.ends_at)>0)
    THEN RAISE EXCEPTION 'RESOURCE_IN_USE'; END IF;
    target:=coalesce(closure.target_id,gen_random_uuid());
 ELSE
    target:=(body->>'slotId')::uuid;
    starts:=(body->>'startsAt')::timestamptz; ends:=(body->>'endsAt')::timestamptz; places:=(body->>'capacity')::integer;
    IF (target IS NULL)<>(expected=0) OR places IS NULL OR places<1 OR starts IS NULL OR ends IS NULL
       OR starts<=stamp OR ends<=starts OR NOT isfinite(ends)
       OR (body->>'startsAt'~'Z$') IS NOT TRUE OR (body->>'endsAt'~'Z$') IS NOT TRUE
       OR (starts AT TIME ZONE site.timezone)::date<>day_date OR (ends AT TIME ZONE site.timezone)::date<>day_date
       OR area IS DISTINCT FROM site.area_code OR dataset IS NULL OR service IS NULL
       OR body-ARRAY['operation','date','reason','stationVersion','expectedVersion'] IS DISTINCT FROM
         jsonb_build_object('slotId',target,'datasetVersion',dataset,'areaCode',area,'serviceCode',service,
            'startsAt',body->>'startsAt','endsAt',body->>'endsAt','capacity',places)
       OR NOT EXISTS (SELECT FROM jsonb_array_elements_text(site.operating_hours->upper(to_char(day_date,'Dy'))) h(hours)
          WHERE (starts AT TIME ZONE site.timezone)::time>=left(hours,5)::time
            AND (ends AT TIME ZONE site.timezone)::time<=right(hours,5)::time)
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    IF closure.closed OR site.effective_to<ends OR EXISTS (SELECT FROM dispatch.carrier_site_version x
         WHERE x.site_id=station AND x.version>site.version AND x.effective_from<ends)
       OR NOT merchant.pickup_route_bound(station,dataset,area,service,starts,ends)
    THEN RAISE EXCEPTION 'STATE_CONFLICT'; END IF;
    IF target IS NOT NULL THEN
       SELECT * INTO previous FROM merchant.pickup_calendar_slots_for_day(station,day_date) w WHERE w.slot_id=target;
       IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND'; END IF;
       IF previous.revision<>expected THEN RAISE EXCEPTION 'PRECONDITION_STALE'; END IF;
       IF previous.starts_at<=stamp OR (previous.dataset_version,previous.area_code,previous.service_code)
          IS DISTINCT FROM (dataset,area,service) THEN RAISE EXCEPTION 'STATE_CONFLICT'; END IF;
       IF orders.pickup_window_count(station,area,previous.starts_at,previous.ends_at)>0 THEN RAISE EXCEPTION 'RESOURCE_IN_USE'; END IF;
    ELSE target:=gen_random_uuid();
    END IF;
    -- V109 shares capacity across services only for exactly coincident windows.
    IF EXISTS (SELECT FROM merchant.pickup_calendar_slots_for_day(station,day_date) w
         WHERE w.slot_id<>target AND w.area_code=area AND w.starts_at<ends AND starts<w.ends_at
           AND (w.service_code=service OR (w.starts_at,w.ends_at,w.capacity)<>(starts,ends,places)))
    THEN RAISE EXCEPTION 'STATE_CONFLICT'; END IF;
    IF orders.pickup_window_count(station,area,starts,ends)>0 THEN RAISE EXCEPTION 'RESOURCE_IN_USE'; END IF;
    INSERT INTO merchant.pickup_slot_revision(slot_id,revision,environment,dataset_version,area_code,service_code,
       station_id,station_version,zone_id,starts_at,ends_at,effective_from,capacity)
    VALUES(target,expected+1,env,dataset,area,service,station,site.version,site.timezone,starts,ends,stamp,places);
 END IF;
 IF identity.network_actor_bound(a,s,v,r,env) IS NOT TRUE THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
 INSERT INTO merchant.pickup_calendar_change(actor_id,realm_id,session_id,auth_version,operation_key,station_id,
    station_version,local_day,target_id,revision,closed,reason,payload_digest)
 VALUES(a,r,s,v,k,station,site.version,day_date,target,expected+1,closed_flag,reason_text,digest);
 RETURN jsonb_build_object('operationId',k,'targetId',target,'committedVersion',expected+1,'replayed',false);
END $$;
REVOKE ALL ON FUNCTION merchant.pickup_day_open(uuid,bigint),
 merchant.read_pickup_calendar(uuid,uuid,bigint,uuid,text,uuid,date),
 merchant.write_pickup_calendar(uuid,uuid,bigint,uuid,text,uuid,uuid,jsonb) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION merchant.pickup_day_open(uuid,bigint),
 merchant.read_pickup_calendar(uuid,uuid,bigint,uuid,text,uuid,date),
 merchant.write_pickup_calendar(uuid,uuid,bigint,uuid,text,uuid,uuid,jsonb) TO "${runtimeRole}";
