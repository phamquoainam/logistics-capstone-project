-- ADR-0026 / M0-v1 LOCAL/TEST. Explicit network write, no existing READ grant changes.
-- V51 remains Nam Pricing; V52 Courier and V53 Workforce are preserved.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
GRANT CREATE ON SCHEMA identity TO identity_admin_writer;
-- Forward copy of V39__isolated_admin_onboarding.sql: identity.guard_local_admin_grant; only accepted explicit permission delta.
CREATE OR REPLACE FUNCTION identity.guard_local_admin_grant() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE target UUID;
BEGIN
 target:=CASE WHEN TG_OP='DELETE' THEN OLD.account_id ELSE NEW.account_id END;
 IF identity.local_admin_registered(target) OR (TG_OP='UPDATE' AND identity.local_admin_registered(OLD.account_id)) THEN
  IF current_user<>'identity_admin_writer' THEN RAISE EXCEPTION 'AON_GRANT_WRITE_DENIED' USING ERRCODE='42501';END IF;
  IF TG_OP<>'DELETE' AND (NEW.account_id<>target OR NEW.scope_type<>'IDENTITY' OR NEW.role_code NOT IN
   ('ADMIN_DASHBOARD_READ','ADMIN_MERCHANT_READ','ADMIN_NETWORK_READ','ADMIN_SHIPMENT_READ','ADMIN_FINANCE_READ','ADMIN_TECHNICAL_READ','ADMIN_NETWORK_WRITE')) THEN
   RAISE EXCEPTION 'AON_GRANT_INVALID' USING ERRCODE='42501';END IF;
 END IF;
 IF TG_OP='DELETE' THEN RETURN OLD;END IF;RETURN NEW;
END $$;

