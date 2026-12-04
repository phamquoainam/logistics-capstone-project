-- M3-OPS07A-LOCAL-20261203, explicit Owner Hoang LOCAL/TEST acceptance.
-- Four private Dispatch tables; exactly three runtime EXECUTEs; no new role/member/table grant.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
   AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
 OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN
  RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';
 END IF;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;
ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ'));
SET LOCAL ROLE dispatch_network_writer;
ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;
ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ'));
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity'));END $$;
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
SET LOCAL ROLE identity_staff_writer;
CREATE OR REPLACE FUNCTION identity.prepare_workforce_site_change(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE a identity.user_account;sp identity.local_staff_principal;receipt identity.workforce_command_receipt;intent identity.workforce_scope_intent;
 target UUID;resource UUID;expected BIGINT;action TEXT;reason TEXT;h BYTEA;audit UUID;stamp TIMESTAMPTZ;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.workforce_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_input IS NULL OR jsonb_typeof(p_input)<>'object'
  OR (SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['accountId','effectiveFrom','effectiveTo','expectedVersion','grantId','operation','permission','reason','siteId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 BEGIN target:=(p_input->>'accountId')::UUID;expected:=(p_input->>'expectedVersion')::BIGINT;action:=p_input->>'operation';reason:=p_input->>'reason';
  IF target IS NULL OR target='00000000-0000-0000-0000-000000000000' OR expected IS NULL OR expected<1 OR action IS NULL OR action NOT IN('GRANT_SITE','REVOKE_SITE') OR reason IS NULL OR reason<>btrim(reason) OR length(reason) NOT BETWEEN 1 AND 500 OR reason ~ '[[:cntrl:]]' THEN RAISE EXCEPTION 'INVALID_SCOPE_INPUT';END IF;
  IF action='GRANT_SITE' THEN
   IF (p_input->>'siteId')::UUID IS NULL OR p_input->>'grantId' IS NOT NULL OR p_input->>'permission' IS NULL OR p_input->>'permission' NOT IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ')
    OR (p_input->>'effectiveFrom')::TIMESTAMPTZ IS NULL OR (p_input->>'effectiveTo')::TIMESTAMPTZ IS NULL OR (p_input->>'effectiveTo')::TIMESTAMPTZ<=(p_input->>'effectiveFrom')::TIMESTAMPTZ THEN RAISE EXCEPTION 'INVALID_SCOPE_INPUT';END IF;
  ELSE
   IF (p_input->>'grantId')::UUID IS NULL OR p_input->>'siteId' IS NOT NULL OR p_input->>'permission' IS NOT NULL OR p_input->>'effectiveFrom' IS NOT NULL OR p_input->>'effectiveTo' IS NOT NULL THEN RAISE EXCEPTION 'INVALID_SCOPE_INPUT';END IF;
  END IF;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END;
 IF target=p_actor THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 h:=sha256(convert_to(jsonb_build_array('WORKFORCE_SITE_V1',p_actor,p_realm,p_environment,p_input)::text,'UTF8'));
 SELECT * INTO receipt FROM identity.workforce_command_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
 IF receipt.operation_key IS NOT NULL THEN
  IF receipt.operation<>action OR receipt.target_id<>target OR receipt.payload_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  SELECT * INTO intent FROM identity.workforce_scope_intent WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
  RETURN jsonb_build_object('receipt',jsonb_build_object('operationId',p_key,'targetId',target,'operation',action,'committedVersion',receipt.result_version,'outcome','COMMITTED','replayed',TRUE),'assignmentId',receipt.resource_id,'purpose',intent.purpose);
 END IF;
 SELECT * INTO a FROM identity.user_account WHERE id=target FOR UPDATE;SELECT * INTO sp FROM identity.local_staff_principal WHERE account_id=target;
 IF sp.account_id IS NULL OR sp.purpose NOT IN('OPERATIONS','COURIER') OR sp.environment<>p_environment THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF action='GRANT_SITE' AND a.auth_version<>expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF sp.state<>'ACTIVE' OR a.status NOT IN('ACTIVE','DISABLED') OR (action='GRANT_SITE' AND a.status<>'ACTIVE') OR NOT identity.workforce_credential_version_bound(target)
  OR (action='GRANT_SITE' AND sp.purpose='COURIER' AND p_input->>'permission' NOT IN('SITE_READ','LINEHAUL_TRIP_READ')) OR(action='GRANT_SITE' AND sp.purpose='OPERATIONS' AND p_input->>'permission'='LINEHAUL_TRIP_READ') THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
 resource:=CASE action WHEN 'GRANT_SITE' THEN gen_random_uuid() ELSE (p_input->>'grantId')::UUID END;stamp:=clock_timestamp();audit:=gen_random_uuid();
 INSERT INTO identity.workforce_command_receipt VALUES(p_actor,p_realm,p_key,p_session,p_auth,p_environment,action,h,target,resource,a.auth_version,a.auth_version+1,CASE action WHEN 'GRANT_SITE' THEN 201 ELSE 200 END,NULL,audit,stamp);
 INSERT INTO identity.workforce_audit VALUES(audit,p_actor,p_session,p_auth,p_realm,p_environment,target,action,p_key,h,reason,stamp);
 INSERT INTO identity.workforce_account_change VALUES(target,a.version,a.version+1,a.auth_version,a.auth_version+1,p_actor,p_realm,p_key,action,a.status,a.status,stamp);
 INSERT INTO identity.workforce_scope_intent VALUES(p_actor,p_realm,p_key,target,resource,sp.purpose,p_input);
 UPDATE identity.user_account SET version=version+1,auth_version=auth_version+1,updated_at=stamp WHERE id=target;
 UPDATE identity.auth_session SET revoked_at=stamp WHERE account_id=target AND revoked_at IS NULL;
 UPDATE identity.refresh_token SET revoked_at=stamp WHERE session_id IN(SELECT id FROM identity.auth_session WHERE account_id=target) AND revoked_at IS NULL;
 RETURN jsonb_build_object('receipt',jsonb_build_object('operationId',p_key,'targetId',target,'operation',action,'committedVersion',a.auth_version+1,'outcome','COMMITTED','replayed',FALSE),'assignmentId',resource,'purpose',sp.purpose);
END $$;

CREATE FUNCTION identity.linehaul_courier_session_bound(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT)
RETURNS BOOLEAN LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT coalesce(p_environment IN('LOCAL','TEST') AND identity.local_staff_environment_matches(p_environment)
  AND identity.courier_staff_eligible(p_actor) AND EXISTS(SELECT 1 FROM identity.auth_session s JOIN identity.user_account a ON a.id=s.account_id
   WHERE s.id=p_session AND a.id=p_actor AND s.audience='COURIER' AND a.status='ACTIVE' AND a.auth_version=p_auth AND s.auth_version=p_auth
    AND s.revoked_at IS NULL AND s.created_at<=clock_timestamp() AND s.last_activity_at<=clock_timestamp()
    AND s.absolute_expires_at>clock_timestamp() AND s.idle_expires_at>clock_timestamp()),FALSE)
$$;
CREATE FUNCTION identity.linehaul_driver_snapshot(p_driver UUID,p_environment TEXT) RETURNS JSONB
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('accountId',a.id,'displayName',a.display_name,'securityVersion',a.auth_version,'principalVersion',s.version)
 FROM identity.user_account a JOIN identity.local_staff_principal s ON s.account_id=a.id
 WHERE a.id=p_driver AND s.purpose='COURIER' AND s.environment=p_environment
  AND p_environment IN('LOCAL','TEST') AND identity.local_staff_environment_matches(p_environment)
  AND identity.courier_staff_eligible(a.id) AND identity.workforce_credential_version_bound(a.id)
$$;
REVOKE ALL ON FUNCTION identity.linehaul_courier_session_bound(UUID,UUID,BIGINT,TEXT),identity.linehaul_driver_snapshot(UUID,TEXT) FROM PUBLIC,"${runtimeRole}";
DO $$ BEGIN EXECUTE format('GRANT EXECUTE ON FUNCTION identity.linehaul_courier_session_bound(UUID,UUID,BIGINT,TEXT),identity.linehaul_driver_snapshot(UUID,TEXT) TO %I',
 (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity'));END $$;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;
GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;
SET LOCAL ROLE dispatch_network_writer;
CREATE OR REPLACE FUNCTION dispatch.grant_workforce_site(p_actor UUID,p_realm UUID,p_key UUID,p_target UUID,p_assignment UUID,p_site UUID,p_permission TEXT,p_from TIMESTAMPTZ,p_to TIMESTAMPTZ) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE stamp TIMESTAMPTZ;env TEXT;
BEGIN
 IF NOT identity.workforce_scope_intent_bound(p_actor,p_realm,p_key,p_target,p_assignment,p_site,p_permission,p_from,p_to,0) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);stamp:=clock_timestamp();env:=CASE WHEN identity.local_staff_environment_matches('LOCAL') THEN 'LOCAL' WHEN identity.local_staff_environment_matches('TEST') THEN 'TEST' END;
 IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site WHERE id=p_site) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF env IS NULL OR EXISTS(SELECT 1 FROM dispatch.operational_site_assignment WHERE account_id=p_target AND site_id=p_site AND permission=p_permission AND state='ACTIVE')
  OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version version WHERE version.site_id=p_site AND version.environment=env AND version.state='ACTIVE' AND (CASE WHEN p_permission='LINEHAUL_TRIP_READ' THEN 'SITE_READ' WHEN p_permission IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE') THEN 'STATION_INTAKE' ELSE p_permission END)=ANY(version.capabilities)
   AND (p_permission NOT IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE') OR EXISTS(SELECT 1 FROM dispatch.carrier_site station WHERE station.id=p_site AND station.type='STATION'))
   AND version.effective_from<=stamp AND (version.effective_to IS NULL OR version.effective_to>stamp)
   AND version.version=(SELECT max(v.version) FROM dispatch.carrier_site_version v WHERE v.site_id=p_site AND v.effective_from<=stamp)) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 INSERT INTO dispatch.workforce_assignment_receipt VALUES(p_actor,p_realm,p_key,p_target,p_assignment,p_site,p_permission,p_from,p_to,'GRANT_SITE',0,1,stamp);
 INSERT INTO dispatch.operational_site_assignment VALUES(p_assignment,p_target,p_site,p_permission,'ACTIVE',p_from,p_to,1);
 PERFORM identity.seal_workforce_site_change(p_actor,p_realm,p_key,p_target,p_assignment,1);
END $$;
CREATE OR REPLACE FUNCTION dispatch.guard_operational_site_assignment() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF current_user<>'dispatch_network_writer' OR TG_OP='DELETE' THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_WRITE_DENIED' USING ERRCODE='42501';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.workforce_assignment_receipt r WHERE r.assignment_id=NEW.id AND r.target_id=NEW.account_id AND r.site_id=NEW.site_id AND r.permission=NEW.permission
  AND r.effective_from=NEW.effective_from AND r.effective_to=NEW.effective_to AND r.result_version=NEW.version AND r.xmin::text=pg_current_xact_id()::text
  AND NEW.state=CASE r.operation WHEN 'GRANT_SITE' THEN 'ACTIVE' ELSE 'REVOKED' END
  AND identity.workforce_scope_intent_bound(r.actor_id,r.realm_id,r.operation_key,r.target_id,r.assignment_id,r.site_id,r.permission,r.effective_from,r.effective_to,r.original_version)) THEN
  PERFORM identity.lock_local_operations_staff_subject(NEW.account_id,TG_OP='INSERT');
 END IF;PERFORM pg_advisory_xact_lock(730021,1);
 IF TG_OP='INSERT' THEN
  IF NEW.state<>'ACTIVE' OR NEW.version<>1 OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version v WHERE v.site_id=NEW.site_id AND v.state='ACTIVE' AND (CASE WHEN NEW.permission='LINEHAUL_TRIP_READ' THEN 'SITE_READ' WHEN NEW.permission IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE') THEN 'STATION_INTAKE' ELSE NEW.permission END)=ANY(v.capabilities)
   AND (NEW.permission NOT IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE') OR EXISTS(SELECT 1 FROM dispatch.carrier_site station WHERE station.id=NEW.site_id AND station.type='STATION'))
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=v.site_id AND x.effective_from<=NEW.effective_from) AND (v.effective_to IS NULL OR v.effective_to>NEW.effective_from)) THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_INVALID' USING ERRCODE='23514';END IF;
 ELSE
  IF OLD.state<>'ACTIVE' OR NEW.state<>'REVOKED' OR NEW.version<>OLD.version+1
  OR ROW(NEW.id,NEW.account_id,NEW.site_id,NEW.permission,NEW.effective_from,NEW.effective_to) IS DISTINCT FROM ROW(OLD.id,OLD.account_id,OLD.site_id,OLD.permission,OLD.effective_from,OLD.effective_to) THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_IMMUTABLE' USING ERRCODE='23514';END IF;
 END IF;RETURN NEW;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;
REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_operation_permission;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check
 CHECK(operation IN('SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN'));
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check
 CHECK(permission IN('STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE'));
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_operation_permission CHECK(
 (operation='SORT_CONFIRM' AND permission='STATION_SORT_WRITE') OR
 (operation IN('MANIFEST_CREATE','MANIFEST_REPLACE') AND permission='STATION_MANIFEST_WRITE') OR
 (operation='MANIFEST_SEAL' AND permission='STATION_MANIFEST_SEAL') OR
 (operation IN('TRIP_CREATE','TRIP_REASSIGN') AND permission='TRANSFER_PREPARE'));

CREATE TABLE dispatch.linehaul_trip (
 id UUID PRIMARY KEY,code TEXT NOT NULL UNIQUE,manifest_id UUID NOT NULL REFERENCES dispatch.station_manifest(id),
 manifest_version BIGINT NOT NULL CHECK(manifest_version>0),seal_id UUID NOT NULL REFERENCES dispatch.station_manifest_seal(id),
 origin_site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),destination_site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 version BIGINT NOT NULL CHECK(version>0),revision_id UUID NOT NULL,assignment_id UUID NOT NULL,
 state TEXT NOT NULL CHECK(state='ASSIGNED'),created_by UUID NOT NULL,created_at TIMESTAMPTZ NOT NULL,
 updated_by UUID NOT NULL,updated_at TIMESTAMPTZ NOT NULL,
 CHECK(code='AP-T-'||replace(id::TEXT,'-','')),CHECK(origin_site_id<>destination_site_id),UNIQUE(id,origin_site_id)
);
CREATE INDEX linehaul_trip_origin_page ON dispatch.linehaul_trip(origin_site_id,id);
CREATE TABLE dispatch.linehaul_trip_assignment (
 id UUID PRIMARY KEY,trip_id UUID NOT NULL REFERENCES dispatch.linehaul_trip(id),version BIGINT NOT NULL CHECK(version>0),
 driver_id UUID NOT NULL REFERENCES identity.user_account(id),driver_name TEXT NOT NULL,
 eligibility JSONB NOT NULL CHECK(jsonb_typeof(eligibility)='object'),
 actor_id UUID NOT NULL,site_id UUID NOT NULL,operation_key UUID NOT NULL,recorded_at TIMESTAMPTZ NOT NULL,
 UNIQUE(trip_id,version),UNIQUE(id,trip_id,version),
 FOREIGN KEY(actor_id,site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX linehaul_driver_assignment ON dispatch.linehaul_trip_assignment(driver_id,trip_id);
CREATE TABLE dispatch.linehaul_trip_revision (
 id UUID PRIMARY KEY,trip_id UUID NOT NULL REFERENCES dispatch.linehaul_trip(id),version BIGINT NOT NULL CHECK(version>0),
 assignment_id UUID NOT NULL,actor_id UUID NOT NULL,site_id UUID NOT NULL,operation_key UUID NOT NULL,recorded_at TIMESTAMPTZ NOT NULL,
 UNIQUE(trip_id,version),UNIQUE(id,trip_id,version),
 FOREIGN KEY(assignment_id,trip_id,version) REFERENCES dispatch.linehaul_trip_assignment(id,trip_id,version) DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(trip_id,site_id) REFERENCES dispatch.linehaul_trip(id,origin_site_id),
 FOREIGN KEY(actor_id,site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);
ALTER TABLE dispatch.linehaul_trip ADD CONSTRAINT linehaul_current_revision
 FOREIGN KEY(revision_id,id,version) REFERENCES dispatch.linehaul_trip_revision(id,trip_id,version) DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE dispatch.linehaul_trip ADD CONSTRAINT linehaul_current_assignment
 FOREIGN KEY(assignment_id,id,version) REFERENCES dispatch.linehaul_trip_assignment(id,trip_id,version) DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE dispatch.linehaul_manifest_allocation (
 manifest_id UUID PRIMARY KEY REFERENCES dispatch.station_manifest(id),trip_id UUID NOT NULL UNIQUE REFERENCES dispatch.linehaul_trip(id),
 seal_id UUID NOT NULL REFERENCES dispatch.station_manifest_seal(id)
);
REVOKE ALL ON dispatch.linehaul_trip,dispatch.linehaul_trip_assignment,dispatch.linehaul_trip_revision,
 dispatch.linehaul_manifest_allocation FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.linehaul_ops_allowed(p_actor UUID,p_site UUID,p_environment TEXT,p_permission TEXT) RETURNS BOOLEAN
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT p_permission IN('TRANSFER_READ','TRANSFER_PREPARE') AND EXISTS(
  SELECT 1 FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
  WHERE s.id=p_site AND s.type='STATION' AND v.environment=p_environment AND v.state='ACTIVE'
   AND 'STATION_INTAKE'=ANY(v.capabilities) AND v.effective_from<=clock_timestamp() AND(v.effective_to IS NULL OR v.effective_to>clock_timestamp())
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=clock_timestamp()))
 AND NOT EXISTS(SELECT 1 FROM unnest(ARRAY['SITE_READ','STATION_INVENTORY_READ','STATION_MANIFEST_READ',p_permission]) n(permission)
  WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site
   AND a.permission=n.permission AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()))
$$;
CREATE FUNCTION dispatch.linehaul_require_ops(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_permission TEXT)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);
 IF NOT coalesce(dispatch.linehaul_ops_allowed(p_actor,p_site,p_environment,p_permission),FALSE) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
CREATE FUNCTION dispatch.linehaul_driver(p_driver UUID,p_environment TEXT,p_origin UUID,p_destination UUID) RETURNS JSONB
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE principal JSONB;grants JSONB;BEGIN
 principal:=identity.linehaul_driver_snapshot(p_driver,p_environment);IF principal IS NULL OR p_origin=p_destination THEN RETURN NULL;END IF;
 IF(SELECT count(*) FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
  WHERE s.id IN(p_origin,p_destination) AND v.environment=p_environment AND v.state='ACTIVE' AND 'SITE_READ'=ANY(v.capabilities)
   AND v.effective_from<=clock_timestamp() AND(v.effective_to IS NULL OR v.effective_to>clock_timestamp())
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=clock_timestamp()))<>2 THEN RETURN NULL;END IF;
 SELECT jsonb_agg(jsonb_build_object('id',a.id,'siteId',a.site_id,'permission',a.permission,'version',a.version,
  'effectiveFrom',a.effective_from,'effectiveTo',a.effective_to) ORDER BY a.site_id,a.permission) INTO grants
 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_driver AND a.site_id IN(p_origin,p_destination)
  AND a.permission IN('SITE_READ','LINEHAUL_TRIP_READ') AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp();
 IF grants IS NULL OR jsonb_array_length(grants)<>4 THEN RETURN NULL;END IF;
 RETURN jsonb_build_object('principal',principal,'grants',grants);
END $$;
CREATE FUNCTION dispatch.linehaul_source(p_site UUID,p_manifest UUID,p_version BIGINT,p_seal UUID,p_environment TEXT,p_current_route BOOLEAN)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;s dispatch.station_manifest_seal;items JSONB;BEGIN
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=p_manifest AND site_id=p_site;
 IF m.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF m.version<>p_version THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 SELECT * INTO s FROM dispatch.station_manifest_seal WHERE id=p_seal AND manifest_id=m.id AND revision_id=m.revision_id AND manifest_version=m.version AND site_id=p_site;
 IF m.state<>'SEALED' OR s.id IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 items:=dispatch.station_manifest_items(m.revision_id);
 IF jsonb_array_length(items) NOT BETWEEN 1 AND 200 OR EXISTS(
  SELECT 1 FROM dispatch.station_manifest_item i LEFT JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=i.shipment_id
  LEFT JOIN dispatch.pilot_intake_acceptance ia ON ia.id=c.acceptance_id
  LEFT JOIN dispatch.station_parcel_allocation a ON a.parcel_id=i.parcel_id
  WHERE i.revision_id=m.revision_id AND(c.parcel_id IS NULL OR ia.site_id<>p_site OR ia.environment<>p_environment OR ia.provenance<>'SIMULATION'
   OR a.parcel_id IS NULL OR a.manifest_id<>m.id OR a.site_id<>p_site OR a.state<>'SEALED' OR a.decision_id<>i.decision_id OR a.decision_version<>i.decision_version))
  OR(SELECT count(*) FROM dispatch.station_parcel_allocation a WHERE a.manifest_id=m.id)<>jsonb_array_length(items) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF p_current_route AND NOT dispatch.station_manifest_same_route(m.route,dispatch.station_manifest_route(p_site,p_environment,dispatch.station_manifest_reference(m.route))) THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
 RETURN jsonb_build_object('manifestId',m.id,'manifestVersion',m.version,'sealId',s.id,'revisionId',m.revision_id,'route',m.route,'items',items);
END $$;
CREATE FUNCTION dispatch.linehaul_eligible_source(p_site UUID,p_manifest UUID,p_version BIGINT,p_seal UUID,p_environment TEXT) RETURNS BOOLEAN
LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 PERFORM dispatch.linehaul_source(p_site,p_manifest,p_version,p_seal,p_environment,TRUE);RETURN TRUE;
 EXCEPTION WHEN check_violation THEN
  IF SQLERRM IN('RESOURCE_NOT_FOUND','PRECONDITION_STALE','STATE_CONFLICT','ROUTE_STALE') THEN RETURN FALSE;END IF;RAISE;
END $$;
CREATE FUNCTION dispatch.linehaul_trip_json(p_trip UUID,p_version BIGINT) RETURNS JSONB
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('id',t.id,'code',t.code,'version',r.version,'state',t.state,'manifestId',t.manifest_id,'manifestVersion',t.manifest_version,
 'seal',jsonb_build_object('id',s.id,'manifestVersion',s.manifest_version,'sealedAt',s.sealed_at),'route',m.route,
 'assignment',jsonb_build_object('id',a.id,'version',a.version,'driverId',a.driver_id,'driverDisplayName',a.driver_name),
 'items',(SELECT jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'shipmentId',i.shipment_id,'barcode',NULL) ORDER BY i.parcel_id) FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id),
 'createdAt',t.created_at,'updatedAt',r.recorded_at,'provenance','LOCAL_TEST')
 FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_trip_revision r ON r.trip_id=t.id AND r.version=p_version
 JOIN dispatch.linehaul_trip_assignment a ON a.id=r.assignment_id AND a.trip_id=t.id AND a.version=r.version
 JOIN dispatch.station_manifest m ON m.id=t.manifest_id JOIN dispatch.station_manifest_seal s ON s.id=t.seal_id WHERE t.id=p_trip
