-- V76: Owner accepted handling-r2 SOURCE/TEST LOCAL/TEST, 09/12/2026.
-- One finite action, THREE private tables, TWO additional Runtime EXECUTEs.
-- No target activation, policy seed, account, membership, issuer or physical fact.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;


DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;

ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE'));

SET LOCAL ROLE dispatch_network_writer;

ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;

ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE'));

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
   IF (p_input->>'siteId')::UUID IS NULL OR p_input->>'grantId' IS NOT NULL OR p_input->>'permission' IS NULL OR p_input->>'permission' NOT IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE')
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
  (p_permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE') AND 'SITE_READ'=ANY(version.capabilities))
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
  (NEW.permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE') AND 'SITE_READ'=ANY(v.capabilities))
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
 'RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM','LINEHAUL_INCIDENT_REPORT','LINEHAUL_INCIDENT_HANDLE'));
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_HANDLE'));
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
 (operation='LINEHAUL_INCIDENT_HANDLE' AND permission='TRANSFER_INCIDENT_HANDLE'));

CREATE TABLE dispatch.linehaul_incident_policy (
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 version BIGINT NOT NULL CHECK(version BETWEEN 1 AND 9007199254740991),
 profile TEXT NOT NULL CHECK(profile IN('CUR06_LOCAL_V1','CUR06_COMPONENT_V1')),
 ack_interval INTERVAL NOT NULL,resolution_interval INTERVAL NOT NULL,
 state TEXT NOT NULL CHECK(state IN('ACTIVE','INACTIVE')),
 expires_at TIMESTAMPTZ NOT NULL CHECK(isfinite(expires_at)),
 configured_at TIMESTAMPTZ NOT NULL CHECK(isfinite(configured_at)),operator NAME NOT NULL,
 PRIMARY KEY(environment,version),CHECK(expires_at>configured_at),
 CHECK((profile='CUR06_LOCAL_V1' AND ack_interval=INTERVAL '15 minutes' AND resolution_interval=INTERVAL '120 minutes')
  OR(profile='CUR06_COMPONENT_V1' AND ack_interval=INTERVAL '2 seconds' AND resolution_interval=INTERVAL '5 seconds'))
);
CREATE TRIGGER linehaul_incident_policy_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_incident_policy
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();

