-- NAM-M2-DISPATCH-EXECUTE-LOCAL-20261203. Existing NOLOGIN schema owners only.
-- Runtime receives only the two closed Dispatch function EXECUTEs below.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
   AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
 OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN
  RAISE EXCEPTION 'M2_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';
 END IF;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
-- Identity-owned predicate; no new runtime Identity EXECUTE, relation privilege or role.
CREATE FUNCTION identity.station_operations_session_bound(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT)
RETURNS BOOLEAN LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT coalesce(p_environment IN('LOCAL','TEST') AND identity.local_staff_environment_matches(p_environment)
  AND identity.operations_staff_eligible(p_actor) AND EXISTS(
   SELECT 1 FROM identity.auth_session s JOIN identity.user_account a ON a.id=s.account_id
   WHERE s.id=p_session AND a.id=p_actor AND s.audience='OPS' AND a.status='ACTIVE'
    AND a.auth_version=p_auth AND s.auth_version=p_auth AND s.revoked_at IS NULL
    AND s.created_at<=clock_timestamp() AND s.absolute_expires_at>clock_timestamp()
    AND s.idle_expires_at>clock_timestamp()),FALSE)
$$;
-- Reuse the existing Identity private writer; do not grant access to old private helpers/tables.
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
ALTER FUNCTION identity.station_operations_session_bound(UUID,UUID,BIGINT,TEXT) OWNER TO identity_staff_writer;
SET LOCAL ROLE identity_staff_writer;
REVOKE ALL ON FUNCTION identity.station_operations_session_bound(UUID,UUID,BIGINT,TEXT) FROM PUBLIC,"${runtimeRole}";
DO $$ BEGIN EXECUTE format('GRANT EXECUTE ON FUNCTION identity.station_operations_session_bound(UUID,UUID,BIGINT,TEXT) TO %I',
 (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity'));END $$;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;
-- Reuse the canonical Dispatch owner. No role membership or old ACL is changed.
DO $$ BEGIN
 IF (SELECT nspowner FROM pg_namespace WHERE nspname='identity')<>
    (SELECT nspowner FROM pg_namespace WHERE nspname='dispatch') THEN
  RAISE EXCEPTION 'M2_CANONICAL_OWNER_MISMATCH' USING ERRCODE='42501';
 END IF;
 EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));
END $$;

