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

-- Orders owns the open-booking predicate and its table lock. Dispatch receives
-- only the result through this fixed owner port, never private relation access.
SET LOCAL ROLE identity_admin_writer;
DO $$ DECLARE owner_name NAME; BEGIN
 FOR owner_name IN SELECT DISTINCT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname IN('orders','dispatch') LOOP
  EXECUTE format('GRANT EXECUTE ON FUNCTION identity.network_actor_bound(UUID,UUID,BIGINT,UUID,TEXT) TO %I',owner_name);
 END LOOP;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='orders')); END $$;
CREATE FUNCTION orders.network_site_has_open_booking(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_code TEXT)
RETURNS BOOLEAN LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
BEGIN
 IF NOT identity.network_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 -- Blocks a concurrent genuine booking INSERT until the registry transaction ends.
 LOCK TABLE orders.pilot_shipment IN SHARE MODE;
 RETURN EXISTS(SELECT 1 FROM orders.pilot_shipment WHERE booking_state='CONFIRMED' AND quote_snapshot#>>'{route,dropOffCode}'=p_code);
END $$;
REVOKE ALL ON FUNCTION orders.network_site_has_open_booking(UUID,UUID,BIGINT,UUID,TEXT,TEXT) FROM PUBLIC,"${runtimeRole}";
GRANT USAGE ON SCHEMA orders TO dispatch_network_writer;
GRANT EXECUTE ON FUNCTION orders.network_site_has_open_booking(UUID,UUID,BIGINT,UUID,TEXT,TEXT) TO dispatch_network_writer;

-- Merchant retains the canonical catalog. Registry configuration cannot invent an area.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='merchant')); END $$;
GRANT CREATE ON SCHEMA merchant TO merchant_coverage_reader;
SET LOCAL ROLE merchant_coverage_reader;
CREATE FUNCTION merchant.network_area_bound(p_code TEXT) RETURNS BOOLEAN
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT EXISTS(SELECT 1 FROM merchant.pilot_coverage_dataset d JOIN merchant.pilot_area a ON a.dataset_version=d.version
  WHERE d.version='ARGO-SIM-COVERAGE-1' AND d.provenance='SIMULATION' AND a.code=p_code
   AND d.effective_from<=clock_timestamp() AND(d.effective_to IS NULL OR d.effective_to>clock_timestamp()))
$$;
REVOKE ALL ON FUNCTION merchant.network_area_bound(TEXT) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION merchant.network_area_bound(TEXT) TO dispatch_network_writer;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='merchant')); END $$;
REVOKE CREATE ON SCHEMA merchant FROM merchant_coverage_reader;

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')); END $$;
GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;
CREATE TABLE dispatch.network_command_audit(
 id UUID PRIMARY KEY,actor_id UUID NOT NULL REFERENCES identity.user_account(id),realm_id UUID NOT NULL REFERENCES identity.realm(id),
 operation_key UUID NOT NULL,operation TEXT NOT NULL CHECK(operation IN('SITE_CREATE','SITE_VERSION','LINK_CREATE','LINK_VERSION')),
 target_id UUID NOT NULL,previous_version BIGINT NOT NULL CHECK(previous_version>=0),result_version BIGINT NOT NULL CHECK(result_version=previous_version+1),
 reason TEXT NOT NULL CHECK(length(reason) BETWEEN 1 AND 500 AND reason=btrim(reason) AND reason!~'[[:cntrl:]]'),recorded_at TIMESTAMPTZ NOT NULL,
 UNIQUE(id,actor_id,realm_id,operation_key));
CREATE TABLE dispatch.network_command_receipt(
 actor_id UUID NOT NULL,realm_id UUID NOT NULL,operation_key UUID NOT NULL,session_id UUID NOT NULL,actor_auth_version BIGINT NOT NULL CHECK(actor_auth_version>0),
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),operation TEXT NOT NULL CHECK(operation IN('SITE_CREATE','SITE_VERSION','LINK_CREATE','LINK_VERSION')),
 target_id UUID NOT NULL,fact_id UUID NOT NULL,payload_digest BYTEA NOT NULL CHECK(octet_length(payload_digest)=32),result_version BIGINT NOT NULL CHECK(result_version>0),
 audit_id UUID NOT NULL UNIQUE,created_at TIMESTAMPTZ NOT NULL,PRIMARY KEY(actor_id,realm_id,operation_key),
 FOREIGN KEY(audit_id,actor_id,realm_id,operation_key) REFERENCES dispatch.network_command_audit(id,actor_id,realm_id,operation_key));
REVOKE ALL ON dispatch.network_command_audit,dispatch.network_command_receipt FROM PUBLIC,"${runtimeRole}";
ALTER TABLE dispatch.network_command_audit OWNER TO dispatch_network_writer;
ALTER TABLE dispatch.network_command_receipt OWNER TO dispatch_network_writer;
SET LOCAL ROLE dispatch_network_writer;

CREATE FUNCTION dispatch.guard_network_command_evidence() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
 IF current_user<>'dispatch_network_writer' OR TG_OP<>'INSERT' THEN RAISE EXCEPTION 'NETWORK_EVIDENCE_IMMUTABLE' USING ERRCODE='42501';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER network_command_audit_immutable BEFORE INSERT OR UPDATE OR DELETE ON dispatch.network_command_audit FOR EACH ROW EXECUTE FUNCTION dispatch.guard_network_command_evidence();
CREATE TRIGGER network_command_receipt_immutable BEFORE INSERT OR UPDATE OR DELETE ON dispatch.network_command_receipt FOR EACH ROW EXECUTE FUNCTION dispatch.guard_network_command_evidence();
CREATE FUNCTION dispatch.check_network_command_evidence() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt dispatch.network_command_receipt; audit dispatch.network_command_audit;
BEGIN
 IF TG_TABLE_NAME='network_command_audit' THEN
  SELECT * INTO audit FROM dispatch.network_command_audit WHERE id=NEW.id;
 ELSE
  SELECT * INTO audit FROM dispatch.network_command_audit WHERE id=NEW.audit_id;
 END IF;
 SELECT * INTO receipt FROM dispatch.network_command_receipt WHERE audit_id=audit.id;
 IF receipt.operation_key IS NULL OR ROW(audit.actor_id,audit.realm_id,audit.operation_key,audit.operation,audit.target_id,audit.result_version)
  IS DISTINCT FROM ROW(receipt.actor_id,receipt.realm_id,receipt.operation_key,receipt.operation,receipt.target_id,receipt.result_version)
  OR NOT identity.network_actor_bound(receipt.actor_id,receipt.session_id,receipt.actor_auth_version,receipt.realm_id,receipt.environment)
  THEN RAISE EXCEPTION 'NETWORK_EVIDENCE_REQUIRED' USING ERRCODE='23514';END IF;
 IF receipt.operation IN('SITE_CREATE','SITE_VERSION') THEN
  IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version WHERE id=receipt.fact_id AND site_id=receipt.target_id AND version=receipt.result_version AND xmin::TEXT=pg_current_xact_id()::TEXT)
   THEN RAISE EXCEPTION 'NETWORK_SITE_FACT_REQUIRED' USING ERRCODE='23514';END IF;
 ELSE
  IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_link WHERE id=receipt.fact_id AND link_id=receipt.target_id AND version=receipt.result_version AND xmin::TEXT=pg_current_xact_id()::TEXT)
   THEN RAISE EXCEPTION 'NETWORK_LINK_FACT_REQUIRED' USING ERRCODE='23514';END IF;
 END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER network_command_audit_complete AFTER INSERT ON dispatch.network_command_audit DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_network_command_evidence();
