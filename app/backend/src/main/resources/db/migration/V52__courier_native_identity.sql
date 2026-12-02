-- ADR-0026 / Owner-approved Courier LOCAL/TEST. No seed or historical rewrite.
DO $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname='elogistics_local_courier_operator' AND NOT rolcanlogin AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
 OR pg_has_role('${runtimeRole}','elogistics_local_courier_operator','MEMBER') THEN RAISE EXCEPTION 'COURIER_ROLE_PREREQUISITE_REQUIRED' USING ERRCODE='42501'; END IF;
END $$;
ALTER TABLE identity.local_staff_principal DROP CONSTRAINT local_staff_principal_purpose_check;
ALTER TABLE identity.local_staff_principal ADD CONSTRAINT local_staff_principal_purpose_check CHECK(purpose IN ('SUPPORT','OPERATIONS','PRICING','COURIER'));
ALTER TABLE identity.local_staff_operator_receipt DROP CONSTRAINT local_staff_operator_receipt_namespace_check;
ALTER TABLE identity.local_staff_operator_receipt ADD CONSTRAINT local_staff_operator_receipt_namespace_check CHECK(namespace IN ('CSKH_IDENTITY_V1','OPS_IDENTITY_V1','PRICING_IDENTITY_V1','COURIER_IDENTITY_V1'));
ALTER TABLE identity.auth_session ALTER COLUMN audience TYPE VARCHAR(7);
ALTER TABLE identity.auth_session DROP CONSTRAINT auth_session_audience_check;
ALTER TABLE identity.auth_session ADD CONSTRAINT auth_session_audience_check CHECK(audience IN ('SYSTEM','STAFF','OPS','PRICING','COURIER'));
GRANT USAGE ON SCHEMA identity TO elogistics_local_courier_operator;
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
GRANT SELECT ON identity.realm,identity.local_admin_environment TO identity_staff_writer;
GRANT SELECT ON identity.auth_session,identity.refresh_token TO identity_staff_writer;
GRANT UPDATE(revoked_at) ON identity.auth_session,identity.refresh_token TO identity_staff_writer;
SET ROLE identity_admin_writer;
GRANT EXECUTE ON FUNCTION identity.local_admin_environment_matches(TEXT) TO identity_staff_writer;
RESET ROLE;
CREATE FUNCTION identity.courier_staff_registered(p_account UUID) RETURNS BOOLEAN LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT EXISTS(SELECT 1 FROM identity.local_staff_principal WHERE account_id=p_account AND purpose='COURIER')
$$;

CREATE FUNCTION identity.courier_staff_eligible(p_account UUID) RETURNS BOOLEAN LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT identity.local_staff_environment_matches() AND EXISTS(SELECT 1 FROM identity.local_staff_principal s JOIN identity.user_account a ON a.id=s.account_id
 JOIN identity.local_staff_environment e ON e.singleton AND s.environment=e.environment
 JOIN identity.local_admin_environment ae ON ae.singleton AND ae.environment=e.environment
 JOIN identity.realm realm ON realm.id=ae.realm_id AND realm.status='ACTIVE'
 WHERE s.account_id=p_account AND s.purpose='COURIER' AND s.state='ACTIVE' AND a.status='ACTIVE' AND a.email_verified AND a.password_hash IS NOT NULL
 AND identity.local_admin_environment_matches(e.environment))
$$;

CREATE FUNCTION identity.lock_local_courier_staff_subject(p_account UUID,p_require_eligible BOOLEAN) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433); PERFORM 1 FROM identity.user_account WHERE id=p_account FOR UPDATE;
 IF NOT identity.courier_staff_registered(p_account) OR (p_require_eligible AND NOT identity.courier_staff_eligible(p_account)) THEN RAISE EXCEPTION 'COURIER_STAFF_UNAVAILABLE' USING ERRCODE='42501'; END IF;
END $$;

CREATE FUNCTION identity.provision_local_courier_staff(p_request UUID,p_display_name TEXT,p_email TEXT,p_reason TEXT)
RETURNS TABLE(account_id UUID,proof_id UUID,message_id UUID,created_at TIMESTAMPTZ,expires_at TIMESTAMPTZ,replayed BOOLEAN,current_principal_state TEXT)
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE e identity.local_staff_environment; r identity.local_staff_operator_receipt; h BYTEA;
 target UUID; proof UUID; message UUID; audit UUID; stamp TIMESTAMPTZ; principal_state TEXT;
BEGIN
 IF NOT pg_has_role(session_user,'elogistics_local_courier_operator','MEMBER') OR NOT identity.local_staff_environment_matches() THEN
  RAISE EXCEPTION 'STAFF_OPERATOR_DENIED' USING ERRCODE='42501';
 END IF;
 IF p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000' OR p_display_name IS NULL
 OR length(btrim(p_display_name)) NOT BETWEEN 1 AND 160 OR p_display_name ~ '[[:cntrl:]]'
 OR p_email IS NULL OR length(p_email) NOT BETWEEN 3 AND 254 OR p_email !~ '^[^[:space:]@]+@[^[:space:]@]+\.[^[:space:]@]+$'
 OR p_reason IS NULL OR p_reason<>btrim(p_reason) OR length(p_reason) NOT BETWEEN 1 AND 300 OR p_reason ~ '[[:cntrl:]]' THEN
  RAISE EXCEPTION 'STAFF_INPUT_INVALID' USING ERRCODE='23514';
 END IF;
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 SELECT * INTO e FROM identity.local_staff_environment WHERE singleton;
 h:=sha256(convert_to(jsonb_build_array('COURIER_IDENTITY_V1',session_user,e.system_identifier,e.database_oid,e.database_name,e.environment,'PROVISION',p_display_name,p_email,p_reason)::text,'UTF8'));
 SELECT * INTO r FROM identity.local_staff_operator_receipt WHERE request_id=p_request;
 IF FOUND THEN
  IF r.operator_principal<>session_user OR r.payload_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  SELECT state INTO principal_state FROM identity.local_staff_principal WHERE identity.local_staff_principal.account_id=r.account_id;
  RETURN QUERY SELECT r.account_id,r.proof_id,r.message_id,r.created_at,r.created_at+INTERVAL '24 hours',TRUE,principal_state;RETURN;
 END IF;
 IF EXISTS(SELECT 1 FROM identity.user_account WHERE email COLLATE "C"=p_email COLLATE "C") THEN
  RAISE EXCEPTION 'STAFF_INPUT_INVALID' USING ERRCODE='23514';
 END IF;
 target:=gen_random_uuid();proof:=gen_random_uuid();message:=gen_random_uuid();audit:=gen_random_uuid();stamp:=clock_timestamp();
 INSERT INTO identity.user_account(id,username,display_name,email,status,created_at,updated_at)
 VALUES(target,'courier-'||target,p_display_name,p_email,'PENDING_ACTIVATION',stamp,stamp);
 INSERT INTO identity.local_staff_principal VALUES(target,p_email,'COURIER',e.environment,'PENDING',1,p_request,stamp,stamp);
 INSERT INTO identity.audit_entry(id,target_id,event_type,source,reason,request_id,occurred_at)
 VALUES(audit,target,'STAFF_PROVISIONED','IDENTITY_STAFF',p_reason,p_request::text,stamp);
 INSERT INTO identity.local_staff_operator_receipt VALUES(p_request,'COURIER_IDENTITY_V1',session_user,e.environment,e.system_identifier,e.database_oid,e.database_name,
 'PROVISION',h,target,proof,message,audit,'PENDING_VERIFICATION',p_reason,stamp);
 RETURN QUERY SELECT target,proof,message,stamp,stamp+INTERVAL '24 hours',FALSE,'PENDING'::text;