CREATE TABLE dispatch.station_command_receipt (
 actor_id UUID NOT NULL,site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),operation_key UUID NOT NULL,
 session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version>0),request_id UUID NOT NULL,
 environment VARCHAR(5) NOT NULL CHECK(environment IN('LOCAL','TEST')),
 operation VARCHAR(24) NOT NULL CHECK(operation='SORT_CONFIRM'),
 permission VARCHAR(32) NOT NULL CHECK(permission='STATION_SORT_WRITE'),
 input_digest BYTEA NOT NULL CHECK(octet_length(input_digest)=32),target_id UUID NOT NULL,
 result_version BIGINT NOT NULL CHECK(result_version>0),result JSONB NOT NULL CHECK(jsonb_typeof(result)='object'),
 facts JSONB NOT NULL CHECK(jsonb_typeof(facts)='object'),audit_id UUID NOT NULL UNIQUE,created_at TIMESTAMPTZ NOT NULL,
 PRIMARY KEY(actor_id,site_id,operation_key),CHECK(operation_key<>'00000000-0000-0000-0000-000000000000')
);
CREATE TABLE dispatch.station_command_audit (
 id UUID PRIMARY KEY,actor_id UUID NOT NULL,site_id UUID NOT NULL,operation_key UUID NOT NULL,
 session_id UUID NOT NULL,security_version BIGINT NOT NULL,request_id UUID NOT NULL,operation VARCHAR(24) NOT NULL,
 target_id UUID NOT NULL,result_version BIGINT NOT NULL,input_digest BYTEA NOT NULL,occurred_at TIMESTAMPTZ NOT NULL,
 UNIQUE(actor_id,site_id,operation_key),
 FOREIGN KEY(actor_id,site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_mandatory_audit
 FOREIGN KEY(audit_id) REFERENCES dispatch.station_command_audit(id) DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE dispatch.station_sort_decision (
 id UUID PRIMARY KEY,parcel_id UUID NOT NULL REFERENCES dispatch.pilot_custody(parcel_id),shipment_id UUID NOT NULL,
 site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),version BIGINT NOT NULL CHECK(version>0),
 handling_version BIGINT NOT NULL CHECK(handling_version=1),facts JSONB NOT NULL CHECK(jsonb_typeof(facts)='object'),
 actor_id UUID NOT NULL,operation_key UUID NOT NULL,reason VARCHAR(500),decided_at TIMESTAMPTZ NOT NULL,
 UNIQUE(parcel_id,version),UNIQUE(id,parcel_id,version),
 CHECK(reason IS NULL OR(length(reason) BETWEEN 1 AND 500 AND reason=btrim(reason) AND reason !~ '[[:cntrl:]]')),
 FOREIGN KEY(actor_id,site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);
CREATE TABLE dispatch.station_sort_current (
 parcel_id UUID PRIMARY KEY REFERENCES dispatch.pilot_custody(parcel_id),decision_id UUID NOT NULL,
 version BIGINT NOT NULL CHECK(version>0),
 FOREIGN KEY(decision_id,parcel_id,version) REFERENCES dispatch.station_sort_decision(id,parcel_id,version)
);
-- Shared active-allocation invariant. V60 supplies Manifest identities and the only allocation writer.
CREATE TABLE dispatch.station_parcel_allocation (
 parcel_id UUID PRIMARY KEY REFERENCES dispatch.pilot_custody(parcel_id),manifest_id UUID NOT NULL,
 site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),decision_id UUID NOT NULL,decision_version BIGINT NOT NULL,
 state VARCHAR(6) NOT NULL CHECK(state IN('DRAFT','SEALED')),
 FOREIGN KEY(decision_id,parcel_id,decision_version) REFERENCES dispatch.station_sort_decision(id,parcel_id,version)
);
CREATE INDEX station_sort_site_decided ON dispatch.station_sort_decision(site_id,parcel_id,version DESC);
REVOKE ALL ON dispatch.station_command_receipt,dispatch.station_command_audit,dispatch.station_sort_decision,
 dispatch.station_sort_current,dispatch.station_parcel_allocation FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.station_require_authority(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_permission TEXT)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE stamp TIMESTAMPTZ;BEGIN
 IF p_permission NOT IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL')
  OR p_permission IS NULL THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 -- Reuse the existing Identity -> Network lock order, never add a second lock engine.
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) THEN
  RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);stamp:=clock_timestamp();
 IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
   WHERE s.id=p_site AND s.type='STATION' AND v.environment=p_environment AND v.state='ACTIVE'
    AND 'STATION_INTAKE'=ANY(v.capabilities) AND v.effective_from<=stamp AND(v.effective_to IS NULL OR v.effective_to>stamp)
    AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=stamp))
  OR EXISTS(SELECT 1 FROM unnest(ARRAY['SITE_READ','STATION_INVENTORY_READ',p_permission]) needed(permission)
    WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site
      AND a.permission=needed.permission AND a.state='ACTIVE' AND a.effective_from<=stamp AND a.effective_to>stamp)) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
END $$;

