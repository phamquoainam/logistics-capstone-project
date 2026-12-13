-- V75: M3-CUR06-REPORT-SOURCE-TEST-20261208, explicit Owner SOURCE/TEST acceptance.
-- Two finite actions, ONE private table, THREE Runtime EXECUTEs. Default OFF in app.
-- No shared-target activation, new role/member/private Runtime DML or Production.
-- Existing Nam96fb target authority ends at V74; do not apply this into that window.
-- Prior 71 migration files are immutable; old IAM bodies only gain these two actions.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;


DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;

ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ'));

SET LOCAL ROLE dispatch_network_writer;

ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;

ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ'));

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
   IF (p_input->>'siteId')::UUID IS NULL OR p_input->>'grantId' IS NOT NULL OR p_input->>'permission' IS NULL OR p_input->>'permission' NOT IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ')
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
  OR (action='GRANT_SITE' AND sp.purpose='COURIER' AND p_input->>'permission' NOT IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','DELIVERY_ASSIGNMENT_READ','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT')) OR(action='GRANT_SITE' AND sp.purpose='OPERATIONS' AND p_input->>'permission' IN('LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT')) THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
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
  (p_permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ') AND 'SITE_READ'=ANY(version.capabilities))
  OR(p_permission='STATION_INTAKE' AND 'STATION_INTAKE'=ANY(version.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=p_site AND resource.type='STATION'))
  OR(p_permission IN('RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM') AND 'LINEHAUL_RECEIVING'=ANY(version.capabilities))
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
  (NEW.permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ') AND 'SITE_READ'=ANY(v.capabilities))
  OR(NEW.permission='STATION_INTAKE' AND 'STATION_INTAKE'=ANY(v.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=NEW.site_id AND resource.type='STATION'))
  OR(NEW.permission IN('RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM') AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities))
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


ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_operation_permission;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM',
 'TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM',
 'RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM','LINEHAUL_INCIDENT_REPORT'));
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','LINEHAUL_INCIDENT_REPORT'));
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
 (operation='LINEHAUL_INCIDENT_REPORT' AND permission='LINEHAUL_INCIDENT_REPORT'));

-- Retain the old index/OID; the new additive index includes report keys too.
CREATE UNIQUE INDEX linehaul_incident_courier_operation_key ON dispatch.station_command_receipt(actor_id,operation_key)
 WHERE operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM','TRANSPORT_DEPART','TRANSPORT_ARRIVE','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM','LINEHAUL_INCIDENT_REPORT');

-- Accepted report-only declarations. Private helpers are not Runtime capabilities.
CREATE FUNCTION dispatch.linehaul_incident_reason_valid(p_reason TEXT) RETURNS BOOLEAN
LANGUAGE sql IMMUTABLE SET search_path=pg_catalog AS $$
 SELECT coalesce(char_length(p_reason) BETWEEN 1 AND 1000
  AND p_reason !~ U&'[\0001-\001F\007F-\009F]'
  AND p_reason !~ U&'^[\0009-\000D\0020\00A0\1680\2000-\200A\2028\2029\202F\205F\3000\FEFF]'
  AND p_reason !~ U&'[\0009-\000D\0020\00A0\1680\2000-\200A\2028\2029\202F\205F\3000\FEFF]$',FALSE)
$$;

