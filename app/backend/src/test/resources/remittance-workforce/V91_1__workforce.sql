-- BC-074 isolated TEST only, one transaction. Not a default Flyway migration.
DO $baseline$
BEGIN
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM platform.flyway_schema_history WHERE version='91' AND success)
       OR EXISTS (SELECT FROM platform.flyway_schema_history WHERE installed_rank >
          (SELECT max(installed_rank) FROM platform.flyway_schema_history WHERE version='91' AND success))
       OR current_user !~ '^owner_[a-f0-9]{32}$'
       OR current_user IS DISTINCT FROM (SELECT pg_get_userbyid(datdba)
            FROM pg_catalog.pg_database WHERE datname=current_database())
       OR (SELECT count(*) FROM pg_catalog.pg_constraint c
           WHERE (c.conrelid,c.conname) IN (
              ('dispatch.operational_site_assignment'::regclass,'operational_site_assignment_permission_check'),
              ('dispatch.workforce_assignment_receipt'::regclass,'workforce_assignment_receipt_permission_check'))
           AND pg_get_constraintdef(c.oid) LIKE '%COD_COLLECTION_CONFIRM%'
           AND pg_get_constraintdef(c.oid) NOT LIKE '%DELIVERY_FAILURE_CONFIRM%'
           AND strpos(pg_get_constraintdef(c.oid), '''PICKUP_TEAM_READ''') > 0) <> 2
    THEN RAISE EXCEPTION 'BC074_TEST_V91_REQUIRED' USING ERRCODE='42501'; END IF;
END $baseline$;
SET LOCAL ROLE identity_staff_writer;
DO $bound$
BEGIN
    IF identity.local_staff_environment_matches('TEST') IS NOT TRUE
    THEN RAISE EXCEPTION 'BC074_TEST_BINDING_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner)
        FROM pg_catalog.pg_namespace WHERE nspname='identity'));
END $bound$;
DO $owners$
DECLARE target record;
BEGIN
    FOR target IN SELECT * FROM (VALUES
        ('identity', 'identity_staff_writer'),
        ('dispatch', 'dispatch_network_writer')
    ) AS expected(schema_name, writer) LOOP
        IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname=target.writer
            AND NOT rolcanlogin AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb
            AND NOT rolreplication AND NOT rolbypassrls)
            OR pg_has_role('${runtimeRole}',target.writer,'MEMBER')
            OR has_schema_privilege(target.writer,target.schema_name,'CREATE')
            OR has_schema_privilege('${runtimeRole}',target.schema_name,'CREATE')
        THEN RAISE EXCEPTION 'COD_DDL_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
    END LOOP;
END $owners$;
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;


DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;

ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM','PICKUP_TEAM_READ','COD_COLLECTION_READ','COD_COLLECTION_CONFIRM','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE','COD_CASHIER_ASSIGN'));

SET LOCAL ROLE dispatch_network_writer;

ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;

ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM','PICKUP_TEAM_READ','COD_COLLECTION_READ','COD_COLLECTION_CONFIRM','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE','COD_CASHIER_ASSIGN'));

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity'));END $$;

GRANT CREATE ON SCHEMA identity TO identity_staff_writer;

SET LOCAL ROLE identity_staff_writer;