END $$;

CREATE FUNCTION identity.seal_local_courier_staff_invitation(p_request UUID,p_verifier_key_id TEXT,p_encryption_key_id TEXT,p_token_hash BYTEA,p_nonce BYTEA,p_ciphertext BYTEA) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE r identity.local_staff_operator_receipt; dest TEXT;
BEGIN
 IF NOT pg_has_role(session_user,'elogistics_local_courier_operator','MEMBER') OR NOT identity.local_staff_environment_matches() THEN
  RAISE EXCEPTION 'STAFF_OPERATOR_DENIED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 SELECT * INTO r FROM identity.local_staff_operator_receipt WHERE request_id=p_request;
 IF NOT FOUND OR r.namespace<>'COURIER_IDENTITY_V1' OR r.operator_principal<>session_user OR r.operation NOT IN ('PROVISION','RESEND')
 OR r.database_name<>current_database() OR r.created_at+INTERVAL '24 hours'<=clock_timestamp()
 OR p_verifier_key_id IS NULL OR p_verifier_key_id !~ '^[A-Za-z0-9_-]{1,64}$'
 OR p_encryption_key_id IS NULL OR p_encryption_key_id !~ '^[A-Za-z0-9_-]{1,64}$'
 OR p_token_hash IS NULL OR octet_length(p_token_hash)<>32 OR p_nonce IS NULL OR octet_length(p_nonce)<>12
 OR p_ciphertext IS NULL OR octet_length(p_ciphertext)<>59 THEN
  RAISE EXCEPTION 'STAFF_SEAL_INVALID' USING ERRCODE='23514';END IF;
 IF EXISTS(SELECT 1 FROM identity.action_proof WHERE id=r.proof_id) THEN
  IF NOT EXISTS(SELECT 1 FROM identity.action_proof p JOIN identity.invitation_outbox o ON o.proof_id=p.id
   WHERE p.id=r.proof_id AND p.account_id=r.account_id AND p.purpose='STAFF_INV' AND p.token_hash=p_token_hash
   AND p.verifier_key_id=p_verifier_key_id AND o.id=r.message_id AND o.encryption_key_id=p_encryption_key_id
   AND (o.status IN ('SENT','FAILED','EXPIRED') OR (o.nonce=p_nonce AND o.ciphertext=p_ciphertext))) THEN
   RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN;
 END IF;
 SELECT exact_email INTO dest FROM identity.local_staff_principal WHERE account_id=r.account_id AND state='PENDING';
 IF dest IS NULL THEN RAISE EXCEPTION 'STAFF_SEAL_INVALID' USING ERRCODE='23514';END IF;
 INSERT INTO identity.action_proof(id,account_id,purpose,token_hash,created_at,expires_at,verifier_key_id)
 VALUES(r.proof_id,r.account_id,'STAFF_INV',p_token_hash,r.created_at,r.created_at+INTERVAL '24 hours',p_verifier_key_id);
 INSERT INTO identity.invitation_outbox(id,proof_id,account_id,realm_id,purpose,destination,format_version,verifier_key_id,encryption_key_id,created_at,expires_at,status,next_attempt_at,nonce,ciphertext)
 VALUES(r.message_id,r.proof_id,r.account_id,NULL,'STAFF_INV',dest,2,p_verifier_key_id,p_encryption_key_id,r.created_at,r.created_at+INTERVAL '24 hours','PENDING',r.created_at,p_nonce,p_ciphertext);
END $$;

CREATE FUNCTION identity.disposition_local_courier_staff_invitation(p_request UUID,p_account UUID,p_action TEXT,p_reason TEXT)
RETURNS TABLE(account_id UUID,proof_id UUID,message_id UUID,created_at TIMESTAMPTZ,expires_at TIMESTAMPTZ,replayed BOOLEAN,current_principal_state TEXT)
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE e identity.local_staff_environment;r identity.local_staff_operator_receipt;s identity.local_staff_principal;
 h BYTEA;proof UUID;message UUID;audit UUID;stamp TIMESTAMPTZ;
BEGIN
 IF NOT pg_has_role(session_user,'elogistics_local_courier_operator','MEMBER') OR NOT identity.local_staff_environment_matches() THEN
  RAISE EXCEPTION 'STAFF_OPERATOR_DENIED' USING ERRCODE='42501';END IF;
 IF p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000' OR p_account IS NULL OR p_action IS NULL OR p_action NOT IN ('RESEND','CANCEL')
 OR p_reason IS NULL OR p_reason<>btrim(p_reason) OR length(p_reason) NOT BETWEEN 1 AND 300 OR p_reason ~ '[[:cntrl:]]' THEN
  RAISE EXCEPTION 'STAFF_INPUT_INVALID' USING ERRCODE='23514';END IF;
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 SELECT * INTO e FROM identity.local_staff_environment WHERE singleton;
 h:=sha256(convert_to(jsonb_build_array('COURIER_IDENTITY_V1',session_user,e.system_identifier,e.database_oid,e.database_name,e.environment,p_action,p_account,p_reason)::text,'UTF8'));
 SELECT * INTO r FROM identity.local_staff_operator_receipt WHERE request_id=p_request;
 SELECT * INTO s FROM identity.local_staff_principal WHERE identity.local_staff_principal.account_id=p_account FOR UPDATE;
 IF s.purpose IS DISTINCT FROM 'COURIER' THEN RAISE EXCEPTION 'STAFF_PURPOSE_REQUIRED' USING ERRCODE='42501'; END IF;
 IF r.request_id IS NOT NULL THEN
  IF r.operator_principal<>session_user OR r.payload_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN QUERY SELECT r.account_id,r.proof_id,r.message_id,r.created_at,CASE WHEN r.proof_id IS NOT NULL THEN r.created_at+INTERVAL '24 hours' END,TRUE,s.state::text;RETURN;
 END IF;
 IF s.account_id IS NULL OR s.state<>'PENDING' THEN RAISE EXCEPTION 'STAFF_INVITATION_NOT_PENDING' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();audit:=gen_random_uuid();
 -- Offline requests have no trustworthy browser IP. Bound existing 3/account/hour and
 -- 20/operator/hour thresholds to persisted successful RESEND receipts under the same lock.
 IF p_action='RESEND' AND (
  (SELECT count(*) FROM identity.local_staff_operator_receipt q WHERE q.account_id=p_account AND q.operation='RESEND' AND q.created_at>stamp-INTERVAL '1 hour')>=3 OR
  (SELECT count(*) FROM identity.local_staff_operator_receipt q WHERE q.operator_principal=session_user AND q.operation='RESEND' AND q.created_at>stamp-INTERVAL '1 hour')>=20
 ) THEN RAISE EXCEPTION 'RATE_LIMITED' USING ERRCODE='23514';END IF;
 UPDATE identity.action_proof SET revoked_at=stamp WHERE identity.action_proof.account_id=p_account AND purpose='STAFF_INV' AND consumed_at IS NULL AND revoked_at IS NULL;
 UPDATE identity.invitation_outbox SET status='EXPIRED',nonce=NULL,ciphertext=NULL,lease_id=NULL,lease_until=NULL,finished_at=stamp,last_outcome='NOT_ELIGIBLE'
 WHERE identity.invitation_outbox.account_id=p_account AND purpose='STAFF_INV' AND status IN ('PENDING','LEASED');
 IF p_action='CANCEL' THEN
  UPDATE identity.user_account SET status='DISABLED',disabled_at=stamp,updated_at=stamp,version=version+1,auth_version=auth_version+1 WHERE id=p_account;
  UPDATE identity.local_staff_principal SET state='CANCELLED',version=version+1,updated_at=stamp WHERE identity.local_staff_principal.account_id=p_account;
 ELSE proof:=gen_random_uuid();message:=gen_random_uuid();END IF;
 INSERT INTO identity.audit_entry(id,target_id,event_type,source,reason,request_id,occurred_at)
 VALUES(audit,p_account,CASE WHEN p_action='CANCEL' THEN 'STAFF_INVITATION_CANCELLED' ELSE 'STAFF_INVITATION_RESENT' END,'IDENTITY_STAFF',p_reason,p_request::text,stamp);
 INSERT INTO identity.local_staff_operator_receipt VALUES(p_request,'COURIER_IDENTITY_V1',session_user,e.environment,e.system_identifier,e.database_oid,e.database_name,
 p_action,h,p_account,proof,message,audit,CASE WHEN p_action='CANCEL' THEN 'CANCELLED' ELSE 'RESENT' END,p_reason,stamp);
 RETURN QUERY SELECT p_account,proof,message,stamp,CASE WHEN proof IS NOT NULL THEN stamp+INTERVAL '24 hours' END,FALSE,CASE WHEN p_action='CANCEL' THEN 'CANCELLED' ELSE 'PENDING' END;