-- Forward copy of V41__admin_governance_proof_bridge.sql: identity.guard_governance_proof_rows; only accepted explicit permission delta.
CREATE OR REPLACE FUNCTION identity.guard_governance_proof_rows() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE p identity.customer_proof; s identity.admin_governance_reauthentication; r identity.governance_proof_receipt; stamp TIMESTAMPTZ:=clock_timestamp();
BEGIN
 IF TG_OP IN ('DELETE','TRUNCATE') THEN RAISE EXCEPTION 'GOVERNANCE_PROOF_IMMUTABLE' USING ERRCODE='23514';END IF;
 IF NOT identity.local_admin_environment_matches('LOCAL') AND NOT identity.local_admin_environment_matches('TEST') THEN RAISE EXCEPTION 'GOVERNANCE_PHYSICAL_ENVIRONMENT_DENIED' USING ERRCODE='42501';END IF;
 IF TG_TABLE_NAME='admin_governance_reauthentication' THEN
  IF TG_OP='UPDATE' AND (to_jsonb(NEW)-ARRAY['consumed_at','consumed_request_id']<>to_jsonb(OLD)-ARRAY['consumed_at','consumed_request_id']
    OR OLD.consumed_at IS NOT NULL OR NEW.consumed_at IS NULL OR NEW.consumed_request_id IS NULL) THEN
   RAISE EXCEPTION 'GOVERNANCE_PROOF_IMMUTABLE' USING ERRCODE='23514';END IF;
  IF NOT identity.local_admin_eligible(NEW.account_id,NEW.realm_id)
   OR EXISTS(SELECT 1 FROM identity.customer_identifier WHERE account_id=NEW.account_id)
   OR identity.support_staff_registered(NEW.account_id)
   OR NOT EXISTS(SELECT 1 FROM identity.account_grant WHERE account_id=NEW.account_id AND role_code='ADMIN_DASHBOARD_READ' AND scope_type='IDENTITY' AND scope_id=NEW.realm_id)
   OR NOT EXISTS(SELECT 1 FROM identity.account_grant WHERE account_id=NEW.account_id AND role_code='ADMIN_MERCHANT_READ' AND scope_type='IDENTITY' AND scope_id=NEW.realm_id)
   OR EXISTS(SELECT 1 FROM identity.account_grant WHERE account_id=NEW.account_id AND (role_code NOT IN ('ADMIN_DASHBOARD_READ','ADMIN_MERCHANT_READ','ADMIN_NETWORK_READ','ADMIN_SHIPMENT_READ','ADMIN_FINANCE_READ','ADMIN_TECHNICAL_READ','ADMIN_NETWORK_WRITE') OR scope_type<>'IDENTITY' OR scope_id<>NEW.realm_id))
   OR NOT EXISTS(SELECT 1 FROM identity.auth_session a JOIN identity.user_account u ON u.id=a.account_id
    WHERE a.id=NEW.session_id AND a.account_id=NEW.account_id AND a.audience='SYSTEM' AND a.revoked_at IS NULL
     AND a.auth_version=NEW.auth_version AND u.auth_version=a.auth_version AND u.status='ACTIVE' AND u.email_verified
     AND a.created_at<=NEW.created_at AND a.absolute_expires_at>stamp AND a.idle_expires_at>stamp)
   OR NEW.created_at>stamp OR NEW.expires_at<=stamp THEN RAISE EXCEPTION 'GOVERNANCE_PROOF_ADMISSION_DENIED' USING ERRCODE='42501';END IF;
 ELSIF TG_TABLE_NAME='business_contact_attestation' THEN
  IF TG_OP='UPDATE' AND (to_jsonb(NEW)-ARRAY['used_revision','used_at','revoked_at']<>to_jsonb(OLD)-ARRAY['used_revision','used_at','revoked_at']
    OR OLD.revoked_at IS NOT NULL OR (OLD.used_at IS NOT NULL AND (NEW.used_at IS DISTINCT FROM OLD.used_at OR NEW.used_revision IS DISTINCT FROM OLD.used_revision))
    OR (NEW.used_at IS NOT NULL AND OLD.used_at IS NULL AND NEW.used_at>=NEW.expires_at)) THEN
   RAISE EXCEPTION 'BUSINESS_CONTACT_ATTESTATION_IMMUTABLE' USING ERRCODE='23514';END IF;
  SELECT * INTO p FROM identity.customer_proof WHERE id=NEW.proof_id;
  IF NOT FOUND OR p.purpose<>'BUSINESS_CONTACT' OR p.subject_id<>NEW.account_id OR p.consumed_at IS NULL OR p.revoked_at IS NOT NULL
   OR NEW.verified_at<>p.consumed_at OR NEW.expires_at<>p.expires_at
   OR NOT EXISTS(SELECT 1 FROM identity.governance_proof_receipt WHERE actor_id=NEW.account_id AND operation='REQUEST_BUSINESS_CONTACT'
     AND customer_proof_id=p.id AND target_id=NEW.application_binding AND customer_session_id=p.bound_session_id AND auth_version=p.bound_auth_version)
   THEN RAISE EXCEPTION 'BUSINESS_CONTACT_PROOF_BINDING_DENIED' USING ERRCODE='42501';END IF;
  -- Historical verified facts remain readable after TTL. A new use still requires live current security/session.
  IF TG_OP='INSERT' OR (OLD.used_at IS NULL AND NEW.used_at IS NOT NULL) THEN
   IF stamp>=NEW.expires_at OR NOT EXISTS(SELECT 1 FROM identity.customer_auth_session c JOIN identity.user_account u ON u.id=c.account_id
     JOIN identity.customer_identifier i ON i.account_id=u.id AND i.status='ACTIVE' AND i.exact_email=u.email COLLATE "C"
     WHERE c.id=p.bound_session_id AND c.account_id=NEW.account_id AND c.auth_version=p.bound_auth_version AND c.auth_version=u.auth_version
      AND c.revoked_at IS NULL AND c.absolute_expires_at>stamp AND c.idle_expires_at>stamp AND u.status='ACTIVE' AND u.email_verified)
    THEN RAISE EXCEPTION 'BUSINESS_CONTACT_ADMISSION_DENIED' USING ERRCODE='42501';END IF;
  END IF;
 ELSE
  IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'GOVERNANCE_RECEIPT_IMMUTABLE' USING ERRCODE='23514';END IF;
  IF NEW.operation='REQUEST_ADMIN_STEPUP' THEN
   SELECT * INTO s FROM identity.admin_governance_reauthentication WHERE id=NEW.system_proof_id;
   IF NOT FOUND OR s.account_id<>NEW.actor_id OR s.session_id<>NEW.system_session_id OR s.auth_version<>NEW.auth_version OR s.target_id<>NEW.target_id
    THEN RAISE EXCEPTION 'GOVERNANCE_RECEIPT_BINDING_DENIED' USING ERRCODE='23514';END IF;
  ELSE
   SELECT * INTO p FROM identity.customer_proof WHERE id=NEW.customer_proof_id;
   IF NOT FOUND OR p.purpose<>'BUSINESS_CONTACT' OR p.subject_id<>NEW.actor_id OR p.bound_session_id<>NEW.customer_session_id OR p.bound_auth_version<>NEW.auth_version
    THEN RAISE EXCEPTION 'GOVERNANCE_RECEIPT_BINDING_DENIED' USING ERRCODE='23514';END IF;
   IF NEW.operation='CONFIRM_BUSINESS_CONTACT' AND NOT EXISTS(SELECT 1 FROM identity.business_contact_attestation a
     WHERE a.id=NEW.attestation_id AND a.proof_id=p.id AND a.account_id=NEW.actor_id AND a.application_binding=NEW.target_id)
    THEN RAISE EXCEPTION 'GOVERNANCE_RECEIPT_ATTESTATION_DENIED' USING ERRCODE='23514';END IF;
  END IF;
 END IF;
 RETURN NEW;
