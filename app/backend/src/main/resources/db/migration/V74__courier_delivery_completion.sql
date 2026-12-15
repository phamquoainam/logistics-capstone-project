-- Canonical V74: exact approved DELIVERY_CONFIRM action and three-table Orders persistence.
-- Owner approval: PR132#issuecomment-7456650645; no new Runtime EXECUTE/role/member.
-- Frozen component bodies follow ONCE. Do not reapply them after this migration.
-- LOCAL/TEST activation remains separately controlled and defaults OFF.

-- BEGIN accepted one-action IAM component
-- Source/test only: exact DELIVERY_CONFIRM permission approved by owning Triet.
-- PR132#issuecomment-7456650645, after original release two-action fragment.
-- ONE additional finite Courier-only Site action. No new role/account/Runtime
-- EXECUTE, table access or target/window activation. Operations may not receive it.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;


DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;

ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM'));

SET LOCAL ROLE dispatch_network_writer;

ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;

ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM'));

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
   IF (p_input->>'siteId')::UUID IS NULL OR p_input->>'grantId' IS NOT NULL OR p_input->>'permission' IS NULL OR p_input->>'permission' NOT IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM')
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
  OR (action='GRANT_SITE' AND sp.purpose='COURIER' AND p_input->>'permission' NOT IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','DELIVERY_ASSIGNMENT_READ','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM')) OR(action='GRANT_SITE' AND sp.purpose='OPERATIONS' AND p_input->>'permission' IN('LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM')) THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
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
  (NEW.permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT') AND 'SITE_READ'=ANY(v.capabilities))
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

-- END accepted one-action IAM component

-- BEGIN accepted Orders metadata component
-- Owner-approved bounded three-table Orders SOURCE/TEST delta; intended V74.
-- Assembly OUTSIDE Flyway until canonical V73 and this whole increment qualify.
-- No named-target application, Runtime activation, role/member or new EXECUTE.
-- Apply only inside the existing canonical migrator's transaction/role context.
DO $$ DECLARE owner_name NAME;BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='orders';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper
   AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER')
  OR to_regprocedure('dispatch.delivery_release_courier_read(uuid,uuid,bigint,text,text,jsonb)') IS NULL
  OR NOT has_function_privilege('${runtimeRole}','dispatch.delivery_release_courier_read(uuid,uuid,bigint,text,text,jsonb)','EXECUTE')
  THEN RAISE EXCEPTION 'COURIER_COMPLETION_PREREQUISITE_UNAVAILABLE' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;

CREATE TABLE orders.delivery_pod_reservation (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid() CHECK(id<>'00000000-0000-0000-0000-000000000000'::UUID),
 server_object_id UUID NOT NULL UNIQUE DEFAULT gen_random_uuid() CHECK(server_object_id<>'00000000-0000-0000-0000-000000000000'::UUID),
 reservation_revision BIGINT NOT NULL CHECK(reservation_revision>0),
 declared_mime TEXT NOT NULL CHECK(declared_mime IN('image/jpeg','image/png')),
 declared_bytes BIGINT NOT NULL CHECK(declared_bytes BETWEEN 1 AND 5242880),
 declared_sha256 TEXT NOT NULL CHECK(declared_sha256~'^[a-f0-9]{64}$'),
 expires_at TIMESTAMPTZ NOT NULL,
 operation_id UUID NOT NULL UNIQUE DEFAULT gen_random_uuid(),
 original_key UUID NOT NULL CHECK(original_key<>'00000000-0000-0000-0000-000000000000'::UUID),
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version BETWEEN 1 AND 9007199254740991),
 request_id UUID NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 site_id UUID NOT NULL,assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL CHECK(assignment_version BETWEEN 1 AND 9007199254740991),
 parcel_id UUID NOT NULL REFERENCES orders.pilot_parcel(id),shipment_id UUID NOT NULL REFERENCES orders.pilot_shipment(id),
 release_movement_id UUID NOT NULL,custody_version BIGINT NOT NULL CHECK(custody_version>=2),
 expected_version BIGINT NOT NULL CHECK(expected_version=1),
 source_reference UUID NOT NULL REFERENCES orders.terminal_delivery_source(reference),
 restriction_source_reference UUID NOT NULL REFERENCES orders.delivery_restriction_revision(source_reference),
 restriction_revision BIGINT NOT NULL CHECK(restriction_revision>0),
 authority_fingerprint TEXT NOT NULL CHECK(authority_fingerprint~'^[a-f0-9]{64}$'),
 input_digest TEXT NOT NULL CHECK(input_digest~'^[a-f0-9]{64}$'),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 CHECK(operation_id<>original_key),
 CHECK('00000000-0000-0000-0000-000000000000'::UUID NOT IN(operation_id,actor_id,session_id,request_id,site_id,assignment_id,release_movement_id)),
 UNIQUE(actor_id,environment,original_key)
);
CREATE UNIQUE INDEX delivery_pod_reservation_revision ON orders.delivery_pod_reservation(environment,parcel_id,reservation_revision);
CREATE INDEX delivery_pod_reservation_due ON orders.delivery_pod_reservation(environment,expires_at,id);

CREATE TABLE orders.delivery_pod_evidence (
 id UUID PRIMARY KEY REFERENCES orders.delivery_pod_reservation(id),
 reservation_id UUID NOT NULL UNIQUE REFERENCES orders.delivery_pod_reservation(id) CHECK(id=reservation_id),
 server_object_id UUID NOT NULL UNIQUE,
 actual_mime TEXT NOT NULL CHECK(actual_mime IN('image/jpeg','image/png')),
 actual_bytes BIGINT NOT NULL CHECK(actual_bytes BETWEEN 1 AND 5242880),
 actual_sha256 TEXT NOT NULL CHECK(actual_sha256~'^[a-f0-9]{64}$'),
 screening_status TEXT NOT NULL CHECK(screening_status='CLEAN'),
 screened_at TIMESTAMPTZ NOT NULL,accepted_at TIMESTAMPTZ NOT NULL,retain_until TIMESTAMPTZ NOT NULL,
 operation_id UUID NOT NULL UNIQUE DEFAULT gen_random_uuid(),
 original_key UUID NOT NULL CHECK(original_key<>'00000000-0000-0000-0000-000000000000'::UUID),
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version BETWEEN 1 AND 9007199254740991),
 request_id UUID NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 site_id UUID NOT NULL,assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL CHECK(assignment_version BETWEEN 1 AND 9007199254740991),
 parcel_id UUID NOT NULL REFERENCES orders.pilot_parcel(id),shipment_id UUID NOT NULL REFERENCES orders.pilot_shipment(id),
 release_movement_id UUID NOT NULL,custody_version BIGINT NOT NULL CHECK(custody_version>=2),
 expected_version BIGINT NOT NULL CHECK(expected_version=1),
 source_reference UUID NOT NULL REFERENCES orders.terminal_delivery_source(reference),
 restriction_source_reference UUID NOT NULL REFERENCES orders.delivery_restriction_revision(source_reference),
 restriction_revision BIGINT NOT NULL CHECK(restriction_revision>0),
 authority_fingerprint TEXT NOT NULL CHECK(authority_fingerprint~'^[a-f0-9]{64}$'),
 input_digest TEXT NOT NULL CHECK(input_digest~'^[a-f0-9]{64}$'),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 CHECK(operation_id<>original_key),
 CHECK('00000000-0000-0000-0000-000000000000'::UUID NOT IN(operation_id,actor_id,session_id,request_id,site_id,assignment_id,release_movement_id)),
 UNIQUE(actor_id,environment,original_key)
,CHECK(screened_at<=accepted_at AND retain_until=accepted_at+INTERVAL '7 days')
);
CREATE INDEX delivery_pod_evidence_due ON orders.delivery_pod_evidence(environment,retain_until,id);