ALTER TABLE identity.workforce_scope_intent
 DROP CONSTRAINT workforce_scope_intent_purpose_check,
 ADD CONSTRAINT workforce_scope_intent_purpose_check CHECK (
    purpose IN('OPERATIONS','COURIER') OR (purpose='FINANCE' AND
      (payload->>'operation'='REVOKE_SITE' OR (payload->>'operation'='GRANT_SITE'
       AND payload->>'permission' IN('COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE'))) IS TRUE));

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
   IF (p_input->>'siteId')::UUID IS NULL OR p_input->>'grantId' IS NOT NULL OR p_input->>'permission' IS NULL OR p_input->>'permission' NOT IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM','PICKUP_TEAM_READ','COD_COLLECTION_READ','COD_COLLECTION_CONFIRM','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE','COD_CASHIER_ASSIGN')
    OR (p_input->>'permission' IN('COD_COLLECTION_READ','COD_COLLECTION_CONFIRM','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE','COD_CASHIER_ASSIGN') AND
        (NOT isfinite((p_input->>'effectiveFrom')::TIMESTAMPTZ) OR NOT isfinite((p_input->>'effectiveTo')::TIMESTAMPTZ)))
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
  IF action='GRANT_SITE' AND p_input->>'permission' IN('PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM','PICKUP_TEAM_READ','COD_COLLECTION_READ','COD_COLLECTION_CONFIRM','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE','COD_CASHIER_ASSIGN')
     AND intent.purpose IS DISTINCT FROM (CASE WHEN p_input->>'permission' IN('PICKUP_TASK_READ','PICKUP_CONFIRM','PICKUP_TEAM_READ','COD_COLLECTION_READ','COD_COLLECTION_CONFIRM','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT')
                                              THEN 'COURIER' WHEN p_input->>'permission' IN('COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE') THEN 'FINANCE' ELSE 'OPERATIONS' END)
  THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514'; END IF;
  RETURN jsonb_build_object('receipt',jsonb_build_object('operationId',p_key,'targetId',target,'operation',action,'committedVersion',receipt.result_version,'outcome','COMMITTED','replayed',TRUE),'assignmentId',receipt.resource_id,'purpose',intent.purpose);
 END IF;
 SELECT * INTO a FROM identity.user_account WHERE id=target FOR UPDATE;SELECT * INTO sp FROM identity.local_staff_principal WHERE account_id=target;
 IF sp.account_id IS NULL OR sp.purpose NOT IN('OPERATIONS','COURIER','FINANCE') OR sp.environment<>p_environment THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF action='GRANT_SITE' AND (
    ((p_input->>'permission' IN('COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE')) IS DISTINCT FROM (sp.purpose='FINANCE'))
    OR (p_input->>'permission' IN('COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE','COD_CASHIER_ASSIGN') AND p_environment IS DISTINCT FROM 'TEST'))
 THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
 IF action='GRANT_SITE' AND a.auth_version<>expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF sp.state<>'ACTIVE' OR a.status NOT IN('ACTIVE','DISABLED') OR (action='GRANT_SITE' AND a.status<>'ACTIVE') OR NOT identity.workforce_credential_version_bound(target)
  OR (action='GRANT_SITE' AND sp.purpose='COURIER' AND p_input->>'permission' NOT IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','DELIVERY_ASSIGNMENT_READ','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','PICKUP_TASK_READ','PICKUP_CONFIRM','PICKUP_TEAM_READ','COD_COLLECTION_READ','COD_COLLECTION_CONFIRM','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT')) OR(action='GRANT_SITE' AND sp.purpose='OPERATIONS' AND p_input->>'permission' IN('LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','PICKUP_TASK_READ','PICKUP_CONFIRM','PICKUP_TEAM_READ','COD_COLLECTION_READ','COD_COLLECTION_CONFIRM','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT')) THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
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
 IF p_permission IN('COD_COLLECTION_READ','COD_COLLECTION_CONFIRM','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE','COD_CASHIER_ASSIGN') AND (p_from IS NULL OR p_to IS NULL OR
      NOT isfinite(p_from) OR NOT isfinite(p_to) OR p_from>=p_to)
 THEN RAISE EXCEPTION 'FINITE_COD_GRANT_REQUIRED' USING ERRCODE='23514'; END IF;
 PERFORM pg_advisory_xact_lock(730021,1);stamp:=clock_timestamp();env:=CASE WHEN identity.local_staff_environment_matches('LOCAL') THEN 'LOCAL' WHEN identity.local_staff_environment_matches('TEST') THEN 'TEST' END;
 IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site WHERE id=p_site) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF env IS NULL OR (p_permission='PICKUP_TEAM_READ' AND env<>'TEST') OR EXISTS(SELECT 1 FROM dispatch.operational_site_assignment WHERE account_id=p_target AND site_id=p_site AND permission=p_permission AND state='ACTIVE')
  OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version version WHERE version.site_id=p_site AND version.environment=env AND version.state='ACTIVE' AND (
  (p_permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE') AND 'SITE_READ'=ANY(version.capabilities))
  OR(p_permission IN('COD_COLLECTION_READ','COD_COLLECTION_CONFIRM','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE','COD_CASHIER_ASSIGN')
    AND 'SITE_READ'=ANY(version.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(version.capabilities)
    AND EXISTS(SELECT FROM dispatch.carrier_site resource WHERE resource.id=p_site AND resource.type='STATION'))
  OR(p_permission IN('PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM','PICKUP_TEAM_READ') AND 'SITE_READ'=ANY(version.capabilities)
    AND EXISTS(SELECT FROM dispatch.carrier_site resource WHERE resource.id=p_site AND resource.type='STATION'))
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
  IF NEW.permission IN('PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM','PICKUP_TEAM_READ','COD_COLLECTION_READ','COD_COLLECTION_CONFIRM','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE','COD_CASHIER_ASSIGN') THEN RAISE EXCEPTION 'WORKFORCE_INTENT_REQUIRED' USING ERRCODE='42501'; END IF;
  PERFORM identity.lock_local_operations_staff_subject(NEW.account_id,TG_OP='INSERT');
 END IF;PERFORM pg_advisory_xact_lock(730021,1);
 IF TG_OP='INSERT' THEN
  IF NEW.permission IN('COD_COLLECTION_READ','COD_COLLECTION_CONFIRM','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE','COD_CASHIER_ASSIGN') AND (NEW.effective_from IS NULL OR NEW.effective_to IS NULL OR
       NOT isfinite(NEW.effective_from) OR NOT isfinite(NEW.effective_to) OR NEW.effective_from>=NEW.effective_to)
  THEN RAISE EXCEPTION 'FINITE_COD_GRANT_REQUIRED' USING ERRCODE='23514'; END IF;
  IF NEW.permission IN('PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM','PICKUP_TEAM_READ') AND (NOT isfinite(NEW.effective_from) OR NOT isfinite(NEW.effective_to))
  THEN RAISE EXCEPTION 'FINITE_PICKUP_GRANT_REQUIRED' USING ERRCODE='23514'; END IF;
  IF NEW.state<>'ACTIVE' OR NEW.version<>1 OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version v WHERE v.site_id=NEW.site_id AND v.state='ACTIVE' AND (
  (NEW.permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE') AND 'SITE_READ'=ANY(v.capabilities))
  OR(NEW.permission IN('COD_COLLECTION_READ','COD_COLLECTION_CONFIRM','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE','COD_CASHIER_ASSIGN')
    AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
    AND EXISTS(SELECT FROM dispatch.carrier_site resource WHERE resource.id=NEW.site_id AND resource.type='STATION'))
  OR(NEW.permission IN('PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM','PICKUP_TEAM_READ') AND 'SITE_READ'=ANY(v.capabilities)
    AND EXISTS(SELECT FROM dispatch.carrier_site resource WHERE resource.id=NEW.site_id AND resource.type='STATION'))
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

DO $closure$
BEGIN
    IF has_schema_privilege('identity_staff_writer','identity','CREATE')
        OR has_schema_privilege('dispatch_network_writer','dispatch','CREATE')
        OR has_schema_privilege('${runtimeRole}','identity','CREATE')
        OR has_schema_privilege('${runtimeRole}','dispatch','CREATE')
    THEN RAISE EXCEPTION 'COD_DDL_ACL_MISMATCH' USING ERRCODE='42501'; END IF;
END $closure$;