END $$;

SET LOCAL ROLE identity_admin_writer;
-- Forward copy of V39__isolated_admin_onboarding.sql: identity.check_local_admin_evidence; only accepted explicit permission delta.
CREATE OR REPLACE FUNCTION identity.check_local_admin_evidence() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE target UUID; p identity.local_admin_principal; a identity.user_account; r identity.local_admin_operator_receipt; e identity.local_admin_environment;
BEGIN
 IF TG_TABLE_NAME='local_admin_environment' THEN
  SELECT * INTO e FROM identity.local_admin_environment WHERE singleton;
  IF NOT EXISTS(SELECT 1 FROM identity.local_admin_operator_receipt x JOIN identity.audit_entry u ON u.id=x.audit_id
   WHERE x.request_id=e.bound_request_id AND x.operation='ENV_BIND' AND x.deployment_id=e.deployment_id AND x.realm_id=e.realm_id
    AND x.created_at=e.bound_at AND u.event_type='ADMIN_ENVIRONMENT_BOUND' AND u.source='LOCAL_ADMIN_OPERATOR') THEN
   RAISE EXCEPTION 'AON_ENVIRONMENT_EVIDENCE_REQUIRED' USING ERRCODE='23514';END IF;
  RETURN NULL;
 END IF;
 -- PL/pgSQL resolves record fields while preparing an expression; CASE is not
 -- sufficient when the trigger tables have different record shapes.
 IF TG_TABLE_NAME='user_account' THEN
  target:=NEW.id;
 ELSIF TG_OP='DELETE' THEN
  target:=OLD.account_id;
 ELSE
  target:=NEW.account_id;
 END IF;
 SELECT * INTO p FROM identity.local_admin_principal WHERE account_id=target;
 IF NOT FOUND THEN RETURN NULL;END IF;
 SELECT * INTO a FROM identity.user_account WHERE id=target;
 SELECT * INTO r FROM identity.local_admin_operator_receipt WHERE request_id=p.provision_request_id;
 IF r.account_id IS DISTINCT FROM target OR r.operation<>'PROVISION' OR r.realm_id<>p.realm_id OR r.created_at<>p.created_at
  OR a.created_at<>p.created_at OR a.email COLLATE "C"<>p.exact_email OR a.version<>p.version OR a.auth_version<>p.version
  OR EXISTS(SELECT 1 FROM identity.realm WHERE bootstrap_account_id=target)
  OR EXISTS(SELECT 1 FROM identity.customer_identifier WHERE account_id=target)
  OR EXISTS(SELECT 1 FROM identity.local_staff_principal WHERE account_id=target)
  OR EXISTS(SELECT 1 FROM merchant.membership WHERE account_id=target) THEN
  RAISE EXCEPTION 'AON_PRINCIPAL_EVIDENCE_REQUIRED' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM identity.audit_entry u WHERE u.id=r.audit_id AND u.target_id=target AND u.source='LOCAL_ADMIN_OPERATOR') THEN
  RAISE EXCEPTION 'AON_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
 SELECT * INTO r FROM identity.local_admin_operator_receipt x WHERE x.request_id=p.last_request_id;
 IF NOT FOUND OR r.account_id IS DISTINCT FROM target OR r.realm_id<>p.realm_id OR NOT EXISTS(
  SELECT 1 FROM identity.audit_entry u WHERE u.id=r.audit_id AND u.target_id=target AND u.source='LOCAL_ADMIN_OPERATOR'
   AND u.request_id=r.request_id::text AND u.occurred_at=r.created_at)
  OR (p.state='PENDING' AND (r.operation NOT IN ('PROVISION','RESEND') OR r.committed_version<>p.version))
  OR (p.state='REVOKED' AND (r.operation NOT IN ('CANCEL','REVOKE') OR r.committed_version<>p.version))
  OR (p.state='ACTIVE' AND NOT ((r.operation='SET_PERMISSIONS' AND r.committed_version=p.version)
    OR (r.operation IN ('PROVISION','RESEND') AND r.committed_version+1=p.version))) THEN
  RAISE EXCEPTION 'AON_CURRENT_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 IF p.state='REVOKED' THEN
  IF a.status<>'DISABLED' OR EXISTS(SELECT 1 FROM identity.account_grant WHERE account_id=target) THEN
   RAISE EXCEPTION 'AON_REVOKE_INCOMPLETE' USING ERRCODE='23514';END IF;
 ELSE
  IF NOT EXISTS(SELECT 1 FROM identity.account_grant WHERE account_id=target AND role_code='ADMIN_DASHBOARD_READ' AND scope_type='IDENTITY' AND scope_id=p.realm_id)
   OR EXISTS(SELECT 1 FROM identity.account_grant WHERE account_id=target AND (scope_type<>'IDENTITY' OR scope_id<>p.realm_id OR role_code NOT IN
    ('ADMIN_DASHBOARD_READ','ADMIN_MERCHANT_READ','ADMIN_NETWORK_READ','ADMIN_SHIPMENT_READ','ADMIN_FINANCE_READ','ADMIN_TECHNICAL_READ','ADMIN_NETWORK_WRITE'))) THEN
   RAISE EXCEPTION 'AON_EXACT_READ_SET_REQUIRED' USING ERRCODE='23514';END IF;
  IF p.state='PENDING' THEN
   SELECT * INTO r FROM identity.local_admin_operator_receipt WHERE request_id=p.last_request_id;
   IF a.status<>'PENDING_ACTIVATION' OR r.operation NOT IN ('PROVISION','RESEND') OR NOT EXISTS(
    SELECT 1 FROM identity.action_proof f JOIN identity.invitation_outbox o ON o.proof_id=f.id
    WHERE f.id=r.proof_id AND f.account_id=target AND f.purpose='INVITATION' AND f.consumed_at IS NULL AND f.revoked_at IS NULL
     AND f.created_at=r.created_at AND f.expires_at=f.created_at+INTERVAL '24 hours' AND o.id=r.message_id
     AND o.realm_id=p.realm_id AND o.destination COLLATE "C"=p.exact_email AND o.format_version=1) THEN
    RAISE EXCEPTION 'AON_SEALED_INVITATION_REQUIRED' USING ERRCODE='23514';END IF;
  ELSIF p.state='ACTIVE' THEN
   IF a.status<>'ACTIVE' OR NOT a.email_verified OR a.password_hash IS NULL OR NOT EXISTS(
    SELECT 1 FROM identity.command_receipt c JOIN identity.action_proof f ON f.id=c.proof_id
    JOIN identity.audit_entry u ON u.target_id=target AND u.request_id IS NOT NULL
    WHERE c.binding_kind='PROOF' AND c.operation='acceptIdentityInvitation' AND c.target_id=target
     AND f.purpose='INVITATION' AND f.consumed_at IS NOT NULL AND f.revoked_at IS NULL
     AND u.event_type='ADMIN_INVITATION_ACCEPTED' AND u.source='IDENTITY_ADMIN') THEN
    RAISE EXCEPTION 'AON_VERIFICATION_EVIDENCE_REQUIRED' USING ERRCODE='23514';END IF;
  END IF;
 END IF;
 RETURN NULL;