CREATE TABLE dispatch.linehaul_incident_report (
 id UUID PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'),
 operation_id UUID NOT NULL UNIQUE CHECK(operation_id<>'00000000-0000-0000-0000-000000000000'),
 trip_id UUID NOT NULL REFERENCES dispatch.linehaul_trip(id),
 trip_version BIGINT NOT NULL CHECK(trip_version BETWEEN 1 AND 9007199254740991),
 assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL CHECK(assignment_version BETWEEN 1 AND 9007199254740991),
 report_sequence BIGINT NOT NULL CHECK(report_sequence BETWEEN 1 AND 9007199254740991),
 origin_site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 destination_site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 kind TEXT NOT NULL CHECK(kind IN('DELAY','INCIDENT','ROUTE_CHANGE_REQUEST')),
 reason TEXT NOT NULL CHECK(dispatch.linehaul_incident_reason_valid(reason)),
 evidence JSONB NOT NULL CHECK(jsonb_typeof(evidence)='object'),
 policy_version TEXT NOT NULL CHECK(policy_version='LINEHAUL_INCIDENT_REPORT_1'),
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version>0),
 request_id UUID NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 operation_key UUID NOT NULL CHECK(operation_key<>'00000000-0000-0000-0000-000000000000'),
 audit_id UUID NOT NULL UNIQUE,reported_at TIMESTAMPTZ NOT NULL CHECK(isfinite(reported_at)),
 UNIQUE(trip_id,report_sequence),UNIQUE(actor_id,environment,operation_key),
 CHECK(id<>operation_id AND id<>operation_key AND operation_id<>operation_key),
 FOREIGN KEY(assignment_id,trip_id,assignment_version) REFERENCES dispatch.linehaul_trip_assignment(id,trip_id,version),
 FOREIGN KEY(actor_id,origin_site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(audit_id) REFERENCES dispatch.station_command_audit(id) DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX linehaul_incident_courier_history ON dispatch.linehaul_incident_report(actor_id,environment,trip_id,assignment_id,report_sequence);
CREATE INDEX linehaul_incident_origin_inbox ON dispatch.linehaul_incident_report(environment,origin_site_id,id);
CREATE INDEX linehaul_incident_destination_inbox ON dispatch.linehaul_incident_report(environment,destination_site_id,id);
REVOKE ALL ON dispatch.linehaul_incident_report FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER linehaul_incident_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_incident_report
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();

CREATE FUNCTION dispatch.linehaul_incident_trip(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_trip UUID)
RETURNS dispatch.linehaul_trip LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;BEGIN
 PERFORM dispatch.linehaul_transport_admit(p_actor,p_session,p_auth,p_environment);
 SELECT lt.* INTO t FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id
  WHERE lt.id=p_trip AND a.driver_id=p_actor;
 IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF dispatch.linehaul_driver(p_actor,p_environment,t.origin_site_id,t.destination_site_id) IS NULL
  OR EXISTS(SELECT 1 FROM unnest(ARRAY[t.origin_site_id,t.destination_site_id])s(id)
   WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.site_id=s.id
    AND g.permission='LINEHAUL_INCIDENT_REPORT' AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()))
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 RETURN t;
END $$;

CREATE FUNCTION dispatch.linehaul_incident_ops_admit(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT coalesce(identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment),FALSE)
 THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);
 IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
  WHERE s.id=p_site AND s.type IN('STATION','HUB') AND v.environment=p_environment AND v.state='ACTIVE'
   AND 'SITE_READ'=ANY(v.capabilities) AND v.effective_from<=clock_timestamp() AND(v.effective_to IS NULL OR v.effective_to>clock_timestamp())
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=clock_timestamp()))
 OR EXISTS(SELECT 1 FROM unnest(ARRAY['SITE_READ','TRANSFER_INCIDENT_READ'])n(permission)
  WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.site_id=p_site
   AND g.permission=n.permission AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()))
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_incident_observation(p_trip dispatch.linehaul_trip) RETURNS JSONB
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;s dispatch.station_manifest_seal;h dispatch.custody_movement;
 d dispatch.linehaul_transport_event;a dispatch.linehaul_transport_event;phase TEXT;BEGIN
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=p_trip.manifest_id;
 SELECT * INTO s FROM dispatch.station_manifest_seal WHERE id=p_trip.seal_id;
 phase:=dispatch.linehaul_lifecycle_state(p_trip.id,p_trip.version);
 IF m.id IS NULL OR s.id IS NULL OR s.manifest_id<>m.id OR s.manifest_version<>p_trip.manifest_version
  OR m.version<>p_trip.manifest_version OR phase IS DISTINCT FROM p_trip.state
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 SELECT * INTO h FROM dispatch.custody_movement WHERE trip_id=p_trip.id AND movement_kind='OUTBOUND_HANDOVER';
 SELECT * INTO d FROM dispatch.linehaul_transport_event WHERE trip_id=p_trip.id AND kind='DEPART';
 SELECT * INTO a FROM dispatch.linehaul_transport_event WHERE trip_id=p_trip.id AND kind='ARRIVE';
 IF phase='ASSIGNED' THEN
  IF h.id IS NOT NULL OR d.id IS NOT NULL OR a.id IS NOT NULL THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 ELSE
  IF h.id IS NULL OR h.assignment_id<>p_trip.assignment_id THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
  IF phase='HANDOVER_CONFIRMED' THEN
   IF d.id IS NOT NULL OR a.id IS NOT NULL THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
  ELSE
   IF d.id IS NULL OR d.handover_id<>h.id OR d.assignment_id<>p_trip.assignment_id THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
   IF phase='IN_TRANSIT' THEN
    IF a.id IS NOT NULL THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
   ELSIF phase IN('ARRIVED','RECEIVING','RECEIVED') THEN
    IF a.id IS NULL OR a.departure_event_id<>d.id OR a.handover_id<>h.id OR a.assignment_id<>p_trip.assignment_id
    THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
   ELSE RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
  END IF;
 END IF;
 RETURN jsonb_build_object('manifestId',m.id,'manifestVersion',p_trip.manifest_version,'sealId',s.id,'lifecycleState',phase,
  'handoverId',h.id,'departureEventId',d.id,'arrivalEventId',a.id);