$$;
CREATE FUNCTION dispatch.linehaul_trip_summary(p_trip UUID,p_version BIGINT) RETURNS JSONB LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT (j-ARRAY['items','seal','provenance'])||jsonb_build_object('sealId',j->'seal'->'id','itemCount',jsonb_array_length(j->'items')) FROM(SELECT dispatch.linehaul_trip_json(p_trip,p_version) j) x
$$;

CREATE FUNCTION dispatch.linehaul_validate_command(p_operation TEXT,p_command JSONB) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE expected BIGINT;mv BIGINT;BEGIN
 IF p_operation IS NULL OR p_operation NOT IN('CREATE','REASSIGN') OR p_command IS NULL OR jsonb_typeof(p_command)<>'object'
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_command) k) IS DISTINCT FROM ARRAY['driverId','expectedVersion','manifestId','manifestVersion','sealId','tripId']::TEXT[]
  OR jsonb_typeof(p_command->'expectedVersion') IS DISTINCT FROM 'number' OR jsonb_typeof(p_command->'manifestVersion') IS DISTINCT FROM 'number'
  OR jsonb_typeof(p_command->'driverId') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 expected:=(p_command->>'expectedVersion')::BIGINT;mv:=(p_command->>'manifestVersion')::BIGINT;
 IF expected<0 OR expected>=9007199254740991 OR mv<0 OR mv>9007199254740991
  OR(p_command->>'driverId')::UUID='00000000-0000-0000-0000-000000000000'
  OR(p_command->>'driverId')::UUID::TEXT IS DISTINCT FROM p_command->>'driverId' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation='CREATE' THEN
  IF expected<>0 OR p_command->>'tripId' IS NOT NULL OR mv<1 OR p_command->>'manifestId' IS NULL OR p_command->>'sealId' IS NULL
   OR(p_command->>'manifestId')::UUID='00000000-0000-0000-0000-000000000000' OR(p_command->>'sealId')::UUID='00000000-0000-0000-0000-000000000000'
   OR(p_command->>'manifestId')::UUID::TEXT IS DISTINCT FROM p_command->>'manifestId' OR(p_command->>'sealId')::UUID::TEXT IS DISTINCT FROM p_command->>'sealId'
   THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 ELSE
  IF expected<1 OR p_command->>'manifestId' IS NOT NULL OR p_command->>'sealId' IS NOT NULL OR mv<>0 OR p_command->>'tripId' IS NULL
   OR(p_command->>'tripId')::UUID='00000000-0000-0000-0000-000000000000' OR(p_command->>'tripId')::UUID::TEXT IS DISTINCT FROM p_command->>'tripId'
   THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_trip_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;m dispatch.station_manifest;s dispatch.station_manifest_seal;old dispatch.station_command_receipt;
 row RECORD;size INTEGER;after_id UUID;total BIGINT:=0;seen INTEGER:=0;last_id UUID;next_id UUID;items JSONB:='[]'::JSONB;
 key UUID;op TEXT;command JSONB;h BYTEA;route JSONB;driver JSONB;source JSONB;BEGIN
 PERFORM dispatch.linehaul_require_ops(p_actor,p_session,p_auth,p_environment,p_site,
  CASE WHEN p_operation IN('REPLAY','COMMAND','DRIVERS') THEN 'TRANSFER_PREPARE' ELSE 'TRANSFER_READ' END);
 IF p_input IS NULL OR jsonb_typeof(p_input)<>'object' OR p_operation IS NULL OR p_operation NOT IN('LIST','DETAIL','ELIGIBLE','DRIVERS','COMMAND','REPLAY') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation IN('COMMAND','REPLAY') THEN
  key:=(p_input->>'key')::UUID;IF key IS NULL OR key='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO old FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=key;
  IF p_operation='COMMAND' THEN
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['key']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
   IF old.operation NOT IN('TRIP_CREATE','TRIP_REASSIGN') OR old.operation IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;RETURN old.result;
  END IF;
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['command','key','operation']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  op:=p_input->>'operation';command:=p_input->'command';PERFORM dispatch.linehaul_validate_command(op,command);
  h:=sha256(convert_to(jsonb_build_array('LINEHAUL_PLANNING_V1',p_actor,p_site,op,command)::TEXT,'UTF8'));
  IF old.operation_key IS NOT NULL THEN
   IF old.operation<>'TRIP_'||op OR old.input_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
   RETURN jsonb_build_object('result',jsonb_set(old.result,'{receipt,replayed}','true'::JSONB),'route',NULL);
  END IF;
  IF op='CREATE' THEN SELECT * INTO m FROM dispatch.station_manifest WHERE id=(command->>'manifestId')::UUID AND site_id=p_site;
  ELSE SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=(command->>'tripId')::UUID AND origin_site_id=p_site;
   SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id AND site_id=p_site;END IF;
  IF m.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('result',NULL,'route',m.route);
 END IF;
 IF p_operation='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['tripId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=(p_input->>'tripId')::UUID AND origin_site_id=p_site;
  IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  PERFORM dispatch.linehaul_source(p_site,t.manifest_id,t.manifest_version,t.seal_id,p_environment,FALSE);
  RETURN dispatch.linehaul_trip_json(t.id,t.version);
 END IF;
 size:=(p_input->>'limit')::INTEGER;after_id:=(p_input->>'after')::UUID;
 IF size IS NULL OR size NOT BETWEEN 1 AND 50 OR after_id='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation='LIST' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','code','driverId','limit']::TEXT[]
   OR length(coalesce(p_input->>'code',''))>80 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id
   WHERE lt.origin_site_id=p_site AND(p_input->>'code' IS NULL OR strpos(lt.code,p_input->>'code')>0)
    AND(p_input->>'driverId' IS NULL OR a.driver_id=(p_input->>'driverId')::UUID) ORDER BY lt.id LOOP
   total:=total+1;
   IF after_id IS NULL OR t.id>after_id THEN seen:=seen+1;IF seen<=size THEN items:=items||jsonb_build_array(dispatch.linehaul_trip_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;END IF;
  END LOOP;
  RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id,'canPrepare',dispatch.linehaul_ops_allowed(p_actor,p_site,p_environment,'TRANSFER_PREPARE'));
 ELSIF p_operation='ELIGIBLE' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  FOR row IN SELECT sm.id,sm.version,sm.code,sm.route,ss.id seal_id,ss.sealed_at FROM dispatch.station_manifest sm JOIN dispatch.station_manifest_seal ss ON ss.manifest_id=sm.id
   WHERE sm.site_id=p_site AND sm.state='SEALED' AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_manifest_allocation a WHERE a.manifest_id=sm.id) ORDER BY sm.id LOOP
   IF NOT dispatch.linehaul_eligible_source(p_site,row.id,row.version,row.seal_id,p_environment) THEN CONTINUE;END IF;
   total:=total+1;IF after_id IS NULL OR row.id>after_id THEN seen:=seen+1;IF seen<=size THEN
    SELECT dispatch.station_manifest_items(sm.revision_id) INTO source FROM dispatch.station_manifest sm WHERE sm.id=row.id;
    items:=items||jsonb_build_array(jsonb_build_object('id',row.id,'code',row.code,'version',row.version,'route',row.route,
     'seal',jsonb_build_object('id',row.seal_id,'manifestVersion',row.version,'sealedAt',row.sealed_at),'itemCount',jsonb_array_length(source)));last_id:=row.id;ELSE next_id:=last_id;END IF;END IF;
  END LOOP;RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id);
 ELSE
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','limit','manifestId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO m FROM dispatch.station_manifest WHERE id=(p_input->>'manifestId')::UUID AND site_id=p_site;
  SELECT * INTO s FROM dispatch.station_manifest_seal WHERE manifest_id=m.id;
  PERFORM dispatch.linehaul_source(p_site,m.id,m.version,s.id,p_environment,TRUE);
  FOR row IN SELECT DISTINCT a.account_id FROM dispatch.operational_site_assignment a WHERE a.site_id=p_site AND a.permission='LINEHAUL_TRIP_READ' AND a.state='ACTIVE' ORDER BY a.account_id LOOP
   driver:=dispatch.linehaul_driver(row.account_id,p_environment,p_site,(m.route->>'destinationSiteId')::UUID);IF driver IS NULL THEN CONTINUE;END IF;
   total:=total+1;IF after_id IS NULL OR row.account_id>after_id THEN seen:=seen+1;IF seen<=size THEN
    items:=items||jsonb_build_array(jsonb_build_object('accountId',row.account_id,'displayName',driver->'principal'->>'displayName',
     'eligibilityRevision',encode(sha256(convert_to(driver::TEXT,'UTF8')),'hex')));last_id:=row.account_id;ELSE next_id:=last_id;END IF;END IF;
  END LOOP;RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id);
 END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_trip_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_key UUID,p_request UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