END $$;

-- Forward copy of V39__isolated_admin_onboarding.sql: identity.provision_local_admin; only accepted explicit permission delta.
CREATE OR REPLACE FUNCTION identity.provision_local_admin(p_request UUID,p_realm UUID,p_display_name TEXT,p_email TEXT,p_permissions TEXT[],p_reason TEXT)
RETURNS TABLE(account_id UUID,proof_id UUID,message_id UUID,created_at TIMESTAMPTZ,expires_at TIMESTAMPTZ,replayed BOOLEAN,current_principal_state TEXT)
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE e identity.local_admin_environment; realm_row identity.realm; prior identity.local_admin_operator_receipt; h BYTEA; selected TEXT[]; target UUID;proof UUID;message UUID;a UUID:=gen_random_uuid();stamp TIMESTAMPTZ:=CURRENT_TIMESTAMP;original BIGINT;op TEXT;event TEXT;outcome TEXT;subject identity.local_admin_principal;
BEGIN

 IF p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000' OR p_reason IS NULL OR length(p_reason) NOT BETWEEN 10 AND 500 THEN RAISE EXCEPTION 'AON_INPUT_INVALID' USING ERRCODE='22023';END IF;
 IF NOT pg_has_role(session_user,'elogistics_local_admin_operator','MEMBER') OR EXISTS(SELECT 1 FROM pg_roles WHERE rolname=session_user AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolbypassrls)) THEN RAISE EXCEPTION 'AON_OPERATOR_DENIED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(5279420865908921433);PERFORM pg_advisory_xact_lock(hashtextextended(p_request::text,39));
 SELECT * INTO e FROM identity.local_admin_environment WHERE singleton;
 IF NOT FOUND OR NOT identity.local_admin_environment_matches(e.environment) THEN RAISE EXCEPTION 'AON_ENVIRONMENT_DENIED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(hashtextextended(e.realm_id::text,40));
 SELECT * INTO realm_row FROM identity.realm r WHERE r.id=e.realm_id;
 IF realm_row.status<>'ACTIVE' THEN RAISE EXCEPTION 'AON_REALM_DENIED' USING ERRCODE='42501';END IF;

 IF p_display_name IS NULL OR length(p_display_name) NOT BETWEEN 1 AND 160 OR p_email IS NULL OR length(p_email) NOT BETWEEN 1 AND 254 OR p_email ~ '[[:space:][:cntrl:]]' OR p_email !~ '^[A-Za-z0-9.!#$%&''*+/=?^_`{|}~-]+@[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?([.][A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)*$' OR split_part(p_email,'@',1) LIKE '.%' OR split_part(p_email,'@',1) LIKE '%.' OR split_part(p_email,'@',1) LIKE '%..%' THEN RAISE EXCEPTION 'AON_INPUT_INVALID' USING ERRCODE='22023';END IF;

 IF p_permissions IS NULL OR cardinality(p_permissions) NOT BETWEEN 1 AND 6 OR array_position(p_permissions,NULL) IS NOT NULL THEN RAISE EXCEPTION 'AON_READ_SET_INVALID' USING ERRCODE='22023';END IF;
 SELECT array_agg(x COLLATE "C" ORDER BY x COLLATE "C") INTO selected FROM (SELECT DISTINCT unnest(p_permissions) x) q;
 IF 'ADMIN_NETWORK_WRITE'=ANY(selected) AND NOT ('ADMIN_NETWORK_READ'=ANY(selected)) THEN RAISE EXCEPTION 'AON_READ_SET_INVALID' USING ERRCODE='22023';END IF;
 IF cardinality(selected)<>cardinality(p_permissions) OR NOT ('ADMIN_DASHBOARD_READ'=ANY(selected)) OR NOT selected<@ARRAY['ADMIN_DASHBOARD_READ','ADMIN_MERCHANT_READ','ADMIN_NETWORK_READ','ADMIN_SHIPMENT_READ','ADMIN_FINANCE_READ','ADMIN_TECHNICAL_READ','ADMIN_NETWORK_WRITE']::text[] THEN RAISE EXCEPTION 'AON_READ_SET_INVALID' USING ERRCODE='22023';END IF;

 IF e.realm_id IS DISTINCT FROM p_realm THEN RAISE EXCEPTION 'AON_REALM_DENIED' USING ERRCODE='42501';END IF;
 h:=sha256(convert_to(jsonb_build_object('v',1,'operation','PROVISION','deploymentId',e.deployment_id,'databaseName',current_database(),'realmId',e.realm_id,'targetId',NULL,'expectedVersion',NULL,'displayName',p_display_name,'email',p_email,'permissions',selected,'action',NULL,'reason',p_reason)::text,'UTF8'));
 SELECT * INTO prior FROM identity.local_admin_operator_receipt x WHERE x.request_id=p_request;
 IF FOUND THEN
  IF prior.operator_principal<>session_user OR prior.operator_oid<>(SELECT oid FROM pg_roles WHERE rolname=session_user) THEN RAISE EXCEPTION 'AON_OPERATOR_DENIED' USING ERRCODE='42501';END IF;
  IF prior.input_digest<>h OR prior.deployment_id<>e.deployment_id OR prior.realm_id<>e.realm_id THEN RAISE EXCEPTION 'AON_REQUEST_CONFLICT' USING ERRCODE='23514';END IF;

  RETURN QUERY SELECT prior.account_id,prior.proof_id,prior.message_id,prior.created_at,CASE WHEN prior.proof_id IS NULL THEN NULL::timestamptz ELSE prior.created_at+INTERVAL '24 hours' END,TRUE,(SELECT q.state::text FROM identity.local_admin_principal q WHERE q.account_id=prior.account_id);RETURN;
 END IF;

 IF EXISTS(SELECT 1 FROM identity.user_account WHERE email COLLATE "C"=p_email) OR EXISTS(SELECT 1 FROM identity.customer_enrollment WHERE exact_email COLLATE "C"=p_email AND status='PENDING') THEN RAISE EXCEPTION 'AON_CONTACT_UNAVAILABLE' USING ERRCODE='23514';END IF;
 target:=gen_random_uuid();proof:=gen_random_uuid();message:=gen_random_uuid();original:=0;op:='PROVISION';event:='ADMIN_PROVISIONED_PENDING';outcome:='PENDING_VERIFICATION';
 INSERT INTO identity.user_account(id,username,display_name,email,status,created_at,updated_at) VALUES(target,'admin_'||replace(target::text,'-',''),p_display_name,p_email,'PENDING_ACTIVATION',stamp,stamp);
 INSERT INTO identity.local_admin_principal VALUES(target,e.realm_id,p_email,'PENDING',1,p_request,p_request,stamp,stamp);
 INSERT INTO identity.account_grant(account_id,role_code,scope_type,scope_id,granted_at) SELECT target,x,'IDENTITY',e.realm_id,stamp FROM unnest(selected) x;
 
 INSERT INTO identity.audit_entry(id,target_id,event_type,source,reason,request_id,occurred_at) VALUES(a,target,event,'LOCAL_ADMIN_OPERATOR','Request-bound offline Admin operation',p_request::text,stamp);
 INSERT INTO identity.local_admin_operator_receipt(request_id,deployment_id,realm_id,operator_principal,operator_oid,database_name,operation,input_digest,account_id,proof_id,message_id,original_version,committed_version,committed_outcome,audit_id,created_at)
 VALUES(p_request,e.deployment_id,e.realm_id,session_user,(SELECT oid FROM pg_roles WHERE rolname=session_user),current_database(),op,h,target,proof,message,original,original+1,outcome,a,stamp);

 RETURN QUERY SELECT target,proof,message,stamp,stamp+INTERVAL '24 hours',FALSE,'PENDING'::text;