CREATE CONSTRAINT TRIGGER network_command_receipt_complete AFTER INSERT ON dispatch.network_command_receipt DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_network_command_evidence();

CREATE FUNCTION dispatch.network_command_result(p_actor UUID,p_realm UUID,p_key UUID,p_replayed BOOLEAN) RETURNS JSONB
LANGUAGE sql STABLE SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('operationId',operation_key,'targetId',target_id,'operation',operation,'committedVersion',result_version,'outcome','COMMITTED','replayed',p_replayed)
 FROM dispatch.network_command_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key
$$;
CREATE FUNCTION dispatch.require_network_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF current_user<>'dispatch_network_writer' OR NOT identity.network_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
CREATE FUNCTION dispatch.read_network_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID) RETURNS JSONB
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ DECLARE result JSONB;BEGIN
 PERFORM dispatch.require_network_command(p_actor,p_session,p_auth,p_realm,p_environment);
 result:=dispatch.network_command_result(p_actor,p_realm,p_key,TRUE);
 RETURN result;
END $$;

-- Custody remains behind its owning read/lock predicate; no raw SELECT/LOCK grant
-- on the custody facts is added to the registry writer or runtime.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')); END $$;
CREATE FUNCTION dispatch.network_site_has_open_custody(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_code TEXT)
RETURNS BOOLEAN LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 IF NOT identity.network_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 LOCK TABLE dispatch.pilot_custody IN SHARE MODE;
 RETURN EXISTS(SELECT 1 FROM dispatch.pilot_custody WHERE station_code=p_code);
END $$;
REVOKE ALL ON FUNCTION dispatch.network_site_has_open_custody(UUID,UUID,BIGINT,UUID,TEXT,TEXT) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.network_site_has_open_custody(UUID,UUID,BIGINT,UUID,TEXT,TEXT) TO dispatch_network_writer;
SET LOCAL ROLE dispatch_network_writer;
CREATE FUNCTION dispatch.manage_network_site(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_site UUID,p_expected BIGINT,p_config JSONB,p_reason TEXT) RETURNS JSONB
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE old dispatch.network_command_receipt;previous dispatch.carrier_site_version;identity_row dispatch.carrier_site;
 op TEXT;digest BYTEA;target UUID;revision BIGINT;fact UUID:=gen_random_uuid();audit UUID:=gen_random_uuid();stamp TIMESTAMPTZ;keys TEXT[];expected_keys TEXT[];site_type TEXT;
BEGIN
 PERFORM dispatch.require_network_command(p_actor,p_session,p_auth,p_realm,p_environment);
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_expected IS NULL OR p_expected<0 OR(p_site IS NULL AND p_expected<>0) OR(p_site IS NOT NULL AND p_expected<1)
  OR p_config IS NULL OR jsonb_typeof(p_config)<>'object' OR octet_length(p_config::TEXT)>32768 OR p_reason IS NULL OR length(p_reason) NOT BETWEEN 1 AND 500 OR p_reason<>btrim(p_reason) OR p_reason~'[[:cntrl:]]'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 op:=CASE WHEN p_site IS NULL THEN 'SITE_CREATE' ELSE 'SITE_VERSION' END;
 digest:=sha256(convert_to(jsonb_build_array(p_actor,p_realm,p_environment,op,p_site,p_expected,p_config,p_reason)::TEXT,'UTF8'));
 SELECT * INTO old FROM dispatch.network_command_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
 IF FOUND THEN IF old.payload_digest<>digest THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT';END IF;RETURN dispatch.network_command_result(p_actor,p_realm,p_key,TRUE);END IF;
 IF merchant.network_coverage_key_used(p_actor,p_session,p_auth,p_realm,p_environment,p_key) THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);stamp:=clock_timestamp();
 expected_keys:=ARRAY['areaCode','capabilities','effectiveFrom','effectiveTo','latitude','locationText','longitude','name','operatingHours','state','timezone'];
 IF p_site IS NULL THEN expected_keys:=expected_keys||ARRAY['code','type'];END IF;
 SELECT array_agg(k ORDER BY k) INTO keys FROM jsonb_object_keys(p_config) k;
 IF keys IS DISTINCT FROM ARRAY(SELECT unnest(expected_keys) ORDER BY 1) THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 FOR site_type IN SELECT unnest(ARRAY['name','locationText','areaCode','timezone','state','effectiveFrom']) LOOP
  IF jsonb_typeof(p_config->site_type)<>'string' OR p_config->>site_type IS NULL THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 END LOOP;
 IF jsonb_typeof(p_config->'capabilities')<>'array' OR EXISTS(SELECT 1 FROM jsonb_array_elements(p_config->'capabilities') item WHERE jsonb_typeof(item)<>'string')
  OR jsonb_typeof(p_config->'operatingHours')<>'object' OR(p_config->>'latitude' IS NULL)<>(p_config->>'longitude' IS NULL)
  OR jsonb_typeof(p_config->'latitude') NOT IN('number','null') OR jsonb_typeof(p_config->'longitude') NOT IN('number','null')
  OR NOT merchant.network_area_bound(p_config->>'areaCode') OR(p_config->>'effectiveFrom')::TIMESTAMPTZ<transaction_timestamp()
  OR length(p_config->>'name') NOT BETWEEN 1 AND 120 OR length(p_config->>'locationText') NOT BETWEEN 1 AND 500
  OR p_config->>'name'<>btrim(p_config->>'name') OR p_config->>'locationText'<>btrim(p_config->>'locationText')
  OR p_config->>'name'~'[[:cntrl:]]' OR p_config->>'locationText'~'[[:cntrl:]]' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 target:=p_site;
 IF target IS NULL THEN
  IF jsonb_typeof(p_config->'code')<>'string' OR jsonb_typeof(p_config->'type')<>'string' OR p_config->>'code'!~'^[A-Z0-9][A-Z0-9-]{0,31}$' OR p_config->>'type' NOT IN('STATION','HUB') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  IF EXISTS(SELECT 1 FROM dispatch.carrier_site WHERE code=p_config->>'code') THEN RAISE EXCEPTION 'STATE_CONFLICT';END IF;
  target:=gen_random_uuid();INSERT INTO dispatch.carrier_site VALUES(target,p_config->>'code',p_config->>'type',stamp);revision:=1;
 ELSE
  SELECT * INTO identity_row FROM dispatch.carrier_site WHERE id=target;
  IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND';END IF;
  SELECT * INTO previous FROM dispatch.carrier_site_version WHERE site_id=target ORDER BY version DESC LIMIT 1;
  IF previous.version IS DISTINCT FROM p_expected THEN RAISE EXCEPTION 'PRECONDITION_STALE';END IF;revision:=previous.version+1;
  IF p_config->>'state'='INACTIVE' OR p_config->>'areaCode'<>previous.area_code OR NOT previous.capabilities<@ARRAY(SELECT jsonb_array_elements_text(p_config->'capabilities')) THEN
   IF orders.network_site_has_open_booking(p_actor,p_session,p_auth,p_realm,p_environment,identity_row.code) THEN RAISE EXCEPTION 'RESOURCE_IN_USE';END IF;
   IF dispatch.network_site_has_open_custody(p_actor,p_session,p_auth,p_realm,p_environment,identity_row.code) THEN RAISE EXCEPTION 'RESOURCE_IN_USE';END IF;
  END IF;
 END IF;
 INSERT INTO dispatch.network_command_audit VALUES(audit,p_actor,p_realm,p_key,op,target,revision-1,revision,p_reason,stamp);
 INSERT INTO dispatch.network_command_receipt VALUES(p_actor,p_realm,p_key,p_session,p_auth,p_environment,op,target,fact,digest,revision,audit,stamp);
 INSERT INTO dispatch.carrier_site_version VALUES(fact,target,revision,p_config->>'name',p_config->>'locationText',p_config->>'areaCode',(p_config->>'latitude')::NUMERIC,(p_config->>'longitude')::NUMERIC,p_config->>'timezone',p_config->'operatingHours',p_config->>'state',ARRAY(SELECT jsonb_array_elements_text(p_config->'capabilities')),(p_config->>'effectiveFrom')::TIMESTAMPTZ,(p_config->>'effectiveTo')::TIMESTAMPTZ,p_environment,'SIMULATION');
 RETURN dispatch.network_command_result(p_actor,p_realm,p_key,FALSE);