END $$;

CREATE FUNCTION identity.accept_local_courier_staff_invitation(p_proof UUID,p_key UUID,p_fingerprint BYTEA,p_password_verifier TEXT,p_request UUID) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE p identity.action_proof;s identity.local_staff_principal;a identity.user_account;r identity.command_receipt;stamp TIMESTAMPTZ;
BEGIN
 IF NOT identity.local_staff_environment_matches() THEN RAISE EXCEPTION 'STAFF_UNAVAILABLE' USING ERRCODE='42501';END IF;
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_request IS NULL OR p_fingerprint IS NULL OR octet_length(p_fingerprint)<>32
 OR p_password_verifier IS NULL OR p_password_verifier !~ '^\$2[aby]\$[0-9]{2}\$[./A-Za-z0-9]{53}$' THEN
  RAISE EXCEPTION 'STAFF_INPUT_INVALID' USING ERRCODE='23514';END IF;
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 SELECT * INTO p FROM identity.action_proof WHERE id=p_proof AND purpose='STAFF_INV' FOR UPDATE;
 SELECT * INTO s FROM identity.local_staff_principal WHERE account_id=p.account_id FOR UPDATE;
 SELECT * INTO a FROM identity.user_account WHERE id=p.account_id FOR UPDATE;
 stamp:=clock_timestamp();
 IF s.purpose IS DISTINCT FROM 'COURIER' OR p.id IS NULL OR p.revoked_at IS NOT NULL OR p.expires_at<=stamp OR NOT EXISTS(
  SELECT 1 FROM identity.invitation_outbox WHERE proof_id=p.id AND destination COLLATE "C"=s.exact_email AND purpose='STAFF_INV' AND format_version=2) THEN
  RAISE EXCEPTION 'TOKEN_INVALID_OR_EXPIRED' USING ERRCODE='23514';END IF;
 SELECT * INTO r FROM identity.command_receipt WHERE binding_kind='PROOF' AND binding_id=p_proof AND operation='acceptStaffInvitation' AND operation_key=p_key;
 IF FOUND THEN
  IF r.request_fingerprint<>p_fingerprint THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  IF p.consumed_at IS NULL OR NOT identity.courier_staff_eligible(p.account_id) OR r.result_version<>a.version THEN
   RAISE EXCEPTION 'TOKEN_INVALID_OR_EXPIRED' USING ERRCODE='23514';END IF;RETURN;
 END IF;
 IF s.state<>'PENDING' OR a.status<>'PENDING_ACTIVATION' OR p.consumed_at IS NOT NULL THEN
  RAISE EXCEPTION 'TOKEN_INVALID_OR_EXPIRED' USING ERRCODE='23514';END IF;
 UPDATE identity.action_proof SET consumed_at=stamp WHERE id=p.id;
 UPDATE identity.user_account SET status='ACTIVE',email_verified=TRUE,password_hash=p_password_verifier,activated_at=stamp,updated_at=stamp,version=version+1,auth_version=auth_version+1 WHERE id=p.account_id;
 UPDATE identity.local_staff_principal SET state='ACTIVE',version=version+1,updated_at=stamp WHERE account_id=p.account_id;
 INSERT INTO identity.command_receipt(binding_kind,proof_id,operation,operation_key,request_fingerprint,target_id,original_version,result_version,result_status,created_at,expires_at)
 VALUES('PROOF',p.id,'acceptStaffInvitation',p_key,p_fingerprint,p.account_id,a.version,a.version+1,204,stamp,stamp+INTERVAL '24 hours');
 INSERT INTO identity.audit_entry(id,target_id,event_type,source,request_id,occurred_at)
 VALUES(gen_random_uuid(),p.account_id,'STAFF_INVITATION_ACCEPTED','IDENTITY_STAFF',p_request::text,stamp);
 UPDATE identity.invitation_outbox SET status='EXPIRED',nonce=NULL,ciphertext=NULL,lease_id=NULL,lease_until=NULL,finished_at=stamp,last_outcome='NOT_ELIGIBLE'
 WHERE proof_id=p.id AND status IN ('PENDING','LEASED');
END $$;

CREATE FUNCTION identity.local_courier_staff_invitation_destination(p_request UUID) RETURNS TEXT
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE destination TEXT;
BEGIN
 IF NOT pg_has_role(session_user,'elogistics_local_courier_operator','MEMBER') OR NOT identity.local_staff_environment_matches() THEN
  RAISE EXCEPTION 'STAFF_OPERATOR_DENIED' USING ERRCODE='42501';END IF;
 SELECT s.exact_email INTO destination FROM identity.local_staff_operator_receipt r JOIN identity.local_staff_principal s ON s.account_id=r.account_id
 WHERE s.purpose='COURIER' AND r.namespace='COURIER_IDENTITY_V1' AND r.request_id=p_request AND r.operator_principal=session_user AND r.operation IN ('PROVISION','RESEND') AND s.state='PENDING'
 AND r.xmin::text=pg_current_xact_id()::text;
 IF destination IS NULL THEN RAISE EXCEPTION 'STAFF_RESERVATION_REQUIRED' USING ERRCODE='42501';END IF;
 RETURN destination;
END $$;