END $$;

-- Forward copy of V39__isolated_admin_onboarding.sql: identity.configure_local_admin_permissions; only accepted explicit permission delta.
CREATE OR REPLACE FUNCTION identity.configure_local_admin_permissions(p_request UUID,p_account UUID,p_expected_version BIGINT,p_permissions TEXT[],p_reason TEXT)
RETURNS TABLE(request_id UUID,account_id UUID,committed_version BIGINT,current_version BIGINT,current_state TEXT,replayed BOOLEAN)
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE e identity.local_admin_environment; realm_row identity.realm; prior identity.local_admin_operator_receipt; h BYTEA; selected TEXT[]; target UUID;proof UUID;message UUID;a UUID:=gen_random_uuid();stamp TIMESTAMPTZ:=CURRENT_TIMESTAMP;original BIGINT;op TEXT;event TEXT;outcome TEXT;subject identity.local_admin_principal;
BEGIN

 IF p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000' OR p_reason IS NULL OR length(p_reason) NOT BETWEEN 10 AND 500 THEN RAISE EXCEPTION 'AON_INPUT_INVALID' USING ERRCODE='22023';END IF;
 IF NOT pg_has_role(session_user,'elogistics_local_admin_operator','MEMBER') OR EXISTS(SELECT 1 FROM pg_roles WHERE rolname=session_user AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolbypassrls)) THEN RAISE EXCEPTION 'AON_OPERATOR_DENIED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(5279420865908921433);PERFORM pg_advisory_xact_lock(hashtextextended(p_request::text,39));
 SELECT * INTO e FROM identity.local_admin_environment WHERE singleton;
 IF NOT FOUND OR NOT identity.local_admin_environment_matches(e.environment) THEN RAISE EXCEPTION 'AON_ENVIRONMENT_DENIED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(hashtextextended(e.realm_id::text,40));
 SELECT * INTO realm_row FROM identity.realm r WHERE r.id=e.realm_id;
 IF realm_row.status<>'ACTIVE' THEN RAISE EXCEPTION 'AON_REALM_DENIED' USING ERRCODE='42501';END IF;

 SELECT * INTO subject FROM identity.local_admin_principal p WHERE p.account_id=p_account AND p.realm_id=e.realm_id;
 IF NOT FOUND THEN RAISE EXCEPTION 'AON_TARGET_DENIED' USING ERRCODE='42501';END IF;
 PERFORM 1 FROM identity.user_account WHERE id=p_account FOR UPDATE;target:=p_account;

 IF p_permissions IS NULL OR cardinality(p_permissions) NOT BETWEEN 1 AND 6 OR array_position(p_permissions,NULL) IS NOT NULL THEN RAISE EXCEPTION 'AON_READ_SET_INVALID' USING ERRCODE='22023';END IF;
 SELECT array_agg(x COLLATE "C" ORDER BY x COLLATE "C") INTO selected FROM (SELECT DISTINCT unnest(p_permissions) x) q;
 IF 'ADMIN_NETWORK_WRITE'=ANY(selected) AND NOT ('ADMIN_NETWORK_READ'=ANY(selected)) THEN RAISE EXCEPTION 'AON_READ_SET_INVALID' USING ERRCODE='22023';END IF;
 IF cardinality(selected)<>cardinality(p_permissions) OR NOT ('ADMIN_DASHBOARD_READ'=ANY(selected)) OR NOT selected<@ARRAY['ADMIN_DASHBOARD_READ','ADMIN_MERCHANT_READ','ADMIN_NETWORK_READ','ADMIN_SHIPMENT_READ','ADMIN_FINANCE_READ','ADMIN_TECHNICAL_READ','ADMIN_NETWORK_WRITE']::text[] THEN RAISE EXCEPTION 'AON_READ_SET_INVALID' USING ERRCODE='22023';END IF;