<<trip_write>>
DECLARE t dispatch.linehaul_trip;m dispatch.station_manifest;s dispatch.station_manifest_seal;old dispatch.station_command_receipt;
 command JSONB;source JSONB;driver JSONB;coverage JSONB;h BYTEA;result JSONB;target UUID;revision UUID:=gen_random_uuid();assignment UUID:=gen_random_uuid();audit UUID:=gen_random_uuid();
 expected BIGINT;version BIGINT;stamp TIMESTAMPTZ;row RECORD;BEGIN
 PERFORM dispatch.linehaul_require_ops(p_actor,p_session,p_auth,p_environment,p_site,'TRANSFER_PREPARE');
 IF p_operation IS NULL OR p_operation NOT IN('CREATE','REASSIGN') OR p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000'
  OR p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000' OR p_input IS NULL OR jsonb_typeof(p_input)<>'object'
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['command','coverage']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 command:=p_input->'command';coverage:=p_input->'coverage';PERFORM dispatch.linehaul_validate_command(p_operation,command);
 IF command IS NULL OR jsonb_typeof(command)<>'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(command) k)
  IS DISTINCT FROM ARRAY['driverId','expectedVersion','manifestId','manifestVersion','sealId','tripId']::TEXT[]
  OR(command->>'driverId')::UUID IS NULL OR(command->>'driverId')::UUID='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 h:=sha256(convert_to(jsonb_build_array('LINEHAUL_PLANNING_V1',p_actor,p_site,p_operation,command)::TEXT,'UTF8'));
 SELECT * INTO old FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=p_key;
 IF old.operation_key IS NOT NULL THEN
  IF old.operation<>'TRIP_'||p_operation OR old.input_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN jsonb_set(old.result,'{receipt,replayed}','true'::JSONB);
 END IF;
 expected:=(command->>'expectedVersion')::BIGINT;
 IF expected IS NULL OR expected<0 OR expected>=9007199254740991 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation='CREATE' THEN
  IF command->>'tripId' IS NOT NULL OR expected<>0 OR(command->>'manifestId')::UUID IS NULL OR(command->>'sealId')::UUID IS NULL OR(command->>'manifestVersion')::BIGINT<1 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO m FROM dispatch.station_manifest WHERE id=(command->>'manifestId')::UUID AND site_id=p_site FOR UPDATE;target:=gen_random_uuid();
 ELSE
  IF(command->>'tripId')::UUID IS NULL OR expected<1 OR command->>'manifestId' IS NOT NULL OR command->>'sealId' IS NOT NULL OR(command->>'manifestVersion')::BIGINT<>0 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=(command->>'tripId')::UUID AND origin_site_id=p_site;
  IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id FOR UPDATE;
  SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=t.id FOR UPDATE;
  IF t.version<>expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;target:=t.id;
  IF t.state<>'ASSIGNED' THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
 IF m.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 SELECT * INTO s FROM dispatch.station_manifest_seal WHERE manifest_id=m.id;
 source:=dispatch.linehaul_source(p_site,m.id,CASE WHEN p_operation='CREATE' THEN(command->>'manifestVersion')::BIGINT ELSE t.manifest_version END,
  CASE WHEN p_operation='CREATE' THEN(command->>'sealId')::UUID ELSE t.seal_id END,p_environment,TRUE);
 IF p_operation='CREATE' AND EXISTS(SELECT 1 FROM dispatch.linehaul_manifest_allocation a WHERE a.manifest_id=m.id) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_require_coverage_window(coverage);
 driver:=dispatch.linehaul_driver((command->>'driverId')::UUID,p_environment,p_site,(m.route->>'destinationSiteId')::UUID);
 IF driver IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF p_operation='REASSIGN' AND EXISTS(SELECT 1 FROM dispatch.linehaul_trip_assignment a WHERE a.id=t.assignment_id AND a.driver_id=(command->>'driverId')::UUID) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 FOR row IN SELECT i.parcel_id FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id ORDER BY i.parcel_id LOOP
  PERFORM 1 FROM dispatch.pilot_custody c WHERE c.parcel_id=row.parcel_id FOR UPDATE;
 END LOOP;
 stamp:=clock_timestamp();version:=expected+1;
 IF p_operation='CREATE' THEN
  INSERT INTO dispatch.linehaul_trip VALUES(target,'AP-T-'||replace(target::TEXT,'-',''),m.id,m.version,s.id,p_site,(m.route->>'destinationSiteId')::UUID,version,revision,assignment,'ASSIGNED',p_actor,stamp,p_actor,stamp);
  INSERT INTO dispatch.linehaul_manifest_allocation VALUES(m.id,target,s.id);
 ELSE UPDATE dispatch.linehaul_trip SET version=trip_write.version,revision_id=revision,assignment_id=assignment,updated_by=p_actor,updated_at=stamp WHERE id=target;END IF;
 INSERT INTO dispatch.linehaul_trip_assignment VALUES(assignment,target,version,(command->>'driverId')::UUID,driver->'principal'->>'displayName',driver,p_actor,p_site,p_key,stamp);
 INSERT INTO dispatch.linehaul_trip_revision VALUES(revision,target,version,assignment,p_actor,p_site,p_key,stamp);
 result:=jsonb_build_object('trip',dispatch.linehaul_trip_json(target,version),'receipt',jsonb_build_object('operationId',p_key,'targetId',target,'operation','TRIP_'||p_operation,'committedVersion',version,'outcome','COMMITTED','replayed',FALSE));
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_request,p_environment,'TRIP_'||p_operation,'TRANSFER_PREPARE',h,target,version,result,
  jsonb_build_object('coverage',coverage,'driver',driver,'source',source,'command',command),audit,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,p_site,p_key,p_session,p_auth,p_request,'TRIP_'||p_operation,target,version,h,stamp);
 RETURN result;
