-- Canonical forward Station-to-Courier release after V72.
-- SOURCE/TEST only; no target activation or actor/grant provisioning.
-- Two private tables, four custody references and four approved Runtime EXECUTEs.
-- Separate DELIVERY_CONFIRM IAM fragment is coordinated with the Orders continuation.

-- Component: contracts/identity-access/station-release-native-permissions.sql
-- Owner Hoang explicitly approved OPS09.b source/test LOCAL/TEST 2026-12-06.
-- Forward-only compatibility fragment OUTSIDE Flyway, after compatible V72.
-- Exactly two Site action codes, zero new object/role/member/EXECUTE. No target apply.
-- Courier only DELIVERY_LOAD_CONFIRM; Ops only DELIVERY_RELEASE. Existing read
-- permissions, native purpose, versioned IAM and receiving-capable Site gates remain.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;


DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;

ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM'));

SET LOCAL ROLE dispatch_network_writer;

ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;

ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM'));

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
   IF (p_input->>'siteId')::UUID IS NULL OR p_input->>'grantId' IS NOT NULL OR p_input->>'permission' IS NULL OR p_input->>'permission' NOT IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM')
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
  OR (action='GRANT_SITE' AND sp.purpose='COURIER' AND p_input->>'permission' NOT IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','DELIVERY_ASSIGNMENT_READ','DELIVERY_LOAD_CONFIRM')) OR(action='GRANT_SITE' AND sp.purpose='OPERATIONS' AND p_input->>'permission' IN('LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','DELIVERY_LOAD_CONFIRM')) THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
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
  OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version version WHERE version.site_id=p_site AND version.environment=env AND version.state='ACTIVE' AND (
  (p_permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT') AND 'SITE_READ'=ANY(version.capabilities))
  OR(p_permission='STATION_INTAKE' AND 'STATION_INTAKE'=ANY(version.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=p_site AND resource.type='STATION'))
  OR(p_permission IN('RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM') AND 'LINEHAUL_RECEIVING'=ANY(version.capabilities))
  OR(p_permission IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','TRANSFER_HANDOVER') AND(
   ('LINEHAUL_RECEIVING'=ANY(version.capabilities)) OR('STATION_INTAKE'=ANY(version.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=p_site AND resource.type='STATION')))))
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
  IF NEW.state<>'ACTIVE' OR NEW.version<>1 OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version v WHERE v.site_id=NEW.site_id AND v.state='ACTIVE' AND (
  (NEW.permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT') AND 'SITE_READ'=ANY(v.capabilities))
  OR(NEW.permission='STATION_INTAKE' AND 'STATION_INTAKE'=ANY(v.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=NEW.site_id AND resource.type='STATION'))
  OR(NEW.permission IN('RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM') AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities))
  OR(NEW.permission IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','TRANSFER_HANDOVER') AND(
   ('LINEHAUL_RECEIVING'=ANY(v.capabilities)) OR('STATION_INTAKE'=ANY(v.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=NEW.site_id AND resource.type='STATION')))))
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=v.site_id AND x.effective_from<=NEW.effective_from) AND (v.effective_to IS NULL OR v.effective_to>NEW.effective_from)) THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_INVALID' USING ERRCODE='23514';END IF;
 ELSE
  IF OLD.state<>'ACTIVE' OR NEW.state<>'REVOKED' OR NEW.version<>OLD.version+1
  OR ROW(NEW.id,NEW.account_id,NEW.site_id,NEW.permission,NEW.effective_from,NEW.effective_to) IS DISTINCT FROM ROW(OLD.id,OLD.account_id,OLD.site_id,OLD.permission,OLD.effective_from,OLD.effective_to) THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_IMMUTABLE' USING ERRCODE='23514';END IF;
 END IF;RETURN NEW;
END $$;

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;

-- Component: contracts/station-delivery-release/private-storage.sql
-- Owner-approved OPS09.b source/test LOCAL/TEST, 2026-12-06.
-- Assembly fragment OUTSIDE Flyway. Complete V73 writer/guards must be composed
-- before any shared-target migration. This file grants NO Runtime table access.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'DISPATCH_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;

CREATE TABLE dispatch.delivery_release_scan (
 id UUID PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'::UUID),
 assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL CHECK(assignment_version BETWEEN 1 AND 9007199254740991),
 site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 actor_id UUID NOT NULL REFERENCES identity.user_account(id),
 session_id UUID NOT NULL CHECK(session_id<>'00000000-0000-0000-0000-000000000000'::UUID),
 security_version BIGINT NOT NULL CHECK(security_version BETWEEN 1 AND 9007199254740991),
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 side TEXT NOT NULL CHECK(side IN('OPS','COURIER')),
 parcel_id UUID NOT NULL,shipment_id UUID NOT NULL,
 custody_version BIGINT NOT NULL CHECK(custody_version BETWEEN 1 AND 9007199254740991),
 scan_value TEXT NOT NULL,operation_key UUID NOT NULL,observed_at TIMESTAMPTZ NOT NULL,
 UNIQUE(actor_id,site_id,operation_key),
 UNIQUE(assignment_id,assignment_version,actor_id,session_id,side,parcel_id),
 FOREIGN KEY(assignment_id,assignment_version) REFERENCES dispatch.delivery_assignment(id,version),
 FOREIGN KEY(assignment_id,assignment_version,parcel_id)
  REFERENCES dispatch.delivery_assignment_item(assignment_id,assignment_version,parcel_id),
 FOREIGN KEY(parcel_id,shipment_id) REFERENCES dispatch.pilot_custody(parcel_id,shipment_id),
 FOREIGN KEY(actor_id,site_id,operation_key)
  REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 CHECK(scan_value='AP-P-'||replace(parcel_id::TEXT,'-',''))
);
CREATE INDEX delivery_release_scan_current_side
 ON dispatch.delivery_release_scan(assignment_id,assignment_version,side,actor_id,session_id,observed_at,id);

CREATE TABLE dispatch.delivery_release_confirmation (
 id UUID PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'::UUID),
 assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL CHECK(assignment_version BETWEEN 1 AND 9007199254740991),
 site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 actor_id UUID NOT NULL REFERENCES identity.user_account(id),
 session_id UUID NOT NULL CHECK(session_id<>'00000000-0000-0000-0000-000000000000'::UUID),
 security_version BIGINT NOT NULL CHECK(security_version BETWEEN 1 AND 9007199254740991),
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 side TEXT NOT NULL CHECK(side IN('OPS','COURIER')),
 scan_ids UUID[] NOT NULL,load_checked BOOLEAN NOT NULL CHECK(load_checked),
 operation_key UUID NOT NULL,confirmed_at TIMESTAMPTZ NOT NULL,
 UNIQUE(actor_id,site_id,operation_key),
 UNIQUE(assignment_id,assignment_version,actor_id,session_id,side),
 FOREIGN KEY(assignment_id,assignment_version) REFERENCES dispatch.delivery_assignment(id,version),
 FOREIGN KEY(actor_id,site_id,operation_key)
  REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 CHECK(cardinality(scan_ids)>0 AND array_position(scan_ids,NULL) IS NULL)
);
CREATE INDEX delivery_release_confirmation_current_side
 ON dispatch.delivery_release_confirmation(assignment_id,assignment_version,side,confirmed_at,id);

CREATE TRIGGER delivery_release_scan_immutable BEFORE UPDATE OR DELETE ON dispatch.delivery_release_scan
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER delivery_release_confirmation_immutable BEFORE UPDATE OR DELETE ON dispatch.delivery_release_confirmation
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
REVOKE ALL ON dispatch.delivery_release_scan,dispatch.delivery_release_confirmation FROM PUBLIC,"${runtimeRole}";

-- Component: contracts/station-delivery-release/native-read.sql
-- OPS09.b approved source/test LOCAL/TEST. Assembly OUTSIDE Flyway, after V72.
-- First TWO of exactly FOUR approved Runtime EXECUTEs. No write/custody action here.
DO $$ DECLARE owner_name NAME;BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper
  AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'DISPATCH_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;