END $$;

CREATE FUNCTION dispatch.manage_network_link(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_link UUID,p_expected BIGINT,p_config JSONB,p_reason TEXT) RETURNS JSONB
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE old dispatch.network_command_receipt;previous dispatch.carrier_site_link;origin dispatch.carrier_site;destination dispatch.carrier_site;
 op TEXT;digest BYTEA;target UUID;revision BIGINT;fact UUID:=gen_random_uuid();audit UUID:=gen_random_uuid();stamp TIMESTAMPTZ;from_id UUID;to_id UUID;starts TIMESTAMPTZ;finishes TIMESTAMPTZ;
BEGIN
 PERFORM dispatch.require_network_command(p_actor,p_session,p_auth,p_realm,p_environment);
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_expected IS NULL OR p_expected<0 OR(p_link IS NULL AND p_expected<>0) OR(p_link IS NOT NULL AND p_expected<1)
  OR p_config IS NULL OR jsonb_typeof(p_config)<>'object' OR octet_length(p_config::TEXT)>32768 OR p_reason IS NULL OR length(p_reason) NOT BETWEEN 1 AND 500 OR p_reason<>btrim(p_reason) OR p_reason~'[[:cntrl:]]' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 op:=CASE WHEN p_link IS NULL THEN 'LINK_CREATE' ELSE 'LINK_VERSION' END;digest:=sha256(convert_to(jsonb_build_array(p_actor,p_realm,p_environment,op,p_link,p_expected,p_config,p_reason)::TEXT,'UTF8'));
 SELECT * INTO old FROM dispatch.network_command_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
 IF FOUND THEN IF old.payload_digest<>digest THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT';END IF;RETURN dispatch.network_command_result(p_actor,p_realm,p_key,TRUE);END IF;
 IF merchant.network_coverage_key_used(p_actor,p_session,p_auth,p_realm,p_environment,p_key) THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);stamp:=clock_timestamp();
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_config) k) IS DISTINCT FROM ARRAY['areaCode','datasetVersion','dropOffCode','effectiveFrom','effectiveTo','fromSiteId','serviceCode','toSiteId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF EXISTS(SELECT 1 FROM jsonb_each(p_config) item WHERE item.key<>'effectiveTo' AND jsonb_typeof(item.value)<>'string') OR jsonb_typeof(p_config->'effectiveTo') NOT IN('string','null') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 from_id:=(p_config->>'fromSiteId')::UUID;to_id:=(p_config->>'toSiteId')::UUID;starts:=(p_config->>'effectiveFrom')::TIMESTAMPTZ;finishes:=(p_config->>'effectiveTo')::TIMESTAMPTZ;
 IF from_id IS NULL OR to_id IS NULL OR from_id=to_id OR starts IS NULL OR starts<transaction_timestamp() OR(finishes IS NOT NULL AND finishes<=starts)
  OR NOT merchant.pilot_drop_off_bound(p_config->>'datasetVersion',p_config->>'serviceCode',p_config->>'areaCode',p_config->>'dropOffCode') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 SELECT * INTO origin FROM dispatch.carrier_site WHERE id=from_id;IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND';END IF;
 SELECT * INTO destination FROM dispatch.carrier_site WHERE id=to_id;IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND';END IF;
 IF(SELECT count(DISTINCT v.site_id) FROM dispatch.carrier_site_version v WHERE v.site_id IN(from_id,to_id) AND v.state='ACTIVE' AND v.environment=p_environment
   AND 'SITE_READ'=ANY(v.capabilities) AND v.effective_from<=starts AND(v.effective_to IS NULL OR v.effective_to>starts)
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=v.site_id AND x.effective_from<=starts))<>2 THEN RAISE EXCEPTION 'STATE_CONFLICT';END IF;
 target:=p_link;
 IF target IS NULL THEN target:=gen_random_uuid();revision:=1;
 ELSE
  SELECT * INTO previous FROM dispatch.carrier_site_link WHERE link_id=target ORDER BY version DESC LIMIT 1;
  IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND';END IF;
  IF previous.version<>p_expected THEN RAISE EXCEPTION 'PRECONDITION_STALE';END IF;
  IF ROW(previous.from_site_id,previous.to_site_id) IS DISTINCT FROM ROW(from_id,to_id) THEN RAISE EXCEPTION 'STATE_CONFLICT';END IF;
  IF orders.network_site_has_open_booking(p_actor,p_session,p_auth,p_realm,p_environment,origin.code) OR orders.network_site_has_open_booking(p_actor,p_session,p_auth,p_realm,p_environment,destination.code) THEN RAISE EXCEPTION 'RESOURCE_IN_USE';END IF;
  IF dispatch.network_site_has_open_custody(p_actor,p_session,p_auth,p_realm,p_environment,origin.code) OR dispatch.network_site_has_open_custody(p_actor,p_session,p_auth,p_realm,p_environment,destination.code) THEN RAISE EXCEPTION 'RESOURCE_IN_USE';END IF;revision:=previous.version+1;
 END IF;
 INSERT INTO dispatch.network_command_audit VALUES(audit,p_actor,p_realm,p_key,op,target,revision-1,revision,p_reason,stamp);
 INSERT INTO dispatch.network_command_receipt VALUES(p_actor,p_realm,p_key,p_session,p_auth,p_environment,op,target,fact,digest,revision,audit,stamp);
 INSERT INTO dispatch.carrier_site_link VALUES(fact,target,from_id,to_id,p_config->>'serviceCode',p_config->>'datasetVersion',p_config->>'areaCode',p_config->>'dropOffCode',revision,starts,finishes);
 RETURN dispatch.network_command_result(p_actor,p_realm,p_key,FALSE);
END $$;
REVOKE ALL ON FUNCTION dispatch.guard_network_command_evidence(),dispatch.check_network_command_evidence(),dispatch.network_command_result(UUID,UUID,UUID,BOOLEAN),dispatch.require_network_command(UUID,UUID,BIGINT,UUID,TEXT),dispatch.read_network_command(UUID,UUID,BIGINT,UUID,TEXT,UUID),dispatch.manage_network_site(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,BIGINT,JSONB,TEXT),dispatch.manage_network_link(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,BIGINT,JSONB,TEXT) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.read_network_command(UUID,UUID,BIGINT,UUID,TEXT,UUID),dispatch.manage_network_site(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,BIGINT,JSONB,TEXT),dispatch.manage_network_link(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,BIGINT,JSONB,TEXT) TO "${runtimeRole}";
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')); END $$;
REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;