END $$;

CREATE FUNCTION dispatch.courier_linehaul_trip_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;size INTEGER;after_id UUID;total BIGINT:=0;seen INTEGER:=0;last_id UUID;next_id UUID;items JSONB:='[]'::JSONB;BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment) THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);
 IF p_operation IS NULL OR p_operation NOT IN('LIST','DETAIL') OR p_input IS NULL OR jsonb_typeof(p_input)<>'object' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['tripId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT lt.* INTO t FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id WHERE lt.id=(p_input->>'tripId')::UUID AND a.driver_id=p_actor;
  IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  IF dispatch.linehaul_driver(p_actor,p_environment,t.origin_site_id,t.destination_site_id) IS NULL THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
  PERFORM dispatch.linehaul_source(t.origin_site_id,t.manifest_id,t.manifest_version,t.seal_id,p_environment,FALSE);
  RETURN dispatch.linehaul_trip_json(t.id,t.version);
 END IF;
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 size:=(p_input->>'limit')::INTEGER;after_id:=(p_input->>'after')::UUID;
 IF size IS NULL OR size NOT BETWEEN 1 AND 50 OR after_id='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF(SELECT count(DISTINCT a.site_id) FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.permission='LINEHAUL_TRIP_READ' AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()
  AND EXISTS(SELECT 1 FROM dispatch.operational_site_assignment b WHERE b.account_id=p_actor AND b.site_id=a.site_id AND b.permission='SITE_READ' AND b.state='ACTIVE' AND b.effective_from<=clock_timestamp() AND b.effective_to>clock_timestamp()))<2 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id WHERE a.driver_id=p_actor ORDER BY lt.id LOOP
  IF dispatch.linehaul_driver(p_actor,p_environment,t.origin_site_id,t.destination_site_id) IS NULL THEN CONTINUE;END IF;
  total:=total+1;IF after_id IS NULL OR t.id>after_id THEN seen:=seen+1;IF seen<=size THEN items:=items||jsonb_build_array(dispatch.linehaul_trip_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;END IF;
 END LOOP;RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id);