CREATE FUNCTION dispatch.configure_local_incident_policy(p_environment TEXT,p_expected BIGINT,p_profile TEXT,
 p_ack INTERVAL,p_resolution INTERVAL,p_state TEXT,p_expires TIMESTAMPTZ) RETURNS JSONB
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE previous dispatch.linehaul_incident_policy;stamp TIMESTAMPTZ:=clock_timestamp();BEGIN
 IF current_user<>(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')
  OR coalesce(current_setting('argopost.operator_environment',TRUE),'') NOT IN('LOCAL','TEST')
  OR p_environment IS DISTINCT FROM current_setting('argopost.operator_environment',TRUE)
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_expected IS NULL OR p_expected<0 OR p_expected>=9007199254740991 OR p_state IS NULL OR p_state NOT IN('ACTIVE','INACTIVE')
  OR p_profile IS NULL OR p_ack IS NULL OR p_resolution IS NULL OR p_expires IS NULL OR NOT isfinite(p_expires) OR p_expires<=stamp
  OR NOT((p_profile='CUR06_LOCAL_V1' AND p_ack=INTERVAL '15 minutes' AND p_resolution=INTERVAL '120 minutes')
   OR(p_profile='CUR06_COMPONENT_V1' AND p_ack=INTERVAL '2 seconds' AND p_resolution=INTERVAL '5 seconds'))
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM pg_advisory_xact_lock(730021,76);
 SELECT * INTO previous FROM dispatch.linehaul_incident_policy WHERE environment=p_environment ORDER BY version DESC LIMIT 1;
 IF coalesce(previous.version,0)<>p_expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 INSERT INTO dispatch.linehaul_incident_policy VALUES(p_environment,p_expected+1,p_profile,p_ack,p_resolution,p_state,p_expires,stamp,current_user);
 RETURN jsonb_build_object('environment',p_environment,'version',p_expected+1,'profile',p_profile,'state',p_state,'expiresAt',p_expires);
END $$;
CREATE FUNCTION dispatch.linehaul_incident_current_policy(p_environment TEXT) RETURNS dispatch.linehaul_incident_policy
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE p dispatch.linehaul_incident_policy;BEGIN
 PERFORM pg_advisory_xact_lock(730021,76);
 SELECT * INTO p FROM dispatch.linehaul_incident_policy WHERE environment=p_environment ORDER BY version DESC LIMIT 1;
 IF p.version IS NULL OR p.state<>'ACTIVE' OR p.expires_at<=clock_timestamp()
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;RETURN p;
END $$;
CREATE TABLE dispatch.linehaul_incident_case (
 id UUID PRIMARY KEY,report_id UUID NOT NULL UNIQUE REFERENCES dispatch.linehaul_incident_report(id),
 environment TEXT NOT NULL,policy_version BIGINT NOT NULL,
 ack_due_at TIMESTAMPTZ NOT NULL CHECK(isfinite(ack_due_at)),resolution_due_at TIMESTAMPTZ NOT NULL CHECK(isfinite(resolution_due_at)),
 queue_site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 state TEXT NOT NULL CHECK(state IN('NEW','ACKNOWLEDGED','ESCALATED','RESOLVED')),
 version BIGINT NOT NULL CHECK(version BETWEEN 1 AND 9007199254740991),
 first_acknowledged_at TIMESTAMPTZ,queue_acknowledged_at TIMESTAMPTZ,
 created_at TIMESTAMPTZ NOT NULL,updated_at TIMESTAMPTZ NOT NULL,last_event_id UUID NOT NULL,
 FOREIGN KEY(environment,policy_version) REFERENCES dispatch.linehaul_incident_policy(environment,version),
 CHECK(created_at<=updated_at AND ack_due_at>created_at AND resolution_due_at>ack_due_at),
 CHECK(first_acknowledged_at IS NULL OR first_acknowledged_at BETWEEN created_at AND updated_at),
 CHECK(queue_acknowledged_at IS NULL OR queue_acknowledged_at BETWEEN first_acknowledged_at AND updated_at),
 CHECK((state='NEW' AND first_acknowledged_at IS NULL AND queue_acknowledged_at IS NULL)
  OR(state='ESCALATED' AND queue_acknowledged_at IS NULL)
  OR(state IN('ACKNOWLEDGED','RESOLVED') AND first_acknowledged_at IS NOT NULL AND queue_acknowledged_at IS NOT NULL))
);
CREATE INDEX linehaul_incident_case_queue ON dispatch.linehaul_incident_case(environment,queue_site_id,id);
CREATE TABLE dispatch.linehaul_incident_case_event (
 id UUID PRIMARY KEY,case_id UUID NOT NULL REFERENCES dispatch.linehaul_incident_case(id),
 version BIGINT NOT NULL CHECK(version BETWEEN 1 AND 9007199254740991),
 action TEXT NOT NULL CHECK(action IN('REPORTED','ACKNOWLEDGE','ESCALATE','RESOLVE')),
 from_state TEXT,from_site_id UUID REFERENCES dispatch.carrier_site(id),
 reason TEXT NOT NULL CHECK(dispatch.linehaul_incident_reason_valid(reason)),
 input JSONB NOT NULL CHECK(jsonb_typeof(input)='object'),case_snapshot JSONB NOT NULL CHECK(jsonb_typeof(case_snapshot)='object'),
 actor_id UUID NOT NULL,site_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version>0),
 request_id UUID NOT NULL,operation_key UUID NOT NULL,audit_id UUID NOT NULL UNIQUE,
 occurred_at TIMESTAMPTZ NOT NULL CHECK(isfinite(occurred_at)),
 UNIQUE(case_id,version),UNIQUE(actor_id,site_id,operation_key),
 FOREIGN KEY(actor_id,site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(audit_id) REFERENCES dispatch.station_command_audit(id) DEFERRABLE INITIALLY DEFERRED
);
ALTER TABLE dispatch.linehaul_incident_case ADD CONSTRAINT incident_case_last_event
 FOREIGN KEY(last_event_id) REFERENCES dispatch.linehaul_incident_case_event(id) DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE dispatch.linehaul_incident_report ADD COLUMN handling_case_id UUID;
ALTER TABLE dispatch.linehaul_incident_report ADD CONSTRAINT incident_report_case
 FOREIGN KEY(handling_case_id) REFERENCES dispatch.linehaul_incident_case(id) DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE dispatch.linehaul_incident_report DROP CONSTRAINT linehaul_incident_report_policy_version_check;
ALTER TABLE dispatch.linehaul_incident_report ADD CONSTRAINT linehaul_incident_report_policy_version_check
 CHECK((policy_version='LINEHAUL_INCIDENT_REPORT_1' AND handling_case_id IS NULL)
  OR(policy_version='LINEHAUL_INCIDENT_REPORT_2' AND handling_case_id IS NOT NULL));
REVOKE ALL ON dispatch.linehaul_incident_policy,dispatch.linehaul_incident_case,dispatch.linehaul_incident_case_event FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER linehaul_incident_case_event_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_incident_case_event
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();

-- These projections observe rows inserted by the same owning RPC.
-- Volatility does not weaken immutable-row or deferred-completion guards.
CREATE FUNCTION dispatch.linehaul_incident_case_json(p_case dispatch.linehaul_incident_case) RETURNS JSONB
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE p dispatch.linehaul_incident_policy;BEGIN
 SELECT * INTO p FROM dispatch.linehaul_incident_policy WHERE environment=p_case.environment AND version=p_case.policy_version;
 IF p.version IS NULL THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 RETURN jsonb_build_object('schemaVersion','LINEHAUL_INCIDENT_CASE_2','caseId',p_case.id,'reportId',p_case.report_id,
  'policyVersion',p_case.policy_version,'policyProfile',p.profile,'ackDueAt',p_case.ack_due_at,'resolutionDueAt',p_case.resolution_due_at,
  'queueSiteId',p_case.queue_site_id,'state',p_case.state,'version',p_case.version,'firstAcknowledgedAt',p_case.first_acknowledged_at,
  'queueAcknowledgedAt',p_case.queue_acknowledged_at,'createdAt',p_case.created_at,'updatedAt',p_case.updated_at);
END $$;
CREATE FUNCTION dispatch.linehaul_incident_handling_at_report(p_report dispatch.linehaul_incident_report) RETURNS JSONB
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE c dispatch.linehaul_incident_case;p dispatch.linehaul_incident_policy;BEGIN
 IF p_report.handling_case_id IS NULL THEN RETURN NULL;END IF;
 SELECT * INTO c FROM dispatch.linehaul_incident_case WHERE id=p_report.handling_case_id AND report_id=p_report.id AND environment=p_report.environment;
 SELECT * INTO p FROM dispatch.linehaul_incident_policy WHERE environment=c.environment AND version=c.policy_version;
 IF c.id IS NULL OR p.version IS NULL THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 RETURN jsonb_build_object('caseId',c.id,'policyVersion',c.policy_version,'policyProfile',p.profile,
  'ackDueAt',c.ack_due_at,'resolutionDueAt',c.resolution_due_at,'initialQueueSiteId',p_report.origin_site_id);
END $$;
CREATE OR REPLACE FUNCTION dispatch.linehaul_incident_json(p_report dispatch.linehaul_incident_report) RETURNS JSONB
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE result JSONB;BEGIN
 result:=jsonb_build_object('schemaVersion',p_report.policy_version,'reportId',p_report.id,'tripId',p_report.trip_id,
  'tripVersionAtReport',p_report.trip_version,'assignmentId',p_report.assignment_id,'assignmentVersion',p_report.assignment_version,
  'reportSequence',p_report.report_sequence,'type',p_report.kind,'reason',p_report.reason,'declarationKind','DRIVER_REPORTED',
  'reporterAccountId',p_report.actor_id,'reportedAt',p_report.reported_at,'evidence',p_report.evidence,
  'handlingPolicyStatus',CASE WHEN p_report.handling_case_id IS NULL THEN 'NOT_CONFIGURED' ELSE 'CONFIGURED' END);
 IF p_report.handling_case_id IS NOT NULL THEN result:=result||jsonb_build_object('handlingAtReport',dispatch.linehaul_incident_handling_at_report(p_report));END IF;
 RETURN result;
END $$;
-- Explicit v2 projection represents legacy absence without rewriting its row or original v1 receipt.
CREATE FUNCTION dispatch.linehaul_incident_json_v2(p_report dispatch.linehaul_incident_report) RETURNS JSONB
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT dispatch.linehaul_incident_json(p_report)||jsonb_build_object('schemaVersion','LINEHAUL_INCIDENT_REPORT_2',
  'handlingAtReport',dispatch.linehaul_incident_handling_at_report(p_report))
$$;
CREATE FUNCTION dispatch.linehaul_incident_ops_handle_admit(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 PERFORM dispatch.linehaul_incident_ops_admit(p_actor,p_session,p_auth,p_environment,p_site);
 IF NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment WHERE account_id=p_actor AND site_id=p_site
  AND permission='TRANSFER_INCIDENT_HANDLE' AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>clock_timestamp())
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
CREATE FUNCTION dispatch.linehaul_incident_case_event_json(p_event dispatch.linehaul_incident_case_event) RETURNS JSONB
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('schemaVersion','LINEHAUL_INCIDENT_CASE_EVENT_2','eventId',p_event.id,'caseId',p_event.case_id,
  'version',p_event.version,'action',p_event.action,'fromState',p_event.from_state,'fromSiteId',p_event.from_site_id,
  'reason',p_event.reason,'actorId',p_event.actor_id,'siteId',p_event.site_id,'occurredAt',p_event.occurred_at,'case',p_event.case_snapshot)
$$;
CREATE FUNCTION dispatch.linehaul_incident_case_result(p_event dispatch.linehaul_incident_case_event,p_replayed BOOLEAN) RETURNS JSONB
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('schemaVersion','LINEHAUL_INCIDENT_CASE_RESULT_2','case',p_event.case_snapshot,
  'event',dispatch.linehaul_incident_case_event_json(p_event),'receipt',jsonb_build_object('operationId',p_event.operation_key,
  'targetId',p_event.case_id,'operation','LINEHAUL_INCIDENT_HANDLE','committedVersion',p_event.version,'outcome','COMMITTED','replayed',p_replayed))
$$;
CREATE FUNCTION dispatch.linehaul_incident_case_guard() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'STATION_EVIDENCE_IMMUTABLE' USING ERRCODE='42501';END IF;
 IF TG_OP='UPDATE' AND(ROW(NEW.id,NEW.report_id,NEW.environment,NEW.policy_version,NEW.ack_due_at,NEW.resolution_due_at,NEW.created_at)
  IS DISTINCT FROM ROW(OLD.id,OLD.report_id,OLD.environment,OLD.policy_version,OLD.ack_due_at,OLD.resolution_due_at,OLD.created_at)
  OR NEW.version<>OLD.version+1 OR NEW.updated_at<OLD.updated_at
  OR(OLD.first_acknowledged_at IS NOT NULL AND NEW.first_acknowledged_at IS DISTINCT FROM OLD.first_acknowledged_at))
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER linehaul_incident_case_guard BEFORE UPDATE OR DELETE ON dispatch.linehaul_incident_case
 FOR EACH ROW EXECUTE FUNCTION dispatch.linehaul_incident_case_guard();

CREATE OR REPLACE FUNCTION dispatch.linehaul_incident_validate(p_input JSONB) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE field TEXT;BEGIN
 IF p_input->>'protocol'='INCIDENT_HANDLING_2' THEN p_input:=p_input-'protocol';END IF;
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

CREATE FUNCTION dispatch.linehaul_incident_courier_read_v1(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_mode TEXT,p_input JSONB)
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

CREATE FUNCTION dispatch.linehaul_incident_courier_report_v1(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_key UUID,p_request UUID,p_input JSONB)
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

CREATE FUNCTION dispatch.linehaul_incident_ops_read_v1(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_mode TEXT,p_input JSONB)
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

CREATE FUNCTION dispatch.linehaul_incident_complete_v1(p_receipt dispatch.station_command_receipt) RETURNS VOID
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

CREATE OR REPLACE FUNCTION dispatch.linehaul_incident_courier_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE r dispatch.linehaul_incident_report;t dispatch.linehaul_trip;c dispatch.linehaul_incident_case;result JSONB;item JSONB;items JSONB:='[]'::JSONB;BEGIN
 PERFORM dispatch.linehaul_transport_admit(p_actor,p_session,p_auth,p_environment);
 IF p_mode IN('COMMAND','TRIP') THEN
  result:=dispatch.linehaul_incident_courier_read_v1(p_actor,p_session,p_auth,p_environment,p_mode,p_input);
  IF(p_mode='COMMAND' AND result#>>'{report,schemaVersion}'<>'LINEHAUL_INCIDENT_REPORT_1')
   OR(p_mode='TRIP' AND EXISTS(SELECT 1 FROM jsonb_array_elements(result->'items')i WHERE i->>'schemaVersion'<>'LINEHAUL_INCIDENT_REPORT_1'))
   OR(p_mode='TRIP' AND EXISTS(SELECT 1 FROM dispatch.linehaul_incident_report x JOIN dispatch.linehaul_trip z ON z.id=x.trip_id
    WHERE x.trip_id=(p_input->>'tripId')::UUID AND x.assignment_id=z.assignment_id AND x.actor_id=p_actor AND x.environment=p_environment AND x.handling_case_id IS NOT NULL))
  THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;RETURN result;
 END IF;
 IF p_mode='HANDLING_V2' THEN
  IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['reportId','tripId']::TEXT[]
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  t:=dispatch.linehaul_incident_trip(p_actor,p_session,p_auth,p_environment,(p_input->>'tripId')::UUID);
  SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE id=(p_input->>'reportId')::UUID AND trip_id=t.id AND assignment_id=t.assignment_id AND actor_id=p_actor AND environment=p_environment;
  IF r.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  SELECT * INTO c FROM dispatch.linehaul_incident_case WHERE id=r.handling_case_id AND report_id=r.id AND environment=p_environment;
  IF c.id IS NULL THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('schemaVersion','LINEHAUL_INCIDENT_OWN_HANDLING_2','reportId',r.id,'caseId',c.id,'policyVersion',c.policy_version,
   'state',c.state,'version',c.version,'ackDueAt',c.ack_due_at,'resolutionDueAt',c.resolution_due_at,'firstAcknowledgedAt',c.first_acknowledged_at,'updatedAt',c.updated_at);
 END IF;
 IF p_mode NOT IN('TRIP_V2','COMMAND_V2') OR p_mode IS NULL THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 result:=dispatch.linehaul_incident_courier_read_v1(p_actor,p_session,p_auth,p_environment,CASE p_mode WHEN 'TRIP_V2' THEN 'TRIP' ELSE 'COMMAND' END,p_input);
 IF p_mode='COMMAND_V2' THEN
  SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE actor_id=p_actor AND environment=p_environment AND operation_key=(p_input->>'key')::UUID;
  RETURN jsonb_set(result,'{report}',dispatch.linehaul_incident_json_v2(r));
 END IF;
 FOR item IN SELECT value FROM jsonb_array_elements(result->'items') LOOP
  SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE id=(item->>'reportId')::UUID;
  items:=items||jsonb_build_array(dispatch.linehaul_incident_json_v2(r));
 END LOOP;
 RETURN result||jsonb_build_object('schemaVersion','LINEHAUL_INCIDENT_HISTORY_2','items',items);
END $$;
CREATE OR REPLACE FUNCTION dispatch.linehaul_incident_ops_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE result JSONB;r dispatch.linehaul_incident_report;item JSONB;items JSONB:='[]'::JSONB;BEGIN
 IF p_mode IN('SITE','TRIP','REPORT') THEN
  result:=dispatch.linehaul_incident_ops_read_v1(p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
  IF(p_mode='REPORT' AND result->>'schemaVersion'<>'LINEHAUL_INCIDENT_REPORT_1')
   OR(p_mode IN('SITE','TRIP') AND EXISTS(SELECT 1 FROM dispatch.linehaul_incident_report x WHERE x.environment=p_environment
    AND p_site IN(x.origin_site_id,x.destination_site_id) AND(p_input->>'tripId' IS NULL OR x.trip_id=(p_input->>'tripId')::UUID) AND x.handling_case_id IS NOT NULL))
  THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;RETURN result;
 END IF;
 IF p_mode IS NULL OR p_mode NOT IN('SITE_V2','TRIP_V2','REPORT_V2') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 result:=dispatch.linehaul_incident_ops_read_v1(p_actor,p_session,p_auth,p_environment,p_site,replace(p_mode,'_V2',''),p_input);
 IF p_mode='REPORT_V2' THEN SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE id=(p_input->>'reportId')::UUID;RETURN dispatch.linehaul_incident_json_v2(r);END IF;
 FOR item IN SELECT value FROM jsonb_array_elements(result->'items') LOOP
  SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE id=(item->>'reportId')::UUID;
  items:=items||jsonb_build_array(dispatch.linehaul_incident_json_v2(r));
 END LOOP;RETURN result||jsonb_build_object('schemaVersion','LINEHAUL_INCIDENT_INBOX_2','items',items);
END $$;

CREATE FUNCTION dispatch.linehaul_incident_courier_report_v2(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_key UUID,p_request UUID,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;r dispatch.linehaul_incident_report;c dispatch.station_command_receipt;
 hash BYTEA;observation JSONB;seq BIGINT;stamp TIMESTAMPTZ;result JSONB;
 policy dispatch.linehaul_incident_policy;handling dispatch.linehaul_incident_case;event_id UUID:=gen_random_uuid();BEGIN
 PERFORM dispatch.linehaul_transport_admit(p_actor,p_session,p_auth,p_environment);
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_input->>'protocol' IS DISTINCT FROM 'INCIDENT_HANDLING_2' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_incident_validate(p_input);
 hash:=sha256(convert_to(jsonb_build_array('LINEHAUL_INCIDENT_REPORT_2',p_actor,p_environment,p_input)::TEXT,'UTF8'));
 SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE actor_id=p_actor AND environment=p_environment AND operation_key=p_key;
 IF r.id IS NOT NULL THEN
  PERFORM dispatch.linehaul_incident_courier_read(p_actor,p_session,p_auth,p_environment,'COMMAND_V2',jsonb_build_object('key',p_key));
  SELECT * INTO c FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=r.origin_site_id AND operation_key=p_key;
  IF c.input_digest IS DISTINCT FROM hash THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN dispatch.linehaul_incident_result(r,TRUE);
 END IF;
 policy:=dispatch.linehaul_incident_current_policy(p_environment);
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
  p_input->>'type',p_input->>'reason',observation,'LINEHAUL_INCIDENT_REPORT_2',p_actor,p_session,p_auth,p_request,p_environment,p_key,gen_random_uuid(),stamp,gen_random_uuid()) RETURNING * INTO r;
 INSERT INTO dispatch.linehaul_incident_case VALUES(r.handling_case_id,r.id,p_environment,policy.version,
  stamp+policy.ack_interval,stamp+policy.resolution_interval,r.origin_site_id,'NEW',1,NULL,NULL,stamp,stamp,event_id) RETURNING * INTO handling;
 INSERT INTO dispatch.linehaul_incident_case_event VALUES(event_id,handling.id,1,'REPORTED',NULL,NULL,r.reason,p_input,
  dispatch.linehaul_incident_case_json(handling),p_actor,r.origin_site_id,p_session,p_auth,p_request,p_key,r.audit_id,stamp);
 result:=dispatch.linehaul_incident_result(r,FALSE);
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,t.origin_site_id,p_key,p_session,p_auth,p_request,p_environment,'LINEHAUL_INCIDENT_REPORT',
  'LINEHAUL_INCIDENT_REPORT',hash,r.id,1,result,jsonb_build_object('command',p_input,'reportId',r.id),r.audit_id,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(r.audit_id,p_actor,t.origin_site_id,p_key,p_session,p_auth,p_request,'LINEHAUL_INCIDENT_REPORT',r.id,1,hash,stamp);
 RETURN result;
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_incident_courier_report(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_key UUID,p_request UUID,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE policy dispatch.linehaul_incident_policy;r dispatch.linehaul_incident_report;BEGIN
 PERFORM dispatch.linehaul_transport_admit(p_actor,p_session,p_auth,p_environment);
 PERFORM dispatch.linehaul_incident_validate(p_input);
 IF p_input->>'protocol'='INCIDENT_HANDLING_2' THEN
  RETURN dispatch.linehaul_incident_courier_report_v2(p_actor,p_session,p_auth,p_environment,p_key,p_request,p_input);
 END IF;
 PERFORM pg_advisory_xact_lock(730021,76);
 SELECT * INTO policy FROM dispatch.linehaul_incident_policy WHERE environment=p_environment ORDER BY version DESC LIMIT 1;
 SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE actor_id=p_actor AND environment=p_environment AND operation_key=p_key;
 IF r.handling_case_id IS NOT NULL OR(r.id IS NULL AND policy.version IS NOT NULL AND policy.state='ACTIVE' AND policy.expires_at>clock_timestamp())
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 IF r.id IS NULL AND policy.version IS NOT NULL AND policy.state='ACTIVE' AND policy.expires_at<=clock_timestamp()
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 RETURN dispatch.linehaul_incident_courier_report_v1(p_actor,p_session,p_auth,p_environment,p_key,p_request,p_input);
END $$;

-- UI hints come from the same current finite site facts; every command still re-admits.
CREATE FUNCTION dispatch.linehaul_incident_allowed_actions(p_actor UUID,p_environment TEXT,p_site UUID,p_case dispatch.linehaul_incident_case) RETURNS JSONB
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE r dispatch.linehaul_incident_report;other UUID;site UUID;can_handle BOOLEAN;result JSONB:='[]'::JSONB;BEGIN
 IF p_case.queue_site_id<>p_site OR p_case.state='RESOLVED' THEN RETURN result;END IF;
 SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE id=p_case.report_id AND environment=p_environment;
 IF r.id IS NULL OR p_site NOT IN(r.origin_site_id,r.destination_site_id) THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 other:=CASE p_site WHEN r.origin_site_id THEN r.destination_site_id ELSE r.origin_site_id END;
 FOREACH site IN ARRAY ARRAY[p_site,other] LOOP
  can_handle:=EXISTS(SELECT 1 FROM dispatch.carrier_site resource JOIN dispatch.carrier_site_version v ON v.site_id=resource.id
   WHERE resource.id=site AND resource.type IN('STATION','HUB') AND v.environment=p_environment AND v.state='ACTIVE'
    AND 'SITE_READ'=ANY(v.capabilities) AND v.effective_from<=clock_timestamp() AND(v.effective_to IS NULL OR v.effective_to>clock_timestamp())
    AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=site AND x.effective_from<=clock_timestamp()))
   AND NOT EXISTS(SELECT 1 FROM unnest(ARRAY['SITE_READ','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE'])n(permission)
    WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.site_id=site AND g.permission=n.permission
     AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()));
  IF site=p_site THEN
   IF NOT can_handle THEN RETURN result;END IF;
   IF p_case.state IN('NEW','ESCALATED') THEN result:=result||jsonb_build_array('ACKNOWLEDGE');END IF;
   IF p_case.state='ACKNOWLEDGED' THEN result:=result||jsonb_build_array('RESOLVE');END IF;
  ELSIF can_handle AND p_case.state IN('NEW','ACKNOWLEDGED') THEN result:=result||jsonb_build_array('ESCALATE');END IF;
 END LOOP;RETURN result;
END $$;
CREATE FUNCTION dispatch.linehaul_incident_case_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE c dispatch.linehaul_incident_case;r dispatch.linehaul_incident_report;e dispatch.linehaul_incident_case_event;
 receipt dispatch.station_command_receipt;items JSONB:='[]'::JSONB;seen INTEGER:=0;last_id UUID;next_id UUID;after_id UUID;
 page_size INTEGER;after_version BIGINT;last_version BIGINT;next_version BIGINT;total BIGINT;BEGIN
 PERFORM dispatch.linehaul_incident_ops_admit(p_actor,p_session,p_auth,p_environment,p_site);
 IF p_mode IS NULL OR p_mode NOT IN('INBOX','DETAIL','HISTORY','COMMAND') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_mode='COMMAND' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['key']::TEXT[]
   OR jsonb_typeof(p_input->'key') IS DISTINCT FROM 'string' OR(p_input->>'key')::UUID='00000000-0000-0000-0000-000000000000'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=(p_input->>'key')::UUID AND environment=p_environment;
  IF receipt.operation IS DISTINCT FROM 'LINEHAUL_INCIDENT_HANDLE' THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  SELECT * INTO e FROM dispatch.linehaul_incident_case_event WHERE id=(receipt.facts->>'eventId')::UUID AND case_id=receipt.target_id AND version=receipt.result_version;
  SELECT * INTO c FROM dispatch.linehaul_incident_case WHERE id=e.case_id AND environment=p_environment;
  SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE id=c.report_id AND p_site IN(origin_site_id,destination_site_id);
  IF e.id IS NULL OR r.id IS NULL OR receipt.result IS DISTINCT FROM dispatch.linehaul_incident_case_result(e,FALSE)
  THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
  PERFORM dispatch.linehaul_incident_ops_handle_admit(p_actor,p_session,p_auth,p_environment,p_site);
  IF e.action='ESCALATE' THEN PERFORM dispatch.linehaul_incident_ops_handle_admit(p_actor,p_session,p_auth,p_environment,
   CASE p_site WHEN r.origin_site_id THEN r.destination_site_id ELSE r.origin_site_id END);END IF;
  RETURN dispatch.linehaul_incident_case_result(e,TRUE);
 END IF;
 PERFORM dispatch.linehaul_incident_current_policy(p_environment);
 IF p_mode='INBOX' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[]
   OR jsonb_typeof(p_input->'after') NOT IN('string','null') OR jsonb_typeof(p_input->'limit') IS DISTINCT FROM 'number'
   OR p_input->>'limit' !~ '^[1-9][0-9]*$' OR(p_input->>'limit')::NUMERIC>50
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  after_id:=(p_input->>'after')::UUID;page_size:=(p_input->>'limit')::INTEGER;
  IF after_id='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT count(*) INTO total FROM dispatch.linehaul_incident_case x WHERE x.environment=p_environment AND x.queue_site_id=p_site;
  FOR c IN SELECT x.* FROM dispatch.linehaul_incident_case x WHERE x.environment=p_environment AND x.queue_site_id=p_site
   AND(after_id IS NULL OR x.id>after_id) ORDER BY x.id LIMIT page_size+1 LOOP
   seen:=seen+1;IF seen>page_size THEN next_id:=last_id;EXIT;END IF;
   items:=items||jsonb_build_array(jsonb_build_object('case',dispatch.linehaul_incident_case_json(c),
    'ackOverdue',c.first_acknowledged_at IS NULL AND c.ack_due_at<transaction_timestamp(),
    'resolutionOverdue',c.state<>'RESOLVED' AND c.resolution_due_at<transaction_timestamp()));last_id:=c.id;
  END LOOP;
  RETURN jsonb_build_object('schemaVersion','LINEHAUL_INCIDENT_CASE_INBOX_2','siteId',p_site,'items',items,'total',total,'nextAfter',next_id,'observedAt',transaction_timestamp());
 END IF;
 IF(p_mode='DETAIL' AND(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['reportId']::TEXT[])
  OR(p_mode='HISTORY' AND(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['afterVersion','limit','reportId']::TEXT[])
  OR jsonb_typeof(p_input->'reportId') IS DISTINCT FROM 'string' OR(p_input->>'reportId')::UUID='00000000-0000-0000-0000-000000000000'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE id=(p_input->>'reportId')::UUID AND environment=p_environment AND p_site IN(origin_site_id,destination_site_id);
 IF r.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 SELECT * INTO c FROM dispatch.linehaul_incident_case WHERE id=r.handling_case_id AND report_id=r.id AND environment=p_environment;
 IF c.id IS NULL THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 IF p_mode='DETAIL' THEN RETURN jsonb_build_object('schemaVersion','LINEHAUL_INCIDENT_CASE_DETAIL_2','case',dispatch.linehaul_incident_case_json(c),
  'observedAt',transaction_timestamp(),'ackOverdue',c.first_acknowledged_at IS NULL AND c.ack_due_at<transaction_timestamp(),
  'resolutionOverdue',c.state<>'RESOLVED' AND c.resolution_due_at<transaction_timestamp(),
  'allowedActions',dispatch.linehaul_incident_allowed_actions(p_actor,p_environment,p_site,c));END IF;
 IF jsonb_typeof(p_input->'limit') IS DISTINCT FROM 'number' OR p_input->>'limit' !~ '^[1-9][0-9]*$' OR(p_input->>'limit')::NUMERIC>50
  OR jsonb_typeof(p_input->'afterVersion') NOT IN('number','null')
  OR(p_input->'afterVersion'<>'null'::JSONB AND(p_input->>'afterVersion' !~ '^[1-9][0-9]*$' OR(p_input->>'afterVersion')::NUMERIC>9007199254740991))
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 page_size:=(p_input->>'limit')::INTEGER;after_version:=(p_input->>'afterVersion')::BIGINT;
 FOR e IN SELECT x.* FROM dispatch.linehaul_incident_case_event x WHERE x.case_id=c.id AND(after_version IS NULL OR x.version>after_version)
  ORDER BY x.version LIMIT page_size+1 LOOP
  seen:=seen+1;IF seen>page_size THEN next_version:=last_version;EXIT;END IF;
  items:=items||jsonb_build_array(dispatch.linehaul_incident_case_event_json(e));last_version:=e.version;
 END LOOP;
 RETURN jsonb_build_object('schemaVersion','LINEHAUL_INCIDENT_CASE_HISTORY_2','caseId',c.id,'reportId',r.id,'items',items,'total',c.version,'nextAfterVersion',next_version);
EXCEPTION WHEN invalid_text_representation OR numeric_value_out_of_range THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
END $$;
CREATE FUNCTION dispatch.linehaul_incident_case_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_key UUID,p_action TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE c dispatch.linehaul_incident_case;r dispatch.linehaul_incident_report;e dispatch.linehaul_incident_case_event;
 receipt dispatch.station_command_receipt;stamp TIMESTAMPTZ;hash BYTEA;request UUID;previous JSONB;result JSONB;BEGIN
 PERFORM dispatch.linehaul_incident_ops_handle_admit(p_actor,p_session,p_auth,p_environment,p_site);
 -- Keep cast-error translation in a read-only validation subtransaction.
 -- Durable rows must retain the owning top transaction ID for completion guards.
 BEGIN
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_action IS NULL OR p_action NOT IN('ACKNOWLEDGE','ESCALATE','RESOLVE')
  OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['expectedVersion','reason','reportId','requestId']::TEXT[]
  OR jsonb_typeof(p_input->'reportId') IS DISTINCT FROM 'string' OR(p_input->>'reportId')::UUID='00000000-0000-0000-0000-000000000000'
  OR jsonb_typeof(p_input->'requestId') IS DISTINCT FROM 'string' OR(p_input->>'requestId')::UUID='00000000-0000-0000-0000-000000000000'
  OR jsonb_typeof(p_input->'expectedVersion') IS DISTINCT FROM 'number' OR p_input->>'expectedVersion' !~ '^[1-9][0-9]*$'
  OR(p_input->>'expectedVersion')::NUMERIC>=9007199254740991 OR jsonb_typeof(p_input->'reason') IS DISTINCT FROM 'string'
  OR NOT dispatch.linehaul_incident_reason_valid(p_input->>'reason')
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 request:=(p_input->>'requestId')::UUID;
 EXCEPTION WHEN invalid_text_representation OR numeric_value_out_of_range THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
 END;
 hash:=sha256(convert_to(jsonb_build_array('LINEHAUL_INCIDENT_HANDLE_2',p_actor,p_environment,p_site,p_action,p_input-'requestId')::TEXT,'UTF8'));
 SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=p_key;
 IF receipt.operation_key IS NOT NULL THEN
  result:=dispatch.linehaul_incident_case_read(p_actor,p_session,p_auth,p_environment,p_site,'COMMAND',jsonb_build_object('key',p_key));
  IF receipt.input_digest IS DISTINCT FROM hash THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;RETURN result;
 END IF;
 PERFORM dispatch.linehaul_incident_current_policy(p_environment);
 SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE id=(p_input->>'reportId')::UUID AND environment=p_environment AND p_site IN(origin_site_id,destination_site_id);
 IF r.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 SELECT * INTO c FROM dispatch.linehaul_incident_case WHERE id=r.handling_case_id AND report_id=r.id AND environment=p_environment FOR UPDATE;
 IF c.id IS NULL THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 IF c.version<>(p_input->>'expectedVersion')::BIGINT THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF c.queue_site_id<>p_site THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF(p_action='ACKNOWLEDGE' AND c.state NOT IN('NEW','ESCALATED')) OR(p_action='ESCALATE' AND c.state NOT IN('NEW','ACKNOWLEDGED'))
  OR(p_action='RESOLVE' AND c.state<>'ACKNOWLEDGED') THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF p_action='ESCALATE' THEN PERFORM dispatch.linehaul_incident_ops_handle_admit(p_actor,p_session,p_auth,p_environment,
  CASE p_site WHEN r.origin_site_id THEN r.destination_site_id ELSE r.origin_site_id END);END IF;
 previous:=dispatch.linehaul_incident_case_json(c);stamp:=clock_timestamp();
 UPDATE dispatch.linehaul_incident_case SET version=version+1,updated_at=stamp,last_event_id=gen_random_uuid(),
  state=CASE p_action WHEN 'ACKNOWLEDGE' THEN 'ACKNOWLEDGED' WHEN 'ESCALATE' THEN 'ESCALATED' ELSE 'RESOLVED' END,
  queue_site_id=CASE WHEN p_action='ESCALATE' THEN CASE p_site WHEN r.origin_site_id THEN r.destination_site_id ELSE r.origin_site_id END ELSE p_site END,
  first_acknowledged_at=CASE WHEN p_action='ACKNOWLEDGE' THEN coalesce(first_acknowledged_at,stamp) ELSE first_acknowledged_at END,
  queue_acknowledged_at=CASE WHEN p_action='ESCALATE' THEN NULL WHEN p_action='ACKNOWLEDGE' THEN stamp ELSE queue_acknowledged_at END
 WHERE id=c.id RETURNING * INTO c;
 INSERT INTO dispatch.linehaul_incident_case_event VALUES(c.last_event_id,c.id,c.version,p_action,previous->>'state',(previous->>'queueSiteId')::UUID,
  p_input->>'reason',p_input,dispatch.linehaul_incident_case_json(c),p_actor,p_site,p_session,p_auth,request,p_key,gen_random_uuid(),stamp) RETURNING * INTO e;
 result:=dispatch.linehaul_incident_case_result(e,FALSE);
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,request,p_environment,'LINEHAUL_INCIDENT_HANDLE',
  'TRANSFER_INCIDENT_HANDLE',hash,c.id,c.version,result,jsonb_build_object('action',p_action,'input',p_input,'eventId',e.id,'previous',previous),e.audit_id,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(e.audit_id,p_actor,p_site,p_key,p_session,p_auth,request,'LINEHAUL_INCIDENT_HANDLE',c.id,c.version,hash,stamp);
 RETURN result;
END $$;

CREATE FUNCTION dispatch.linehaul_incident_case_complete(p_receipt dispatch.station_command_receipt) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE c dispatch.linehaul_incident_case;r dispatch.linehaul_incident_report;e dispatch.linehaul_incident_case_event;previous JSONB;BEGIN
 IF p_receipt.operation<>'LINEHAUL_INCIDENT_HANDLE' OR p_receipt.permission<>'TRANSFER_INCIDENT_HANDLE'
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_incident_ops_handle_admit(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,p_receipt.site_id);
 PERFORM dispatch.linehaul_incident_current_policy(p_receipt.environment);
 SELECT * INTO c FROM dispatch.linehaul_incident_case WHERE id=p_receipt.target_id;
 SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE id=c.report_id AND handling_case_id=c.id AND environment=c.environment;
 SELECT * INTO e FROM dispatch.linehaul_incident_case_event WHERE id=c.last_event_id AND case_id=c.id AND version=c.version;
 SELECT x.case_snapshot INTO previous FROM dispatch.linehaul_incident_case_event x WHERE x.case_id=c.id AND x.version=c.version-1;
 IF r.id IS NULL OR e.id IS NULL OR previous IS NULL OR e.action='REPORTED' OR c.environment<>p_receipt.environment
  OR p_receipt.site_id NOT IN(r.origin_site_id,r.destination_site_id) OR e.case_snapshot IS DISTINCT FROM dispatch.linehaul_incident_case_json(c)
  OR ROW(e.actor_id,e.site_id,e.operation_key,e.session_id,e.security_version,e.request_id,e.audit_id,e.occurred_at,e.version)
   IS DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.audit_id,p_receipt.created_at,p_receipt.result_version)
  OR e.from_state IS DISTINCT FROM previous->>'state' OR e.from_site_id IS DISTINCT FROM (previous->>'queueSiteId')::UUID
  OR e.from_site_id<>p_receipt.site_id OR c.updated_at<>e.occurred_at OR(e.input->>'requestId')::UUID<>p_receipt.request_id
  OR e.reason IS DISTINCT FROM e.input->>'reason' OR(e.input->>'reportId')::UUID<>r.id OR(e.input->>'expectedVersion')::BIGINT<>c.version-1
  OR p_receipt.facts IS DISTINCT FROM jsonb_build_object('action',e.action,'input',e.input,'eventId',e.id,'previous',previous)
  OR p_receipt.result IS DISTINCT FROM dispatch.linehaul_incident_case_result(e,FALSE)
  OR p_receipt.input_digest IS DISTINCT FROM sha256(convert_to(jsonb_build_array('LINEHAUL_INCIDENT_HANDLE_2',e.actor_id,c.environment,e.site_id,e.action,e.input-'requestId')::TEXT,'UTF8'))
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_incident_case x WHERE x.id=c.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_incident_case_event x WHERE x.id=e.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  OR NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit a WHERE a.id=e.audit_id AND a.xmin::TEXT=pg_current_xact_id()::TEXT
   AND ROW(a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at)
    IS NOT DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.operation,p_receipt.target_id,p_receipt.result_version,p_receipt.input_digest,p_receipt.created_at))
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF e.action='ACKNOWLEDGE' THEN
  IF e.from_state NOT IN('NEW','ESCALATED') OR c.state<>'ACKNOWLEDGED' OR c.queue_site_id<>e.site_id OR c.queue_acknowledged_at<>e.occurred_at
   OR c.first_acknowledged_at IS DISTINCT FROM coalesce((previous->>'firstAcknowledgedAt')::TIMESTAMPTZ,e.occurred_at)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 ELSIF e.action='ESCALATE' THEN
  PERFORM dispatch.linehaul_incident_ops_handle_admit(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,c.queue_site_id);
  IF e.from_state NOT IN('NEW','ACKNOWLEDGED') OR c.state<>'ESCALATED' OR c.queue_site_id=e.site_id OR c.queue_site_id NOT IN(r.origin_site_id,r.destination_site_id)
   OR c.queue_acknowledged_at IS NOT NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 ELSE
  IF e.from_state<>'ACKNOWLEDGED' OR c.state<>'RESOLVED' OR c.queue_site_id<>e.site_id
   OR c.queue_acknowledged_at IS DISTINCT FROM (previous->>'queueAcknowledgedAt')::TIMESTAMPTZ
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
END $$;
CREATE OR REPLACE FUNCTION dispatch.linehaul_incident_complete(p_receipt dispatch.station_command_receipt) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE r dispatch.linehaul_incident_report;c dispatch.linehaul_incident_case;e dispatch.linehaul_incident_case_event;
 t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;p dispatch.linehaul_incident_policy;expected JSONB;BEGIN
 SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE id=p_receipt.target_id;
 IF r.handling_case_id IS NULL THEN PERFORM dispatch.linehaul_incident_complete_v1(p_receipt);RETURN;END IF;
 PERFORM dispatch.linehaul_incident_validate(p_receipt.facts->'command');
 t:=dispatch.linehaul_incident_trip(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,r.trip_id);
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 p:=dispatch.linehaul_incident_current_policy(p_receipt.environment);
 SELECT * INTO c FROM dispatch.linehaul_incident_case WHERE id=r.handling_case_id AND report_id=r.id;
 SELECT * INTO e FROM dispatch.linehaul_incident_case_event WHERE id=c.last_event_id AND case_id=c.id;
 expected:=jsonb_build_object('protocol','INCIDENT_HANDLING_2','tripId',t.id,'expectedVersion',t.version,'assignmentId',a.id,'assignmentVersion',a.version,'type',r.kind,'reason',r.reason);
 IF p_receipt.operation<>'LINEHAUL_INCIDENT_REPORT' OR p_receipt.permission<>'LINEHAUL_INCIDENT_REPORT'
  OR r.policy_version<>'LINEHAUL_INCIDENT_REPORT_2' OR c.id IS NULL OR e.id IS NULL OR c.state<>'NEW' OR c.version<>1
  OR c.policy_version<>p.version OR c.environment<>r.environment OR c.created_at<>r.reported_at OR c.updated_at<>r.reported_at
  OR c.queue_site_id<>r.origin_site_id OR c.first_acknowledged_at IS NOT NULL OR c.queue_acknowledged_at IS NOT NULL
  OR c.ack_due_at<>r.reported_at+p.ack_interval OR c.resolution_due_at<>r.reported_at+p.resolution_interval
  OR e.action<>'REPORTED' OR e.version<>1 OR e.from_state IS NOT NULL OR e.from_site_id IS NOT NULL
  OR e.reason<>r.reason OR e.input IS DISTINCT FROM expected OR e.case_snapshot IS DISTINCT FROM dispatch.linehaul_incident_case_json(c)
  OR ROW(e.actor_id,e.site_id,e.operation_key,e.session_id,e.security_version,e.request_id,e.audit_id,e.occurred_at)
   IS DISTINCT FROM ROW(r.actor_id,r.origin_site_id,r.operation_key,r.session_id,r.security_version,r.request_id,r.audit_id,r.reported_at)
  OR t.version<>r.trip_version OR a.id<>r.assignment_id OR a.version<>r.assignment_version OR t.state='RECEIVED'
  OR r.origin_site_id<>t.origin_site_id OR r.destination_site_id<>t.destination_site_id OR r.evidence IS DISTINCT FROM dispatch.linehaul_incident_observation(t)
  OR ROW(r.actor_id,r.session_id,r.security_version,r.request_id,r.environment,r.operation_key,r.audit_id,r.reported_at)
   IS DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.environment,p_receipt.operation_key,p_receipt.audit_id,p_receipt.created_at)
  OR p_receipt.site_id<>r.origin_site_id OR p_receipt.result_version<>1 OR p_receipt.result IS DISTINCT FROM dispatch.linehaul_incident_result(r,FALSE)
  OR p_receipt.facts IS DISTINCT FROM jsonb_build_object('command',expected,'reportId',r.id)
  OR p_receipt.input_digest IS DISTINCT FROM sha256(convert_to(jsonb_build_array('LINEHAUL_INCIDENT_REPORT_2',r.actor_id,r.environment,expected)::TEXT,'UTF8'))
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_incident_report x WHERE x.id=r.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_incident_case x WHERE x.id=c.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_incident_case_event x WHERE x.id=e.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  OR NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit x WHERE x.id=r.audit_id AND x.xmin::TEXT=pg_current_xact_id()::TEXT
   AND ROW(x.actor_id,x.site_id,x.operation_key,x.session_id,x.security_version,x.request_id,x.operation,x.target_id,x.result_version,x.input_digest,x.occurred_at)
    IS NOT DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.operation,p_receipt.target_id,p_receipt.result_version,p_receipt.input_digest,p_receipt.created_at))
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
END $$;
CREATE FUNCTION dispatch.linehaul_incident_case_rows() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE e dispatch.linehaul_incident_case_event;receipt dispatch.station_command_receipt;BEGIN
 IF TG_TABLE_NAME='linehaul_incident_case_event' THEN SELECT * INTO e FROM dispatch.linehaul_incident_case_event WHERE id=NEW.id;
 ELSE SELECT * INTO e FROM dispatch.linehaul_incident_case_event WHERE id=NEW.last_event_id;END IF;
 SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=e.actor_id AND site_id=e.site_id AND operation_key=e.operation_key;
 IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF e.action='REPORTED' THEN PERFORM dispatch.linehaul_incident_complete(receipt);ELSE PERFORM dispatch.linehaul_incident_case_complete(receipt);END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER linehaul_incident_case_complete AFTER INSERT OR UPDATE ON dispatch.linehaul_incident_case
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.linehaul_incident_case_rows();
CREATE CONSTRAINT TRIGGER linehaul_incident_case_event_complete AFTER INSERT ON dispatch.linehaul_incident_case_event
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.linehaul_incident_case_rows();