END $$;

CREATE FUNCTION dispatch.linehaul_incident_json(p_report dispatch.linehaul_incident_report) RETURNS JSONB
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('schemaVersion',p_report.policy_version,'reportId',p_report.id,'tripId',p_report.trip_id,
  'tripVersionAtReport',p_report.trip_version,'assignmentId',p_report.assignment_id,'assignmentVersion',p_report.assignment_version,
  'reportSequence',p_report.report_sequence,'type',p_report.kind,'reason',p_report.reason,'declarationKind','DRIVER_REPORTED',
  'reporterAccountId',p_report.actor_id,'reportedAt',p_report.reported_at,'evidence',p_report.evidence,'handlingPolicyStatus','NOT_CONFIGURED')
$$;
CREATE FUNCTION dispatch.linehaul_incident_result(p_report dispatch.linehaul_incident_report,p_replayed BOOLEAN) RETURNS JSONB
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('report',dispatch.linehaul_incident_json(p_report),'receipt',jsonb_build_object(
  'operationId',p_report.operation_id,'targetId',p_report.id,'operation','LINEHAUL_INCIDENT_REPORT','committedVersion',1,'outcome','COMMITTED','replayed',p_replayed))
$$;

CREATE FUNCTION dispatch.linehaul_incident_validate(p_input JSONB) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE field TEXT;BEGIN
 IF jsonb_typeof(p_input) IS DISTINCT FROM 'object'
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['assignmentId','assignmentVersion','expectedVersion','reason','tripId','type']::TEXT[]
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 FOREACH field IN ARRAY ARRAY['tripId','assignmentId'] LOOP
  IF jsonb_typeof(p_input->field) IS DISTINCT FROM 'string' OR(p_input->>field)::UUID='00000000-0000-0000-0000-000000000000'
   OR(p_input->>field)::UUID::TEXT<>p_input->>field THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 END LOOP;
 FOREACH field IN ARRAY ARRAY['expectedVersion','assignmentVersion'] LOOP
  IF jsonb_typeof(p_input->field) IS DISTINCT FROM 'number' OR p_input->>field !~ '^[1-9][0-9]*$'
   OR(p_input->>field)::NUMERIC>9007199254740991 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 END LOOP;
 IF jsonb_typeof(p_input->'type') IS DISTINCT FROM 'string' OR p_input->>'type' NOT IN('DELAY','INCIDENT','ROUTE_CHANGE_REQUEST')
  OR jsonb_typeof(p_input->'reason') IS DISTINCT FROM 'string' OR NOT dispatch.linehaul_incident_reason_valid(p_input->>'reason')
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_incident_courier_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;r dispatch.linehaul_incident_report;c dispatch.station_command_receipt;
 after_seq BIGINT;page_size INTEGER;seen INTEGER:=0;total BIGINT;last_seq BIGINT;next_seq BIGINT;items JSONB:='[]'::JSONB;BEGIN
 PERFORM dispatch.linehaul_transport_admit(p_actor,p_session,p_auth,p_environment);
 IF p_mode IS NULL OR p_mode NOT IN('TRIP','COMMAND') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_mode='COMMAND' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['key']::TEXT[]
   OR jsonb_typeof(p_input->'key') IS DISTINCT FROM 'string' OR(p_input->>'key')::UUID='00000000-0000-0000-0000-000000000000'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE actor_id=p_actor AND environment=p_environment AND operation_key=(p_input->>'key')::UUID;
  IF r.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  t:=dispatch.linehaul_incident_trip(p_actor,p_session,p_auth,p_environment,r.trip_id);
  IF t.assignment_id<>r.assignment_id THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  SELECT * INTO c FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=r.origin_site_id AND operation_key=r.operation_key;
  IF c.operation IS DISTINCT FROM 'LINEHAUL_INCIDENT_REPORT' OR c.target_id IS DISTINCT FROM r.id
   OR c.result IS DISTINCT FROM dispatch.linehaul_incident_result(r,FALSE) THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
  RETURN dispatch.linehaul_incident_result(r,TRUE);
 END IF;
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['afterSequence','limit','tripId']::TEXT[]
  OR jsonb_typeof(p_input->'tripId') IS DISTINCT FROM 'string' OR(p_input->>'tripId')::UUID='00000000-0000-0000-0000-000000000000'
  OR jsonb_typeof(p_input->'limit') IS DISTINCT FROM 'number' OR p_input->>'limit' !~ '^[1-9][0-9]*$'
  OR(p_input->>'limit')::NUMERIC>50 OR jsonb_typeof(p_input->'afterSequence') NOT IN('number','null')
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_input->'afterSequence'<>'null'::JSONB AND(p_input->>'afterSequence' !~ '^[1-9][0-9]*$' OR(p_input->>'afterSequence')::NUMERIC>9007199254740991)
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 page_size:=(p_input->>'limit')::INTEGER;after_seq:=(p_input->>'afterSequence')::BIGINT;
 t:=dispatch.linehaul_incident_trip(p_actor,p_session,p_auth,p_environment,(p_input->>'tripId')::UUID);
 PERFORM dispatch.linehaul_incident_observation(t);
 SELECT count(*) INTO total FROM dispatch.linehaul_incident_report x WHERE x.trip_id=t.id AND x.assignment_id=t.assignment_id AND x.actor_id=p_actor AND x.environment=p_environment;
 FOR r IN SELECT x.* FROM dispatch.linehaul_incident_report x WHERE x.trip_id=t.id AND x.assignment_id=t.assignment_id AND x.actor_id=p_actor AND x.environment=p_environment
  AND(after_seq IS NULL OR x.report_sequence>after_seq) ORDER BY x.report_sequence LIMIT page_size+1 LOOP
  seen:=seen+1;IF seen>page_size THEN next_seq:=last_seq;EXIT;END IF;
  items:=items||jsonb_build_array(dispatch.linehaul_incident_json(r));last_seq:=r.report_sequence;
 END LOOP;
 RETURN jsonb_build_object('schemaVersion','LINEHAUL_INCIDENT_HISTORY_1','tripId',t.id,'items',items,'total',total,'nextAfterSequence',next_seq);