CREATE TABLE orders.delivery_attempt (
 id UUID PRIMARY KEY DEFAULT gen_random_uuid() CHECK(id<>'00000000-0000-0000-0000-000000000000'::UUID),
 event_id UUID NOT NULL UNIQUE DEFAULT gen_random_uuid() CHECK(event_id<>'00000000-0000-0000-0000-000000000000'::UUID),
 source_position BIGINT NOT NULL CHECK(source_position BETWEEN 1 AND 9007199254740991),
 source_schema TEXT NOT NULL CHECK(source_schema='DELIVERY_COMPLETED_1'),
 accepted_pod_id UUID NOT NULL UNIQUE REFERENCES orders.delivery_pod_evidence(id),
 result_version BIGINT NOT NULL CHECK(result_version=2),outcome TEXT NOT NULL CHECK(outcome='DELIVERED'),
 delivered_attested BOOLEAN NOT NULL CHECK(delivered_attested),
 occurred_at TIMESTAMPTZ NOT NULL,
 operation_id UUID NOT NULL UNIQUE DEFAULT gen_random_uuid(),
 original_key UUID NOT NULL CHECK(original_key<>'00000000-0000-0000-0000-000000000000'::UUID),
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version BETWEEN 1 AND 9007199254740991),
 request_id UUID NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 site_id UUID NOT NULL,assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL CHECK(assignment_version BETWEEN 1 AND 9007199254740991),
 parcel_id UUID NOT NULL REFERENCES orders.pilot_parcel(id),shipment_id UUID NOT NULL REFERENCES orders.pilot_shipment(id),
 release_movement_id UUID NOT NULL,custody_version BIGINT NOT NULL CHECK(custody_version>=2),
 expected_version BIGINT NOT NULL CHECK(expected_version=1),
 source_reference UUID NOT NULL REFERENCES orders.terminal_delivery_source(reference),
 restriction_source_reference UUID NOT NULL REFERENCES orders.delivery_restriction_revision(source_reference),
 restriction_revision BIGINT NOT NULL CHECK(restriction_revision>0),
 authority_fingerprint TEXT NOT NULL CHECK(authority_fingerprint~'^[a-f0-9]{64}$'),
 input_digest TEXT NOT NULL CHECK(input_digest~'^[a-f0-9]{64}$'),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 CHECK(operation_id<>original_key),
 CHECK('00000000-0000-0000-0000-000000000000'::UUID NOT IN(operation_id,actor_id,session_id,request_id,site_id,assignment_id,release_movement_id)),
 UNIQUE(actor_id,environment,original_key)