CREATE OR REPLACE FUNCTION identity.guard_identity_session_audience() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
 IF TG_OP='UPDATE' AND NEW.audience<>OLD.audience THEN RAISE EXCEPTION 'SESSION_AUDIENCE_IMMUTABLE' USING ERRCODE='23514';END IF;
 IF TG_TABLE_NAME='auth_session' AND TG_OP='INSERT' THEN
  IF (NEW.audience='STAFF' AND NOT identity.support_staff_eligible(NEW.account_id)) OR
   (NEW.audience='OPS' AND NOT identity.operations_staff_eligible(NEW.account_id)) OR
   (NEW.audience='PRICING' AND NOT identity.pricing_staff_eligible(NEW.account_id)) OR
   (NEW.audience='COURIER' AND NOT identity.courier_staff_eligible(NEW.account_id)) OR
   (NEW.audience='SYSTEM' AND identity.support_staff_registered(NEW.account_id)) THEN
   RAISE EXCEPTION 'SESSION_PRINCIPAL_DENIED' USING ERRCODE='23514';END IF;
 END IF;
 IF NEW.audience IN ('STAFF','OPS','PRICING','COURIER') AND NOT identity.local_staff_environment_matches() THEN
  RAISE EXCEPTION 'STAFF_UNAVAILABLE' USING ERRCODE='42501';END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION identity.check_local_staff_evidence() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE target UUID;s identity.local_staff_principal;a identity.user_account;r identity.local_staff_operator_receipt;
BEGIN
 IF TG_TABLE_NAME='user_account' THEN target:=NEW.id;
 ELSIF TG_TABLE_NAME IN ('action_proof','invitation_outbox') THEN
  IF NEW.purpose<>'STAFF_INV' THEN RETURN NULL;END IF;target:=NEW.account_id;
 ELSE target:=NEW.account_id;END IF;
 SELECT * INTO s FROM identity.local_staff_principal WHERE account_id=target;
 IF s.account_id IS NULL THEN
  IF TG_TABLE_NAME IN ('action_proof','invitation_outbox','local_staff_operator_receipt') THEN
   RAISE EXCEPTION 'STAFF_EVIDENCE_REQUIRED' USING ERRCODE='23514';END IF;RETURN NULL;
 END IF;
 SELECT * INTO a FROM identity.user_account WHERE id=target;
 SELECT * INTO r FROM identity.local_staff_operator_receipt WHERE request_id=s.provision_request_id;
 IF r.namespace IS DISTINCT FROM (CASE s.purpose WHEN 'SUPPORT' THEN 'CSKH_IDENTITY_V1' WHEN 'OPERATIONS' THEN 'OPS_IDENTITY_V1' WHEN 'PRICING' THEN 'PRICING_IDENTITY_V1' WHEN 'COURIER' THEN 'COURIER_IDENTITY_V1' END) THEN RAISE EXCEPTION 'STAFF_PURPOSE_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
 IF a.id IS NULL OR r.operation<>'PROVISION' OR r.account_id<>target OR r.created_at<>s.created_at
 OR r.environment<>s.environment OR a.email COLLATE "C"<>s.exact_email OR
 EXISTS(SELECT 1 FROM identity.customer_identifier WHERE account_id=target) OR
 EXISTS(SELECT 1 FROM identity.account_grant WHERE account_id=target) OR
 EXISTS(SELECT 1 FROM merchant.membership WHERE account_id=target) OR
 EXISTS(SELECT 1 FROM identity.customer_enrollment WHERE exact_email COLLATE "C"=s.exact_email AND status='PENDING') OR
 EXISTS(SELECT 1 FROM identity.user_account WHERE email COLLATE "C"=s.exact_email AND id<>target) THEN
  RAISE EXCEPTION 'STAFF_PURPOSE_EVIDENCE_INVALID' USING ERRCODE='23514';END IF;
 IF (s.state='PENDING' AND (a.status<>'PENDING_ACTIVATION' OR a.password_hash IS NOT NULL OR a.email_verified)) OR
 (s.state='ACTIVE' AND (a.status<>'ACTIVE' OR NOT a.email_verified OR a.password_hash IS NULL OR NOT EXISTS(
  SELECT 1 FROM identity.action_proof p JOIN identity.command_receipt c ON c.proof_id=p.id
  JOIN identity.audit_entry u ON u.target_id=p.account_id AND u.event_type='STAFF_INVITATION_ACCEPTED' AND u.source='IDENTITY_STAFF'
  WHERE p.account_id=target AND p.purpose='STAFF_INV' AND p.consumed_at IS NOT NULL AND p.revoked_at IS NULL
  AND c.operation='acceptStaffInvitation' AND c.binding_kind='PROOF' AND c.target_id=target AND (c.result_version=a.version OR (s.purpose='COURIER' AND identity.courier_credential_version_bound(target)))))) OR
 (s.state='CANCELLED' AND (a.status<>'DISABLED' OR a.activated_at IS NOT NULL OR NOT EXISTS(
  SELECT 1 FROM identity.local_staff_operator_receipt WHERE account_id=target AND operation='CANCEL'))) THEN
  RAISE EXCEPTION 'STAFF_ACTIVATION_EVIDENCE_REQUIRED' USING ERRCODE='23514';END IF;
 IF EXISTS(SELECT 1 FROM identity.local_staff_operator_receipt x WHERE x.account_id=target AND (
  NOT EXISTS(SELECT 1 FROM identity.audit_entry u WHERE u.id=x.audit_id AND u.target_id=target AND u.source='IDENTITY_STAFF' AND u.request_id=x.request_id::text
   AND u.event_type=CASE x.operation WHEN 'PROVISION' THEN 'STAFF_PROVISIONED' WHEN 'RESEND' THEN 'STAFF_INVITATION_RESENT' ELSE 'STAFF_INVITATION_CANCELLED' END)
  OR (x.operation IN ('PROVISION','RESEND') AND NOT EXISTS(
   SELECT 1 FROM identity.action_proof p JOIN identity.invitation_outbox o ON o.proof_id=p.id
   WHERE p.id=x.proof_id AND p.account_id=target AND p.purpose='STAFF_INV' AND p.created_at=x.created_at
   AND p.expires_at=p.created_at+INTERVAL '24 hours' AND o.id=x.message_id AND o.destination COLLATE "C"=s.exact_email AND o.format_version=2 AND o.realm_id IS NULL))
 )) THEN RAISE EXCEPTION 'STAFF_SEALED_EVIDENCE_REQUIRED' USING ERRCODE='23514';END IF;
 IF EXISTS(SELECT 1 FROM identity.action_proof p WHERE p.account_id=target AND p.purpose='STAFF_INV' AND NOT EXISTS(
  SELECT 1 FROM identity.local_staff_operator_receipt x WHERE x.account_id=target AND x.proof_id=p.id)) THEN
  RAISE EXCEPTION 'STAFF_PROOF_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 RETURN NULL;
END $$;