op:='SET_PERMISSIONS';h:=sha256(convert_to(jsonb_build_object('v',1,'operation',op,'deploymentId',e.deployment_id,'databaseName',current_database(),'realmId',e.realm_id,'targetId',p_account,'expectedVersion',p_expected_version,'displayName',NULL,'email',NULL,'permissions',selected,'action',NULL,'reason',p_reason)::text,'UTF8'));
 SELECT * INTO prior FROM identity.local_admin_operator_receipt x WHERE x.request_id=p_request;
 IF FOUND THEN
  IF prior.operator_principal<>session_user OR prior.operator_oid<>(SELECT oid FROM pg_roles WHERE rolname=session_user) THEN RAISE EXCEPTION 'AON_OPERATOR_DENIED' USING ERRCODE='42501';END IF;
  IF prior.input_digest<>h OR prior.deployment_id<>e.deployment_id OR prior.realm_id<>e.realm_id THEN RAISE EXCEPTION 'AON_REQUEST_CONFLICT' USING ERRCODE='23514';END IF;
RETURN QUERY SELECT p_request,target,prior.committed_version,subject.version,subject.state::text,TRUE;RETURN;END IF;
 IF p_expected_version IS NULL OR p_expected_version<1 OR subject.version<>p_expected_version THEN RAISE EXCEPTION 'AON_VERSION_CONFLICT' USING ERRCODE='23514';END IF;
 IF subject.state<>'ACTIVE' THEN RAISE EXCEPTION 'AON_TARGET_STATE_INVALID' USING ERRCODE='23514';END IF;