,UNIQUE(parcel_id),UNIQUE(id,event_id),UNIQUE(environment,source_position),
 FOREIGN KEY(parcel_id,result_version) REFERENCES orders.terminal_delivery_revision(parcel_id,revision) DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX delivery_attempt_shipment_position ON orders.delivery_attempt(environment,shipment_id,source_position);

ALTER TABLE orders.terminal_delivery_revision
 ADD COLUMN attempt_id UUID,ADD COLUMN event_id UUID,ADD COLUMN occurred_at TIMESTAMPTZ,
 DROP CONSTRAINT terminal_delivery_revision_revision_check,
 DROP CONSTRAINT terminal_delivery_revision_observation_check,
 ADD CONSTRAINT terminal_delivery_result CHECK(
  (revision=1 AND observation='NONE' AND attempt_id IS NULL AND event_id IS NULL AND occurred_at IS NULL)
  OR(revision=2 AND observation='DELIVERED' AND attempt_id IS NOT NULL AND event_id IS NOT NULL AND occurred_at IS NOT NULL)),
 ADD CONSTRAINT terminal_delivery_attempt_fk FOREIGN KEY(attempt_id,event_id) REFERENCES orders.delivery_attempt(id,event_id) MATCH FULL DEFERRABLE INITIALLY DEFERRED;