-- Preserve V45 offline branch; a same-transaction runtime receipt permits an explicitly mapped Hub/site origin.
GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;
SET LOCAL ROLE dispatch_network_writer;
CREATE OR REPLACE FUNCTION dispatch.guard_carrier_site_link() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE previous dispatch.carrier_site_link; BEGIN
 IF current_user<>'dispatch_network_writer' OR TG_OP<>'INSERT' THEN RAISE EXCEPTION 'SITE_LINK_IMMUTABLE' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);
 SELECT * INTO previous FROM dispatch.carrier_site_link WHERE link_id=NEW.link_id ORDER BY version DESC LIMIT 1;
 IF NEW.version<>COALESCE(previous.version,0)+1 OR NEW.effective_from<transaction_timestamp()
 OR (previous.id IS NOT NULL AND (NEW.effective_from<=previous.effective_from OR ROW(NEW.from_site_id,NEW.to_site_id) IS DISTINCT FROM ROW(previous.from_site_id,previous.to_site_id)))
 OR NOT merchant.pilot_drop_off_bound(NEW.dataset_version,NEW.service_code,NEW.area_code,NEW.drop_off_code)
 OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id WHERE s.id=NEW.from_site_id AND (s.code=NEW.drop_off_code OR EXISTS(SELECT 1 FROM dispatch.network_command_receipt receipt
  WHERE receipt.fact_id=NEW.id AND receipt.target_id=NEW.link_id AND receipt.result_version=NEW.version AND receipt.operation IN('LINK_CREATE','LINK_VERSION')
   AND receipt.xmin::TEXT=pg_current_xact_id()::TEXT AND identity.network_actor_bound(receipt.actor_id,receipt.session_id,receipt.actor_auth_version,receipt.realm_id,receipt.environment))) AND v.area_code=NEW.area_code AND v.state='ACTIVE' AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=NEW.effective_from))
 OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version v WHERE v.site_id=NEW.to_site_id AND v.state='ACTIVE' AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=v.site_id AND x.effective_from<=NEW.effective_from)) THEN RAISE EXCEPTION 'SITE_LINK_INVALID' USING ERRCODE='23514';END IF;
 RETURN NEW;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')); END $$;
REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;

-- Extend the deferred V45 evidence guard only for exact same-transaction runtime
-- receipts/audits. Keep its full offline checks and the separate V53 Workforce proof.
GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;
SET LOCAL ROLE dispatch_network_writer;
CREATE FUNCTION dispatch.network_fact_version_bound(p_target UUID,p_version BIGINT,p_fact UUID,p_kind TEXT) RETURNS BOOLEAN
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT EXISTS(SELECT 1 FROM dispatch.network_command_receipt r JOIN dispatch.network_command_audit a ON a.id=r.audit_id
  WHERE r.target_id=p_target AND r.result_version=p_version AND r.xmin::TEXT=pg_current_xact_id()::TEXT AND a.xmin::TEXT=pg_current_xact_id()::TEXT
   AND ROW(a.actor_id,a.realm_id,a.operation_key,a.operation,a.target_id,a.result_version)=ROW(r.actor_id,r.realm_id,r.operation_key,r.operation,r.target_id,r.result_version)
   AND((p_kind='SITE_IDENTITY' AND p_version=1 AND r.operation='SITE_CREATE') OR(p_kind='SITE' AND r.operation IN('SITE_CREATE','SITE_VERSION') AND r.fact_id=p_fact)
    OR(p_kind='LINK' AND r.operation IN('LINK_CREATE','LINK_VERSION') AND r.fact_id=p_fact))
   AND identity.network_actor_bound(r.actor_id,r.session_id,r.actor_auth_version,r.realm_id,r.environment))
$$;
REVOKE ALL ON FUNCTION dispatch.network_fact_version_bound(UUID,BIGINT,UUID,TEXT) FROM PUBLIC,"${runtimeRole}";
CREATE OR REPLACE FUNCTION dispatch.guard_network_operator_evidence() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE target UUID; revision BIGINT; r dispatch.network_operator_receipt; a dispatch.network_operator_audit;
BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'NETWORK_EVIDENCE_IMMUTABLE' USING ERRCODE='42501';END IF;
 -- Preserve the V53 Workforce branch when that separately integrated producer is present.
 IF TG_TABLE_NAME='operational_site_assignment' THEN
  IF to_regprocedure('dispatch.workforce_assignment_version_bound(uuid,bigint)') IS NOT NULL THEN
   IF dispatch.workforce_assignment_version_bound(NEW.id,NEW.version) THEN RETURN NULL;END IF;
  END IF;
 END IF;
 IF TG_TABLE_NAME='carrier_site' THEN
  IF dispatch.network_fact_version_bound(NEW.id,1,NULL,'SITE_IDENTITY') THEN RETURN NULL;END IF;
 ELSIF TG_TABLE_NAME='carrier_site_version' THEN
  IF dispatch.network_fact_version_bound(NEW.site_id,NEW.version,NEW.id,'SITE') THEN RETURN NULL;END IF;
 ELSIF TG_TABLE_NAME='carrier_site_link' THEN
  IF dispatch.network_fact_version_bound(NEW.link_id,NEW.version,NEW.id,'LINK') THEN RETURN NULL;END IF;
 END IF;
 IF TG_TABLE_NAME='network_operator_receipt' THEN r:=NEW;
 ELSIF TG_TABLE_NAME='network_operator_audit' THEN SELECT * INTO r FROM dispatch.network_operator_receipt WHERE request_id=NEW.request_id;
 ELSE
  IF TG_TABLE_NAME='carrier_site' THEN target:=NEW.id;revision:=1;
  ELSIF TG_TABLE_NAME='carrier_site_version' THEN target:=NEW.site_id;revision:=NEW.version;
  ELSIF TG_TABLE_NAME='carrier_site_link' THEN target:=NEW.link_id;revision:=NEW.version;
  ELSE target:=NEW.id;revision:=NEW.version;END IF;
  SELECT * INTO r FROM dispatch.network_operator_receipt WHERE target_id=target AND result_version=revision AND xmin::text=pg_current_xact_id()::text;
 END IF;
 SELECT * INTO a FROM dispatch.network_operator_audit WHERE id=r.audit_id;
 IF r.request_id IS NULL OR r.operator_principal<>session_user OR NOT pg_has_role(session_user,'elogistics_local_operations_operator','MEMBER') OR a.id IS NULL OR a.request_id<>r.request_id OR a.operator_principal<>r.operator_principal OR a.operation<>r.operation OR a.target_id<>r.target_id OR a.after_version<>r.result_version OR r.database_name<>current_database()
 OR r.database_oid<>(SELECT oid FROM pg_database WHERE datname=current_database()) OR r.system_identifier<>(SELECT system_identifier FROM pg_control_system())
 OR NOT identity.local_staff_environment_matches(r.environment) THEN RAISE EXCEPTION 'NETWORK_RECEIPT_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
 RETURN NULL;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')); END $$;
REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;