CREATE OR REPLACE FUNCTION dispatch.check_station_command_completion() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;r dispatch.station_manifest_revision;items JSONB;ref JSONB;BEGIN
 IF NEW.operation='LINEHAUL_INCIDENT_HANDLE' THEN PERFORM dispatch.linehaul_incident_case_complete(NEW);RETURN NULL;END IF;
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

-- Keep all helpers private. Exactly the original three and accepted additional two entrypoints are Runtime capabilities.
DO $$ DECLARE f RECORD;BEGIN
 FOR f IN SELECT p.oid::regprocedure AS signature FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
  WHERE n.nspname='dispatch' AND(p.proname LIKE 'linehaul_incident_%' OR p.proname='configure_local_incident_policy') LOOP
  EXECUTE format('REVOKE ALL ON FUNCTION %s FROM PUBLIC,"${runtimeRole}"',f.signature);
 END LOOP;
END $$;
GRANT EXECUTE ON FUNCTION dispatch.linehaul_incident_courier_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB),
 dispatch.linehaul_incident_courier_report(UUID,UUID,BIGINT,TEXT,UUID,UUID,JSONB),
 dispatch.linehaul_incident_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB),
 dispatch.linehaul_incident_case_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB),
 dispatch.linehaul_incident_case_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,TEXT,JSONB) TO "${runtimeRole}";