CREATE FUNCTION dispatch.station_release_admit(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_side TEXT)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE stamp TIMESTAMPTZ;site dispatch.carrier_site;sv dispatch.carrier_site_version;grants JSONB;action_permission TEXT;
BEGIN
 IF p_environment IS NULL OR p_environment NOT IN('LOCAL','TEST') OR p_side IS NULL OR p_side NOT IN('OPS','COURIER','DELIVERY')
  OR p_site IS NULL OR p_site='00000000-0000-0000-0000-000000000000'::UUID THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF (p_side='OPS' AND NOT coalesce(identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment),FALSE))
  OR(p_side IN('COURIER','DELIVERY') AND NOT coalesce(identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment),FALSE)) THEN
  RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock_shared(730021,1);stamp:=clock_timestamp();
 SELECT * INTO site FROM dispatch.carrier_site s WHERE s.id=p_site;
 SELECT * INTO sv FROM dispatch.carrier_site_version v WHERE v.site_id=p_site AND v.effective_from<=stamp ORDER BY v.version DESC LIMIT 1;
 IF site.id IS NULL OR site.type<>'STATION' OR sv.id IS NULL OR sv.environment<>p_environment OR sv.state<>'ACTIVE'
  OR sv.effective_to<=stamp OR NOT('SITE_READ'=ANY(sv.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(sv.capabilities)) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 action_permission:=CASE p_side WHEN 'OPS' THEN 'DELIVERY_RELEASE' WHEN 'DELIVERY' THEN 'DELIVERY_CONFIRM' ELSE 'DELIVERY_LOAD_CONFIRM' END;
 SELECT jsonb_agg(jsonb_build_array(a.id,a.permission,a.version,a.effective_from,a.effective_to) ORDER BY a.permission,a.id)
 INTO grants FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site AND a.state='ACTIVE'
  AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ',action_permission) AND a.effective_from<=stamp AND a.effective_to>stamp;
 IF jsonb_array_length(grants) IS DISTINCT FROM 3 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 RETURN jsonb_build_object('site',jsonb_build_object('id',site.id,'code',site.code,'type',site.type,'areaCode',sv.area_code,'version',sv.version),'grants',grants);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_admit(UUID,UUID,BIGINT,TEXT,UUID,TEXT) FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.station_release_pending_snapshot(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_side TEXT,p_assignment UUID)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE admission JSONB;again JSONB;header dispatch.delivery_assignment;item dispatch.delivery_assignment_item;
 held dispatch.pilot_custody;authority JSONB;courier_grants JSONB;courier_truth JSONB;source dispatch.delivery_assignment_source;
 items JSONB:='[]'::JSONB;pages JSONB:='[]'::JSONB;page JSONB;recorded JSONB;cases JSONB;stamp TIMESTAMPTZ;
BEGIN
 admission:=dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,p_side);
 IF p_assignment IS NULL OR p_assignment='00000000-0000-0000-0000-000000000000'::UUID THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 SELECT * INTO source FROM dispatch.delivery_assignment_source s WHERE s.environment=p_environment;
 IF source.reference IS NULL OR source.revision<>1 OR source.schema_version<>'DELIVERY_ASSIGNMENT_SOURCE_1'
  OR source.policy_reference<>'M4-CURRENT-DELIVERY-FACTS-20261206' OR source.policy_version<>'1' THEN
  RAISE EXCEPTION 'RELEASE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 SELECT * INTO header FROM dispatch.delivery_assignment a WHERE a.id=p_assignment ORDER BY a.version DESC LIMIT 1;
 IF header.id IS NULL OR header.environment<>p_environment OR header.site_id<>p_site OR header.state<>'ASSIGNED'
  OR(p_side='COURIER' AND header.courier_id<>p_actor) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 courier_truth:=identity.linehaul_driver_snapshot(header.courier_id,p_environment);stamp:=clock_timestamp();
 SELECT jsonb_agg(jsonb_build_array(a.id,a.permission,a.version,a.effective_from,a.effective_to) ORDER BY a.permission,a.id)
 INTO courier_grants FROM dispatch.operational_site_assignment a WHERE a.account_id=header.courier_id AND a.site_id=p_site
  AND a.state='ACTIVE' AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_LOAD_CONFIRM')
  AND a.effective_from<=stamp AND a.effective_to>stamp;
 IF courier_truth IS NULL OR jsonb_array_length(courier_grants) IS DISTINCT FROM 3 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 -- Assignment physical_source was generated by the original immutable V70
 -- trigger. Recheck its exact current holder/version/movement before reusing
 -- those immutable historical path facts; never turn a copied page into authority.
 FOR item IN SELECT i.* FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=header.id AND i.assignment_version=header.version ORDER BY i.parcel_id::TEXT LOOP
  SELECT * INTO held FROM dispatch.pilot_custody c WHERE c.parcel_id=item.parcel_id AND c.shipment_id=item.shipment_id;
  IF held.parcel_id IS NULL OR held.current_holder_kind<>'SITE' OR held.current_site_code IS DISTINCT FROM admission->'site'->>'code'
   OR held.custody_version IS DISTINCT FROM item.custody_version THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
  IF EXISTS(SELECT 1 FROM dispatch.station_parcel_allocation a WHERE a.parcel_id=item.parcel_id) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  page:=item.physical_source;recorded:=page->'items'->0;
  IF page->>'schemaVersion' IS DISTINCT FROM 'DESTINATION_DELIVERY_FACTS_1' OR jsonb_array_length(page->'items') IS DISTINCT FROM 1
   OR (recorded->>'parcelId')::UUID IS DISTINCT FROM item.parcel_id OR(recorded->>'shipmentId')::UUID IS DISTINCT FROM item.shipment_id
   OR(recorded->>'custodyVersion')::BIGINT IS DISTINCT FROM held.custody_version
   OR(recorded->>'currentMovementId')::UUID IS DISTINCT FROM held.current_movement_id
   OR recorded->'receiving' IS NULL OR recorded->'receiving'='null'::JSONB
   OR held.custody_version<3 OR held.custody_version%2<>1 THEN RAISE EXCEPTION 'RELEASE_UNAVAILABLE' USING ERRCODE='23514';END IF;
  SELECT coalesce(jsonb_agg(jsonb_build_object('id',d.id,'kind',d.kind,'recordedAt',d.recorded_at) ORDER BY d.id),'[]'::JSONB)
  INTO cases FROM dispatch.linehaul_receiving_discrepancy d WHERE d.environment=p_environment AND d.state='OPEN'
   AND d.held_parcel_ids @> ARRAY[item.parcel_id]::UUID[];
  page:=jsonb_set(jsonb_set(jsonb_set(jsonb_set(page,'{site}',admission->'site'),'{items,0,discrepancies}',cases),'{total}','1'::JSONB),'{nextAfter}','null'::JSONB);
  pages:=pages||jsonb_build_array(page);
  items:=items||jsonb_build_array(jsonb_build_object('binding',jsonb_build_object('parcelId',item.parcel_id,'shipmentId',item.shipment_id),'custodyVersion',item.custody_version));
 END LOOP;
 IF jsonb_array_length(items)=0 THEN RAISE EXCEPTION 'RELEASE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 -- Repeat the assignee's native truth and finite grants at the end as well:
 -- wall-clock expiry can change while building a large complete load.
 IF courier_truth IS DISTINCT FROM identity.linehaul_driver_snapshot(header.courier_id,p_environment)
  OR courier_grants IS DISTINCT FROM(SELECT jsonb_agg(jsonb_build_array(a.id,a.permission,a.version,a.effective_from,a.effective_to) ORDER BY a.permission,a.id)
   FROM dispatch.operational_site_assignment a WHERE a.account_id=header.courier_id AND a.site_id=p_site
    AND a.state='ACTIVE' AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_LOAD_CONFIRM')
    AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 again:=dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,p_side);
 IF admission IS DISTINCT FROM again OR header.version IS DISTINCT FROM(SELECT max(a.version) FROM dispatch.delivery_assignment a WHERE a.id=header.id)
  THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 authority:=jsonb_build_object('native',admission,'courierGrants',courier_grants,'courierTruth',courier_truth,
  'source',jsonb_build_object('reference',source.reference,'revision',source.revision));
 RETURN jsonb_build_object('load',jsonb_build_object('reference',jsonb_build_object('assignmentId',header.id,'assignmentVersion',header.version),
  'siteId',header.site_id,'courierId',header.courier_id,'items',items),'physical',pages,
  'authorityFingerprint',encode(sha256(convert_to(authority::TEXT,'UTF8')),'hex'));
 -- Fingerprint detects a changed native/source snapshot; it is not a bearer
 -- capability. Raw credential/principal/grant metadata never leaves this function.
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_pending_snapshot(UUID,UUID,BIGINT,TEXT,UUID,TEXT,UUID) FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.delivery_release_ops_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE key UUID;assignment UUID;receipt dispatch.station_command_receipt;
BEGIN
 PERFORM dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,'OPS');
 IF p_mode IS NULL OR p_mode NOT IN('DETAIL','COMMAND','REPLAY') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR pg_column_size(p_input)>65536 THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 BEGIN
  IF p_mode='DETAIL' THEN
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['assignmentId']::TEXT[]
    OR jsonb_typeof(p_input->'assignmentId') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   assignment:=(p_input->>'assignmentId')::UUID;
   IF assignment::TEXT IS DISTINCT FROM p_input->>'assignmentId' OR assignment='00000000-0000-0000-0000-000000000000'::UUID THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  ELSE
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM
    (CASE p_mode WHEN 'COMMAND' THEN ARRAY['key']::TEXT[] ELSE ARRAY['command','key','operation']::TEXT[] END)
    OR jsonb_typeof(p_input->'key') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   key:=(p_input->>'key')::UUID;
   IF key::TEXT IS DISTINCT FROM p_input->>'key' OR key='00000000-0000-0000-0000-000000000000'::UUID THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   IF p_mode='REPLAY' AND(jsonb_typeof(p_input->'command') IS DISTINCT FROM 'object' OR p_input->>'operation' IS NULL
    OR p_input->>'operation' NOT IN('SCAN','CONFIRM')) THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  END IF;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END;
 IF p_mode='DETAIL' THEN RETURN dispatch.station_release_read_snapshot(p_actor,p_session,p_auth,p_environment,p_site,'OPS',assignment);END IF;
 SELECT * INTO receipt FROM dispatch.station_command_receipt r WHERE r.actor_id=p_actor AND r.site_id=p_site AND r.operation_key=key;
 IF receipt.operation_key IS NULL THEN
  IF p_mode='REPLAY' THEN RETURN jsonb_build_object('result',NULL);END IF;
  RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF receipt.environment<>p_environment OR receipt.operation NOT IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM')
  OR(p_mode='REPLAY' AND(receipt.operation<>'RELEASE_OPS_'||(p_input->>'operation') OR receipt.facts->'command' IS DISTINCT FROM p_input->'command')) THEN
  RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
 RETURN jsonb_build_object('result',jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB));