-- INVOKER only: actual caller uses the already-approved closed Courier reader.
-- No generic query, arbitrary environment/actor authority, or direct Dispatch read.
CREATE FUNCTION orders.guard_courier_delivery_metadata()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE proof JSONB;snapshot JSONB;member JSONB;baseline orders.terminal_delivery_revision;
 source orders.terminal_delivery_source;restriction orders.delivery_restriction_revision;
 reserved orders.delivery_pod_reservation;accepted orders.delivery_pod_evidence;
 payload JSONB;latest BIGINT;stamp TIMESTAMPTZ;operation TEXT;
BEGIN
 IF TG_OP<>'INSERT' OR TG_TABLE_NAME NOT IN('delivery_pod_reservation','delivery_pod_evidence','delivery_attempt') THEN
  RAISE EXCEPTION 'COURIER_COMPLETION_IMMUTABLE' USING ERRCODE='23514';END IF;
 -- Native/Network -> owning restriction -> terminal -> owning assignment prefix.
 -- The original writer acquires this prefix before entering its issued proof.
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 PERFORM pg_advisory_xact_lock_shared(730021,1);
 PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||NEW.parcel_id::TEXT,0));
 PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||NEW.parcel_id::TEXT,0));
 proof:=dispatch.delivery_release_courier_read(NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,'RELEASED',
  jsonb_build_object('assignmentId',NEW.assignment_id,'assignmentVersion',NEW.assignment_version,'parcelId',NEW.parcel_id,'shipmentId',NEW.shipment_id));
 snapshot:=proof->'snapshot';
 SELECT item INTO member FROM jsonb_array_elements(snapshot->'items')item
  WHERE item->'binding'->>'parcelId'=NEW.parcel_id::TEXT AND item->'binding'->>'shipmentId'=NEW.shipment_id::TEXT;
 IF snapshot->'reference'->>'assignmentId' IS DISTINCT FROM NEW.assignment_id::TEXT
  OR (snapshot->'reference'->>'assignmentVersion')::BIGINT IS DISTINCT FROM NEW.assignment_version
  OR snapshot->>'siteId' IS DISTINCT FROM NEW.site_id::TEXT OR snapshot->>'courierId' IS DISTINCT FROM NEW.actor_id::TEXT
  OR snapshot->>'movementId' IS DISTINCT FROM NEW.release_movement_id::TEXT
  OR (member->>'custodyVersion')::BIGINT IS DISTINCT FROM NEW.custody_version
  OR proof->>'authorityFingerprint' IS NULL OR proof->>'authorityFingerprint' !~ '^[a-f0-9]{64}$' THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 SELECT * INTO source FROM orders.terminal_delivery_source WHERE environment=NEW.environment;
 SELECT * INTO restriction FROM orders.delivery_restriction_revision WHERE parcel_id=NEW.parcel_id AND shipment_id=NEW.shipment_id ORDER BY revision DESC LIMIT 1;
 IF source.reference IS NULL OR source.revision<>1 OR source.schema_version<>'TERMINAL_DELIVERY_SOURCE_1'
  OR source.policy_reference<>'M4-CURRENT-DELIVERY-FACTS-20261206' OR source.policy_version<>'1'
  OR restriction.source_reference IS NULL OR restriction.policy_reference<>'M3-OPS09A-LOCAL-20261204' OR restriction.policy_version<>'1'
  OR restriction.restriction_disposition<>'CLEAR' OR restriction.hold_disposition<>'CLEAR'
  OR restriction.cancellation_disposition<>'CLEAR' OR restriction.return_disposition<>'CLEAR' THEN
  RAISE EXCEPTION 'COURIER_COMPLETION_SOURCE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM orders.pilot_parcel p JOIN orders.pilot_shipment s ON s.id=p.shipment_id
  WHERE p.id=NEW.parcel_id AND p.shipment_id=NEW.shipment_id AND s.booking_state='CONFIRMED' AND s.owner_type IN('PERSONAL','BUSINESS')) THEN
  RAISE EXCEPTION 'COURIER_COMPLETION_BINDING_INVALID' USING ERRCODE='23514';END IF;
 SELECT * INTO baseline FROM orders.terminal_delivery_revision WHERE parcel_id=NEW.parcel_id AND shipment_id=NEW.shipment_id ORDER BY revision DESC LIMIT 1;
 stamp:=clock_timestamp();
 IF TG_WHEN='AFTER' THEN
  IF NEW.source_reference IS DISTINCT FROM source.reference OR NEW.restriction_source_reference IS DISTINCT FROM restriction.source_reference
   OR NEW.restriction_revision IS DISTINCT FROM restriction.revision OR NEW.authority_fingerprint IS DISTINCT FROM proof->>'authorityFingerprint' THEN
   RAISE EXCEPTION 'COURIER_COMPLETION_SOURCE_STALE' USING ERRCODE='23514';END IF;
  IF TG_TABLE_NAME='delivery_attempt' THEN
   IF baseline.revision IS DISTINCT FROM 2 OR baseline.observation IS DISTINCT FROM 'DELIVERED'
    OR baseline.attempt_id IS DISTINCT FROM NEW.id OR baseline.event_id IS DISTINCT FROM NEW.event_id
    OR baseline.occurred_at IS DISTINCT FROM NEW.occurred_at THEN RAISE EXCEPTION 'COURIER_COMPLETION_ATOMIC_RESULT_REQUIRED' USING ERRCODE='23514';END IF;
  ELSE
   IF baseline.revision IS DISTINCT FROM 1 OR baseline.observation IS DISTINCT FROM 'NONE' THEN
    RAISE EXCEPTION 'COURIER_COMPLETION_STATE_CONFLICT' USING ERRCODE='23514';END IF;
   IF TG_TABLE_NAME='delivery_pod_reservation' THEN
    IF NEW.expires_at<=stamp OR NEW.reservation_revision IS DISTINCT FROM(SELECT max(r.reservation_revision) FROM orders.delivery_pod_reservation r WHERE r.environment=NEW.environment AND r.parcel_id=NEW.parcel_id) THEN
     RAISE EXCEPTION 'COURIER_COMPLETION_RESERVATION_STALE' USING ERRCODE='23514';END IF;
   ELSE
    SELECT * INTO reserved FROM orders.delivery_pod_reservation WHERE id=NEW.reservation_id;
    IF reserved.expires_at<=stamp OR reserved.reservation_revision IS DISTINCT FROM(SELECT max(r.reservation_revision) FROM orders.delivery_pod_reservation r WHERE r.environment=NEW.environment AND r.parcel_id=NEW.parcel_id) THEN
     RAISE EXCEPTION 'COURIER_COMPLETION_RESERVATION_STALE' USING ERRCODE='23514';END IF;
   END IF;
  END IF;
  RETURN NULL;
 END IF;
 IF baseline.revision IS DISTINCT FROM 1 OR baseline.observation IS DISTINCT FROM 'NONE' OR baseline.source_reference IS DISTINCT FROM source.reference THEN
  RAISE EXCEPTION 'COURIER_COMPLETION_SOURCE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 NEW.created_at:=stamp;NEW.source_reference:=source.reference;
 NEW.restriction_source_reference:=restriction.source_reference;NEW.restriction_revision:=restriction.revision;
 NEW.authority_fingerprint:=proof->>'authorityFingerprint';
 IF TG_TABLE_NAME='delivery_pod_reservation' THEN
  IF EXISTS(SELECT 1 FROM orders.delivery_pod_evidence e WHERE e.environment=NEW.environment AND e.parcel_id=NEW.parcel_id) THEN
   RAISE EXCEPTION 'COURIER_COMPLETION_STATE_CONFLICT' USING ERRCODE='23514';END IF;
  IF NEW.expires_at<=stamp OR NEW.expires_at>stamp+INTERVAL '5 minutes' THEN RAISE EXCEPTION 'POD_RESERVATION_EXPIRY_INVALID' USING ERRCODE='23514';END IF;
  SELECT coalesce(max(r.reservation_revision),0)+1 INTO NEW.reservation_revision FROM orders.delivery_pod_reservation r WHERE r.environment=NEW.environment AND r.parcel_id=NEW.parcel_id;
  operation:='RESERVE';
  payload:=jsonb_build_array(operation,NEW.actor_id,NEW.environment,NEW.assignment_id,NEW.assignment_version,NEW.parcel_id,NEW.shipment_id,NEW.expected_version,NEW.declared_mime,NEW.declared_bytes,NEW.declared_sha256);
 ELSIF TG_TABLE_NAME='delivery_pod_evidence' THEN
  SELECT * INTO reserved FROM orders.delivery_pod_reservation WHERE id=NEW.id AND id=NEW.reservation_id;
  IF reserved.id IS NULL OR (reserved.actor_id,reserved.environment,reserved.site_id,reserved.assignment_id,reserved.assignment_version,reserved.parcel_id,reserved.shipment_id,reserved.release_movement_id,reserved.custody_version)
   IS DISTINCT FROM(NEW.actor_id,NEW.environment,NEW.site_id,NEW.assignment_id,NEW.assignment_version,NEW.parcel_id,NEW.shipment_id,NEW.release_movement_id,NEW.custody_version)
   OR reserved.server_object_id IS DISTINCT FROM NEW.server_object_id OR reserved.expires_at<=stamp
   OR reserved.reservation_revision IS DISTINCT FROM(SELECT max(r.reservation_revision) FROM orders.delivery_pod_reservation r WHERE r.environment=NEW.environment AND r.parcel_id=NEW.parcel_id)
   OR (reserved.declared_mime,reserved.declared_bytes,reserved.declared_sha256) IS DISTINCT FROM(NEW.actual_mime,NEW.actual_bytes,NEW.actual_sha256)
   OR NEW.screening_status IS DISTINCT FROM 'CLEAN' OR NEW.screened_at<reserved.created_at OR NEW.screened_at>stamp THEN
   RAISE EXCEPTION 'POD_ORIGINAL_INSPECTION_REQUIRED' USING ERRCODE='23514';END IF;
  NEW.accepted_at:=stamp;NEW.retain_until:=stamp+INTERVAL '7 days';operation:='ACCEPT';
  payload:=jsonb_build_array(operation,NEW.actor_id,NEW.environment,NEW.assignment_id,NEW.assignment_version,NEW.parcel_id,NEW.shipment_id,NEW.expected_version,NEW.id,NEW.actual_mime,NEW.actual_bytes,NEW.actual_sha256);
 ELSE
  SELECT * INTO accepted FROM orders.delivery_pod_evidence WHERE id=NEW.accepted_pod_id;
  IF accepted.id IS NULL OR (accepted.actor_id,accepted.environment,accepted.site_id,accepted.assignment_id,accepted.assignment_version,accepted.parcel_id,accepted.shipment_id,accepted.release_movement_id,accepted.custody_version)
   IS DISTINCT FROM(NEW.actor_id,NEW.environment,NEW.site_id,NEW.assignment_id,NEW.assignment_version,NEW.parcel_id,NEW.shipment_id,NEW.release_movement_id,NEW.custody_version)
   OR accepted.retain_until<=stamp OR NEW.delivered_attested IS DISTINCT FROM TRUE OR NEW.result_version IS DISTINCT FROM 2 OR NEW.outcome IS DISTINCT FROM 'DELIVERED' OR NEW.source_schema IS DISTINCT FROM 'DELIVERY_COMPLETED_1' THEN
   RAISE EXCEPTION 'POD_ACCEPTED_ORIGINAL_REQUIRED' USING ERRCODE='23514';END IF;
  -- Last lock in the prefix: fixed owning position lock is retained through COMMIT.
  -- Re-read persisted max after lock; never use sequence allocation or wall time.
  PERFORM pg_advisory_xact_lock(hashtextextended('orders.delivery-completed-position/v1:'||NEW.environment,0));
  SELECT coalesce(max(a.source_position),0)+1 INTO NEW.source_position FROM orders.delivery_attempt a WHERE a.environment=NEW.environment;
  NEW.occurred_at:=stamp;operation:='COMPLETE';
  payload:=jsonb_build_array(operation,NEW.actor_id,NEW.environment,NEW.assignment_id,NEW.assignment_version,NEW.parcel_id,NEW.shipment_id,NEW.expected_version,NEW.accepted_pod_id,NEW.delivered_attested);
 END IF;
 NEW.input_digest:=encode(sha256(convert_to(payload::TEXT,'UTF8')),'hex');
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION orders.guard_courier_delivery_metadata() FROM PUBLIC,"${runtimeRole}";