CREATE FUNCTION dispatch.station_require_coverage_window(p_window JSONB) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE begins TIMESTAMPTZ;ends TIMESTAMPTZ;stamp TIMESTAMPTZ:=clock_timestamp();BEGIN
 IF p_window IS NULL OR jsonb_typeof(p_window)<>'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_window) k)
  IS DISTINCT FROM ARRAY['coverageId','effectiveFrom','effectiveTo','publishedVersion']::TEXT[]
  OR jsonb_typeof(p_window->'coverageId')<>'string' OR jsonb_typeof(p_window->'publishedVersion')<>'number'
  OR jsonb_typeof(p_window->'effectiveFrom')<>'string' OR jsonb_typeof(p_window->'effectiveTo') NOT IN('string','null') THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF(p_window->>'coverageId')::UUID='00000000-0000-0000-0000-000000000000' OR(p_window->>'publishedVersion')::BIGINT<>2 THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 begins:=(p_window->>'effectiveFrom')::TIMESTAMPTZ;ends:=(p_window->>'effectiveTo')::TIMESTAMPTZ;
 IF begins IS NULL OR NOT isfinite(begins) OR(ends IS NOT NULL AND(NOT isfinite(ends) OR ends<=begins)) THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF begins>stamp OR(ends IS NOT NULL AND ends<=stamp) THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.station_require_sort_facts(p_site UUID,p_environment TEXT,p_facts JSONB)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE route JSONB;stamp TIMESTAMPTZ:=clock_timestamp();BEGIN
 IF p_facts IS NULL OR jsonb_typeof(p_facts)<>'object'
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_facts) k) IS DISTINCT FROM
    ARRAY['bookingDatasetVersion','coverage','dropOffCode','handlingVersion','parcelId','route','shipmentId']::TEXT[] THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_require_coverage_window(p_facts->'coverage');
 route:=p_facts->'route';
 IF jsonb_typeof(route) IS DISTINCT FROM 'object' OR
  (SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(route) k) IS DISTINCT FROM ARRAY[
   'datasetVersion','destinationAreaCode','destinationCode','destinationSiteId','destinationSiteVersion','effectiveFrom',
   'effectiveTo','linkId','linkVersion','originAreaCode','originSiteId','originSiteVersion','serviceCode']::TEXT[]
  OR p_facts->>'bookingDatasetVersion' IS NULL OR p_facts->>'bookingDatasetVersion' !~ '^[A-Z0-9][A-Z0-9_-]{0,63}$'
  OR(p_facts->>'handlingVersion')::BIGINT IS DISTINCT FROM 1 THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.pilot_custody c JOIN dispatch.pilot_intake_acceptance a ON a.id=c.acceptance_id
   JOIN dispatch.carrier_site s ON s.id=a.site_id
   WHERE c.parcel_id=(p_facts->>'parcelId')::UUID AND c.shipment_id=(p_facts->>'shipmentId')::UUID
    AND a.site_id=p_site AND a.environment=p_environment AND a.provenance='SIMULATION'
    AND c.station_code=s.code AND c.shipment_id=a.shipment_id) THEN
  RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_link l
   JOIN dispatch.carrier_site os ON os.id=l.from_site_id JOIN dispatch.carrier_site ds ON ds.id=l.to_site_id
   JOIN dispatch.carrier_site_version o ON o.site_id=os.id JOIN dispatch.carrier_site_version d ON d.site_id=ds.id
   WHERE l.link_id=(route->>'linkId')::UUID AND l.version=(route->>'linkVersion')::BIGINT
    AND l.from_site_id=p_site AND p_site=(route->>'originSiteId')::UUID
    AND l.to_site_id=(route->>'destinationSiteId')::UUID AND os.type='STATION' AND ds.code=route->>'destinationCode'
    AND os.code=p_facts->>'dropOffCode' AND l.drop_off_code=os.code
    AND l.dataset_version=route->>'datasetVersion' AND l.service_code=route->>'serviceCode'
    AND l.area_code=route->>'originAreaCode' AND o.area_code=route->>'originAreaCode'
    AND d.area_code=route->>'destinationAreaCode' AND o.version=(route->>'originSiteVersion')::BIGINT
    AND d.version=(route->>'destinationSiteVersion')::BIGINT AND o.environment=p_environment AND d.environment=p_environment
    AND o.state='ACTIVE' AND d.state='ACTIVE' AND 'SITE_READ'=ANY(o.capabilities) AND 'SITE_READ'=ANY(d.capabilities)
    AND o.provenance='SIMULATION' AND d.provenance='SIMULATION'
    AND l.effective_from<=stamp AND(l.effective_to IS NULL OR l.effective_to>stamp)
    AND o.effective_from<=stamp AND(o.effective_to IS NULL OR o.effective_to>stamp)
    AND d.effective_from<=stamp AND(d.effective_to IS NULL OR d.effective_to>stamp)
    AND l.effective_from=(route->>'effectiveFrom')::TIMESTAMPTZ
    AND l.effective_to IS NOT DISTINCT FROM (route->>'effectiveTo')::TIMESTAMPTZ
    AND l.version=(SELECT max(x.version) FROM dispatch.carrier_site_link x WHERE x.link_id=l.link_id AND x.effective_from<=stamp)
    AND o.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=o.site_id AND x.effective_from<=stamp)
    AND d.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=d.site_id AND x.effective_from<=stamp)) THEN
  RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.station_sort_json(p_id UUID) RETURNS JSONB LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('id',id,'parcelId',parcel_id,'shipmentId',shipment_id,'siteId',site_id,'version',version,
  'handlingVersion',handling_version,'bookingDatasetVersion',facts->'bookingDatasetVersion','dropOffCode',facts->'dropOffCode',
  'route',facts->'route','actorId',actor_id,'decidedAt',decided_at,'reason',reason,'provenance','LOCAL_TEST')
 FROM dispatch.station_sort_decision WHERE id=p_id