REVOKE ALL ON FUNCTION identity.courier_staff_registered(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.courier_staff_registered(UUID) TO CURRENT_USER;
GRANT EXECUTE ON FUNCTION identity.courier_staff_registered(UUID) TO "${runtimeRole}";
ALTER FUNCTION identity.courier_staff_registered(UUID) OWNER TO identity_staff_writer;
REVOKE ALL ON FUNCTION identity.courier_staff_eligible(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.courier_staff_eligible(UUID) TO CURRENT_USER;
GRANT EXECUTE ON FUNCTION identity.courier_staff_eligible(UUID) TO "${runtimeRole}";
ALTER FUNCTION identity.courier_staff_eligible(UUID) OWNER TO identity_staff_writer;
REVOKE ALL ON FUNCTION identity.lock_local_courier_staff_subject(UUID,BOOLEAN) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.lock_local_courier_staff_subject(UUID,BOOLEAN) TO CURRENT_USER;
ALTER FUNCTION identity.lock_local_courier_staff_subject(UUID,BOOLEAN) OWNER TO identity_staff_writer;
REVOKE ALL ON FUNCTION identity.provision_local_courier_staff(UUID,TEXT,TEXT,TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.provision_local_courier_staff(UUID,TEXT,TEXT,TEXT) TO CURRENT_USER;
GRANT EXECUTE ON FUNCTION identity.provision_local_courier_staff(UUID,TEXT,TEXT,TEXT) TO elogistics_local_courier_operator;
ALTER FUNCTION identity.provision_local_courier_staff(UUID,TEXT,TEXT,TEXT) OWNER TO identity_staff_writer;
REVOKE ALL ON FUNCTION identity.seal_local_courier_staff_invitation(UUID,TEXT,TEXT,BYTEA,BYTEA,BYTEA) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.seal_local_courier_staff_invitation(UUID,TEXT,TEXT,BYTEA,BYTEA,BYTEA) TO CURRENT_USER;
GRANT EXECUTE ON FUNCTION identity.seal_local_courier_staff_invitation(UUID,TEXT,TEXT,BYTEA,BYTEA,BYTEA) TO elogistics_local_courier_operator;
ALTER FUNCTION identity.seal_local_courier_staff_invitation(UUID,TEXT,TEXT,BYTEA,BYTEA,BYTEA) OWNER TO identity_staff_writer;
REVOKE ALL ON FUNCTION identity.disposition_local_courier_staff_invitation(UUID,UUID,TEXT,TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.disposition_local_courier_staff_invitation(UUID,UUID,TEXT,TEXT) TO CURRENT_USER;
GRANT EXECUTE ON FUNCTION identity.disposition_local_courier_staff_invitation(UUID,UUID,TEXT,TEXT) TO elogistics_local_courier_operator;
ALTER FUNCTION identity.disposition_local_courier_staff_invitation(UUID,UUID,TEXT,TEXT) OWNER TO identity_staff_writer;
REVOKE ALL ON FUNCTION identity.accept_local_courier_staff_invitation(UUID,UUID,BYTEA,TEXT,UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.accept_local_courier_staff_invitation(UUID,UUID,BYTEA,TEXT,UUID) TO CURRENT_USER;
GRANT EXECUTE ON FUNCTION identity.accept_local_courier_staff_invitation(UUID,UUID,BYTEA,TEXT,UUID) TO "${runtimeRole}";
ALTER FUNCTION identity.accept_local_courier_staff_invitation(UUID,UUID,BYTEA,TEXT,UUID) OWNER TO identity_staff_writer;
REVOKE ALL ON FUNCTION identity.local_courier_staff_invitation_destination(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.local_courier_staff_invitation_destination(UUID) TO CURRENT_USER;
GRANT EXECUTE ON FUNCTION identity.local_courier_staff_invitation_destination(UUID) TO elogistics_local_courier_operator;
ALTER FUNCTION identity.local_courier_staff_invitation_destination(UUID) OWNER TO identity_staff_writer;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;

-- Native transport has no browser CSRF binding or refresh cookie. The browser CHECK remains SYSTEM/STAFF/OPS/PRICING.


-- Courier RECOVERY reuses ActionProof(15m), protected outbox and typed receipts.
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
ALTER TABLE identity.invitation_outbox DROP CONSTRAINT ck_identity_outbox_purpose_version;
ALTER TABLE identity.invitation_outbox ADD CONSTRAINT ck_identity_outbox_purpose_version CHECK(
 (purpose='INVITATION' AND realm_id IS NOT NULL AND format_version=1) OR
 (purpose='STAFF_INV' AND realm_id IS NULL AND format_version=2) OR
 (purpose='RECOVERY' AND realm_id IS NULL AND format_version=3));
ALTER TABLE identity.invitation_outbox DROP CONSTRAINT invitation_outbox_check;
ALTER TABLE identity.invitation_outbox ADD CONSTRAINT ck_identity_outbox_lifetime CHECK(
 (purpose IN('INVITATION','STAFF_INV') AND expires_at=created_at+INTERVAL '24 hours') OR
 (purpose='RECOVERY' AND expires_at=created_at+INTERVAL '15 minutes'));

ALTER TABLE identity.command_receipt DROP CONSTRAINT command_receipt_operation_check;
ALTER TABLE identity.command_receipt ADD CONSTRAINT command_receipt_operation_check CHECK(operation IN(
 'provisionIdentityAccount','replaceIdentityGrants','disableIdentityAccount','reactivateIdentityAccount','resendIdentityInvitation',
 'requestIdentityRecovery','confirmIdentityRecovery','acceptIdentityInvitation','acceptStaffInvitation','requestCourierRecovery','confirmCourierRecovery'));
ALTER TABLE identity.command_receipt DROP CONSTRAINT ck_identity_receipt_binding;
ALTER TABLE identity.command_receipt ADD CONSTRAINT ck_identity_receipt_binding CHECK(
 (binding_kind='ACTOR' AND actor_id IS NOT NULL AND proof_id IS NULL AND preauth_binding_id IS NULL AND target_id IS NOT NULL AND operation IN('provisionIdentityAccount','replaceIdentityGrants','disableIdentityAccount','reactivateIdentityAccount','resendIdentityInvitation')) OR
 (binding_kind='PROOF' AND actor_id IS NULL AND proof_id IS NOT NULL AND preauth_binding_id IS NULL AND target_id IS NOT NULL AND operation IN('confirmIdentityRecovery','acceptIdentityInvitation','acceptStaffInvitation','requestCourierRecovery','confirmCourierRecovery')) OR
 (binding_kind='PREAUTH' AND actor_id IS NULL AND proof_id IS NULL AND preauth_binding_id IS NOT NULL AND target_id IS NULL AND operation='requestIdentityRecovery'));

CREATE FUNCTION identity.courier_credential_version_bound(p_account UUID) RETURNS BOOLEAN
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 WITH RECURSIVE credential_version(version) AS (
  SELECT c.result_version FROM identity.command_receipt c JOIN identity.action_proof p ON p.id=c.proof_id
  JOIN identity.audit_entry audit ON audit.target_id=p.account_id AND audit.source='IDENTITY_STAFF' AND audit.event_type='STAFF_INVITATION_ACCEPTED' AND audit.occurred_at=p.consumed_at
  WHERE c.target_id=p_account AND p.account_id=p_account AND c.binding_kind='PROOF' AND c.operation='acceptStaffInvitation'
   AND p.purpose='STAFF_INV' AND p.consumed_at IS NOT NULL AND p.revoked_at IS NULL
  UNION
  SELECT c.result_version FROM credential_version previous JOIN identity.command_receipt c ON c.original_version=previous.version
  JOIN identity.action_proof p ON p.id=c.proof_id JOIN identity.invitation_outbox o ON o.proof_id=p.id
  JOIN identity.audit_entry audit ON audit.id=o.id AND audit.target_id=p.account_id AND audit.source='IDENTITY_STAFF' AND audit.event_type='COURIER_PASSWORD_RESET' AND audit.occurred_at=p.consumed_at
  WHERE c.target_id=p_account AND p.account_id=p_account AND c.binding_kind='PROOF' AND c.operation='confirmCourierRecovery'
   AND c.result_version=c.original_version+1 AND c.created_at=p.consumed_at AND p.purpose='RECOVERY' AND p.consumed_at IS NOT NULL AND p.revoked_at IS NULL
 ) SELECT EXISTS(SELECT 1 FROM credential_version c JOIN identity.user_account a ON a.id=p_account AND a.version=c.version
  JOIN identity.local_staff_principal s ON s.account_id=a.id AND s.purpose='COURIER')
$$;

CREATE FUNCTION identity.guard_courier_recovery_proof() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE target UUID; old_target UUID;
BEGIN
 IF TG_OP='DELETE' THEN
  IF OLD.purpose='RECOVERY' AND EXISTS(SELECT 1 FROM identity.local_staff_principal WHERE account_id=OLD.account_id AND purpose='COURIER') THEN RAISE EXCEPTION 'COURIER_RECOVERY_IMMUTABLE' USING ERRCODE='42501';END IF;RETURN OLD;
 END IF;
 target:=NEW.account_id;IF TG_OP='UPDATE' THEN old_target:=OLD.account_id;END IF;
 IF (NEW.purpose='RECOVERY' OR (TG_OP='UPDATE' AND OLD.purpose='RECOVERY')) AND EXISTS(
  SELECT 1 FROM identity.local_staff_principal WHERE account_id IN(target,old_target) AND purpose='COURIER') THEN
  IF TG_TABLE_NAME='action_proof' THEN
   IF current_user<>'identity_staff_writer' OR NEW.purpose<>'RECOVERY' OR NEW.expires_at<>NEW.created_at+INTERVAL '15 minutes' OR (TG_OP='UPDATE' AND
    (ROW(NEW.id,NEW.account_id,NEW.purpose,NEW.token_hash,NEW.created_at,NEW.expires_at,NEW.verifier_key_id) IS DISTINCT FROM ROW(OLD.id,OLD.account_id,OLD.purpose,OLD.token_hash,OLD.created_at,OLD.expires_at,OLD.verifier_key_id)
    OR (OLD.consumed_at IS NOT NULL AND NEW.consumed_at IS DISTINCT FROM OLD.consumed_at) OR (OLD.revoked_at IS NOT NULL AND NEW.revoked_at IS DISTINCT FROM OLD.revoked_at))) THEN
    RAISE EXCEPTION 'COURIER_RECOVERY_WRITE_DENIED' USING ERRCODE='42501';END IF;
  ELSE
   IF NEW.purpose<>'RECOVERY' OR NEW.realm_id IS NOT NULL OR NEW.format_version<>3 OR (TG_OP='INSERT' AND current_user<>'identity_staff_writer') OR (TG_OP='UPDATE' AND
    (ROW(NEW.id,NEW.proof_id,NEW.account_id,NEW.realm_id,NEW.purpose,NEW.destination,NEW.format_version,NEW.verifier_key_id,NEW.encryption_key_id,NEW.created_at,NEW.expires_at) IS DISTINCT FROM ROW(OLD.id,OLD.proof_id,OLD.account_id,OLD.realm_id,OLD.purpose,OLD.destination,OLD.format_version,OLD.verifier_key_id,OLD.encryption_key_id,OLD.created_at,OLD.expires_at)
    OR OLD.status IN('SENT','FAILED','EXPIRED') OR (NEW.status IN('PENDING','LEASED') AND ROW(NEW.nonce,NEW.ciphertext) IS DISTINCT FROM ROW(OLD.nonce,OLD.ciphertext)))) THEN
    RAISE EXCEPTION 'COURIER_RECOVERY_DELIVERY_DENIED' USING ERRCODE='42501';END IF;
  END IF;
 END IF;RETURN NEW;
END $$;
CREATE TRIGGER courier_recovery_proof BEFORE INSERT OR UPDATE OR DELETE ON identity.action_proof FOR EACH ROW EXECUTE FUNCTION identity.guard_courier_recovery_proof();
CREATE TRIGGER courier_recovery_delivery BEFORE INSERT OR UPDATE OR DELETE ON identity.invitation_outbox FOR EACH ROW EXECUTE FUNCTION identity.guard_courier_recovery_proof();

CREATE FUNCTION identity.guard_courier_recovery_receipt() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF NEW.operation IN('requestCourierRecovery','confirmCourierRecovery') AND (current_user<>'identity_staff_writer' OR NEW.binding_kind<>'PROOF' OR NEW.operation_key<>NEW.proof_id OR NOT EXISTS(
  SELECT 1 FROM identity.action_proof p JOIN identity.local_staff_principal s ON s.account_id=p.account_id AND s.purpose='COURIER'
  WHERE p.id=NEW.proof_id AND p.account_id=NEW.target_id AND p.purpose='RECOVERY')) THEN RAISE EXCEPTION 'COURIER_RECOVERY_RECEIPT_DENIED' USING ERRCODE='42501';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER courier_recovery_receipt BEFORE INSERT ON identity.command_receipt FOR EACH ROW EXECUTE FUNCTION identity.guard_courier_recovery_receipt();

CREATE FUNCTION identity.check_courier_recovery_evidence() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE p identity.action_proof;
BEGIN
 IF NEW.purpose<>'RECOVERY' OR NOT EXISTS(SELECT 1 FROM identity.local_staff_principal WHERE account_id=NEW.account_id AND purpose='COURIER') THEN RETURN NULL;END IF;
 IF TG_TABLE_NAME='action_proof' THEN SELECT * INTO p FROM identity.action_proof WHERE id=NEW.id;ELSE SELECT * INTO p FROM identity.action_proof WHERE id=NEW.proof_id;END IF;
 IF NOT EXISTS(SELECT 1 FROM identity.invitation_outbox o JOIN identity.command_receipt c ON c.proof_id=p.id
  JOIN identity.audit_entry audit ON audit.id=p.id AND audit.target_id=p.account_id AND audit.source='IDENTITY_STAFF' AND audit.event_type='COURIER_RECOVERY_REQUESTED' AND audit.occurred_at=p.created_at
  JOIN identity.local_staff_principal s ON s.account_id=p.account_id AND s.purpose='COURIER'
  WHERE o.proof_id=p.id AND o.account_id=p.account_id AND o.purpose='RECOVERY' AND o.realm_id IS NULL AND o.format_version=3 AND o.destination COLLATE "C"=s.exact_email
   AND o.created_at=p.created_at AND o.expires_at=p.expires_at AND c.binding_kind='PROOF' AND c.target_id=p.account_id AND c.operation='requestCourierRecovery' AND c.created_at=p.created_at
   AND c.request_fingerprint=p.token_hash AND c.operation_key=p.id) THEN RAISE EXCEPTION 'COURIER_RECOVERY_EVIDENCE_REQUIRED' USING ERRCODE='23514';END IF;
 IF p.consumed_at IS NOT NULL AND NOT EXISTS(SELECT 1 FROM identity.command_receipt c JOIN identity.invitation_outbox o ON o.proof_id=p.id
  JOIN identity.audit_entry audit ON audit.id=o.id AND audit.event_type='COURIER_PASSWORD_RESET' AND audit.source='IDENTITY_STAFF' AND audit.target_id=p.account_id AND audit.occurred_at=p.consumed_at
  WHERE c.proof_id=p.id AND c.target_id=p.account_id AND c.operation='confirmCourierRecovery' AND c.created_at=p.consumed_at AND c.result_version=c.original_version+1) THEN RAISE EXCEPTION 'COURIER_RECOVERY_CONSUMPTION_REQUIRED' USING ERRCODE='23514';END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER courier_recovery_proof_evidence AFTER INSERT OR UPDATE ON identity.action_proof DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION identity.check_courier_recovery_evidence();
CREATE CONSTRAINT TRIGGER courier_recovery_delivery_evidence AFTER INSERT OR UPDATE ON identity.invitation_outbox DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION identity.check_courier_recovery_evidence();

CREATE FUNCTION identity.queue_courier_recovery(p_proof UUID,p_message UUID,p_account UUID,p_verifier TEXT,p_encryptor TEXT,p_hash BYTEA,p_nonce BYTEA,p_cipher BYTEA,p_request UUID,p_created TIMESTAMPTZ,p_expires TIMESTAMPTZ) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ DECLARE a identity.user_account;stamp TIMESTAMPTZ;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);SELECT * INTO a FROM identity.user_account WHERE id=p_account FOR UPDATE;stamp:=clock_timestamp();
 IF NOT identity.courier_staff_eligible(p_account) THEN RAISE EXCEPTION 'TOKEN_INVALID_OR_EXPIRED' USING ERRCODE='23514';END IF;
 IF p_proof IS NULL OR p_message IS NULL OR p_proof=p_message OR p_request IS NULL OR p_proof='00000000-0000-0000-0000-000000000000' OR p_message='00000000-0000-0000-0000-000000000000'
  OR p_created IS NULL OR p_expires IS NULL OR p_created>stamp OR p_expires<=stamp OR p_expires<>p_created+INTERVAL '15 minutes'
  OR p_verifier IS NULL OR p_verifier !~ '^[A-Za-z0-9_-]{1,64}$' OR p_encryptor IS NULL OR p_encryptor !~ '^[A-Za-z0-9_-]{1,64}$'
  OR p_hash IS NULL OR octet_length(p_hash)<>32 OR p_nonce IS NULL OR octet_length(p_nonce)<>12 OR p_cipher IS NULL OR octet_length(p_cipher)<>59 THEN RAISE EXCEPTION 'COURIER_RECOVERY_INVALID' USING ERRCODE='23514';END IF;
 UPDATE identity.action_proof SET revoked_at=stamp WHERE account_id=p_account AND purpose='RECOVERY' AND consumed_at IS NULL AND revoked_at IS NULL;
 UPDATE identity.invitation_outbox SET status='EXPIRED',nonce=NULL,ciphertext=NULL,lease_id=NULL,lease_until=NULL,finished_at=stamp,last_outcome='NOT_ELIGIBLE' WHERE account_id=p_account AND purpose='RECOVERY' AND status IN('PENDING','LEASED');
 INSERT INTO identity.action_proof(id,account_id,purpose,token_hash,created_at,expires_at,verifier_key_id) VALUES(p_proof,p_account,'RECOVERY',p_hash,p_created,p_expires,p_verifier);
 INSERT INTO identity.invitation_outbox(id,proof_id,account_id,realm_id,purpose,destination,format_version,verifier_key_id,encryption_key_id,created_at,expires_at,status,next_attempt_at,nonce,ciphertext)
 VALUES(p_message,p_proof,p_account,NULL,'RECOVERY',a.email,3,p_verifier,p_encryptor,p_created,p_expires,'PENDING',p_created,p_nonce,p_cipher);
 INSERT INTO identity.command_receipt(binding_kind,proof_id,operation,operation_key,request_fingerprint,target_id,original_version,result_version,result_status,created_at,expires_at)
 VALUES('PROOF',p_proof,'requestCourierRecovery',p_proof,p_hash,p_account,a.version,a.version,202,p_created,p_expires);
 INSERT INTO identity.audit_entry(id,target_id,event_type,source,request_id,occurred_at) VALUES(p_proof,p_account,'COURIER_RECOVERY_REQUESTED','IDENTITY_STAFF',p_request::text,p_created);
END $$;

CREATE FUNCTION identity.confirm_courier_recovery(p_proof UUID,p_fingerprint BYTEA,p_password TEXT,p_request UUID) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ DECLARE p identity.action_proof;a identity.user_account;r identity.command_receipt;message UUID;stamp TIMESTAMPTZ;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);SELECT * INTO p FROM identity.action_proof WHERE id=p_proof AND purpose='RECOVERY' FOR UPDATE;
 SELECT * INTO a FROM identity.user_account WHERE id=p.account_id FOR UPDATE;stamp:=clock_timestamp();
 IF p.id IS NULL OR NOT identity.courier_staff_eligible(p.account_id) OR p.revoked_at IS NOT NULL OR p.created_at>stamp OR p.expires_at<=stamp THEN RAISE EXCEPTION 'TOKEN_INVALID_OR_EXPIRED' USING ERRCODE='23514';END IF;
 IF p_fingerprint IS NULL OR octet_length(p_fingerprint)<>32 OR p_password IS NULL OR p_password !~ '^\$2[aby]\$[0-9]{2}\$[./A-Za-z0-9]{53}$' OR p_request IS NULL THEN RAISE EXCEPTION 'COURIER_RECOVERY_INVALID' USING ERRCODE='23514';END IF;
 SELECT * INTO r FROM identity.command_receipt WHERE binding_kind='PROOF' AND proof_id=p.id AND operation='confirmCourierRecovery' AND operation_key=p.id;
 IF FOUND THEN IF r.request_fingerprint<>p_fingerprint THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  IF p.consumed_at IS NULL OR r.result_version<>a.version THEN RAISE EXCEPTION 'TOKEN_INVALID_OR_EXPIRED' USING ERRCODE='23514';END IF;RETURN;END IF;
 IF p.consumed_at IS NOT NULL THEN RAISE EXCEPTION 'TOKEN_INVALID_OR_EXPIRED' USING ERRCODE='23514';END IF;
 SELECT id INTO message FROM identity.invitation_outbox WHERE proof_id=p.id AND purpose='RECOVERY' AND format_version=3;
 IF message IS NULL THEN RAISE EXCEPTION 'TOKEN_INVALID_OR_EXPIRED' USING ERRCODE='23514';END IF;
 UPDATE identity.action_proof SET consumed_at=stamp WHERE id=p.id;
 INSERT INTO identity.command_receipt(binding_kind,proof_id,operation,operation_key,request_fingerprint,target_id,original_version,result_version,result_status,created_at,expires_at)
 VALUES('PROOF',p.id,'confirmCourierRecovery',p.id,p_fingerprint,p.account_id,a.version,a.version+1,204,stamp,p.expires_at);
 INSERT INTO identity.audit_entry(id,target_id,event_type,source,request_id,occurred_at) VALUES(message,p.account_id,'COURIER_PASSWORD_RESET','IDENTITY_STAFF',p_request::text,stamp);
 UPDATE identity.user_account SET password_hash=p_password,version=version+1,auth_version=auth_version+1,updated_at=stamp WHERE id=p.account_id;
 UPDATE identity.auth_session SET revoked_at=stamp WHERE account_id=p.account_id AND audience='COURIER' AND revoked_at IS NULL;
 UPDATE identity.refresh_token SET revoked_at=stamp WHERE session_id IN(SELECT id FROM identity.auth_session WHERE account_id=p.account_id AND audience='COURIER') AND revoked_at IS NULL;
 UPDATE identity.invitation_outbox SET status='EXPIRED',nonce=NULL,ciphertext=NULL,lease_id=NULL,lease_until=NULL,finished_at=stamp,last_outcome='NOT_ELIGIBLE' WHERE proof_id=p.id AND status IN('PENDING','LEASED');
END $$;

REVOKE ALL ON FUNCTION identity.courier_credential_version_bound(UUID),identity.guard_courier_recovery_proof(),identity.guard_courier_recovery_receipt(),identity.check_courier_recovery_evidence(),identity.queue_courier_recovery(UUID,UUID,UUID,TEXT,TEXT,BYTEA,BYTEA,BYTEA,UUID,TIMESTAMPTZ,TIMESTAMPTZ),identity.confirm_courier_recovery(UUID,BYTEA,TEXT,UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.queue_courier_recovery(UUID,UUID,UUID,TEXT,TEXT,BYTEA,BYTEA,BYTEA,UUID,TIMESTAMPTZ,TIMESTAMPTZ),identity.confirm_courier_recovery(UUID,BYTEA,TEXT,UUID) TO "${runtimeRole}";
GRANT EXECUTE ON FUNCTION identity.courier_credential_version_bound(UUID) TO CURRENT_USER;
-- The retained V36 trigger owner can differ from the migrator after RESET ROLE.
-- Grant only to that exact existing function owner, never the runtime principal.
DO $$ DECLARE trigger_owner NAME; BEGIN
 SELECT pg_get_userbyid(proowner) INTO trigger_owner FROM pg_proc WHERE oid='identity.check_local_staff_evidence()'::regprocedure;
 EXECUTE format('GRANT EXECUTE ON FUNCTION identity.courier_credential_version_bound(UUID) TO %I',trigger_owner);
END $$;
ALTER FUNCTION identity.courier_credential_version_bound(UUID) OWNER TO identity_staff_writer;
ALTER FUNCTION identity.guard_courier_recovery_proof() OWNER TO identity_staff_writer;
ALTER FUNCTION identity.guard_courier_recovery_receipt() OWNER TO identity_staff_writer;
ALTER FUNCTION identity.check_courier_recovery_evidence() OWNER TO identity_staff_writer;
ALTER FUNCTION identity.queue_courier_recovery(UUID,UUID,UUID,TEXT,TEXT,BYTEA,BYTEA,BYTEA,UUID,TIMESTAMPTZ,TIMESTAMPTZ) OWNER TO identity_staff_writer;
ALTER FUNCTION identity.confirm_courier_recovery(UUID,BYTEA,TEXT,UUID) OWNER TO identity_staff_writer;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;

CREATE OR REPLACE FUNCTION identity.guard_local_staff_account() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN

 IF TG_OP='UPDATE' AND current_user='identity_staff_writer' AND OLD.status='ACTIVE'
  AND EXISTS(SELECT 1 FROM identity.local_staff_principal WHERE account_id=OLD.id AND purpose='COURIER')
  AND NEW.version=OLD.version+1 AND NEW.auth_version=OLD.auth_version+1 AND NEW.updated_at>=OLD.updated_at
  AND NEW.password_hash IS DISTINCT FROM OLD.password_hash
  AND (to_jsonb(NEW)-'password_hash'-'version'-'auth_version'-'updated_at')=(to_jsonb(OLD)-'password_hash'-'version'-'auth_version'-'updated_at') THEN
  IF NOT identity.courier_staff_eligible(OLD.id) OR NOT EXISTS(
   SELECT 1 FROM identity.command_receipt c JOIN identity.action_proof p ON p.id=c.proof_id
   JOIN identity.invitation_outbox o ON o.proof_id=p.id JOIN identity.audit_entry audit ON audit.id=o.id
   WHERE c.operation='confirmCourierRecovery' AND c.binding_kind='PROOF' AND c.target_id=OLD.id
    AND p.account_id=OLD.id AND p.purpose='RECOVERY' AND p.consumed_at=NEW.updated_at AND p.revoked_at IS NULL
    AND c.original_version=OLD.version AND c.result_version=NEW.version AND c.created_at=NEW.updated_at
    AND c.xmin::text=pg_current_xact_id()::text AND p.xmin::text=pg_current_xact_id()::text
    AND audit.target_id=OLD.id AND audit.event_type='COURIER_PASSWORD_RESET' AND audit.source='IDENTITY_STAFF' AND audit.occurred_at=NEW.updated_at
    AND audit.xmin::text=pg_current_xact_id()::text) THEN
   RAISE EXCEPTION 'COURIER_RECOVERY_RECEIPT_REQUIRED' USING ERRCODE='42501';END IF;
  RETURN NEW;
 END IF;
 IF EXISTS(SELECT 1 FROM identity.local_staff_principal WHERE account_id=OLD.id) THEN
  IF TG_OP='UPDATE' AND current_user='identity_staff_writer' AND OLD.status='ACTIVE'
   AND NEW.auth_version=OLD.auth_version+1 AND NEW.updated_at>=OLD.updated_at
   AND (to_jsonb(NEW)-'auth_version'-'updated_at')=(to_jsonb(OLD)-'auth_version'-'updated_at')
   AND EXISTS(SELECT 1 FROM identity.local_staff_principal WHERE account_id=OLD.id AND purpose='PRICING') THEN
   IF NOT pg_has_role(session_user,'elogistics_local_pricing_operator','MEMBER') OR NOT EXISTS(
    SELECT 1 FROM identity.pricing_capability c JOIN identity.pricing_capability_receipt receipt ON receipt.operation_id=c.last_operation
    JOIN identity.pricing_capability_audit audit ON audit.id=receipt.audit_id
    WHERE c.account_id=OLD.id AND receipt.capability_id=c.id AND receipt.result_version=c.version
     AND receipt.operator_principal=session_user AND receipt.created_at=NEW.updated_at
     AND receipt.xmin::text=pg_current_xact_id()::text AND audit.operation_id=receipt.operation_id
     AND audit.account_id=c.account_id AND audit.capability_id=c.id AND audit.operation=receipt.operation
     AND audit.operator_principal=receipt.operator_principal
     AND ((c.state='ACTIVE' AND receipt.operation='GRANT') OR (c.state='REVOKED' AND receipt.operation='REVOKE')))
   THEN RAISE EXCEPTION 'PRICING_SECURITY_RECEIPT_REQUIRED' USING ERRCODE='42501';END IF;
   RETURN NEW;
  END IF;
  IF current_user<>'identity_staff_writer' OR TG_OP='DELETE' OR
   ROW(NEW.id,NEW.username,NEW.display_name,NEW.email,NEW.created_at) IS DISTINCT FROM ROW(OLD.id,OLD.username,OLD.display_name,OLD.email,OLD.created_at)
   OR OLD.status<>'PENDING_ACTIVATION' OR NEW.status NOT IN ('ACTIVE','DISABLED') OR NEW.version<>OLD.version+1 OR NEW.auth_version<>OLD.auth_version+1 THEN
   RAISE EXCEPTION 'STAFF_ACCOUNT_WRITE_DENIED' USING ERRCODE='42501';END IF;
 END IF;
 IF TG_OP='DELETE' THEN RETURN OLD;END IF;RETURN NEW;
END $$;