END $$;
REVOKE ALL ON FUNCTION dispatch.delivery_release_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.delivery_release_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB) TO "${runtimeRole}";

-- Own-Courier only: discover the Site from the real current assignment or own
-- committed original-key receipt after native authentication, never user input.
CREATE FUNCTION dispatch.delivery_release_courier_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE key UUID;assignment UUID;site UUID;receipt dispatch.station_command_receipt;released JSONB;expected BIGINT;parcel UUID;shipment UUID;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF p_environment IS NULL OR p_environment NOT IN('LOCAL','TEST')
  OR NOT coalesce(identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment),FALSE) THEN
  RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 IF p_mode IS NULL OR p_mode NOT IN('DETAIL','COMMAND','REPLAY','RELEASED') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR pg_column_size(p_input)>65536 THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 BEGIN
  IF p_mode='RELEASED' THEN
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['assignmentId','assignmentVersion','parcelId','shipmentId']::TEXT[]
    OR jsonb_typeof(p_input->'assignmentId') IS DISTINCT FROM 'string' OR jsonb_typeof(p_input->'assignmentVersion') IS DISTINCT FROM 'number'
    OR jsonb_typeof(p_input->'parcelId') IS DISTINCT FROM 'string' OR jsonb_typeof(p_input->'shipmentId') IS DISTINCT FROM 'string'
    OR p_input->>'assignmentVersion' !~ '^[1-9][0-9]{0,15}$' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   assignment:=(p_input->>'assignmentId')::UUID;expected:=(p_input->>'assignmentVersion')::BIGINT;
   parcel:=(p_input->>'parcelId')::UUID;shipment:=(p_input->>'shipmentId')::UUID;
   IF expected NOT BETWEEN 1 AND 9007199254740991 OR assignment::TEXT IS DISTINCT FROM p_input->>'assignmentId'
    OR parcel::TEXT IS DISTINCT FROM p_input->>'parcelId' OR shipment::TEXT IS DISTINCT FROM p_input->>'shipmentId'
    OR '00000000-0000-0000-0000-000000000000'::UUID IN(assignment,parcel,shipment) THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  ELSIF p_mode='DETAIL' THEN
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['assignmentId']::TEXT[]
    OR jsonb_typeof(p_input->'assignmentId') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   assignment:=(p_input->>'assignmentId')::UUID;
   IF assignment::TEXT IS DISTINCT FROM p_input->>'assignmentId' OR assignment='00000000-0000-0000-0000-000000000000'::UUID THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  ELSE
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM
    (CASE p_mode WHEN 'COMMAND' THEN ARRAY['key']::TEXT[] ELSE ARRAY['command','key','operation']::TEXT[] END)
    OR jsonb_typeof(p_input->'key') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   key:=(p_input->>'key')::UUID;
   IF key::TEXT IS DISTINCT FROM p_input->>'key' OR key='00000000-0000-0000-0000-000000000000'::UUID THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   IF p_mode='REPLAY' AND(jsonb_typeof(p_input->'command') IS DISTINCT FROM 'object' OR p_input->>'operation' IS NULL
    OR p_input->>'operation' NOT IN('SCAN','CONFIRM')) THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  END IF;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END;
 IF p_mode='RELEASED' THEN
  -- Authenticate before resolving private assignment existence. Site comes from
  -- latest native-owned assignment, never from the request or old receipt.
  SELECT a.site_id INTO site FROM dispatch.delivery_assignment a WHERE a.id=assignment AND a.environment=p_environment
   AND a.courier_id=p_actor AND a.state='ASSIGNED' AND a.version=(SELECT max(v.version) FROM dispatch.delivery_assignment v WHERE v.id=a.id);
  IF site IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  released:=dispatch.station_release_read_snapshot(p_actor,p_session,p_auth,p_environment,site,'DELIVERY',assignment);
  IF (released->'load'->'reference'->>'assignmentVersion')::BIGINT<>expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
  IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(released->'load'->'items')i
   WHERE (i->'binding'->>'parcelId')::UUID=parcel AND(i->'binding'->>'shipmentId')::UUID=shipment) THEN
   RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('snapshot',jsonb_build_object('reference',released->'load'->'reference',
   'siteId',site,'courierId',p_actor,'movementId',released->'workspace'->'completed'->'movementId',
   'releasedAt',released->'workspace'->'completed'->'confirmedAt','items',
   (SELECT jsonb_agg(jsonb_set(i,'{custodyVersion}',to_jsonb((i->>'custodyVersion')::BIGINT+1)) ORDER BY i->'binding'->>'parcelId')
    FROM jsonb_array_elements(released->'load'->'items')i)), 'authorityFingerprint',released->'authorityFingerprint');
 END IF;
 IF p_mode='DETAIL' THEN
  SELECT a.site_id INTO site FROM dispatch.delivery_assignment a WHERE a.id=assignment AND a.environment=p_environment
   AND a.courier_id=p_actor AND a.state='ASSIGNED' AND a.version=(SELECT max(current_row.version) FROM dispatch.delivery_assignment current_row WHERE current_row.id=a.id);
  IF site IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN dispatch.station_release_read_snapshot(p_actor,p_session,p_auth,p_environment,site,'COURIER',assignment);
 END IF;
 SELECT * INTO receipt FROM dispatch.station_command_receipt r WHERE r.actor_id=p_actor AND r.operation_key=key
  AND r.environment=p_environment AND r.operation IN('RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM');
 IF receipt.operation_key IS NULL THEN
  IF p_mode='REPLAY' THEN RETURN jsonb_build_object('result',NULL);END IF;
  RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,receipt.site_id,'COURIER');
 IF p_mode='REPLAY' AND(receipt.operation<>'RELEASE_COURIER_'||(p_input->>'operation') OR receipt.facts->'command' IS DISTINCT FROM p_input->'command') THEN
  RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
 RETURN jsonb_build_object('result',jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB));
END $$;
REVOKE ALL ON FUNCTION dispatch.delivery_release_courier_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.delivery_release_courier_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB) TO "${runtimeRole}";

-- Component: contracts/station-delivery-release/custody-extension.sql
-- Owner-approved OPS09.b custody assembly, source/test LOCAL/TEST only.
-- OUTSIDE Flyway. Requires private-storage.sql and native-read.sql first;
-- closed writer/receipt completion must be assembled before deployable V73.
DO $$ DECLARE owner_name NAME;BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper
  AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'DISPATCH_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;
ALTER TABLE dispatch.custody_movement
 ADD COLUMN delivery_assignment_id UUID,
 ADD COLUMN delivery_assignment_version BIGINT,
 ADD COLUMN release_ops_confirmation_id UUID REFERENCES dispatch.delivery_release_confirmation(id),
 ADD COLUMN release_courier_confirmation_id UUID REFERENCES dispatch.delivery_release_confirmation(id),
 ADD CONSTRAINT custody_release_assignment_reference FOREIGN KEY(delivery_assignment_id,delivery_assignment_version)
  REFERENCES dispatch.delivery_assignment(id,version);