$$;
CREATE FUNCTION dispatch.station_sort_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE parcel UUID;before_version BIGINT;page_size INTEGER;items JSONB;last_version BIGINT;receipt dispatch.station_command_receipt;h BYTEA;BEGIN
 PERFORM dispatch.station_require_authority(p_actor,p_session,p_auth,p_environment,p_site,
   CASE WHEN p_operation='REPLAY' THEN 'STATION_SORT_WRITE' ELSE 'STATION_INVENTORY_READ' END);
 IF p_input IS NULL OR jsonb_typeof(p_input)<>'object' OR p_operation IS NULL OR
  p_operation NOT IN('CURRENT','HISTORY','COMMAND','REPLAY') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation IN('COMMAND','REPLAY') THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM
    (CASE WHEN p_operation='REPLAY' THEN ARRAY['command','key'] ELSE ARRAY['key'] END)::TEXT[] THEN
   RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=(p_input->>'key')::UUID;
  IF NOT FOUND THEN IF p_operation='REPLAY' THEN RETURN NULL;END IF;RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  IF receipt.operation<>'SORT_CONFIRM' THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  IF p_operation='REPLAY' THEN
   h:=sha256(convert_to(jsonb_build_array('STATION_SORT_V1',p_actor,p_site,p_input->'command')::TEXT,'UTF8'));
   IF h<>receipt.input_digest THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  END IF;
  RETURN jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB);
 END IF;
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM
   (CASE WHEN p_operation='CURRENT' THEN ARRAY['parcelId'] ELSE ARRAY['beforeVersion','limit','parcelId'] END)::TEXT[] THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 parcel:=(p_input->>'parcelId')::UUID;
 IF NOT EXISTS(SELECT 1 FROM dispatch.pilot_custody c JOIN dispatch.pilot_intake_acceptance a ON a.id=c.acceptance_id
   WHERE c.parcel_id=parcel AND a.site_id=p_site AND a.environment=p_environment) THEN
  RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF p_operation='CURRENT' THEN
  RETURN jsonb_build_object('decision',(SELECT dispatch.station_sort_json(d.decision_id) FROM dispatch.station_sort_current d WHERE d.parcel_id=parcel),
   'allocated',EXISTS(SELECT 1 FROM dispatch.station_parcel_allocation WHERE parcel_id=parcel),
   'canWrite',EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site
     AND a.permission='STATION_SORT_WRITE' AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()));
 END IF;
 before_version:=(p_input->>'beforeVersion')::BIGINT;page_size:=(p_input->>'limit')::INTEGER;
 IF page_size IS NULL OR page_size NOT BETWEEN 1 AND 50 OR before_version<1 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 SELECT coalesce(jsonb_agg(dispatch.station_sort_json(id) ORDER BY version DESC),'[]'::JSONB),min(version)
  INTO items,last_version FROM(SELECT id,version FROM dispatch.station_sort_decision WHERE parcel_id=parcel AND site_id=p_site
    AND(before_version IS NULL OR version<before_version) ORDER BY version DESC LIMIT page_size) page;
 RETURN jsonb_build_object('items',items,'nextBeforeVersion',CASE WHEN EXISTS(SELECT 1 FROM dispatch.station_sort_decision
   WHERE parcel_id=parcel AND site_id=p_site AND version<last_version) THEN last_version END);
END $$;