CREATE TRIGGER delivery_pod_reservation_guard BEFORE INSERT OR UPDATE OR DELETE ON orders.delivery_pod_reservation FOR EACH ROW EXECUTE FUNCTION orders.guard_courier_delivery_metadata();
CREATE TRIGGER delivery_pod_evidence_guard BEFORE INSERT OR UPDATE OR DELETE ON orders.delivery_pod_evidence FOR EACH ROW EXECUTE FUNCTION orders.guard_courier_delivery_metadata();
CREATE TRIGGER delivery_attempt_guard BEFORE INSERT OR UPDATE OR DELETE ON orders.delivery_attempt FOR EACH ROW EXECUTE FUNCTION orders.guard_courier_delivery_metadata();
CREATE CONSTRAINT TRIGGER delivery_pod_reservation_commit AFTER INSERT ON orders.delivery_pod_reservation DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION orders.guard_courier_delivery_metadata();
CREATE CONSTRAINT TRIGGER delivery_pod_evidence_commit AFTER INSERT ON orders.delivery_pod_evidence DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION orders.guard_courier_delivery_metadata();
CREATE CONSTRAINT TRIGGER delivery_attempt_commit AFTER INSERT ON orders.delivery_attempt DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION orders.guard_courier_delivery_metadata();