ALTER TABLE dispatch.custody_movement ALTER COLUMN trip_id DROP NOT NULL;
ALTER TABLE dispatch.custody_movement ALTER COLUMN trip_version DROP NOT NULL;
ALTER TABLE dispatch.custody_movement ALTER COLUMN assignment_id DROP NOT NULL;
ALTER TABLE dispatch.custody_movement ALTER COLUMN ops_confirmation_id DROP NOT NULL;
ALTER TABLE dispatch.custody_movement ALTER COLUMN driver_confirmation_id DROP NOT NULL;
ALTER TABLE dispatch.custody_movement DROP CONSTRAINT custody_movement_movement_kind_check;
ALTER TABLE dispatch.custody_movement ADD CONSTRAINT custody_movement_movement_kind_check
 CHECK(movement_kind IN('OUTBOUND_HANDOVER','DESTINATION_RECEIVING','STATION_DELIVERY_RELEASE'));
ALTER TABLE dispatch.custody_movement DROP CONSTRAINT custody_movement_typed_cause;
ALTER TABLE dispatch.custody_movement ADD CONSTRAINT custody_movement_typed_cause CHECK(
 (movement_kind IN('OUTBOUND_HANDOVER','DESTINATION_RECEIVING')
  AND trip_id IS NOT NULL AND trip_version IS NOT NULL AND assignment_id IS NOT NULL
  AND ops_confirmation_id IS NOT NULL AND driver_confirmation_id IS NOT NULL
  AND delivery_assignment_id IS NULL AND delivery_assignment_version IS NULL
  AND release_ops_confirmation_id IS NULL AND release_courier_confirmation_id IS NULL
  AND((movement_kind='OUTBOUND_HANDOVER' AND receiving_receipt_id IS NULL)
    OR(movement_kind='DESTINATION_RECEIVING' AND receiving_receipt_id IS NOT NULL)))
 OR(movement_kind='STATION_DELIVERY_RELEASE'
  AND trip_id IS NULL AND trip_version IS NULL AND assignment_id IS NULL
  AND ops_confirmation_id IS NULL AND driver_confirmation_id IS NULL AND receiving_receipt_id IS NULL
  AND delivery_assignment_id IS NOT NULL AND delivery_assignment_version IS NOT NULL AND delivery_assignment_version BETWEEN 1 AND 9007199254740991
  AND release_ops_confirmation_id IS NOT NULL AND release_courier_confirmation_id IS NOT NULL
  AND release_ops_confirmation_id<>release_courier_confirmation_id));
CREATE UNIQUE INDEX custody_release_whole_assignment
 ON dispatch.custody_movement(delivery_assignment_id,delivery_assignment_version) WHERE movement_kind='STATION_DELIVERY_RELEASE';

CREATE FUNCTION dispatch.station_release_require_movement(p_movement UUID,p_complete BOOLEAN) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.custody_movement;a dispatch.delivery_assignment;o dispatch.delivery_release_confirmation;
 c dispatch.delivery_release_confirmation;confirmation dispatch.delivery_release_confirmation;r dispatch.station_command_receipt;
 expected BIGINT;recorded BIGINT;matched BIGINT;BEGIN
 SELECT * INTO m FROM dispatch.custody_movement WHERE id=p_movement;
 SELECT * INTO a FROM dispatch.delivery_assignment WHERE id=m.delivery_assignment_id AND version=m.delivery_assignment_version;
 SELECT * INTO o FROM dispatch.delivery_release_confirmation WHERE id=m.release_ops_confirmation_id;
 SELECT * INTO c FROM dispatch.delivery_release_confirmation WHERE id=m.release_courier_confirmation_id;
 IF m.id IS NULL OR m.movement_kind<>'STATION_DELIVERY_RELEASE' OR NOT EXISTS(SELECT 1 FROM dispatch.custody_movement current_row WHERE current_row.id=m.id AND current_row.xmin::TEXT=pg_current_xact_id()::TEXT)
  OR a.id IS NULL OR a.state<>'ASSIGNED' OR a.version<>(SELECT max(version) FROM dispatch.delivery_assignment WHERE id=a.id)
  OR a.environment<>m.environment OR a.site_id<>m.origin_site_id OR a.courier_id<>m.driver_id
  OR o.id IS NULL OR c.id IS NULL OR o.side<>'OPS' OR c.side<>'COURIER' OR o.actor_id=c.actor_id
  OR o.assignment_id<>a.id OR c.assignment_id<>a.id OR o.assignment_version<>a.version OR c.assignment_version<>a.version
  OR o.site_id<>a.site_id OR c.site_id<>a.site_id OR o.environment<>a.environment OR c.environment<>a.environment
  OR c.actor_id<>a.courier_id OR NOT o.load_checked OR NOT c.load_checked
  OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_release_confirmation committed_row WHERE committed_row.id=c.id AND committed_row.xmin::TEXT<>pg_current_xact_id()::TEXT)
  OR m.occurred_at<>o.confirmed_at OR c.confirmed_at>o.confirmed_at OR o.confirmed_at>clock_timestamp()
  OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_release_confirmation current_row WHERE current_row.id=o.id AND current_row.xmin::TEXT=pg_current_xact_id()::TEXT) THEN RAISE EXCEPTION 'TWO_SIDED_STATION_RELEASE_REQUIRED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_release_admit(o.actor_id,o.session_id,o.security_version,o.environment,o.site_id,'OPS');
 PERFORM dispatch.station_release_admit(c.actor_id,c.session_id,c.security_version,c.environment,c.site_id,'COURIER');
 SELECT count(*) INTO expected FROM dispatch.delivery_assignment_item WHERE assignment_id=a.id AND assignment_version=a.version;
 IF expected=0 OR EXISTS(SELECT 1 FROM dispatch.station_parcel_allocation p JOIN dispatch.delivery_assignment_item i ON i.parcel_id=p.parcel_id
   WHERE i.assignment_id=a.id AND i.assignment_version=a.version) THEN RAISE EXCEPTION 'STATION_RELEASE_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
 FOR confirmation IN SELECT * FROM dispatch.delivery_release_confirmation WHERE id IN(o.id,c.id) LOOP
  SELECT count(*),count(DISTINCT scan.id) INTO recorded,matched FROM dispatch.delivery_release_scan scan
   JOIN dispatch.delivery_assignment_item i ON i.assignment_id=scan.assignment_id AND i.assignment_version=scan.assignment_version
    AND i.parcel_id=scan.parcel_id AND i.shipment_id=scan.shipment_id AND i.custody_version=scan.custody_version
   WHERE scan.id=ANY(confirmation.scan_ids) AND scan.assignment_id=a.id AND scan.assignment_version=a.version
    AND scan.actor_id=confirmation.actor_id AND scan.session_id=confirmation.session_id AND scan.security_version=confirmation.security_version
    AND scan.site_id=confirmation.site_id AND scan.environment=confirmation.environment AND scan.side=confirmation.side
    AND scan.observed_at<=confirmation.confirmed_at;
  IF cardinality(confirmation.scan_ids)<>expected OR recorded<>expected OR matched<>expected THEN
   RAISE EXCEPTION 'STATION_RELEASE_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
 END LOOP;
 SELECT count(*) INTO recorded FROM dispatch.custody_movement_item i WHERE i.movement_id=m.id;
 SELECT count(*) INTO matched FROM dispatch.custody_movement_item i JOIN dispatch.delivery_assignment_item source
  ON source.assignment_id=a.id AND source.assignment_version=a.version AND source.parcel_id=i.parcel_id AND source.shipment_id=i.shipment_id
   AND source.custody_version=i.previous_version AND i.current_version=i.previous_version+1
  WHERE i.movement_id=m.id AND i.xmin::TEXT=pg_current_xact_id()::TEXT;
 IF recorded<>expected OR matched<>expected THEN RAISE EXCEPTION 'STATION_RELEASE_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
 IF p_complete THEN
  SELECT count(*) INTO matched FROM dispatch.custody_movement_item i JOIN dispatch.pilot_custody held
   ON held.parcel_id=i.parcel_id AND held.shipment_id=i.shipment_id AND held.custody_version=i.current_version
   AND held.current_holder_kind='COURIER' AND held.current_courier_id=a.courier_id AND held.current_site_code IS NULL
   AND held.current_movement_id=m.id WHERE i.movement_id=m.id;
  SELECT * INTO r FROM dispatch.station_command_receipt WHERE actor_id=o.actor_id AND site_id=o.site_id AND operation_key=o.operation_key;
  IF matched<>expected OR r.operation_key IS NULL OR r.operation<>'RELEASE_OPS_CONFIRM' OR r.permission<>'DELIVERY_RELEASE'
   OR r.target_id<>a.id OR r.result_version<>a.version OR r.session_id<>o.session_id OR r.security_version<>o.security_version
   OR r.environment<>o.environment OR(r.facts->>'movementId')::UUID IS DISTINCT FROM m.id
   OR NOT EXISTS(SELECT 1 FROM dispatch.station_command_receipt current_row WHERE current_row.actor_id=r.actor_id AND current_row.site_id=r.site_id AND current_row.operation_key=r.operation_key AND current_row.xmin::TEXT=pg_current_xact_id()::TEXT) OR NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit audit WHERE audit.id=r.audit_id
    AND ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,
      audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
     IS NOT DISTINCT FROM ROW(r.actor_id,r.site_id,r.operation_key,r.session_id,r.security_version,r.request_id,r.operation,
      r.target_id,r.result_version,r.input_digest,r.created_at)) THEN
   RAISE EXCEPTION 'STATION_RELEASE_RECEIPT_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
 END IF;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_require_movement(UUID,BOOLEAN) FROM PUBLIC,"${runtimeRole}";