original:=subject.version;

 UPDATE identity.action_proof SET revoked_at=stamp WHERE action_proof.account_id=target AND consumed_at IS NULL AND revoked_at IS NULL;
 UPDATE identity.invitation_outbox SET status='EXPIRED',last_outcome='NOT_ELIGIBLE',nonce=NULL,ciphertext=NULL,lease_id=NULL,lease_until=NULL,finished_at=stamp WHERE invitation_outbox.account_id=target AND status IN ('PENDING','LEASED');
 UPDATE identity.auth_session SET revoked_at=stamp WHERE auth_session.account_id=target AND revoked_at IS NULL;
 UPDATE identity.refresh_token SET revoked_at=stamp WHERE revoked_at IS NULL AND session_id IN(SELECT id FROM identity.auth_session WHERE auth_session.account_id=target);

 DELETE FROM identity.account_grant WHERE account_grant.account_id=target;
 INSERT INTO identity.account_grant(account_id,role_code,scope_type,scope_id,granted_at) SELECT target,x,'IDENTITY',e.realm_id,stamp FROM unnest(selected) x;
 UPDATE identity.user_account SET version=version+1,auth_version=auth_version+1,updated_at=stamp WHERE id=target;
 UPDATE identity.local_admin_principal SET version=version+1,last_request_id=p_request,updated_at=stamp WHERE local_admin_principal.account_id=target;
 event:='ADMIN_PERMISSIONS_UPDATED';outcome:='PERMISSIONS_UPDATED';
 
 INSERT INTO identity.audit_entry(id,target_id,event_type,source,reason,request_id,occurred_at) VALUES(a,target,event,'LOCAL_ADMIN_OPERATOR','Request-bound offline Admin operation',p_request::text,stamp);
 INSERT INTO identity.local_admin_operator_receipt(request_id,deployment_id,realm_id,operator_principal,operator_oid,database_name,operation,input_digest,account_id,proof_id,message_id,original_version,committed_version,committed_outcome,audit_id,created_at)
 VALUES(p_request,e.deployment_id,e.realm_id,session_user,(SELECT oid FROM pg_roles WHERE rolname=session_user),current_database(),op,h,target,proof,message,original,original+1,outcome,a,stamp);
RETURN QUERY SELECT p_request,target,original+1,original+1,CASE WHEN op='REVOKE' THEN 'REVOKED'::text ELSE 'ACTIVE'::text END,FALSE;
END $$;