END $$;

CREATE FUNCTION dispatch.linehaul_complete_command(p_receipt dispatch.station_command_receipt) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;r dispatch.linehaul_trip_revision;a dispatch.linehaul_trip_assignment;source JSONB;driver JSONB;BEGIN
 PERFORM dispatch.linehaul_require_ops(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,p_receipt.site_id,'TRANSFER_PREPARE');
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_receipt.target_id AND origin_site_id=p_receipt.site_id;
 SELECT * INTO r FROM dispatch.linehaul_trip_revision WHERE trip_id=t.id AND version=p_receipt.result_version;
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=r.assignment_id;
 IF t.id IS NULL OR r.id IS NULL OR a.id IS NULL OR t.version<>r.version OR t.revision_id<>r.id OR t.assignment_id<>a.id OR a.version<>r.version
  OR r.actor_id<>p_receipt.actor_id OR r.operation_key<>p_receipt.operation_key OR r.recorded_at<>p_receipt.created_at OR a.actor_id<>r.actor_id OR a.operation_key<>r.operation_key
  OR a.recorded_at<>r.recorded_at OR t.updated_by<>r.actor_id OR t.updated_at<>r.recorded_at
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_manifest_allocation x WHERE x.manifest_id=t.manifest_id AND x.trip_id=t.id AND x.seal_id=t.seal_id)
  THEN RAISE EXCEPTION 'TRIP_REVISION_REQUIRED' USING ERRCODE='23514';END IF;
 source:=dispatch.linehaul_source(p_receipt.site_id,t.manifest_id,t.manifest_version,t.seal_id,p_receipt.environment,TRUE);
 driver:=dispatch.linehaul_driver(a.driver_id,p_receipt.environment,t.origin_site_id,t.destination_site_id);
 PERFORM dispatch.station_require_coverage_window(p_receipt.facts->'coverage');
 IF driver IS NULL OR driver IS DISTINCT FROM a.eligibility OR driver IS DISTINCT FROM p_receipt.facts->'driver' THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF source IS DISTINCT FROM p_receipt.facts->'source'
  OR p_receipt.result->'trip' IS DISTINCT FROM dispatch.linehaul_trip_json(t.id,r.version)
  OR p_receipt.input_digest<>sha256(convert_to(jsonb_build_array('LINEHAUL_PLANNING_V1',p_receipt.actor_id,p_receipt.site_id,substring(p_receipt.operation FROM 6),p_receipt.facts->'command')::TEXT,'UTF8'))
  OR(p_receipt.operation='TRIP_CREATE')<>(r.version=1) THEN RAISE EXCEPTION 'TRIP_SOURCE_CHANGED' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit audit WHERE audit.id=p_receipt.audit_id AND
  ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
  IS NOT DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.operation,p_receipt.target_id,p_receipt.result_version,p_receipt.input_digest,p_receipt.created_at)) THEN RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