-- Original V65 body retained below the new typed-cause branch.
CREATE OR REPLACE FUNCTION dispatch.guard_linehaul_current_holder() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
BEGIN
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
  NEW.current_holder_kind:='SITE';NEW.current_site_code:=NEW.station_code;NEW.custody_version:=1;RETURN NEW;
 END IF;
 IF ROW(NEW.acceptance_id,NEW.parcel_id,NEW.scan_id,NEW.shipment_id,NEW.station_code,NEW.actor_id,NEW.occurred_at)
  IS DISTINCT FROM ROW(OLD.acceptance_id,OLD.parcel_id,OLD.scan_id,OLD.shipment_id,OLD.station_code,OLD.actor_id,OLD.occurred_at)
  OR NEW.custody_version<>OLD.custody_version+1
 THEN RAISE EXCEPTION 'TWO_SIDED_CUSTODY_MOVEMENT_REQUIRED' USING ERRCODE='23514';END IF;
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

-- Every original handover/transport/receiving completion branch retained.
CREATE OR REPLACE FUNCTION dispatch.check_linehaul_handover_rows() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt dispatch.station_command_receipt;confirmation dispatch.linehaul_handover_confirmation;movement UUID;BEGIN
 IF TG_TABLE_NAME IN('custody_movement','custody_movement_item') THEN
  IF TG_TABLE_NAME='custody_movement' THEN movement:=NEW.id;ELSE movement:=NEW.movement_id;END IF;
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

-- Last-mile holder continues the existing Site open-custody protection.
-- Native Network actor/locking/purpose and every old path remain unchanged.
CREATE OR REPLACE FUNCTION dispatch.network_site_has_open_custody(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_code TEXT)
RETURNS BOOLEAN LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 IF NOT identity.network_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 LOCK TABLE dispatch.pilot_custody IN SHARE MODE;
 RETURN EXISTS(SELECT 1 FROM dispatch.pilot_custody WHERE current_holder_kind='SITE' AND current_site_code=p_code) OR EXISTS(SELECT 1 FROM dispatch.linehaul_trip t JOIN dispatch.carrier_site s ON s.id IN(t.origin_site_id,t.destination_site_id) WHERE s.code=p_code AND t.state IN('ASSIGNED','HANDOVER_CONFIRMED','IN_TRANSIT','ARRIVED','RECEIVING')) OR EXISTS(SELECT 1 FROM dispatch.pilot_custody held JOIN dispatch.custody_movement movement ON movement.id=held.current_movement_id JOIN dispatch.carrier_site site ON site.id=movement.origin_site_id WHERE site.code=p_code AND held.current_holder_kind='COURIER' AND movement.movement_kind='STATION_DELIVERY_RELEASE' AND held.current_courier_id=movement.driver_id);
END $$;

-- Component: contracts/station-delivery-release/native-command.sql
-- Approved source/test assembly ONLY, OUTSIDE Flyway. After private-storage,
-- native-read and custody-extension. No shared-target deployment authority.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

CREATE FUNCTION dispatch.station_release_validate_command(p_operation TEXT,p_input JSONB) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE assignment UUID;parcel UUID;shipment UUID;expected BIGINT;
BEGIN
 IF p_operation IS NULL OR p_operation NOT IN('SCAN','CONFIRM') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
  OR pg_column_size(p_input)>65536 OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k)
   IS DISTINCT FROM ARRAY['assignmentId','barcode','expectedVersion','loadChecked','parcelId','shipmentId']::TEXT[] THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 BEGIN
  IF jsonb_typeof(p_input->'assignmentId') IS DISTINCT FROM 'string' OR jsonb_typeof(p_input->'expectedVersion') IS DISTINCT FROM 'number'
   OR p_input->>'expectedVersion' !~ '^[1-9][0-9]{0,15}$' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  assignment:=(p_input->>'assignmentId')::UUID;expected:=(p_input->>'expectedVersion')::BIGINT;
  IF assignment IS NULL OR assignment='00000000-0000-0000-0000-000000000000'::UUID
   OR assignment::TEXT IS DISTINCT FROM p_input->>'assignmentId' OR expected NOT BETWEEN 1 AND 9007199254740991 THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  IF p_operation='SCAN' THEN
   IF jsonb_typeof(p_input->'parcelId') IS DISTINCT FROM 'string' OR jsonb_typeof(p_input->'shipmentId') IS DISTINCT FROM 'string'
    OR jsonb_typeof(p_input->'barcode') IS DISTINCT FROM 'string' OR jsonb_typeof(p_input->'loadChecked') IS DISTINCT FROM 'null'
    OR p_input->>'barcode' !~ '^AP-P-[0-9a-f]{32}$' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   parcel:=(p_input->>'parcelId')::UUID;shipment:=(p_input->>'shipmentId')::UUID;
   IF parcel IS NULL OR shipment IS NULL OR parcel='00000000-0000-0000-0000-000000000000'::UUID
    OR shipment='00000000-0000-0000-0000-000000000000'::UUID OR parcel::TEXT IS DISTINCT FROM p_input->>'parcelId'
    OR shipment::TEXT IS DISTINCT FROM p_input->>'shipmentId' OR p_input->>'barcode'<>'AP-P-'||replace(parcel::TEXT,'-','') THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  ELSE
   IF jsonb_typeof(p_input->'parcelId') IS DISTINCT FROM 'null' OR jsonb_typeof(p_input->'shipmentId') IS DISTINCT FROM 'null'
    OR jsonb_typeof(p_input->'barcode') IS DISTINCT FROM 'null' OR p_input->'loadChecked' IS DISTINCT FROM 'true'::JSONB THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  END IF;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_validate_command(TEXT,JSONB) FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.station_release_workspace(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_side TEXT,p_assignment UUID)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE a dispatch.delivery_assignment;movement dispatch.custody_movement;items JSONB;scans UUID[];courier_confirmed BOOLEAN;ops_confirmed BOOLEAN;BEGIN
 PERFORM dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,p_side);
 SELECT * INTO a FROM dispatch.delivery_assignment WHERE id=p_assignment ORDER BY version DESC LIMIT 1;
 IF a.id IS NULL OR a.site_id<>p_site OR a.environment<>p_environment OR a.state<>'ASSIGNED'
  OR(p_side IN('COURIER','DELIVERY') AND a.courier_id<>p_actor) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 SELECT coalesce(jsonb_agg(jsonb_build_object('binding',jsonb_build_object('parcelId',i.parcel_id,'shipmentId',i.shipment_id),'custodyVersion',i.custody_version) ORDER BY i.parcel_id),'[]'::JSONB)
 INTO items FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version;
 IF jsonb_array_length(items)=0 THEN RAISE EXCEPTION 'RELEASE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 SELECT * INTO movement FROM dispatch.custody_movement WHERE movement_kind='STATION_DELIVERY_RELEASE' AND delivery_assignment_id=a.id AND delivery_assignment_version=a.version;
 SELECT coalesce(array_agg(s.parcel_id ORDER BY s.parcel_id),'{}'::UUID[]) INTO scans FROM dispatch.delivery_release_scan s
  WHERE s.assignment_id=a.id AND s.assignment_version=a.version AND s.site_id=p_site AND s.actor_id=p_actor
   AND s.session_id=p_session AND s.security_version=p_auth AND s.environment=p_environment AND s.side=p_side;
 courier_confirmed:=movement.id IS NOT NULL OR EXISTS(SELECT 1 FROM dispatch.delivery_release_confirmation c WHERE c.assignment_id=a.id AND c.assignment_version=a.version
  AND c.side='COURIER' AND c.actor_id=a.courier_id AND c.site_id=p_site AND c.environment=p_environment
  AND identity.linehaul_courier_session_bound(c.actor_id,c.session_id,c.security_version,c.environment));
 ops_confirmed:=movement.id IS NOT NULL;
 RETURN jsonb_build_object('load',jsonb_build_object('reference',jsonb_build_object('assignmentId',a.id,'assignmentVersion',a.version),'siteId',a.site_id,'courierId',a.courier_id,'items',items),
  'side',p_side,'scans',jsonb_build_object('parcelIds',to_jsonb(scans)),'courierConfirmed',courier_confirmed,'opsConfirmed',ops_confirmed,
  'completed',CASE WHEN movement.id IS NOT NULL THEN jsonb_build_object('movementId',movement.id,'confirmedAt',movement.occurred_at) ELSE NULL END,
  'canConfirm',movement.id IS NULL AND cardinality(scans)=jsonb_array_length(items) AND(p_side='COURIER' OR courier_confirmed)
   AND NOT EXISTS(SELECT 1 FROM dispatch.delivery_release_confirmation c WHERE c.assignment_id=a.id AND c.assignment_version=a.version AND c.actor_id=p_actor AND c.session_id=p_session AND c.side=p_side));
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_workspace(UUID,UUID,BIGINT,TEXT,UUID,TEXT,UUID) FROM PUBLIC,"${runtimeRole}";

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_operation_permission;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM',
 'TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM',
 'RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM'));
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM'));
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
 (operation IN('RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') AND permission='DELIVERY_LOAD_CONFIRM'));