-- Merchant-owned versioned coverage. The existing bounded catalog owner receives
-- only the new coverage relations/functions, never writes to the immutable pilot catalog.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
GRANT USAGE ON SCHEMA identity TO merchant_coverage_reader;
SET LOCAL ROLE identity_admin_writer;
GRANT EXECUTE ON FUNCTION identity.network_actor_bound(UUID,UUID,BIGINT,UUID,TEXT) TO merchant_coverage_reader;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')); END $$;
GRANT USAGE ON SCHEMA dispatch TO merchant_coverage_reader;
GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;
SET LOCAL ROLE dispatch_network_writer;
CREATE FUNCTION dispatch.network_command_key_used(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID) RETURNS BOOLEAN
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 PERFORM dispatch.require_network_command(p_actor,p_session,p_auth,p_realm,p_environment);
 RETURN EXISTS(SELECT 1 FROM dispatch.network_command_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key);
END $$;
-- Owning port: exact directed canonical link and active endpoint capabilities at
-- the requested effective instant. No foreign relation privileges are granted.
CREATE FUNCTION dispatch.coverage_link_reference(p_config JSONB,p_environment TEXT,p_at TIMESTAMPTZ) RETURNS UUID
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$ DECLARE fact UUID;BEGIN
 IF p_environment NOT IN('LOCAL','TEST') OR p_at IS NULL THEN RETURN NULL;END IF;
 SELECT l.id INTO fact FROM dispatch.carrier_site_link l
 JOIN dispatch.carrier_site_version o ON o.site_id=l.from_site_id
 JOIN dispatch.carrier_site_version d ON d.site_id=l.to_site_id
 WHERE l.link_id=(p_config->>'linkId')::UUID AND l.from_site_id=(p_config->>'originSiteId')::UUID AND l.to_site_id=(p_config->>'destinationSiteId')::UUID
 AND l.dataset_version=p_config->>'datasetVersion' AND l.service_code=p_config->>'serviceCode' AND l.area_code=p_config->>'fromAreaCode'
 AND l.effective_from<=p_at AND(l.effective_to IS NULL OR l.effective_to>p_at)
 AND l.version=(SELECT max(x.version) FROM dispatch.carrier_site_link x WHERE x.link_id=l.link_id AND x.effective_from<=p_at)
 AND o.environment=p_environment AND d.environment=p_environment AND o.state='ACTIVE' AND d.state='ACTIVE'
 AND o.area_code=p_config->>'fromAreaCode' AND d.area_code=p_config->>'toAreaCode' AND 'SITE_READ'=ANY(o.capabilities) AND 'SITE_READ'=ANY(d.capabilities)
 AND o.effective_from<=p_at AND(o.effective_to IS NULL OR o.effective_to>p_at) AND d.effective_from<=p_at AND(d.effective_to IS NULL OR d.effective_to>p_at)
 AND o.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=o.site_id AND x.effective_from<=p_at)
 AND d.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=d.site_id AND x.effective_from<=p_at);
 RETURN fact;
END $$;
REVOKE ALL ON FUNCTION dispatch.network_command_key_used(UUID,UUID,BIGINT,UUID,TEXT,UUID),dispatch.coverage_link_reference(JSONB,TEXT,TIMESTAMPTZ) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.network_command_key_used(UUID,UUID,BIGINT,UUID,TEXT,UUID),dispatch.coverage_link_reference(JSONB,TEXT,TIMESTAMPTZ) TO merchant_coverage_reader;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')); END $$;
REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='merchant')); END $$;
GRANT CREATE ON SCHEMA merchant TO merchant_coverage_reader;
CREATE TABLE merchant.network_coverage_version(
 id UUID PRIMARY KEY,coverage_id UUID NOT NULL,version BIGINT NOT NULL,previous_version BIGINT,
 state TEXT NOT NULL CHECK((version=1 AND state='DRAFT' AND previous_version IS NULL) OR(version=2 AND state='PUBLISHED' AND previous_version=1)),
 configuration JSONB NOT NULL CHECK(jsonb_typeof(configuration)='object' AND octet_length(configuration::TEXT)<=32768),
 dataset_version TEXT GENERATED ALWAYS AS(configuration->>'datasetVersion') STORED NOT NULL,
 service_code TEXT GENERATED ALWAYS AS(configuration->>'serviceCode') STORED NOT NULL,
 from_area_code TEXT GENERATED ALWAYS AS(configuration->>'fromAreaCode') STORED NOT NULL,
 to_area_code TEXT GENERATED ALWAYS AS(configuration->>'toAreaCode') STORED NOT NULL,
 origin_site_id UUID GENERATED ALWAYS AS((configuration->>'originSiteId')::UUID) STORED NOT NULL REFERENCES dispatch.carrier_site(id),
 destination_site_id UUID GENERATED ALWAYS AS((configuration->>'destinationSiteId')::UUID) STORED NOT NULL REFERENCES dispatch.carrier_site(id),
 link_id UUID GENERATED ALWAYS AS((configuration->>'linkId')::UUID) STORED NOT NULL,
 link_fact_id UUID NOT NULL REFERENCES dispatch.carrier_site_link(id),effective_from TIMESTAMPTZ NOT NULL,effective_to TIMESTAMPTZ CHECK(effective_to>effective_from),
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),recorded_at TIMESTAMPTZ NOT NULL,
 UNIQUE(coverage_id,version),FOREIGN KEY(coverage_id,previous_version) REFERENCES merchant.network_coverage_version(coverage_id,version),
 FOREIGN KEY(dataset_version,from_area_code,to_area_code,service_code) REFERENCES merchant.pilot_route(dataset_version,origin_code,destination_code,service_code),
 CHECK(origin_site_id<>destination_site_id AND from_area_code<>to_area_code),
 CHECK((configuration->>'effectiveFrom')::TIMESTAMPTZ=effective_from AND (configuration->>'effectiveTo')::TIMESTAMPTZ IS NOT DISTINCT FROM effective_to));
CREATE INDEX network_coverage_route_effective ON merchant.network_coverage_version(service_code,from_area_code,to_area_code,effective_from) WHERE state='PUBLISHED';
CREATE TABLE merchant.network_coverage_audit(
 id UUID PRIMARY KEY,actor_id UUID NOT NULL REFERENCES identity.user_account(id),realm_id UUID NOT NULL REFERENCES identity.realm(id),
 operation_key UUID NOT NULL,operation TEXT NOT NULL CHECK(operation IN('COVERAGE_CREATE','COVERAGE_PUBLISH')),target_id UUID NOT NULL,
 result_version BIGINT NOT NULL CHECK(result_version IN(1,2)),reason TEXT NOT NULL CHECK(length(reason) BETWEEN 1 AND 500 AND reason=btrim(reason) AND reason!~'[[:cntrl:]]'),recorded_at TIMESTAMPTZ NOT NULL,
 UNIQUE(id,actor_id,realm_id,operation_key));
CREATE TABLE merchant.network_coverage_receipt(
 actor_id UUID NOT NULL,realm_id UUID NOT NULL,operation_key UUID NOT NULL,session_id UUID NOT NULL,actor_auth_version BIGINT NOT NULL CHECK(actor_auth_version>0),
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),operation TEXT NOT NULL CHECK(operation IN('COVERAGE_CREATE','COVERAGE_PUBLISH')),target_id UUID NOT NULL,
 fact_id UUID NOT NULL REFERENCES merchant.network_coverage_version(id) DEFERRABLE INITIALLY DEFERRED,payload_digest BYTEA NOT NULL CHECK(octet_length(payload_digest)=32),result_version BIGINT NOT NULL CHECK(result_version IN(1,2)),
 audit_id UUID NOT NULL UNIQUE,created_at TIMESTAMPTZ NOT NULL,PRIMARY KEY(actor_id,realm_id,operation_key),
 FOREIGN KEY(audit_id,actor_id,realm_id,operation_key) REFERENCES merchant.network_coverage_audit(id,actor_id,realm_id,operation_key));