END $$;
CREATE FUNCTION dispatch.guard_linehaul_trip_current() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF TG_OP='DELETE' OR NEW.version<>OLD.version+1 OR ROW(NEW.id,NEW.code,NEW.manifest_id,NEW.manifest_version,NEW.seal_id,NEW.origin_site_id,NEW.destination_site_id,NEW.state,NEW.created_by,NEW.created_at)
  IS DISTINCT FROM ROW(OLD.id,OLD.code,OLD.manifest_id,OLD.manifest_version,OLD.seal_id,OLD.origin_site_id,OLD.destination_site_id,OLD.state,OLD.created_by,OLD.created_at) THEN RAISE EXCEPTION 'TRIP_REVISION_REQUIRED' USING ERRCODE='23514';END IF;RETURN NEW;
END $$;
CREATE FUNCTION dispatch.check_linehaul_rows() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE target UUID;t dispatch.linehaul_trip;r dispatch.linehaul_trip_revision;receipt dispatch.station_command_receipt;BEGIN
 IF TG_TABLE_NAME='linehaul_trip' THEN target:=NEW.id;ELSE target:=NEW.trip_id;END IF;
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=target;
 SELECT * INTO r FROM dispatch.linehaul_trip_revision WHERE id=t.revision_id;
 SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=r.actor_id AND site_id=r.site_id AND operation_key=r.operation_key
  AND operation IN('TRIP_CREATE','TRIP_REASSIGN') AND target_id=t.id AND xmin::TEXT=pg_current_xact_id()::TEXT;
 IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'TRIP_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_complete_command(receipt);RETURN NULL;