DROP INDEX dispatch.linehaul_courier_operation_key;
CREATE UNIQUE INDEX linehaul_courier_operation_key ON dispatch.station_command_receipt(actor_id,operation_key)
 WHERE operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM','TRANSPORT_DEPART','TRANSPORT_ARRIVE','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM');

CREATE FUNCTION dispatch.station_release_complete_command(p_receipt dispatch.station_command_receipt) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE command_side TEXT;command_operation TEXT;scan dispatch.delivery_release_scan;confirmation dispatch.delivery_release_confirmation;
 a dispatch.delivery_assignment;expected BIGINT;actual BIGINT;BEGIN
 command_side:=CASE WHEN p_receipt.operation IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM') THEN 'OPS'
  WHEN p_receipt.operation IN('RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') THEN 'COURIER' END;
 command_operation:=CASE WHEN p_receipt.operation IN('RELEASE_OPS_SCAN','RELEASE_COURIER_SCAN') THEN 'SCAN'
  WHEN p_receipt.operation IN('RELEASE_OPS_CONFIRM','RELEASE_COURIER_CONFIRM') THEN 'CONFIRM' END;
 IF command_side IS NULL OR command_operation IS NULL OR p_receipt.permission IS DISTINCT FROM (CASE command_side WHEN 'OPS' THEN 'DELIVERY_RELEASE' ELSE 'DELIVERY_LOAD_CONFIRM' END) THEN
  RAISE EXCEPTION 'STATION_RELEASE_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_release_admit(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,p_receipt.site_id,command_side);
 PERFORM dispatch.station_release_validate_command(command_operation,p_receipt.facts->'command');
 IF p_receipt.input_digest IS DISTINCT FROM sha256(convert_to(jsonb_build_array('STATION_RELEASE_V1',p_receipt.actor_id,p_receipt.site_id,p_receipt.environment,command_side,command_operation,p_receipt.facts->'command')::TEXT,'UTF8'))
  OR (p_receipt.facts->'command'->>'assignmentId')::UUID IS DISTINCT FROM p_receipt.target_id
  OR (p_receipt.facts->'command'->>'expectedVersion')::BIGINT IS DISTINCT FROM p_receipt.result_version THEN
  RAISE EXCEPTION 'STATION_RELEASE_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 SELECT * INTO a FROM dispatch.delivery_assignment WHERE id=p_receipt.target_id ORDER BY version DESC LIMIT 1;
 IF a.id IS NULL OR a.version<>p_receipt.result_version OR a.site_id<>p_receipt.site_id OR a.environment<>p_receipt.environment OR a.state<>'ASSIGNED'
  OR(command_side='COURIER' AND a.courier_id<>p_receipt.actor_id) THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF command_operation='SCAN' THEN
  SELECT * INTO scan FROM dispatch.delivery_release_scan s WHERE s.actor_id=p_receipt.actor_id AND s.site_id=p_receipt.site_id AND s.operation_key=p_receipt.operation_key AND s.xmin::TEXT=pg_current_xact_id()::TEXT;
  IF scan.id IS NULL OR ROW(scan.assignment_id,scan.assignment_version,scan.session_id,scan.security_version,scan.environment,scan.side,scan.observed_at)
   IS DISTINCT FROM ROW(a.id,a.version,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,command_side,p_receipt.created_at)
   OR scan.parcel_id IS DISTINCT FROM(p_receipt.facts->'command'->>'parcelId')::UUID OR scan.shipment_id IS DISTINCT FROM(p_receipt.facts->'command'->>'shipmentId')::UUID
   OR scan.scan_value IS DISTINCT FROM p_receipt.facts->'command'->>'barcode'
   OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment_item i JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=i.shipment_id
    JOIN dispatch.carrier_site site ON site.id=a.site_id WHERE i.assignment_id=a.id AND i.assignment_version=a.version AND i.parcel_id=scan.parcel_id
     AND i.shipment_id=scan.shipment_id AND i.custody_version=scan.custody_version AND c.current_holder_kind='SITE' AND c.current_site_code=site.code AND c.custody_version=scan.custody_version) THEN
   RAISE EXCEPTION 'STATION_RELEASE_SCAN_REQUIRED' USING ERRCODE='23514';END IF;
 ELSE
  SELECT * INTO confirmation FROM dispatch.delivery_release_confirmation c WHERE c.actor_id=p_receipt.actor_id AND c.site_id=p_receipt.site_id AND c.operation_key=p_receipt.operation_key AND c.xmin::TEXT=pg_current_xact_id()::TEXT;
  IF confirmation.id IS NULL OR ROW(confirmation.assignment_id,confirmation.assignment_version,confirmation.session_id,confirmation.security_version,confirmation.environment,confirmation.side,confirmation.confirmed_at)
   IS DISTINCT FROM ROW(a.id,a.version,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,command_side,p_receipt.created_at) OR NOT confirmation.load_checked THEN
   RAISE EXCEPTION 'STATION_RELEASE_CONFIRMATION_REQUIRED' USING ERRCODE='23514';END IF;
  SELECT count(*) INTO expected FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version;
  SELECT count(*) INTO actual FROM dispatch.delivery_release_scan s JOIN dispatch.delivery_assignment_item i ON i.assignment_id=s.assignment_id AND i.assignment_version=s.assignment_version
   AND i.parcel_id=s.parcel_id AND i.shipment_id=s.shipment_id AND i.custody_version=s.custody_version
   WHERE s.id=ANY(confirmation.scan_ids) AND s.actor_id=confirmation.actor_id AND s.session_id=confirmation.session_id AND s.security_version=confirmation.security_version
    AND s.environment=confirmation.environment AND s.site_id=confirmation.site_id AND s.side=confirmation.side AND s.observed_at<=confirmation.confirmed_at;
  IF expected=0 OR cardinality(confirmation.scan_ids)<>expected OR actual<>expected THEN RAISE EXCEPTION 'STATION_RELEASE_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
  IF command_side='OPS' THEN PERFORM dispatch.station_release_require_movement((p_receipt.facts->>'movementId')::UUID,TRUE);
  ELSE
   IF p_receipt.facts->>'movementId' IS NOT NULL THEN RAISE EXCEPTION 'COURIER_CANNOT_MOVE_CUSTODY' USING ERRCODE='23514';END IF;
   PERFORM dispatch.station_release_pending_snapshot(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,p_receipt.site_id,command_side,a.id);
  END IF;
 END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit audit WHERE audit.id=p_receipt.audit_id AND
  ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
  IS NOT DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.operation,p_receipt.target_id,p_receipt.result_version,p_receipt.input_digest,p_receipt.created_at)) THEN
  RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
 IF p_receipt.result->'workspace' IS DISTINCT FROM dispatch.station_release_workspace(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,p_receipt.site_id,command_side,a.id)
  OR p_receipt.result->'receipt' IS DISTINCT FROM jsonb_build_object('operationId',p_receipt.operation_key,'assignmentId',a.id,'operation',command_operation,'assignmentVersion',a.version,'replayed',FALSE) THEN
  RAISE EXCEPTION 'STATION_RELEASE_RESULT_REQUIRED' USING ERRCODE='23514';END IF;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_complete_command(dispatch.station_command_receipt) FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.check_station_release_rows() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt dispatch.station_command_receipt;BEGIN
 SELECT * INTO receipt FROM dispatch.station_command_receipt r WHERE r.actor_id=NEW.actor_id AND r.site_id=NEW.site_id AND r.operation_key=NEW.operation_key AND r.xmin::TEXT=pg_current_xact_id()::TEXT;
 IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'STATION_RELEASE_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_release_complete_command(receipt);RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.check_station_release_rows() FROM PUBLIC,"${runtimeRole}";