REVOKE ALL ON merchant.network_coverage_version,merchant.network_coverage_audit,merchant.network_coverage_receipt FROM PUBLIC,"${runtimeRole}";
ALTER TABLE merchant.network_coverage_version OWNER TO merchant_coverage_reader;
ALTER TABLE merchant.network_coverage_audit OWNER TO merchant_coverage_reader;
ALTER TABLE merchant.network_coverage_receipt OWNER TO merchant_coverage_reader;
SET LOCAL ROLE merchant_coverage_reader;
CREATE FUNCTION merchant.require_network_coverage_actor(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF current_user<>'merchant_coverage_reader' OR NOT coalesce(identity.network_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment),FALSE) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
CREATE FUNCTION merchant.network_coverage_key_used(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID) RETURNS BOOLEAN
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 PERFORM merchant.require_network_coverage_actor(p_actor,p_session,p_auth,p_realm,p_environment);
 RETURN EXISTS(SELECT 1 FROM merchant.network_coverage_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key);
END $$;
CREATE FUNCTION merchant.network_coverage_result(p_actor UUID,p_realm UUID,p_key UUID,p_replayed BOOLEAN) RETURNS JSONB
LANGUAGE sql STABLE SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('operationId',operation_key,'targetId',target_id,'operation',operation,'committedVersion',result_version,'outcome','COMMITTED','replayed',p_replayed)
 FROM merchant.network_coverage_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key
$$;
CREATE FUNCTION merchant.read_network_coverage_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID) RETURNS JSONB
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 PERFORM merchant.require_network_coverage_actor(p_actor,p_session,p_auth,p_realm,p_environment);
 RETURN merchant.network_coverage_result(p_actor,p_realm,p_key,TRUE);
END $$;
CREATE FUNCTION merchant.guard_network_coverage_immutable() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE previous merchant.network_coverage_version;BEGIN
 IF current_user<>'merchant_coverage_reader' OR TG_OP<>'INSERT' THEN RAISE EXCEPTION 'COVERAGE_EVIDENCE_IMMUTABLE' USING ERRCODE='42501';END IF;
 IF TG_TABLE_NAME='network_coverage_version' THEN
  PERFORM pg_advisory_xact_lock(730021,1);
  SELECT * INTO previous FROM merchant.network_coverage_version WHERE coverage_id=NEW.coverage_id ORDER BY version DESC LIMIT 1;
  IF NEW.version<>coalesce(previous.version,0)+1 OR NEW.effective_from<transaction_timestamp()
    OR(previous.id IS NOT NULL AND(NEW.configuration<>previous.configuration OR NEW.environment<>previous.environment)) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  IF NEW.state='PUBLISHED' AND EXISTS(SELECT 1 FROM merchant.network_coverage_version v WHERE v.state='PUBLISHED'
    AND(v.service_code,v.from_area_code,v.to_area_code)=(NEW.configuration->>'serviceCode',NEW.configuration->>'fromAreaCode',NEW.configuration->>'toAreaCode')
    AND tstzrange(v.effective_from,v.effective_to,'[)')&&tstzrange(NEW.effective_from,NEW.effective_to,'[)')) THEN RAISE EXCEPTION 'STATE_CONFLICT';END IF;
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER network_coverage_version_immutable BEFORE INSERT OR UPDATE OR DELETE ON merchant.network_coverage_version FOR EACH ROW EXECUTE FUNCTION merchant.guard_network_coverage_immutable();
CREATE TRIGGER network_coverage_audit_immutable BEFORE INSERT OR UPDATE OR DELETE ON merchant.network_coverage_audit FOR EACH ROW EXECUTE FUNCTION merchant.guard_network_coverage_immutable();
CREATE TRIGGER network_coverage_receipt_immutable BEFORE INSERT OR UPDATE OR DELETE ON merchant.network_coverage_receipt FOR EACH ROW EXECUTE FUNCTION merchant.guard_network_coverage_immutable();
CREATE FUNCTION merchant.check_network_coverage_evidence() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt merchant.network_coverage_receipt;audit merchant.network_coverage_audit;fact merchant.network_coverage_version;BEGIN
 IF TG_TABLE_NAME='network_coverage_version' THEN SELECT * INTO receipt FROM merchant.network_coverage_receipt WHERE fact_id=NEW.id;
 ELSIF TG_TABLE_NAME='network_coverage_audit' THEN SELECT * INTO receipt FROM merchant.network_coverage_receipt WHERE audit_id=NEW.id;
 ELSE receipt:=NEW;END IF;
 SELECT * INTO audit FROM merchant.network_coverage_audit WHERE id=receipt.audit_id;
 SELECT * INTO fact FROM merchant.network_coverage_version WHERE id=receipt.fact_id;
 IF receipt.operation_key IS NULL OR audit.id IS NULL OR fact.id IS NULL
  OR ROW(audit.actor_id,audit.realm_id,audit.operation_key,audit.operation,audit.target_id,audit.result_version)
    IS DISTINCT FROM ROW(receipt.actor_id,receipt.realm_id,receipt.operation_key,receipt.operation,receipt.target_id,receipt.result_version)
  OR ROW(fact.coverage_id,fact.version,fact.environment) IS DISTINCT FROM ROW(receipt.target_id,receipt.result_version,receipt.environment)
  OR receipt.operation<>(CASE WHEN fact.version=1 THEN 'COVERAGE_CREATE' ELSE 'COVERAGE_PUBLISH' END)
  OR NOT EXISTS(SELECT 1 FROM merchant.network_coverage_version WHERE id=fact.id AND xmin::TEXT=pg_current_xact_id()::TEXT)
  OR NOT EXISTS(SELECT 1 FROM merchant.network_coverage_audit WHERE id=audit.id AND xmin::TEXT=pg_current_xact_id()::TEXT)
  OR NOT EXISTS(SELECT 1 FROM merchant.network_coverage_receipt WHERE actor_id=receipt.actor_id AND realm_id=receipt.realm_id AND operation_key=receipt.operation_key AND xmin::TEXT=pg_current_xact_id()::TEXT)
  OR NOT coalesce(identity.network_actor_bound(receipt.actor_id,receipt.session_id,receipt.actor_auth_version,receipt.realm_id,receipt.environment),FALSE)
  THEN RAISE EXCEPTION 'COVERAGE_COMPLETE_EVIDENCE_REQUIRED' USING ERRCODE='23514';END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER network_coverage_version_complete AFTER INSERT ON merchant.network_coverage_version DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION merchant.check_network_coverage_evidence();