END $$;
CREATE TRIGGER linehaul_trip_current_guard BEFORE UPDATE OR DELETE ON dispatch.linehaul_trip FOR EACH ROW EXECUTE FUNCTION dispatch.guard_linehaul_trip_current();
CREATE TRIGGER linehaul_revision_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_trip_revision FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER linehaul_assignment_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_trip_assignment FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER linehaul_allocation_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_manifest_allocation FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE CONSTRAINT TRIGGER linehaul_trip_complete AFTER INSERT OR UPDATE ON dispatch.linehaul_trip DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_rows();
CREATE CONSTRAINT TRIGGER linehaul_revision_complete AFTER INSERT ON dispatch.linehaul_trip_revision DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_rows();
CREATE CONSTRAINT TRIGGER linehaul_assignment_complete AFTER INSERT ON dispatch.linehaul_trip_assignment DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_rows();
CREATE CONSTRAINT TRIGGER linehaul_allocation_complete AFTER INSERT ON dispatch.linehaul_manifest_allocation DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_rows();
REVOKE ALL ON FUNCTION dispatch.linehaul_ops_allowed(UUID,UUID,TEXT,TEXT),dispatch.linehaul_require_ops(UUID,UUID,BIGINT,TEXT,UUID,TEXT),
 dispatch.linehaul_driver(UUID,TEXT,UUID,UUID),dispatch.linehaul_source(UUID,UUID,BIGINT,UUID,TEXT,BOOLEAN),dispatch.linehaul_eligible_source(UUID,UUID,BIGINT,UUID,TEXT),
 dispatch.linehaul_trip_json(UUID,BIGINT),dispatch.linehaul_trip_summary(UUID,BIGINT),dispatch.linehaul_validate_command(TEXT,JSONB),dispatch.linehaul_complete_command(dispatch.station_command_receipt),
 dispatch.guard_linehaul_trip_current(),dispatch.check_linehaul_rows(),dispatch.linehaul_trip_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB),
 dispatch.linehaul_trip_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,TEXT,JSONB),dispatch.courier_linehaul_trip_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.linehaul_trip_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB),dispatch.linehaul_trip_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,TEXT,JSONB),
 dispatch.courier_linehaul_trip_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB) TO "${runtimeRole}";