END $$;

CREATE FUNCTION dispatch.linehaul_incident_courier_report(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_key UUID,p_request UUID,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;r dispatch.linehaul_incident_report;c dispatch.station_command_receipt;
 hash BYTEA;observation JSONB;seq BIGINT;stamp TIMESTAMPTZ;result JSONB;BEGIN
 PERFORM dispatch.linehaul_transport_admit(p_actor,p_session,p_auth,p_environment);
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_incident_validate(p_input);
 hash:=sha256(convert_to(jsonb_build_array('LINEHAUL_INCIDENT_REPORT_1',p_actor,p_environment,p_input)::TEXT,'UTF8'));
 SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE actor_id=p_actor AND environment=p_environment AND operation_key=p_key;
 IF r.id IS NOT NULL THEN
  PERFORM dispatch.linehaul_incident_courier_read(p_actor,p_session,p_auth,p_environment,'COMMAND',jsonb_build_object('key',p_key));
  SELECT * INTO c FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=r.origin_site_id AND operation_key=p_key;
  IF c.input_digest IS DISTINCT FROM hash THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN dispatch.linehaul_incident_result(r,TRUE);
 END IF;
 t:=dispatch.linehaul_incident_trip(p_actor,p_session,p_auth,p_environment,(p_input->>'tripId')::UUID);
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=t.id FOR UPDATE;
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 IF t.version<>(p_input->>'expectedVersion')::BIGINT OR a.id<>(p_input->>'assignmentId')::UUID OR a.version<>(p_input->>'assignmentVersion')::BIGINT
 THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF t.state NOT IN('ASSIGNED','HANDOVER_CONFIRMED','IN_TRANSIT','ARRIVED','RECEIVING') THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF EXISTS(SELECT 1 FROM dispatch.station_command_receipt old WHERE old.actor_id=p_actor AND old.operation_key=p_key
  AND old.operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM','TRANSPORT_DEPART','TRANSPORT_ARRIVE','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM','LINEHAUL_INCIDENT_REPORT'))
 THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
 observation:=dispatch.linehaul_incident_observation(t);
 SELECT coalesce(max(x.report_sequence),0)+1 INTO seq FROM dispatch.linehaul_incident_report x WHERE x.trip_id=t.id;
 IF seq>9007199254740991 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();
 INSERT INTO dispatch.linehaul_incident_report VALUES(gen_random_uuid(),gen_random_uuid(),t.id,t.version,a.id,a.version,seq,t.origin_site_id,t.destination_site_id,
  p_input->>'type',p_input->>'reason',observation,'LINEHAUL_INCIDENT_REPORT_1',p_actor,p_session,p_auth,p_request,p_environment,p_key,gen_random_uuid(),stamp) RETURNING * INTO r;
 result:=dispatch.linehaul_incident_result(r,FALSE);
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,t.origin_site_id,p_key,p_session,p_auth,p_request,p_environment,'LINEHAUL_INCIDENT_REPORT',
  'LINEHAUL_INCIDENT_REPORT',hash,r.id,1,result,jsonb_build_object('command',p_input,'reportId',r.id),r.audit_id,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(r.audit_id,p_actor,t.origin_site_id,p_key,p_session,p_auth,p_request,'LINEHAUL_INCIDENT_REPORT',r.id,1,hash,stamp);
 RETURN result;
END $$;

CREATE FUNCTION dispatch.linehaul_incident_ops_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE r dispatch.linehaul_incident_report;trip UUID;after_id UUID;page_size INTEGER;seen INTEGER:=0;total BIGINT;
 last_id UUID;next_id UUID;items JSONB:='[]'::JSONB;BEGIN
 PERFORM dispatch.linehaul_incident_ops_admit(p_actor,p_session,p_auth,p_environment,p_site);
 IF p_mode IS NULL OR p_mode NOT IN('SITE','TRIP','REPORT') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_mode='REPORT' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['reportId']::TEXT[]
   OR jsonb_typeof(p_input->'reportId') IS DISTINCT FROM 'string' OR(p_input->>'reportId')::UUID='00000000-0000-0000-0000-000000000000'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE id=(p_input->>'reportId')::UUID AND environment=p_environment AND p_site IN(origin_site_id,destination_site_id);
  IF r.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN dispatch.linehaul_incident_json(r);
 END IF;
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['after','limit','tripId']::TEXT[]
  OR jsonb_typeof(p_input->'limit') IS DISTINCT FROM 'number' OR p_input->>'limit' !~ '^[1-9][0-9]*$' OR(p_input->>'limit')::NUMERIC>50
  OR jsonb_typeof(p_input->'after') NOT IN('string','null') OR jsonb_typeof(p_input->'tripId') NOT IN('string','null')
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 page_size:=(p_input->>'limit')::INTEGER;after_id:=(p_input->>'after')::UUID;trip:=(p_input->>'tripId')::UUID;
 IF after_id='00000000-0000-0000-0000-000000000000' OR trip='00000000-0000-0000-0000-000000000000' OR(p_mode='TRIP' AND trip IS NULL)
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF trip IS NOT NULL AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip t WHERE t.id=trip AND p_site IN(t.origin_site_id,t.destination_site_id))
 THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 SELECT count(*) INTO total FROM dispatch.linehaul_incident_report x WHERE x.environment=p_environment AND p_site IN(x.origin_site_id,x.destination_site_id) AND(trip IS NULL OR x.trip_id=trip);
 FOR r IN SELECT x.* FROM dispatch.linehaul_incident_report x WHERE x.environment=p_environment AND p_site IN(x.origin_site_id,x.destination_site_id)
  AND(trip IS NULL OR x.trip_id=trip) AND(after_id IS NULL OR x.id>after_id) ORDER BY x.id LIMIT page_size+1 LOOP
  seen:=seen+1;IF seen>page_size THEN next_id:=last_id;EXIT;END IF;
  items:=items||jsonb_build_array(dispatch.linehaul_incident_json(r));last_id:=r.id;
 END LOOP;
 RETURN jsonb_build_object('schemaVersion','LINEHAUL_INCIDENT_INBOX_1','siteId',p_site,'items',items,'total',total,'nextAfter',next_id);
END $$;

CREATE FUNCTION dispatch.linehaul_incident_complete(p_receipt dispatch.station_command_receipt) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE r dispatch.linehaul_incident_report;t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;BEGIN
 IF p_receipt.operation<>'LINEHAUL_INCIDENT_REPORT' OR p_receipt.permission<>'LINEHAUL_INCIDENT_REPORT'
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_incident_validate(p_receipt.facts->'command');
 SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE id=p_receipt.target_id;
 IF r.id IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 t:=dispatch.linehaul_incident_trip(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,r.trip_id);
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 IF t.version<>r.trip_version OR a.id<>r.assignment_id OR a.version<>r.assignment_version OR t.state='RECEIVED'
  OR r.origin_site_id<>t.origin_site_id OR r.destination_site_id<>t.destination_site_id
  OR r.evidence IS DISTINCT FROM dispatch.linehaul_incident_observation(t)
  OR ROW(r.actor_id,r.session_id,r.security_version,r.request_id,r.environment,r.operation_key,r.audit_id,r.reported_at)
   IS DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.environment,p_receipt.operation_key,p_receipt.audit_id,p_receipt.created_at)
  OR p_receipt.site_id<>r.origin_site_id OR p_receipt.result_version<>1
  OR p_receipt.result IS DISTINCT FROM dispatch.linehaul_incident_result(r,FALSE)
  OR p_receipt.facts IS DISTINCT FROM jsonb_build_object('command',jsonb_build_object('tripId',t.id,'expectedVersion',t.version,
    'assignmentId',a.id,'assignmentVersion',a.version,'type',r.kind,'reason',r.reason),'reportId',r.id)
  OR p_receipt.input_digest IS DISTINCT FROM sha256(convert_to(jsonb_build_array('LINEHAUL_INCIDENT_REPORT_1',r.actor_id,r.environment,p_receipt.facts->'command')::TEXT,'UTF8'))
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_incident_report x WHERE x.id=r.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  OR NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit x WHERE x.id=r.audit_id AND x.xmin::TEXT=pg_current_xact_id()::TEXT
   AND ROW(x.actor_id,x.site_id,x.operation_key,x.session_id,x.security_version,x.request_id,x.operation,x.target_id,x.result_version,x.input_digest,x.occurred_at)
    IS NOT DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.operation,p_receipt.target_id,p_receipt.result_version,p_receipt.input_digest,p_receipt.created_at))
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
END $$;
CREATE FUNCTION dispatch.check_linehaul_incident_report_rows() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE receipt dispatch.station_command_receipt;BEGIN
 SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=NEW.actor_id AND site_id=NEW.origin_site_id AND operation_key=NEW.operation_key;
 IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_incident_complete(receipt);RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER linehaul_incident_report_complete AFTER INSERT ON dispatch.linehaul_incident_report
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_incident_report_rows();