-- Forward copy of V41__admin_governance_proof_bridge.sql: identity.admin_governance_command_bound; only accepted explicit permission delta.
CREATE OR REPLACE FUNCTION identity.admin_governance_command_bound(p_proof UUID,p_request UUID,p_actor UUID,p_authority_version TEXT,p_operation TEXT,p_target UUID,p_expected_version BIGINT,p_digest BYTEA)
RETURNS BOOLEAN LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT EXISTS(SELECT 1 FROM identity.admin_governance_reauthentication p
  JOIN identity.auth_session s ON s.id=p.session_id AND s.account_id=p.account_id
  JOIN identity.user_account a ON a.id=p.account_id
  WHERE p.id=p_proof AND p.consumed_request_id=p_request AND p.consumed_at IS NOT NULL AND p.account_id=p_actor
   AND p.authority_version=p_authority_version AND p.operation=p_operation AND p.target_id=p_target
   AND p.expected_version=p_expected_version AND p.command_digest=p_digest AND p.expires_at>clock_timestamp()
   AND s.audience='SYSTEM' AND s.revoked_at IS NULL AND s.auth_version=p.auth_version AND a.auth_version=p.auth_version
   AND s.absolute_expires_at>clock_timestamp() AND s.idle_expires_at>clock_timestamp()
   AND identity.local_admin_eligible(p_actor,p.realm_id)
   AND NOT EXISTS(SELECT 1 FROM identity.customer_identifier WHERE account_id=p_actor)
   AND NOT identity.support_staff_registered(p_actor)
   AND EXISTS(SELECT 1 FROM identity.account_grant g WHERE g.account_id=p_actor AND g.role_code='ADMIN_DASHBOARD_READ' AND g.scope_type='IDENTITY' AND g.scope_id=p.realm_id)
   AND EXISTS(SELECT 1 FROM identity.account_grant g WHERE g.account_id=p_actor AND g.role_code='ADMIN_MERCHANT_READ' AND g.scope_type='IDENTITY' AND g.scope_id=p.realm_id)
   AND NOT EXISTS(SELECT 1 FROM identity.account_grant g WHERE g.account_id=p_actor AND (g.role_code NOT IN ('ADMIN_DASHBOARD_READ','ADMIN_MERCHANT_READ','ADMIN_NETWORK_READ','ADMIN_SHIPMENT_READ','ADMIN_FINANCE_READ','ADMIN_TECHNICAL_READ','ADMIN_NETWORK_WRITE') OR g.scope_type<>'IDENTITY' OR g.scope_id<>p.realm_id)))
$$;

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
REVOKE CREATE ON SCHEMA identity FROM identity_admin_writer;

-- Read-only physical binding predicate, not an issuer or a grant mutation.
SET LOCAL ROLE identity_staff_writer;
GRANT EXECUTE ON FUNCTION identity.local_staff_environment_matches(TEXT) TO identity_admin_writer;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
GRANT CREATE ON SCHEMA identity TO identity_admin_writer;
SET LOCAL ROLE identity_admin_writer;
CREATE FUNCTION identity.network_actor_bound(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT)
RETURNS BOOLEAN LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT p_environment IN('LOCAL','TEST') AND identity.local_admin_environment_matches(p_environment)
  AND identity.local_staff_environment_matches(p_environment) AND identity.local_admin_eligible(p_actor,p_realm)
  AND EXISTS(SELECT 1 FROM identity.user_account a JOIN identity.auth_session s ON s.account_id=a.id
   WHERE a.id=p_actor AND a.status='ACTIVE' AND a.email_verified AND a.password_hash IS NOT NULL AND a.auth_version=p_auth
    AND s.id=p_session AND s.audience='SYSTEM' AND s.auth_version=p_auth AND s.revoked_at IS NULL
    AND s.created_at<=clock_timestamp() AND s.absolute_expires_at>clock_timestamp() AND s.idle_expires_at>clock_timestamp())
  AND NOT EXISTS(SELECT 1 FROM identity.account_grant g WHERE g.account_id=p_actor AND(g.scope_type<>'IDENTITY' OR g.scope_id<>p_realm
   OR g.role_code NOT IN('ADMIN_DASHBOARD_READ','ADMIN_MERCHANT_READ','ADMIN_NETWORK_READ','ADMIN_SHIPMENT_READ','ADMIN_FINANCE_READ','ADMIN_TECHNICAL_READ','ADMIN_NETWORK_WRITE')))
  AND (SELECT count(DISTINCT g.role_code)=3 FROM identity.account_grant g WHERE g.account_id=p_actor AND g.scope_type='IDENTITY'
   AND g.scope_id=p_realm AND g.role_code IN('ADMIN_DASHBOARD_READ','ADMIN_NETWORK_READ','ADMIN_NETWORK_WRITE'))
$$;
REVOKE ALL ON FUNCTION identity.network_actor_bound(UUID,UUID,BIGINT,UUID,TEXT) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION identity.network_actor_bound(UUID,UUID,BIGINT,UUID,TEXT) TO "${runtimeRole}",dispatch_network_writer;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
REVOKE CREATE ON SCHEMA identity FROM identity_admin_writer;