CREATE CONSTRAINT TRIGGER delivery_release_scan_complete AFTER INSERT ON dispatch.delivery_release_scan DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_station_release_rows();
CREATE CONSTRAINT TRIGGER delivery_release_confirmation_complete AFTER INSERT ON dispatch.delivery_release_confirmation DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_station_release_rows();

CREATE FUNCTION dispatch.station_release_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_request UUID,p_environment TEXT,p_side TEXT,p_site UUID,p_key UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE a dispatch.delivery_assignment;receipt dispatch.station_command_receipt;scan dispatch.delivery_release_scan;
 courier_confirmation dispatch.delivery_release_confirmation;selected UUID[];expected BIGINT;actual BIGINT;command_name TEXT;action_permission TEXT;
 h BYTEA;stamp TIMESTAMPTZ;record_id UUID;audit_id UUID;movement_id UUID;result JSONB;snapshot JSONB;BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF p_side IS NULL OR p_side NOT IN('OPS','COURIER') OR p_environment IS NULL OR p_environment NOT IN('LOCAL','TEST')
  OR(p_side='OPS' AND NOT coalesce(identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment),FALSE))
  OR(p_side='COURIER' AND NOT coalesce(identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment),FALSE)) THEN
  RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 IF p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000'::UUID OR p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000'::UUID THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_release_validate_command(p_operation,p_input);
 command_name:='RELEASE_'||p_side||'_'||p_operation;action_permission:=CASE p_side WHEN 'OPS' THEN 'DELIVERY_RELEASE' ELSE 'DELIVERY_LOAD_CONFIRM' END;
 IF p_side='COURIER' THEN
  SELECT * INTO receipt FROM dispatch.station_command_receipt r WHERE r.actor_id=p_actor AND r.operation_key=p_key;
  IF receipt.operation_key IS NOT NULL THEN p_site:=receipt.site_id;
  ELSE
   SELECT site_id INTO p_site FROM dispatch.delivery_assignment candidate WHERE candidate.id=(p_input->>'assignmentId')::UUID AND candidate.courier_id=p_actor AND candidate.environment=p_environment
    AND candidate.version=(SELECT max(current_row.version) FROM dispatch.delivery_assignment current_row WHERE current_row.id=candidate.id) AND candidate.state='ASSIGNED';
   IF p_site IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  END IF;
 END IF;
 PERFORM dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,p_side);
 PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.station_release_command/v1:'||p_actor::TEXT||':'||p_key::TEXT,0));
 h:=sha256(convert_to(jsonb_build_array('STATION_RELEASE_V1',p_actor,p_site,p_environment,p_side,p_operation,p_input)::TEXT,'UTF8'));
 SELECT * INTO receipt FROM dispatch.station_command_receipt r WHERE r.actor_id=p_actor AND r.site_id=p_site AND r.operation_key=p_key;
 IF receipt.operation_key IS NOT NULL THEN
  IF receipt.operation<>command_name OR receipt.environment<>p_environment OR receipt.input_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('result',jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB));
 END IF;
 -- Native prefix precedes original registry/assignment locks. Original Orders
 -- routing/restriction/terminal callbacks are orchestrated by the owning workflow.
 PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment_site/v1:'||p_environment||':'||p_site::TEXT,0));
 PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment/v1:'||(p_input->>'assignmentId'),0));
 SELECT * INTO a FROM dispatch.delivery_assignment WHERE id=(p_input->>'assignmentId')::UUID ORDER BY version DESC LIMIT 1;
 IF a.id IS NULL OR a.site_id<>p_site OR a.environment<>p_environment OR a.state<>'ASSIGNED' OR(p_side='COURIER' AND a.courier_id<>p_actor) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF a.version<>(p_input->>'expectedVersion')::BIGINT THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 snapshot:=dispatch.station_release_pending_snapshot(p_actor,p_session,p_auth,p_environment,p_site,p_side,a.id);
 IF EXISTS(SELECT 1 FROM dispatch.delivery_release_confirmation c WHERE c.assignment_id=a.id AND c.assignment_version=a.version AND c.actor_id=p_actor AND c.session_id=p_session AND c.side=p_side) THEN
  RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();record_id:=gen_random_uuid();audit_id:=gen_random_uuid();
 IF p_operation='SCAN' THEN
  IF EXISTS(SELECT 1 FROM dispatch.delivery_release_scan s WHERE s.assignment_id=a.id AND s.assignment_version=a.version AND s.actor_id=p_actor AND s.session_id=p_session AND s.side=p_side AND s.parcel_id=(p_input->>'parcelId')::UUID) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  INSERT INTO dispatch.delivery_release_scan(id,assignment_id,assignment_version,site_id,actor_id,session_id,security_version,environment,side,parcel_id,shipment_id,custody_version,scan_value,operation_key,observed_at)
   SELECT record_id,a.id,a.version,p_site,p_actor,p_session,p_auth,p_environment,p_side,i.parcel_id,i.shipment_id,i.custody_version,p_input->>'barcode',p_key,stamp
    FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version AND i.parcel_id=(p_input->>'parcelId')::UUID AND i.shipment_id=(p_input->>'shipmentId')::UUID;
  IF NOT FOUND THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 ELSE
  SELECT count(*) INTO expected FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version;
  SELECT coalesce(array_agg(s.id ORDER BY s.parcel_id),'{}'::UUID[]),count(*) INTO selected,actual FROM dispatch.delivery_release_scan s JOIN dispatch.delivery_assignment_item i
   ON i.assignment_id=s.assignment_id AND i.assignment_version=s.assignment_version AND i.parcel_id=s.parcel_id AND i.shipment_id=s.shipment_id AND i.custody_version=s.custody_version
   WHERE s.assignment_id=a.id AND s.assignment_version=a.version AND s.actor_id=p_actor AND s.session_id=p_session AND s.security_version=p_auth AND s.site_id=p_site AND s.environment=p_environment AND s.side=p_side;
  IF expected=0 OR actual<>expected THEN RAISE EXCEPTION 'STATION_RELEASE_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
  IF p_side='OPS' THEN
   SELECT * INTO courier_confirmation FROM dispatch.delivery_release_confirmation c WHERE c.assignment_id=a.id AND c.assignment_version=a.version AND c.site_id=p_site AND c.environment=p_environment AND c.side='COURIER'
    AND c.actor_id=a.courier_id AND c.actor_id<>p_actor AND c.xmin::TEXT<>pg_current_xact_id()::TEXT
    AND identity.linehaul_courier_session_bound(c.actor_id,c.session_id,c.security_version,c.environment) ORDER BY c.confirmed_at DESC,c.id LIMIT 1;
   IF courier_confirmation.id IS NULL THEN RAISE EXCEPTION 'COURIER_CONFIRMATION_REQUIRED' USING ERRCODE='23514';END IF;
   PERFORM dispatch.station_release_admit(courier_confirmation.actor_id,courier_confirmation.session_id,courier_confirmation.security_version,p_environment,p_site,'COURIER');
  END IF;
  INSERT INTO dispatch.delivery_release_confirmation VALUES(record_id,a.id,a.version,p_site,p_actor,p_session,p_auth,p_environment,p_side,selected,TRUE,p_key,stamp);
  IF p_side='OPS' THEN
   movement_id:=gen_random_uuid();
   INSERT INTO dispatch.custody_movement(id,origin_site_id,driver_id,environment,occurred_at,movement_kind,delivery_assignment_id,delivery_assignment_version,release_ops_confirmation_id,release_courier_confirmation_id)
    VALUES(movement_id,p_site,a.courier_id,p_environment,stamp,'STATION_DELIVERY_RELEASE',a.id,a.version,record_id,courier_confirmation.id);
   INSERT INTO dispatch.custody_movement_item SELECT movement_id,i.parcel_id,i.shipment_id,i.custody_version,i.custody_version+1 FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version;
   UPDATE dispatch.pilot_custody held SET current_holder_kind='COURIER',current_site_code=NULL,current_courier_id=a.courier_id,custody_version=held.custody_version+1,current_movement_id=movement_id
    FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version AND held.parcel_id=i.parcel_id AND held.shipment_id=i.shipment_id;
  END IF;
 END IF;
 result:=jsonb_build_object('workspace',dispatch.station_release_workspace(p_actor,p_session,p_auth,p_environment,p_site,p_side,a.id),
  'receipt',jsonb_build_object('operationId',p_key,'assignmentId',a.id,'operation',p_operation,'assignmentVersion',a.version,'replayed',FALSE));
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_request,p_environment,command_name,action_permission,h,a.id,a.version,result,jsonb_build_object('command',p_input,'movementId',movement_id),audit_id,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(audit_id,p_actor,p_site,p_key,p_session,p_auth,p_request,command_name,a.id,a.version,h,stamp);
 RETURN jsonb_build_object('result',result);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_command(UUID,UUID,BIGINT,UUID,TEXT,TEXT,UUID,UUID,TEXT,JSONB) FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.delivery_release_ops_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,JSONB) RETURNS JSONB LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT dispatch.station_release_command($1,$2,$3,$4,$5,'OPS',$6,$7,$8,$9) $$;