CREATE OR REPLACE FUNCTION dispatch.check_station_command_completion() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;r dispatch.station_manifest_revision;items JSONB;ref JSONB;BEGIN
 IF NEW.operation='LINEHAUL_INCIDENT_REPORT' THEN PERFORM dispatch.linehaul_incident_complete(NEW);RETURN NULL;END IF;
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
REVOKE ALL ON FUNCTION dispatch.linehaul_incident_reason_valid(TEXT),
 dispatch.linehaul_incident_trip(UUID,UUID,BIGINT,TEXT,UUID),
 dispatch.linehaul_incident_ops_admit(UUID,UUID,BIGINT,TEXT,UUID),
 dispatch.linehaul_incident_observation(dispatch.linehaul_trip),
 dispatch.linehaul_incident_json(dispatch.linehaul_incident_report),
 dispatch.linehaul_incident_result(dispatch.linehaul_incident_report,BOOLEAN),
 dispatch.linehaul_incident_validate(JSONB),
 dispatch.linehaul_incident_complete(dispatch.station_command_receipt),
 dispatch.check_linehaul_incident_report_rows(),
 dispatch.linehaul_incident_courier_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB),
 dispatch.linehaul_incident_courier_report(UUID,UUID,BIGINT,TEXT,UUID,UUID,JSONB),
 dispatch.linehaul_incident_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.linehaul_incident_courier_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB),
 dispatch.linehaul_incident_courier_report(UUID,UUID,BIGINT,TEXT,UUID,UUID,JSONB),
 dispatch.linehaul_incident_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB) TO "${runtimeRole}";