CREATE CONSTRAINT TRIGGER network_coverage_audit_complete AFTER INSERT ON merchant.network_coverage_audit DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION merchant.check_network_coverage_evidence();
CREATE CONSTRAINT TRIGGER network_coverage_receipt_complete AFTER INSERT ON merchant.network_coverage_receipt DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION merchant.check_network_coverage_evidence();
CREATE FUNCTION merchant.manage_network_coverage(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_coverage UUID,p_expected BIGINT,p_config JSONB,p_reason TEXT) RETURNS JSONB
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE old merchant.network_coverage_receipt;previous merchant.network_coverage_version;config JSONB;digest BYTEA;op TEXT;target UUID;revision BIGINT;fact UUID:=gen_random_uuid();audit UUID:=gen_random_uuid();link_fact UUID;starts TIMESTAMPTZ;finishes TIMESTAMPTZ;stamp TIMESTAMPTZ;BEGIN
 PERFORM merchant.require_network_coverage_actor(p_actor,p_session,p_auth,p_realm,p_environment);
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_expected IS NULL OR(p_coverage IS NULL AND(p_expected<>0 OR p_config IS NULL))
  OR(p_coverage IS NOT NULL AND(p_expected<1 OR p_config IS NOT NULL)) OR p_reason IS NULL OR length(p_reason) NOT BETWEEN 1 AND 500 OR p_reason<>btrim(p_reason) OR p_reason~'[[:cntrl:]]' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 op:=CASE WHEN p_coverage IS NULL THEN 'COVERAGE_CREATE' ELSE 'COVERAGE_PUBLISH' END;
 digest:=sha256(convert_to(jsonb_build_array(p_actor,p_realm,p_environment,op,p_coverage,p_expected,p_config,p_reason)::TEXT,'UTF8'));
 SELECT * INTO old FROM merchant.network_coverage_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
 IF FOUND THEN IF old.payload_digest<>digest THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT';END IF;RETURN merchant.network_coverage_result(p_actor,p_realm,p_key,TRUE);END IF;
 IF dispatch.network_command_key_used(p_actor,p_session,p_auth,p_realm,p_environment,p_key) THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);stamp:=clock_timestamp();target:=p_coverage;
 IF target IS NULL THEN target:=gen_random_uuid();revision:=1;config:=p_config;
 ELSE
  SELECT * INTO previous FROM merchant.network_coverage_version WHERE coverage_id=target ORDER BY version DESC LIMIT 1;
  IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND';END IF;
  IF previous.version<>p_expected THEN RAISE EXCEPTION 'PRECONDITION_STALE';END IF;
  IF previous.state<>'DRAFT' OR previous.environment<>p_environment THEN RAISE EXCEPTION 'STATE_CONFLICT';END IF;
  revision:=2;config:=previous.configuration;
 END IF;
 IF jsonb_typeof(config)<>'object' OR octet_length(config::TEXT)>32768
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(config) k) IS DISTINCT FROM ARRAY['datasetVersion','destinationSiteId','effectiveFrom','effectiveTo','fromAreaCode','linkId','originSiteId','serviceCode','toAreaCode']::TEXT[]
  OR EXISTS(SELECT 1 FROM jsonb_each(config) e WHERE e.key<>'effectiveTo' AND jsonb_typeof(e.value)<>'string')
  OR jsonb_typeof(config->'effectiveTo') NOT IN('string','null') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 starts:=(config->>'effectiveFrom')::TIMESTAMPTZ;finishes:=(config->>'effectiveTo')::TIMESTAMPTZ;
 IF starts IS NULL OR starts<transaction_timestamp() OR(finishes IS NOT NULL AND finishes<=starts)
  OR NOT EXISTS(SELECT 1 FROM merchant.pilot_route r JOIN merchant.pilot_coverage_dataset d ON d.version=r.dataset_version
   WHERE r.dataset_version=config->>'datasetVersion' AND r.service_code=config->>'serviceCode' AND r.origin_code=config->>'fromAreaCode' AND r.destination_code=config->>'toAreaCode'
    AND d.provenance='SIMULATION' AND d.effective_from<=starts AND(d.effective_to IS NULL OR d.effective_to>starts)) THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 link_fact:=dispatch.coverage_link_reference(config,p_environment,starts);
 IF link_fact IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT';END IF;
 INSERT INTO merchant.network_coverage_audit VALUES(audit,p_actor,p_realm,p_key,op,target,revision,p_reason,stamp);
 INSERT INTO merchant.network_coverage_receipt VALUES(p_actor,p_realm,p_key,p_session,p_auth,p_environment,op,target,fact,digest,revision,audit,stamp);
 INSERT INTO merchant.network_coverage_version(id,coverage_id,version,previous_version,state,configuration,link_fact_id,effective_from,effective_to,environment,recorded_at)
 VALUES(fact,target,revision,CASE WHEN revision=2 THEN 1 ELSE NULL END,CASE WHEN revision=1 THEN 'DRAFT' ELSE 'PUBLISHED' END,config,link_fact,starts,finishes,p_environment,stamp);
 RETURN merchant.network_coverage_result(p_actor,p_realm,p_key,FALSE);
END $$;
REVOKE ALL ON FUNCTION merchant.require_network_coverage_actor(UUID,UUID,BIGINT,UUID,TEXT),merchant.network_coverage_key_used(UUID,UUID,BIGINT,UUID,TEXT,UUID),merchant.network_coverage_result(UUID,UUID,UUID,BOOLEAN),merchant.read_network_coverage_command(UUID,UUID,BIGINT,UUID,TEXT,UUID),merchant.guard_network_coverage_immutable(),merchant.check_network_coverage_evidence(),merchant.manage_network_coverage(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,BIGINT,JSONB,TEXT) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION merchant.network_coverage_key_used(UUID,UUID,BIGINT,UUID,TEXT,UUID) TO dispatch_network_writer;
GRANT EXECUTE ON FUNCTION merchant.read_network_coverage_command(UUID,UUID,BIGINT,UUID,TEXT,UUID),merchant.manage_network_coverage(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,BIGINT,JSONB,TEXT) TO "${runtimeRole}";
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='merchant')); END $$;
REVOKE CREATE ON SCHEMA merchant FROM merchant_coverage_reader;


-- Redacted owner read ports. No Staff identities, grants, reasons or receipts are public.
SET LOCAL ROLE identity_admin_writer;
GRANT EXECUTE ON FUNCTION identity.local_admin_environment_matches(TEXT) TO merchant_coverage_reader;
SET LOCAL ROLE identity_staff_writer;
GRANT EXECUTE ON FUNCTION identity.local_staff_environment_matches(TEXT) TO merchant_coverage_reader;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')); END $$;
GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;
SET LOCAL ROLE dispatch_network_writer;
CREATE FUNCTION dispatch.coverage_link_revision(p_config JSONB,p_environment TEXT,p_at TIMESTAMPTZ) RETURNS BIGINT
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT version FROM dispatch.carrier_site_link WHERE id=dispatch.coverage_link_reference(p_config,p_environment,p_at)
$$;
CREATE FUNCTION dispatch.public_network_station(p_id UUID,p_environment TEXT,p_at TIMESTAMPTZ) RETURNS JSONB
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('id',s.id,'code',s.code,'name',v.name,'type',s.type,'locationText',v.location_text,'areaCode',v.area_code,
  'latitude',v.latitude,'longitude',v.longitude,'timezone',v.timezone,'operatingHours',v.operating_hours,'effectiveFrom',v.effective_from,
  'effectiveTo',least(v.effective_to,(SELECT min(x.effective_from) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from>v.effective_from)), 'provenance','LOCAL_TEST')
 FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
 WHERE s.id=p_id AND v.environment=p_environment AND p_environment IN('LOCAL','TEST') AND v.state='ACTIVE' AND 'SITE_READ'=ANY(v.capabilities)
  AND v.effective_from<=p_at AND(v.effective_to IS NULL OR v.effective_to>p_at)
  AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=p_at)