CREATE FUNCTION dispatch.delivery_release_courier_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,TEXT,JSONB) RETURNS JSONB LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT dispatch.station_release_command($1,$2,$3,$4,$5,'COURIER',NULL,$6,$7,$8) $$;
REVOKE ALL ON FUNCTION dispatch.delivery_release_ops_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,JSONB),dispatch.delivery_release_courier_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,TEXT,JSONB) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.delivery_release_ops_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,JSONB),dispatch.delivery_release_courier_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,TEXT,JSONB) TO "${runtimeRole}";

-- Original V65 completion body retained below the bounded release branch.
CREATE OR REPLACE FUNCTION dispatch.check_station_command_completion() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;r dispatch.station_manifest_revision;items JSONB;ref JSONB;BEGIN
 IF NEW.operation IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') THEN PERFORM dispatch.station_release_complete_command(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') THEN PERFORM dispatch.linehaul_complete_transport(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') THEN PERFORM dispatch.linehaul_complete_receiving(NEW);RETURN NULL;END IF;
 IF NEW.operation LIKE 'HANDOVER_%' THEN PERFORM dispatch.linehaul_complete_handover(NEW);RETURN NULL;END IF;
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


-- Component: contracts/station-delivery-release/native-detail.sql
-- Approved source/test assembly, after the closed command kernel, OUTSIDE Flyway.
-- This private query distinguishes pending Station custody from actual completed
-- movement. A receipt copy is never a replacement for these current checks.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;
CREATE FUNCTION dispatch.station_release_read_snapshot(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_side TEXT,p_assignment UUID)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE workspace JSONB;admission JSONB;a dispatch.delivery_assignment;m dispatch.custody_movement;source dispatch.delivery_assignment_source;
 courier_truth JSONB;courier_grants JSONB;expected BIGINT;matched BIGINT;fingerprint TEXT;BEGIN
 admission:=dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,p_side);
 workspace:=dispatch.station_release_workspace(p_actor,p_session,p_auth,p_environment,p_site,p_side,p_assignment);
 IF workspace->'completed'='null'::JSONB THEN
  IF p_side='DELIVERY' THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN dispatch.station_release_pending_snapshot(p_actor,p_session,p_auth,p_environment,p_site,p_side,p_assignment)||jsonb_build_object('workspace',workspace);
 END IF;
 SELECT * INTO a FROM dispatch.delivery_assignment WHERE id=p_assignment ORDER BY version DESC LIMIT 1;
 SELECT * INTO m FROM dispatch.custody_movement WHERE id=(workspace->'completed'->>'movementId')::UUID AND movement_kind='STATION_DELIVERY_RELEASE'
  AND delivery_assignment_id=a.id AND delivery_assignment_version=a.version AND origin_site_id=p_site AND driver_id=a.courier_id AND environment=p_environment;
 SELECT * INTO source FROM dispatch.delivery_assignment_source s WHERE s.environment=p_environment;
 IF source.reference IS NULL OR source.revision<>1 OR source.schema_version<>'DELIVERY_ASSIGNMENT_SOURCE_1'
  OR source.policy_reference<>'M4-CURRENT-DELIVERY-FACTS-20261206' OR source.policy_version<>'1' THEN
  RAISE EXCEPTION 'RELEASE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 courier_truth:=identity.linehaul_driver_snapshot(a.courier_id,p_environment);
 SELECT jsonb_agg(jsonb_build_array(g.id,g.permission,g.version,g.effective_from,g.effective_to) ORDER BY g.permission,g.id)
 INTO courier_grants FROM dispatch.operational_site_assignment g WHERE g.account_id=a.courier_id AND g.site_id=p_site AND g.state='ACTIVE'
  AND g.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ',CASE p_side WHEN 'DELIVERY' THEN 'DELIVERY_CONFIRM' ELSE 'DELIVERY_LOAD_CONFIRM' END) AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp();
 IF courier_truth IS NULL OR jsonb_array_length(courier_grants) IS DISTINCT FROM 3 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 SELECT count(*) INTO expected FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version;
 SELECT count(*) INTO matched FROM dispatch.delivery_assignment_item i JOIN dispatch.custody_movement_item moved
  ON moved.movement_id=m.id AND moved.parcel_id=i.parcel_id AND moved.shipment_id=i.shipment_id AND moved.previous_version=i.custody_version AND moved.current_version=i.custody_version+1
  JOIN dispatch.pilot_custody held ON held.parcel_id=i.parcel_id AND held.shipment_id=i.shipment_id AND held.current_movement_id=m.id
   AND held.custody_version=moved.current_version AND held.current_holder_kind='COURIER' AND held.current_courier_id=a.courier_id AND held.current_site_code IS NULL
  WHERE i.assignment_id=a.id AND i.assignment_version=a.version;
 IF m.id IS NULL OR expected=0 OR matched<>expected OR(SELECT count(*) FROM dispatch.custody_movement_item i WHERE i.movement_id=m.id)<>expected THEN
  RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.delivery_release_confirmation o JOIN dispatch.delivery_release_confirmation c ON c.id=m.release_courier_confirmation_id
  JOIN dispatch.station_command_receipt r ON r.actor_id=o.actor_id AND r.site_id=o.site_id AND r.operation_key=o.operation_key
  JOIN dispatch.station_command_audit audit ON audit.id=r.audit_id
  WHERE o.id=m.release_ops_confirmation_id AND o.side='OPS' AND c.side='COURIER' AND o.actor_id<>c.actor_id AND c.actor_id=a.courier_id
   AND o.assignment_id=a.id AND c.assignment_id=a.id AND o.assignment_version=a.version AND c.assignment_version=a.version
   AND r.operation='RELEASE_OPS_CONFIRM' AND r.target_id=a.id AND r.result_version=a.version AND(r.facts->>'movementId')::UUID=m.id
   AND ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
    IS NOT DISTINCT FROM ROW(r.actor_id,r.site_id,r.operation_key,r.session_id,r.security_version,r.request_id,r.operation,r.target_id,r.result_version,r.input_digest,r.created_at)) THEN
  RAISE EXCEPTION 'RELEASE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 IF admission IS DISTINCT FROM dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,p_side)
  OR courier_truth IS DISTINCT FROM identity.linehaul_driver_snapshot(a.courier_id,p_environment)
  OR courier_grants IS DISTINCT FROM(SELECT jsonb_agg(jsonb_build_array(g.id,g.permission,g.version,g.effective_from,g.effective_to) ORDER BY g.permission,g.id)
   FROM dispatch.operational_site_assignment g WHERE g.account_id=a.courier_id AND g.site_id=p_site AND g.state='ACTIVE'
    AND g.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ',CASE p_side WHEN 'DELIVERY' THEN 'DELIVERY_CONFIRM' ELSE 'DELIVERY_LOAD_CONFIRM' END) AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 fingerprint:=encode(sha256(convert_to(jsonb_build_object('native',admission,'courierGrants',courier_grants,'courierTruth',courier_truth,
  'source',jsonb_build_object('reference',source.reference,'revision',source.revision),'movementId',m.id,'confirmedAt',m.occurred_at)::TEXT,'UTF8')),'hex');
 RETURN jsonb_build_object('load',workspace->'load','physical','[]'::JSONB,'authorityFingerprint',fingerprint,'workspace',workspace);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_read_snapshot(UUID,UUID,BIGINT,TEXT,UUID,TEXT,UUID) FROM PUBLIC,"${runtimeRole}";