CREATE OR REPLACE FUNCTION orders.guard_terminal_delivery_revision()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE s orders.pilot_shipment; fresh_receipt BOOLEAN;
BEGIN
 IF TG_OP='INSERT' AND NEW.observation='DELIVERED' THEN
  PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||NEW.parcel_id::TEXT,0));
  IF NEW.revision IS DISTINCT FROM 2 OR NOT EXISTS(
   SELECT 1 FROM orders.delivery_attempt a JOIN orders.terminal_delivery_revision baseline
    ON baseline.parcel_id=a.parcel_id AND baseline.shipment_id=a.shipment_id AND baseline.revision=1 AND baseline.observation='NONE'
   WHERE a.id=NEW.attempt_id AND a.event_id=NEW.event_id AND a.parcel_id=NEW.parcel_id AND a.shipment_id=NEW.shipment_id
    AND a.source_reference=NEW.source_reference AND baseline.source_reference=NEW.source_reference
    AND baseline.booking_operation_key=NEW.booking_operation_key AND a.result_version=NEW.revision
    AND a.outcome='DELIVERED' AND a.occurred_at=NEW.occurred_at
    AND a.xmin=pg_current_xact_id()::XID) THEN
   RAISE EXCEPTION 'COURIER_COMPLETION_ATOMIC_RESULT_REQUIRED' USING ERRCODE='23514';END IF;
  NEW.created_at:=clock_timestamp();
  RETURN NEW;
 END IF;
 IF TG_OP<>'INSERT' THEN
  RAISE EXCEPTION 'CURRENT_DELIVERY_REVISION_IMMUTABLE' USING ERRCODE='23514';
 END IF;
 PERFORM pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended('orders.terminal_delivery_revision/v1:'||NEW.parcel_id::text,0));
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
-- CREATE OR REPLACE preserves the exact existing terminal function OID/owner/ACL.
REVOKE ALL ON orders.delivery_pod_reservation,orders.delivery_pod_evidence,orders.delivery_attempt FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON orders.delivery_pod_reservation,orders.delivery_pod_evidence,orders.delivery_attempt TO "${runtimeRole}";
-- No existing table ACL, Runtime EXECUTE, owner, role or membership is changed.

-- END accepted Orders metadata component