CREATE FUNCTION dispatch.station_sort_confirm(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,
 p_key UUID,p_request UUID,p_command JSONB,p_facts JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE previous dispatch.station_sort_current;receipt dispatch.station_command_receipt;parcel UUID;expected BIGINT;
 target UUID:=gen_random_uuid();audit UUID:=gen_random_uuid();stamp TIMESTAMPTZ;h BYTEA;result JSONB;reason TEXT;ref JSONB;BEGIN
 PERFORM dispatch.station_require_authority(p_actor,p_session,p_auth,p_environment,p_site,'STATION_SORT_WRITE');
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_request IS NULL OR p_command IS NULL
  OR jsonb_typeof(p_command)<>'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_command) k)
    IS DISTINCT FROM ARRAY['expectedDecisionVersion','handlingVersion','parcelId','reason','route']::TEXT[] THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 h:=sha256(convert_to(jsonb_build_array('STATION_SORT_V1',p_actor,p_site,p_command)::TEXT,'UTF8'));
 SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=p_key;
 IF FOUND THEN
  IF receipt.operation<>'SORT_CONFIRM' OR receipt.input_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB);
 END IF;
 parcel:=(p_command->>'parcelId')::UUID;expected:=(p_command->>'expectedDecisionVersion')::BIGINT;reason:=p_command->>'reason';ref:=p_command->'route';
 IF expected IS NULL OR expected<0 OR jsonb_typeof(p_command->'reason') NOT IN('null','string') OR(expected>0 AND reason IS NULL) OR
  (reason IS NOT NULL AND(length(reason) NOT BETWEEN 1 AND 500 OR reason<>btrim(reason) OR reason ~ '[[:cntrl:]]')) THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_require_sort_facts(p_site,p_environment,p_facts);
 IF parcel IS DISTINCT FROM (p_facts->>'parcelId')::UUID OR(p_command->>'handlingVersion')::BIGINT IS DISTINCT FROM (p_facts->>'handlingVersion')::BIGINT
  OR jsonb_typeof(ref) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(ref) k)
    IS DISTINCT FROM ARRAY['destinationSiteId','destinationSiteVersion','linkId','linkVersion','originSiteVersion']::TEXT[]
  OR ref IS DISTINCT FROM jsonb_build_object('destinationSiteId',p_facts#>'{route,destinationSiteId}',
    'destinationSiteVersion',p_facts#>'{route,destinationSiteVersion}','originSiteVersion',p_facts#>'{route,originSiteVersion}',
    'linkId',p_facts#>'{route,linkId}','linkVersion',p_facts#>'{route,linkVersion}') THEN
  RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
 PERFORM 1 FROM dispatch.pilot_custody WHERE parcel_id=parcel FOR UPDATE;
 SELECT * INTO previous FROM dispatch.station_sort_current WHERE parcel_id=parcel FOR UPDATE;
 IF coalesce(previous.version,0)<>expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF EXISTS(SELECT 1 FROM dispatch.station_parcel_allocation WHERE parcel_id=parcel) THEN
  RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();
 INSERT INTO dispatch.station_sort_decision VALUES(target,parcel,(p_facts->>'shipmentId')::UUID,p_site,expected+1,
  (p_facts->>'handlingVersion')::BIGINT,p_facts,p_actor,p_key,reason,stamp);
 INSERT INTO dispatch.station_sort_current VALUES(parcel,target,expected+1)
  ON CONFLICT(parcel_id) DO UPDATE SET decision_id=excluded.decision_id,version=excluded.version;
 result:=jsonb_build_object('decision',dispatch.station_sort_json(target),'receipt',jsonb_build_object(
  'operationId',p_key,'targetId',target,'committedVersion',expected+1,'outcome','COMMITTED','replayed',FALSE));
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_request,p_environment,
  'SORT_CONFIRM','STATION_SORT_WRITE',h,target,expected+1,result,p_facts,audit,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,p_site,p_key,p_session,p_auth,p_request,'SORT_CONFIRM',target,expected+1,h,stamp);
 PERFORM dispatch.station_require_authority(p_actor,p_session,p_auth,p_environment,p_site,'STATION_SORT_WRITE');
 RETURN result;
END $$;

CREATE FUNCTION dispatch.guard_station_immutable() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 RAISE EXCEPTION 'STATION_EVIDENCE_IMMUTABLE' USING ERRCODE='42501';
END $$;
CREATE TRIGGER station_sort_immutable BEFORE UPDATE OR DELETE ON dispatch.station_sort_decision FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER station_command_immutable BEFORE UPDATE OR DELETE ON dispatch.station_command_receipt FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER station_audit_immutable BEFORE UPDATE OR DELETE ON dispatch.station_command_audit FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE FUNCTION dispatch.check_station_command_completion() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 PERFORM dispatch.station_require_authority(NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,NEW.site_id,NEW.permission);
 PERFORM dispatch.station_require_sort_facts(NEW.site_id,NEW.environment,NEW.facts);
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_sort_decision d WHERE d.id=NEW.target_id AND d.site_id=NEW.site_id
  AND d.actor_id=NEW.actor_id AND d.operation_key=NEW.operation_key AND d.version=NEW.result_version
  AND d.facts=NEW.facts AND d.decided_at=NEW.created_at) THEN
  RAISE EXCEPTION 'SORT_DECISION_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit a WHERE a.id=NEW.audit_id AND
  ROW(a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at)
   IS NOT DISTINCT FROM ROW(NEW.actor_id,NEW.site_id,NEW.operation_key,NEW.session_id,NEW.security_version,NEW.request_id,NEW.operation,NEW.target_id,NEW.result_version,NEW.input_digest,NEW.created_at)) THEN
  RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER station_command_completion AFTER INSERT ON dispatch.station_command_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_station_command_completion();
REVOKE ALL ON FUNCTION dispatch.station_require_authority(UUID,UUID,BIGINT,TEXT,UUID,TEXT),
 dispatch.station_require_coverage_window(JSONB),dispatch.station_require_sort_facts(UUID,TEXT,JSONB),dispatch.station_sort_json(UUID),dispatch.guard_station_immutable(),
 dispatch.check_station_command_completion(),dispatch.station_sort_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB),
 dispatch.station_sort_confirm(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,JSONB,JSONB) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_sort_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB),
 dispatch.station_sort_confirm(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,JSONB,JSONB) TO "${runtimeRole}";