CREATE OR REPLACE FUNCTION dispatch.check_station_command_completion() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;r dispatch.station_manifest_revision;items JSONB;ref JSONB;BEGIN
 IF NEW.operation IN('TRIP_CREATE','TRIP_REASSIGN') THEN PERFORM dispatch.linehaul_complete_command(NEW);RETURN NULL;END IF;
 PERFORM dispatch.station_require_authority(NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,NEW.site_id,NEW.permission);
 IF NEW.operation='SORT_CONFIRM' THEN
  PERFORM dispatch.station_require_sort_facts(NEW.site_id,NEW.environment,NEW.facts);
  IF NOT EXISTS(SELECT 1 FROM dispatch.station_sort_decision d WHERE d.id=NEW.target_id AND d.site_id=NEW.site_id AND d.actor_id=NEW.actor_id AND d.operation_key=NEW.operation_key AND d.version=NEW.result_version AND d.facts=NEW.facts AND d.decided_at=NEW.created_at) THEN RAISE EXCEPTION 'SORT_DECISION_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 ELSE
  PERFORM dispatch.station_require_coverage_window(NEW.facts->'coverage');
  SELECT * INTO m FROM dispatch.station_manifest WHERE id=NEW.target_id AND site_id=NEW.site_id;
  SELECT * INTO r FROM dispatch.station_manifest_revision WHERE manifest_id=NEW.target_id AND version=NEW.result_version;
  IF m.id IS NULL OR r.id IS NULL OR r.actor_id<>NEW.actor_id OR r.operation_key<>NEW.operation_key OR r.recorded_at<>NEW.created_at OR m.revision_id<>r.id OR m.version<>r.version OR m.state<>r.state OR m.route<>r.route THEN RAISE EXCEPTION 'MANIFEST_REVISION_REQUIRED' USING ERRCODE='23514';END IF;
  ref:=dispatch.station_manifest_reference(NEW.facts->'route');
  IF NOT dispatch.station_manifest_same_route(dispatch.station_manifest_route(NEW.site_id,NEW.environment,ref),r.route) THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
  SELECT coalesce(jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'decisionId',i.decision_id,'decisionVersion',i.decision_version,'handlingVersion',i.handling_version) ORDER BY i.parcel_id),'[]'::JSONB) INTO items FROM dispatch.station_manifest_item i WHERE i.revision_id=r.id;
  PERFORM dispatch.station_require_manifest_items(NEW.site_id,NEW.environment,r.route,items,NEW.facts->'items');
  IF EXISTS(SELECT 1 FROM dispatch.station_manifest_item i LEFT JOIN dispatch.station_parcel_allocation a ON a.parcel_id=i.parcel_id WHERE i.revision_id=r.id AND(a.parcel_id IS NULL OR a.manifest_id<>m.id OR a.site_id<>m.site_id OR a.decision_id<>i.decision_id OR a.decision_version<>i.decision_version OR a.state<>m.state))
   OR(SELECT count(*) FROM dispatch.station_parcel_allocation a WHERE a.manifest_id=m.id)<>jsonb_array_length(items)
   OR NEW.result->'manifest' IS DISTINCT FROM dispatch.station_manifest_json(m.id,r.id) THEN RAISE EXCEPTION 'MANIFEST_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
  IF(NEW.operation='MANIFEST_SEAL')<>(r.state='SEALED') OR(r.state='SEALED' AND(jsonb_array_length(items)=0 OR NOT EXISTS(SELECT 1 FROM dispatch.station_manifest_seal s WHERE s.manifest_id=m.id AND s.revision_id=r.id AND s.manifest_version=r.version AND s.actor_id=NEW.actor_id AND s.operation_key=NEW.operation_key AND s.sealed_at=NEW.created_at))) THEN RAISE EXCEPTION 'MANIFEST_SEAL_REQUIRED' USING ERRCODE='23514';END IF;
 END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit a WHERE a.id=NEW.audit_id AND ROW(a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at) IS NOT DISTINCT FROM ROW(NEW.actor_id,NEW.site_id,NEW.operation_key,NEW.session_id,NEW.security_version,NEW.request_id,NEW.operation,NEW.target_id,NEW.result_version,NEW.input_digest,NEW.created_at)) THEN RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;RETURN NULL;
END $$;