$$;
REVOKE ALL ON FUNCTION dispatch.coverage_link_revision(JSONB,TEXT,TIMESTAMPTZ),dispatch.public_network_station(UUID,TEXT,TIMESTAMPTZ) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.coverage_link_revision(JSONB,TEXT,TIMESTAMPTZ),dispatch.public_network_station(UUID,TEXT,TIMESTAMPTZ) TO merchant_coverage_reader;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')); END $$;
REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='merchant')); END $$;
GRANT CREATE ON SCHEMA merchant TO merchant_coverage_reader;
SET LOCAL ROLE merchant_coverage_reader;
CREATE FUNCTION merchant.require_network_coverage_environment(p_environment TEXT) RETURNS VOID
LANGUAGE plpgsql STABLE SET search_path=pg_catalog AS $$ BEGIN
 IF NOT coalesce(p_environment IN('LOCAL','TEST') AND identity.local_admin_environment_matches(p_environment) AND identity.local_staff_environment_matches(p_environment),FALSE)
 THEN RAISE EXCEPTION 'SERVICE_UNAVAILABLE';END IF;
END $$;
CREATE FUNCTION merchant.network_coverage_revision_json(p_id UUID) RETURNS JSONB
LANGUAGE sql STABLE SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('id',coverage_id,'version',version,'state',state,'configuration',configuration,'provenance','LOCAL_TEST') FROM merchant.network_coverage_version WHERE id=p_id
$$;
CREATE FUNCTION merchant.read_network_coverage(p_environment TEXT,p_after UUID,p_limit INTEGER,p_id UUID) RETURNS JSONB
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE items JSONB:='[]'::JSONB;next_id UUID;last_id UUID;row merchant.network_coverage_version;seen INTEGER:=0;BEGIN
 PERFORM merchant.require_network_coverage_environment(p_environment);
 IF p_limit IS NULL OR p_limit NOT BETWEEN 1 AND 50 OR(p_id IS NOT NULL AND p_after IS NOT NULL) THEN RAISE EXCEPTION 'VALIDATION_FAILED';END IF;
 FOR row IN SELECT DISTINCT ON(coverage_id)* FROM merchant.network_coverage_version
   WHERE environment=p_environment AND(p_after IS NULL OR coverage_id>p_after) AND(p_id IS NULL OR coverage_id=p_id) ORDER BY coverage_id,version DESC LIMIT p_limit+1 LOOP
  seen:=seen+1;IF seen>p_limit THEN next_id:=last_id;EXIT;END IF;
  items:=items||jsonb_build_array(merchant.network_coverage_revision_json(row.id));last_id:=row.coverage_id;
 END LOOP;
 RETURN jsonb_build_object('items',items,'nextCursor',next_id);
END $$;
CREATE FUNCTION merchant.public_network_coverage(p_environment TEXT,p_from TEXT,p_to TEXT,p_service TEXT) RETURNS JSONB
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE row merchant.network_coverage_version;revision BIGINT;BEGIN
 PERFORM merchant.require_network_coverage_environment(p_environment);
 SELECT * INTO row FROM merchant.network_coverage_version WHERE environment=p_environment AND state='PUBLISHED'
  AND from_area_code=p_from AND to_area_code=p_to AND service_code=p_service AND effective_from<=transaction_timestamp()
  AND(effective_to IS NULL OR effective_to>transaction_timestamp());
 IF NOT FOUND THEN RETURN jsonb_build_object('available',FALSE,'reasonCode','NOT_COVERED','datasetVersion',NULL,'serviceCode',p_service,'originSiteId',NULL,'destinationSiteId',NULL,'linkId',NULL,'linkVersion',NULL);END IF;
 revision:=dispatch.coverage_link_revision(row.configuration,p_environment,transaction_timestamp());
 IF revision IS NULL THEN RETURN jsonb_build_object('available',FALSE,'reasonCode','NETWORK_CONFIGURATION_UNAVAILABLE','datasetVersion',row.dataset_version,'serviceCode',p_service,'originSiteId',NULL,'destinationSiteId',NULL,'linkId',NULL,'linkVersion',NULL);END IF;
 RETURN jsonb_build_object('available',TRUE,'reasonCode','NETWORK_AVAILABLE','datasetVersion',row.dataset_version,'serviceCode',p_service,'originSiteId',row.origin_site_id,'destinationSiteId',row.destination_site_id,'linkId',row.link_id,'linkVersion',revision);
END $$;
CREATE FUNCTION merchant.public_network_stations(p_environment TEXT,p_area TEXT,p_service TEXT,p_after UUID,p_limit INTEGER) RETURNS JSONB
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE items JSONB:='[]'::JSONB;next_id UUID;last_id UUID;row RECORD;seen INTEGER:=0;BEGIN
 PERFORM merchant.require_network_coverage_environment(p_environment);
 IF p_limit IS NULL OR p_limit NOT BETWEEN 1 AND 50 THEN RAISE EXCEPTION 'VALIDATION_FAILED';END IF;
 FOR row IN SELECT refs.id,dispatch.public_network_station(refs.id,p_environment,transaction_timestamp()) AS projection
  FROM(SELECT DISTINCT endpoint.id FROM merchant.network_coverage_version v
   CROSS JOIN LATERAL(VALUES(v.origin_site_id),(v.destination_site_id))endpoint(id)
   WHERE v.environment=p_environment AND v.state='PUBLISHED' AND v.effective_from<=transaction_timestamp() AND(v.effective_to IS NULL OR v.effective_to>transaction_timestamp())
    AND(p_service IS NULL OR v.service_code=p_service) AND(p_after IS NULL OR endpoint.id>p_after)
    AND dispatch.coverage_link_revision(v.configuration,p_environment,transaction_timestamp()) IS NOT NULL)refs
  WHERE dispatch.public_network_station(refs.id,p_environment,transaction_timestamp()) IS NOT NULL
   AND(p_area IS NULL OR dispatch.public_network_station(refs.id,p_environment,transaction_timestamp())->>'areaCode'=p_area)
  ORDER BY refs.id LIMIT p_limit+1 LOOP
  seen:=seen+1;IF seen>p_limit THEN next_id:=last_id;EXIT;END IF;
  items:=items||jsonb_build_array(row.projection);last_id:=row.id;
 END LOOP;
 RETURN jsonb_build_object('items',items,'nextCursor',next_id);
END $$;
REVOKE ALL ON FUNCTION merchant.require_network_coverage_environment(TEXT),merchant.network_coverage_revision_json(UUID),merchant.read_network_coverage(TEXT,UUID,INTEGER,UUID),merchant.public_network_coverage(TEXT,TEXT,TEXT,TEXT),merchant.public_network_stations(TEXT,TEXT,TEXT,UUID,INTEGER) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION merchant.read_network_coverage(TEXT,UUID,INTEGER,UUID),merchant.public_network_coverage(TEXT,TEXT,TEXT,TEXT),merchant.public_network_stations(TEXT,TEXT,TEXT,UUID,INTEGER) TO "${runtimeRole}";
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='merchant')); END $$;
REVOKE CREATE ON SCHEMA merchant FROM merchant_coverage_reader;
