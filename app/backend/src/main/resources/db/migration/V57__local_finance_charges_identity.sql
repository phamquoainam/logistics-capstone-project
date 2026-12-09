-- ADR0028 / NAM-M1-LOCAL-BUSINESS-FINANCE-20261203. Default-off LOCAL/TEST.
-- Forward-only: no account, grant, operator role, membership or business seed.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
ALTER TABLE identity.local_staff_principal DROP CONSTRAINT local_staff_principal_purpose_check;
ALTER TABLE identity.local_staff_principal ADD CONSTRAINT local_staff_principal_purpose_check CHECK(purpose IN('SUPPORT','OPERATIONS','PRICING','COURIER','FINANCE'));
ALTER TABLE identity.local_staff_operator_receipt DROP CONSTRAINT local_staff_operator_receipt_namespace_check;
ALTER TABLE identity.local_staff_operator_receipt ADD CONSTRAINT local_staff_operator_receipt_namespace_check CHECK(namespace IN('CSKH_IDENTITY_V1','OPS_IDENTITY_V1','PRICING_IDENTITY_V1','COURIER_IDENTITY_V1','FINANCE_IDENTITY_V1'));
ALTER TABLE identity.auth_session DROP CONSTRAINT auth_session_audience_check;
ALTER TABLE identity.auth_session ADD CONSTRAINT auth_session_audience_check CHECK(audience IN('SYSTEM','STAFF','OPS','PRICING','COURIER','FINANCE'));
ALTER TABLE identity.csrf_binding DROP CONSTRAINT csrf_binding_audience_check;
ALTER TABLE identity.csrf_binding ADD CONSTRAINT csrf_binding_audience_check CHECK(audience IN('SYSTEM','STAFF','OPS','PRICING','COURIER','FINANCE'));


CREATE OR REPLACE FUNCTION identity.finance_staff_registered(p_account UUID) RETURNS BOOLEAN LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT EXISTS(SELECT 1 FROM identity.local_staff_principal WHERE account_id=p_account AND purpose='FINANCE')
$$;

CREATE OR REPLACE FUNCTION identity.finance_staff_eligible(p_account UUID) RETURNS BOOLEAN LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT identity.local_staff_environment_matches() AND EXISTS(SELECT 1 FROM identity.local_staff_principal s JOIN identity.user_account a ON a.id=s.account_id
 JOIN identity.local_staff_environment e ON e.singleton AND s.environment=e.environment
 JOIN identity.local_admin_environment ae ON ae.singleton AND ae.environment=e.environment
 JOIN identity.realm realm ON realm.id=ae.realm_id AND realm.status='ACTIVE'
 WHERE s.account_id=p_account AND s.purpose='FINANCE' AND s.state='ACTIVE' AND a.status='ACTIVE' AND a.email_verified AND a.password_hash IS NOT NULL
 AND identity.local_admin_environment_matches(e.environment))
$$;

CREATE OR REPLACE FUNCTION identity.accept_local_finance_staff_invitation(p_proof UUID,p_key UUID,p_fingerprint BYTEA,p_password_verifier TEXT,p_request UUID) RETURNS VOID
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
 IF s.purpose IS DISTINCT FROM 'FINANCE' OR p.id IS NULL OR p.revoked_at IS NOT NULL OR p.expires_at<=stamp OR NOT EXISTS(
  SELECT 1 FROM identity.invitation_outbox WHERE proof_id=p.id AND destination COLLATE "C"=s.exact_email AND purpose='STAFF_INV' AND format_version=2) THEN
  RAISE EXCEPTION 'TOKEN_INVALID_OR_EXPIRED' USING ERRCODE='23514';END IF;
 SELECT * INTO r FROM identity.command_receipt WHERE binding_kind='PROOF' AND binding_id=p_proof AND operation='acceptStaffInvitation' AND operation_key=p_key;
 IF FOUND THEN
  IF r.request_fingerprint<>p_fingerprint THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  IF p.consumed_at IS NULL OR NOT identity.finance_staff_eligible(p.account_id) OR r.result_version<>a.version THEN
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

-- Replace each existing routine as its canonical NOLOGIN owner, with no membership change.
SET LOCAL ROLE identity_staff_writer;
CREATE OR REPLACE FUNCTION identity.reserve_workforce_invitation(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_name TEXT,p_email TEXT,p_purpose TEXT,p_reason TEXT,p_request UUID)
RETURNS TABLE(account_id UUID,proof_id UUID,message_id UUID,legacy_request_id UUID,created_at TIMESTAMPTZ,expires_at TIMESTAMPTZ,version BIGINT,replayed BOOLEAN)
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE old identity.workforce_command_receipt;e identity.local_staff_environment;h BYTEA;target UUID;proof UUID;message UUID;legacy UUID;old_audit UUID;new_audit UUID;stamp TIMESTAMPTZ;namespace TEXT;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.workforce_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_request IS NULL OR p_purpose IS NULL OR p_purpose NOT IN('SUPPORT','OPERATIONS','COURIER','FINANCE')
  OR p_name IS NULL OR p_name<>btrim(p_name) OR length(p_name) NOT BETWEEN 1 AND 120 OR p_name ~ '[[:cntrl:]]'
  OR p_email IS NULL OR length(p_email) NOT BETWEEN 3 AND 254 OR p_email !~ '^[^[:space:]@]+@[^[:space:]@]+\.[^[:space:]@]+$'
  OR p_reason IS NULL OR p_reason<>btrim(p_reason) OR length(p_reason) NOT BETWEEN 1 AND 500 OR p_reason ~ '[[:cntrl:]]' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 h:=sha256(convert_to(jsonb_build_array('WORKFORCE_V1',p_actor,p_realm,p_environment,'INVITE',p_name,p_email,p_purpose,p_reason)::text,'UTF8'));
 SELECT * INTO old FROM identity.workforce_command_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
 IF FOUND THEN
  IF old.operation<>'INVITE' OR old.payload_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN QUERY SELECT old.target_id,r.proof_id,r.message_id,r.request_id,r.created_at,r.created_at+INTERVAL '24 hours',old.result_version,TRUE FROM identity.local_staff_operator_receipt r WHERE r.request_id=old.legacy_request_id;RETURN;
 END IF;
 IF EXISTS(SELECT 1 FROM identity.user_account WHERE email COLLATE "C"=p_email COLLATE "C") OR EXISTS(SELECT 1 FROM identity.customer_enrollment WHERE exact_email COLLATE "C"=p_email COLLATE "C" AND status='PENDING') THEN
  RAISE EXCEPTION 'IDENTITY_CONFLICT' USING ERRCODE='23514';END IF;
 SELECT * INTO e FROM identity.local_staff_environment WHERE singleton;
 target:=gen_random_uuid();proof:=gen_random_uuid();message:=gen_random_uuid();legacy:=gen_random_uuid();old_audit:=gen_random_uuid();new_audit:=gen_random_uuid();stamp:=clock_timestamp();
 namespace:=CASE p_purpose WHEN 'SUPPORT' THEN 'CSKH_IDENTITY_V1' WHEN 'OPERATIONS' THEN 'OPS_IDENTITY_V1' WHEN 'FINANCE' THEN 'FINANCE_IDENTITY_V1' ELSE 'COURIER_IDENTITY_V1' END;
 INSERT INTO identity.user_account(id,username,display_name,email,status,created_at,updated_at) VALUES(target,lower(p_purpose)||'-'||target,p_name,p_email,'PENDING_ACTIVATION',stamp,stamp);
 INSERT INTO identity.local_staff_principal VALUES(target,p_email,p_purpose,e.environment,'PENDING',1,legacy,stamp,stamp);
 INSERT INTO identity.audit_entry(id,target_id,event_type,source,reason,request_id,occurred_at) VALUES(old_audit,target,'STAFF_PROVISIONED','IDENTITY_STAFF','Runtime workforce command; see scoped workforce audit',legacy::text,stamp);
 INSERT INTO identity.local_staff_operator_receipt VALUES(legacy,namespace,session_user,e.environment,e.system_identifier,e.database_oid,e.database_name,'PROVISION',h,target,proof,message,old_audit,'PENDING_VERIFICATION','Runtime workforce command; see scoped workforce audit',stamp);
 INSERT INTO identity.workforce_command_receipt VALUES(p_actor,p_realm,p_key,p_session,p_auth,p_environment,'INVITE',h,target,target,NULL,1,201,legacy,new_audit,stamp);
 INSERT INTO identity.workforce_audit VALUES(new_audit,p_actor,p_session,p_auth,p_realm,p_environment,target,'INVITE',p_key,h,p_reason,stamp);
 RETURN QUERY SELECT target,proof,message,legacy,stamp,stamp+INTERVAL '24 hours',1::BIGINT,FALSE;
END $$;

CREATE OR REPLACE FUNCTION identity.seal_workforce_invitation(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_legacy UUID,p_verifier TEXT,p_encryptor TEXT,p_hash BYTEA,p_nonce BYTEA,p_cipher BYTEA)
RETURNS VOID LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt identity.workforce_command_receipt;legacy identity.local_staff_operator_receipt;destination TEXT;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.workforce_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 SELECT * INTO receipt FROM identity.workforce_command_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
 SELECT * INTO legacy FROM identity.local_staff_operator_receipt WHERE request_id=p_legacy;
 IF receipt.operation_key IS NULL OR legacy.request_id IS NULL OR receipt.legacy_request_id IS DISTINCT FROM p_legacy OR receipt.operation NOT IN('INVITE','RESEND')
  OR NOT EXISTS(SELECT 1 FROM identity.workforce_command_receipt r WHERE r.actor_id=p_actor AND r.realm_id=p_realm AND r.operation_key=p_key AND r.xmin::text=pg_current_xact_id()::text)
  OR legacy.account_id IS DISTINCT FROM receipt.target_id OR legacy.operator_principal<>session_user OR legacy.created_at+INTERVAL '24 hours'<=clock_timestamp()
  OR p_verifier IS NULL OR p_verifier !~ '^[A-Za-z0-9_-]{1,64}$' OR p_encryptor IS NULL OR p_encryptor !~ '^[A-Za-z0-9_-]{1,64}$'
  OR p_hash IS NULL OR octet_length(p_hash)<>32 OR p_nonce IS NULL OR octet_length(p_nonce)<>12 OR p_cipher IS NULL OR octet_length(p_cipher)<>59 THEN RAISE EXCEPTION 'WORKFORCE_SEAL_REJECTED' USING ERRCODE='23514';END IF;
 SELECT exact_email INTO destination FROM identity.local_staff_principal WHERE account_id=receipt.target_id AND purpose IN('SUPPORT','OPERATIONS','COURIER','FINANCE') AND state='PENDING';
 IF destination IS NULL THEN RAISE EXCEPTION 'WORKFORCE_SEAL_REJECTED' USING ERRCODE='23514';END IF;
 INSERT INTO identity.action_proof(id,account_id,purpose,token_hash,created_at,expires_at,verifier_key_id) VALUES(legacy.proof_id,legacy.account_id,'STAFF_INV',p_hash,legacy.created_at,legacy.created_at+INTERVAL '24 hours',p_verifier);
 INSERT INTO identity.invitation_outbox(id,proof_id,account_id,realm_id,purpose,destination,format_version,verifier_key_id,encryption_key_id,created_at,expires_at,status,next_attempt_at,nonce,ciphertext)
 VALUES(legacy.message_id,legacy.proof_id,legacy.account_id,NULL,'STAFF_INV',destination,2,p_verifier,p_encryptor,legacy.created_at,legacy.created_at+INTERVAL '24 hours','PENDING',legacy.created_at,p_nonce,p_cipher);
END $$;

CREATE OR REPLACE FUNCTION identity.read_workforce(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_request UUID,p_target UUID,p_purpose TEXT,p_state TEXT,p_after UUID,p_limit INTEGER)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE rows JSONB;result JSONB;page JSONB;h BYTEA;snapshot identity.workforce_query_snapshot;position INTEGER:=0;next UUID;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.workforce_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_request IS NULL OR p_limit IS NULL OR p_limit NOT BETWEEN 1 AND 50 OR (p_purpose IS NOT NULL AND p_purpose NOT IN('SUPPORT','OPERATIONS','COURIER','FINANCE'))
  OR (p_state IS NOT NULL AND p_state NOT IN('PENDING_ACTIVATION','ACTIVE','DISABLED'))
  OR (p_target IS NOT NULL AND (p_purpose IS NOT NULL OR p_state IS NOT NULL OR p_after IS NOT NULL)) THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 SELECT coalesce(jsonb_agg(record ORDER BY account_id),'[]'::jsonb) INTO rows FROM(
  SELECT a.id account_id,jsonb_build_object('accountId',a.id,'displayName',a.display_name,
   'maskedEmail',left(a.email,1)||'•••'||substring(a.email FROM strpos(a.email,'@')),'purpose',sp.purpose,'accountStatus',a.status,'version',a.auth_version) record
  FROM identity.local_staff_principal sp JOIN identity.user_account a ON a.id=sp.account_id AND a.email COLLATE "C"=sp.exact_email
  WHERE sp.environment=p_environment AND sp.purpose IN('SUPPORT','OPERATIONS','COURIER','FINANCE') AND a.id<>p_actor
   AND (p_target IS NULL OR a.id=p_target) AND (p_purpose IS NULL OR sp.purpose=p_purpose) AND (p_state IS NULL OR a.status=p_state)) filtered;
 IF p_target IS NOT NULL THEN
  IF jsonb_array_length(rows)<>1 THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;result:=rows->0;
 ELSE
  DELETE FROM identity.workforce_query_snapshot WHERE expires_at<=clock_timestamp();
  h:=sha256(convert_to(rows::text,'UTF8'));
  IF p_after IS NOT NULL THEN
   SELECT s.* INTO snapshot FROM identity.workforce_query_page q JOIN identity.workforce_query_snapshot s ON s.id=q.snapshot_id WHERE q.token=p_after;
   SELECT start_index INTO position FROM identity.workforce_query_page WHERE token=p_after;
   IF snapshot.id IS NULL OR snapshot.actor_id<>p_actor OR snapshot.realm_id<>p_realm OR snapshot.actor_auth_version<>p_auth OR snapshot.environment<>p_environment
    OR snapshot.purpose IS DISTINCT FROM p_purpose OR snapshot.state IS DISTINCT FROM p_state OR snapshot.page_limit<>p_limit OR snapshot.fingerprint<>h THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  ELSE
   snapshot.id:=gen_random_uuid();snapshot.items:=rows;
   INSERT INTO identity.workforce_query_snapshot VALUES(snapshot.id,p_actor,p_realm,p_auth,p_environment,p_purpose,p_state,p_limit,rows,h,clock_timestamp()+INTERVAL '15 minutes');
  END IF;
  SELECT coalesce(jsonb_agg(value ORDER BY ordinality),'[]'::jsonb) INTO page FROM jsonb_array_elements(snapshot.items) WITH ORDINALITY WHERE ordinality>position AND ordinality<=position+p_limit;
  IF position+p_limit<jsonb_array_length(snapshot.items) THEN
   INSERT INTO identity.workforce_query_page VALUES(gen_random_uuid(),snapshot.id,position+p_limit) ON CONFLICT(snapshot_id,start_index) DO NOTHING;
   SELECT token INTO next FROM identity.workforce_query_page WHERE snapshot_id=snapshot.id AND start_index=position+p_limit;
  END IF;
  result:=jsonb_build_object('items',page,'nextCursor',next);
 END IF;
 INSERT INTO identity.workforce_audit VALUES(gen_random_uuid(),p_actor,p_session,p_auth,p_realm,p_environment,p_target,CASE WHEN p_target IS NULL THEN 'LIST' ELSE 'DETAIL' END,NULL,
  sha256(convert_to(jsonb_build_array('WORKFORCE_READ_V1',p_request,p_target,p_purpose,p_state,p_after,p_limit,result)::text,'UTF8')),NULL,clock_timestamp());
 RETURN result;
END $$;

CREATE OR REPLACE FUNCTION identity.workforce_credential_version_bound(p_account UUID) RETURNS BOOLEAN
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 WITH RECURSIVE edges(original,result) AS(
  SELECT c.original_version,c.result_version FROM identity.command_receipt c JOIN identity.action_proof p ON p.id=c.proof_id
  JOIN identity.invitation_outbox o ON o.proof_id=p.id JOIN identity.audit_entry audit ON audit.id=o.id
  JOIN identity.local_staff_principal sp ON sp.account_id=p_account AND sp.purpose='COURIER'
  WHERE c.target_id=p_account AND p.account_id=p_account AND c.binding_kind='PROOF' AND c.operation='confirmCourierRecovery'
   AND c.result_version=c.original_version+1 AND c.created_at=p.consumed_at AND p.purpose='RECOVERY' AND p.consumed_at IS NOT NULL AND p.revoked_at IS NULL
   AND audit.target_id=p_account AND audit.source='IDENTITY_STAFF' AND audit.event_type='COURIER_PASSWORD_RESET' AND audit.occurred_at=p.consumed_at
  UNION ALL
  SELECT change.original_version,change.result_version FROM identity.workforce_account_change change
  JOIN identity.workforce_command_receipt receipt USING(actor_id,realm_id,operation_key) JOIN identity.workforce_audit audit ON audit.id=receipt.audit_id
  WHERE change.target_id=p_account AND receipt.target_id=p_account AND receipt.operation=change.operation AND receipt.original_version=change.original_auth_version AND receipt.result_version=change.result_auth_version
   AND audit.target_id=p_account AND audit.operation=change.operation AND audit.operation_key=change.operation_key AND audit.occurred_at=change.occurred_at
 ),credential_version(version) AS(
  SELECT c.result_version FROM identity.command_receipt c JOIN identity.action_proof p ON p.id=c.proof_id
  JOIN identity.audit_entry audit ON audit.target_id=p.account_id AND audit.source='IDENTITY_STAFF' AND audit.event_type='STAFF_INVITATION_ACCEPTED' AND audit.occurred_at=p.consumed_at
  WHERE c.target_id=p_account AND p.account_id=p_account AND c.binding_kind='PROOF' AND c.operation='acceptStaffInvitation' AND p.purpose='STAFF_INV' AND p.consumed_at IS NOT NULL AND p.revoked_at IS NULL
  UNION SELECT edge.result FROM credential_version previous JOIN edges edge ON edge.original=previous.version
 ) SELECT EXISTS(SELECT 1 FROM credential_version chain JOIN identity.user_account a ON a.id=p_account AND a.version=chain.version
  JOIN identity.local_staff_principal sp ON sp.account_id=a.id AND sp.purpose IN('SUPPORT','OPERATIONS','COURIER','FINANCE') AND sp.state='ACTIVE'
  WHERE a.status IN('ACTIVE','DISABLED') AND a.email_verified AND a.password_hash IS NOT NULL AND a.activated_at IS NOT NULL)
$$;

CREATE OR REPLACE FUNCTION identity.workforce_account_transition_bound(p_old identity.user_account,p_new identity.user_account) RETURNS BOOLEAN
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT p_new.version=p_old.version+1 AND p_new.auth_version=p_old.auth_version+1 AND p_new.updated_at>=p_old.updated_at
  AND (to_jsonb(p_new)-'status'-'disabled_at'-'version'-'auth_version'-'updated_at')=(to_jsonb(p_old)-'status'-'disabled_at'-'version'-'auth_version'-'updated_at')
  AND EXISTS(SELECT 1 FROM identity.workforce_account_change change JOIN identity.workforce_command_receipt receipt USING(actor_id,realm_id,operation_key)
   JOIN identity.local_staff_principal sp ON sp.account_id=change.target_id AND sp.purpose IN('SUPPORT','OPERATIONS','COURIER','FINANCE') AND sp.state='ACTIVE'
   WHERE change.target_id=p_old.id AND change.original_version=p_old.version AND change.result_version=p_new.version AND change.original_auth_version=p_old.auth_version AND change.result_auth_version=p_new.auth_version
    AND change.old_state=p_old.status AND change.new_state=p_new.status AND change.occurred_at=p_new.updated_at AND change.xmin::text=pg_current_xact_id()::text AND receipt.xmin::text=pg_current_xact_id()::text
    AND ((p_new.status='DISABLED' AND p_new.disabled_at IS NOT NULL) OR (p_new.status='ACTIVE' AND p_new.disabled_at IS NULL))
    AND identity.workforce_actor_bound(receipt.actor_id,receipt.session_id,receipt.actor_auth_version,receipt.realm_id,receipt.environment))
$$;

CREATE OR REPLACE FUNCTION identity.change_workforce_state(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_target UUID,p_expected BIGINT,p_state TEXT,p_reason TEXT)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE a identity.user_account;sp identity.local_staff_principal;receipt identity.workforce_command_receipt;h BYTEA;operation_name TEXT;audit UUID;stamp TIMESTAMPTZ;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.workforce_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_target IS NULL OR p_expected IS NULL OR p_expected<1 OR p_state IS NULL OR p_state NOT IN('ACTIVE','DISABLED')
  OR p_reason IS NULL OR p_reason<>btrim(p_reason) OR length(p_reason) NOT BETWEEN 1 AND 500 OR p_reason ~ '[[:cntrl:]]' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_target=p_actor THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 operation_name:=CASE p_state WHEN 'DISABLED' THEN 'DISABLE' ELSE 'REACTIVATE' END;
 h:=sha256(convert_to(jsonb_build_array('WORKFORCE_V1',p_actor,p_realm,p_environment,operation_name,p_target,p_expected,p_state,p_reason)::text,'UTF8'));
 SELECT * INTO receipt FROM identity.workforce_command_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
 IF receipt.operation_key IS NOT NULL THEN
  IF receipt.payload_digest<>h OR receipt.target_id<>p_target OR receipt.operation<>operation_name THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('operationId',p_key,'targetId',p_target,'operation',operation_name,'committedVersion',receipt.result_version,'outcome','COMMITTED','replayed',TRUE);
 END IF;
 SELECT * INTO a FROM identity.user_account WHERE id=p_target FOR UPDATE;SELECT * INTO sp FROM identity.local_staff_principal WHERE account_id=p_target;
 IF sp.account_id IS NULL OR sp.purpose NOT IN('SUPPORT','OPERATIONS','COURIER','FINANCE') OR sp.environment<>p_environment THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF a.auth_version<>p_expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF sp.state<>'ACTIVE' OR a.status NOT IN('ACTIVE','DISABLED') OR a.status=p_state OR NOT a.email_verified OR a.password_hash IS NULL OR a.activated_at IS NULL OR NOT identity.workforce_credential_version_bound(a.id) THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();audit:=gen_random_uuid();
 INSERT INTO identity.workforce_command_receipt VALUES(p_actor,p_realm,p_key,p_session,p_auth,p_environment,operation_name,h,p_target,p_target,a.auth_version,a.auth_version+1,200,NULL,audit,stamp);
 INSERT INTO identity.workforce_audit VALUES(audit,p_actor,p_session,p_auth,p_realm,p_environment,p_target,operation_name,p_key,h,p_reason,stamp);
 INSERT INTO identity.workforce_account_change VALUES(p_target,a.version,a.version+1,a.auth_version,a.auth_version+1,p_actor,p_realm,p_key,operation_name,a.status,p_state,stamp);
 UPDATE identity.user_account SET status=p_state,disabled_at=CASE p_state WHEN 'DISABLED' THEN stamp ELSE NULL END,version=version+1,auth_version=auth_version+1,updated_at=stamp WHERE id=p_target;
 UPDATE identity.auth_session SET revoked_at=stamp WHERE account_id=p_target AND revoked_at IS NULL;
 UPDATE identity.refresh_token SET revoked_at=stamp WHERE session_id IN(SELECT id FROM identity.auth_session WHERE account_id=p_target) AND revoked_at IS NULL;
 RETURN jsonb_build_object('operationId',p_key,'targetId',p_target,'operation',operation_name,'committedVersion',a.auth_version+1,'outcome','COMMITTED','replayed',FALSE);
END $$;

CREATE OR REPLACE FUNCTION identity.reserve_workforce_disposition(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_target UUID,p_expected BIGINT,p_action TEXT,p_reason TEXT,p_request UUID)
RETURNS TABLE(account_id UUID,proof_id UUID,message_id UUID,legacy_request_id UUID,created_at TIMESTAMPTZ,expires_at TIMESTAMPTZ,version BIGINT,replayed BOOLEAN,destination TEXT)
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt identity.workforce_command_receipt;sp identity.local_staff_principal;a identity.user_account;e identity.local_staff_environment;h BYTEA;stamp TIMESTAMPTZ;audit UUID;legacy_audit UUID;legacy UUID;proof UUID;message UUID;namespace TEXT;result_version BIGINT;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.workforce_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_target IS NULL OR p_expected IS NULL OR p_expected<1 OR p_request IS NULL OR p_action IS NULL OR p_action NOT IN('RESEND','CANCEL')
  OR p_reason IS NULL OR p_reason<>btrim(p_reason) OR length(p_reason) NOT BETWEEN 1 AND 500 OR p_reason ~ '[[:cntrl:]]' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_target=p_actor THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 h:=sha256(convert_to(jsonb_build_array('WORKFORCE_V1',p_actor,p_realm,p_environment,p_action,p_target,p_expected,p_reason)::text,'UTF8'));
 SELECT * INTO receipt FROM identity.workforce_command_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
 IF receipt.operation_key IS NOT NULL THEN
  IF receipt.payload_digest<>h OR receipt.target_id<>p_target OR receipt.operation<>p_action THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN QUERY SELECT receipt.target_id,r.proof_id,r.message_id,r.request_id,r.created_at,CASE WHEN r.proof_id IS NOT NULL THEN r.created_at+INTERVAL '24 hours' END,receipt.result_version,TRUE,NULL::TEXT FROM identity.local_staff_operator_receipt r WHERE r.request_id=receipt.legacy_request_id;RETURN;
 END IF;
 SELECT * INTO a FROM identity.user_account WHERE id=p_target FOR UPDATE;
 SELECT * INTO sp FROM identity.local_staff_principal principal WHERE principal.account_id=p_target;
 IF sp.account_id IS NULL OR sp.purpose NOT IN('SUPPORT','OPERATIONS','COURIER','FINANCE') OR sp.environment<>p_environment THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF a.auth_version<>p_expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF sp.state<>'PENDING' OR a.status<>'PENDING_ACTIVATION' OR a.email_verified OR a.password_hash IS NOT NULL THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();
 IF p_action='RESEND' AND ((SELECT count(*) FROM identity.local_staff_operator_receipt q WHERE q.account_id=p_target AND q.operation='RESEND' AND q.created_at>stamp-INTERVAL '1 hour')>=3 OR
  (SELECT count(*) FROM identity.local_staff_operator_receipt q WHERE q.operator_principal=session_user AND q.operation='RESEND' AND q.created_at>stamp-INTERVAL '1 hour')>=20) THEN RAISE EXCEPTION 'RATE_LIMITED' USING ERRCODE='23514';END IF;
 UPDATE identity.action_proof SET revoked_at=stamp WHERE identity.action_proof.account_id=p_target AND purpose='STAFF_INV' AND consumed_at IS NULL AND revoked_at IS NULL;
 UPDATE identity.invitation_outbox SET status='EXPIRED',nonce=NULL,ciphertext=NULL,lease_id=NULL,lease_until=NULL,finished_at=stamp,last_outcome='NOT_ELIGIBLE' WHERE identity.invitation_outbox.account_id=p_target AND purpose='STAFF_INV' AND status IN('PENDING','LEASED');
 IF p_action='CANCEL' THEN
  UPDATE identity.user_account account SET status='DISABLED',disabled_at=stamp,updated_at=stamp,version=account.version+1,auth_version=account.auth_version+1 WHERE account.id=p_target;
  UPDATE identity.local_staff_principal principal SET state='CANCELLED',version=principal.version+1,updated_at=stamp WHERE principal.account_id=p_target;
 ELSE proof:=gen_random_uuid();message:=gen_random_uuid();END IF;
 SELECT * INTO e FROM identity.local_staff_environment WHERE singleton;result_version:=a.auth_version+CASE p_action WHEN 'CANCEL' THEN 1 ELSE 0 END;
 legacy:=gen_random_uuid();legacy_audit:=gen_random_uuid();audit:=gen_random_uuid();namespace:=CASE sp.purpose WHEN 'SUPPORT' THEN 'CSKH_IDENTITY_V1' WHEN 'OPERATIONS' THEN 'OPS_IDENTITY_V1' WHEN 'FINANCE' THEN 'FINANCE_IDENTITY_V1' ELSE 'COURIER_IDENTITY_V1' END;
 INSERT INTO identity.audit_entry(id,target_id,event_type,source,reason,request_id,occurred_at) VALUES(legacy_audit,p_target,CASE p_action WHEN 'CANCEL' THEN 'STAFF_INVITATION_CANCELLED' ELSE 'STAFF_INVITATION_RESENT' END,'IDENTITY_STAFF','Runtime workforce command; see scoped workforce audit',legacy::text,stamp);
 INSERT INTO identity.local_staff_operator_receipt VALUES(legacy,namespace,session_user,e.environment,e.system_identifier,e.database_oid,e.database_name,p_action,h,p_target,proof,message,legacy_audit,CASE p_action WHEN 'CANCEL' THEN 'CANCELLED' ELSE 'RESENT' END,'Runtime workforce command; see scoped workforce audit',stamp);
 INSERT INTO identity.workforce_command_receipt VALUES(p_actor,p_realm,p_key,p_session,p_auth,p_environment,p_action,h,p_target,p_target,a.auth_version,result_version,200,legacy,audit,stamp);
 INSERT INTO identity.workforce_audit VALUES(audit,p_actor,p_session,p_auth,p_realm,p_environment,p_target,p_action,p_key,h,p_reason,stamp);
 RETURN QUERY SELECT p_target,proof,message,legacy,stamp,CASE WHEN proof IS NOT NULL THEN stamp+INTERVAL '24 hours' END,result_version,FALSE,sp.exact_email;
END $$;

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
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
 IF r.namespace IS DISTINCT FROM (CASE s.purpose WHEN 'SUPPORT' THEN 'CSKH_IDENTITY_V1' WHEN 'OPERATIONS' THEN 'OPS_IDENTITY_V1' WHEN 'PRICING' THEN 'PRICING_IDENTITY_V1' WHEN 'COURIER' THEN 'COURIER_IDENTITY_V1' WHEN 'FINANCE' THEN 'FINANCE_IDENTITY_V1' END) THEN RAISE EXCEPTION 'STAFF_PURPOSE_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
 IF a.id IS NULL OR r.operation<>'PROVISION' OR r.account_id<>target OR r.created_at<>s.created_at
 OR r.environment<>s.environment OR a.email COLLATE "C"<>s.exact_email OR
 EXISTS(SELECT 1 FROM identity.customer_identifier WHERE account_id=target) OR
 EXISTS(SELECT 1 FROM identity.account_grant WHERE account_id=target) OR
 EXISTS(SELECT 1 FROM merchant.membership WHERE account_id=target) OR
 EXISTS(SELECT 1 FROM identity.customer_enrollment WHERE exact_email COLLATE "C"=s.exact_email AND status='PENDING') OR
 EXISTS(SELECT 1 FROM identity.user_account WHERE email COLLATE "C"=s.exact_email AND id<>target) THEN
  RAISE EXCEPTION 'STAFF_PURPOSE_EVIDENCE_INVALID' USING ERRCODE='23514';END IF;
 IF (s.state='PENDING' AND (a.status<>'PENDING_ACTIVATION' OR a.password_hash IS NOT NULL OR a.email_verified)) OR
 (s.state='ACTIVE' AND NOT identity.workforce_credential_version_bound(target) AND (a.status<>'ACTIVE' OR NOT a.email_verified OR a.password_hash IS NULL OR NOT EXISTS(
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

CREATE OR REPLACE FUNCTION identity.guard_identity_session_audience() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
 IF TG_OP='UPDATE' AND NEW.audience<>OLD.audience THEN RAISE EXCEPTION 'SESSION_AUDIENCE_IMMUTABLE' USING ERRCODE='23514';END IF;
 IF TG_TABLE_NAME='auth_session' AND TG_OP='INSERT' THEN
  IF (NEW.audience='STAFF' AND NOT identity.support_staff_eligible(NEW.account_id)) OR
   (NEW.audience='OPS' AND NOT identity.operations_staff_eligible(NEW.account_id)) OR
   (NEW.audience='PRICING' AND NOT identity.pricing_staff_eligible(NEW.account_id)) OR
   (NEW.audience='FINANCE' AND NOT identity.finance_staff_eligible(NEW.account_id)) OR
   (NEW.audience='COURIER' AND NOT identity.courier_staff_eligible(NEW.account_id)) OR
   (NEW.audience='SYSTEM' AND identity.support_staff_registered(NEW.account_id)) THEN
   RAISE EXCEPTION 'SESSION_PRINCIPAL_DENIED' USING ERRCODE='23514';END IF;
 END IF;
 IF NEW.audience IN ('STAFF','OPS','PRICING','COURIER','FINANCE') AND NOT identity.local_staff_environment_matches() THEN
  RAISE EXCEPTION 'STAFF_UNAVAILABLE' USING ERRCODE='42501';END IF;
 RETURN NEW;
END $$;


-- Fixed owner predicates disclose existence/binding only. Identity receives no foreign table SELECT.
CREATE FUNCTION merchant.finance_charge_scope_bound(p_kind TEXT,p_id UUID,p_organization UUID,p_environment TEXT)
RETURNS BOOLEAN LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT p_environment IN('LOCAL','TEST') AND (
  (p_kind='ORGANIZATION' AND p_organization IS NULL AND EXISTS(SELECT 1 FROM merchant.organization o WHERE o.id=p_id AND o.environment=p_environment)) OR
  (p_kind='FACILITY' AND p_organization IS NOT NULL AND EXISTS(SELECT 1 FROM merchant.facility f JOIN merchant.organization o ON o.id=f.organization_id WHERE f.id=p_id AND o.id=p_organization AND o.environment=p_environment)))
$$;
CREATE FUNCTION finance.charge_obligation_scope_bound(p_kind TEXT,p_id UUID) RETURNS BOOLEAN
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT EXISTS(SELECT 1 FROM finance.pilot_shipping_obligation o WHERE o.id=p_id AND
  ((p_kind='PERSONAL_OBLIGATION' AND o.owner_type='PERSONAL') OR (p_kind='BUSINESS_OBLIGATION' AND o.owner_type='BUSINESS')))
$$;
REVOKE ALL ON FUNCTION merchant.finance_charge_scope_bound(TEXT,UUID,UUID,TEXT),finance.charge_obligation_scope_bound(TEXT,UUID) FROM PUBLIC,"${runtimeRole}";
DO $$ BEGIN
 EXECUTE format('ALTER FUNCTION merchant.finance_charge_scope_bound(TEXT,UUID,UUID,TEXT) OWNER TO %I',(SELECT pg_get_userbyid(relowner) FROM pg_class WHERE oid='merchant.organization'::regclass));
 EXECUTE format('ALTER FUNCTION finance.charge_obligation_scope_bound(TEXT,UUID) OWNER TO %I',(SELECT pg_get_userbyid(relowner) FROM pg_class WHERE oid='finance.pilot_shipping_obligation'::regclass));
END $$;
GRANT USAGE ON SCHEMA merchant,finance TO identity_staff_writer;
GRANT EXECUTE ON FUNCTION merchant.finance_charge_scope_bound(TEXT,UUID,UUID,TEXT),finance.charge_obligation_scope_bound(TEXT,UUID) TO identity_staff_writer;


REVOKE ALL ON FUNCTION identity.finance_staff_registered(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.finance_staff_registered(UUID) TO "${runtimeRole}";
ALTER FUNCTION identity.finance_staff_registered(UUID) OWNER TO identity_staff_writer;

REVOKE ALL ON FUNCTION identity.finance_staff_eligible(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.finance_staff_eligible(UUID) TO "${runtimeRole}";
ALTER FUNCTION identity.finance_staff_eligible(UUID) OWNER TO identity_staff_writer;

REVOKE ALL ON FUNCTION identity.accept_local_finance_staff_invitation(UUID,UUID,BYTEA,TEXT,UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.accept_local_finance_staff_invitation(UUID,UUID,BYTEA,TEXT,UUID) TO "${runtimeRole}";
ALTER FUNCTION identity.accept_local_finance_staff_invitation(UUID,UUID,BYTEA,TEXT,UUID) OWNER TO identity_staff_writer;

-- Authorization receipts are distinct from offline Pricing and ordinary IAM.
CREATE TABLE identity.finance_charge_capability(
 id UUID PRIMARY KEY,account_id UUID NOT NULL REFERENCES identity.user_account(id),realm_id UUID NOT NULL REFERENCES identity.realm(id),
 scope_kind TEXT NOT NULL CHECK(scope_kind IN('ORGANIZATION','FACILITY','PERSONAL_OBLIGATION','BUSINESS_OBLIGATION')),
 scope_id UUID NOT NULL CHECK(scope_id<>'00000000-0000-0000-0000-000000000000'),organization_id UUID,
 permission TEXT NOT NULL CHECK(permission='FINANCE_CHARGES_READ'),state TEXT NOT NULL CHECK(state IN('ACTIVE','REVOKED')),
 version BIGINT NOT NULL CHECK(version>0),effective_from TIMESTAMPTZ NOT NULL,effective_to TIMESTAMPTZ NOT NULL CHECK(effective_to>effective_from),
 issued_operation UUID NOT NULL UNIQUE,last_operation UUID NOT NULL UNIQUE,created_at TIMESTAMPTZ NOT NULL,revoked_at TIMESTAMPTZ,
 CHECK((scope_kind='FACILITY' AND organization_id IS NOT NULL AND organization_id<>'00000000-0000-0000-0000-000000000000') OR (scope_kind<>'FACILITY' AND organization_id IS NULL)),
 CHECK(effective_to-effective_from<=INTERVAL '24 hours' AND effective_to<=created_at+INTERVAL '24 hours'),
 CHECK((state='ACTIVE' AND revoked_at IS NULL) OR (state='REVOKED' AND revoked_at>=created_at)));
CREATE UNIQUE INDEX finance_charge_one_active_scope ON identity.finance_charge_capability(account_id,realm_id,scope_kind,scope_id,organization_id,permission) NULLS NOT DISTINCT WHERE state='ACTIVE';
CREATE TABLE identity.finance_charge_capability_audit(
 id UUID PRIMARY KEY,actor_id UUID NOT NULL REFERENCES identity.user_account(id),session_id UUID NOT NULL REFERENCES identity.auth_session(id),
 actor_auth_version BIGINT NOT NULL CHECK(actor_auth_version>0),realm_id UUID NOT NULL REFERENCES identity.realm(id),environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 operation_key UUID NOT NULL,target_id UUID NOT NULL REFERENCES identity.user_account(id),capability_id UUID NOT NULL REFERENCES identity.finance_charge_capability(id) DEFERRABLE INITIALLY DEFERRED,
 operation TEXT NOT NULL CHECK(operation IN('GRANT','REVOKE')),reason TEXT NOT NULL CHECK(reason=btrim(reason) AND length(reason) BETWEEN 1 AND 500 AND reason !~ '[[:cntrl:]]'),
 occurred_at TIMESTAMPTZ NOT NULL,UNIQUE(actor_id,realm_id,operation_key));
CREATE TABLE identity.finance_charge_capability_receipt(
 id UUID PRIMARY KEY,actor_id UUID NOT NULL REFERENCES identity.user_account(id),session_id UUID NOT NULL REFERENCES identity.auth_session(id),
 actor_auth_version BIGINT NOT NULL CHECK(actor_auth_version>0),realm_id UUID NOT NULL REFERENCES identity.realm(id),environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 operation_key UUID NOT NULL,operation TEXT NOT NULL CHECK(operation IN('GRANT','REVOKE')),payload_digest BYTEA NOT NULL CHECK(octet_length(payload_digest)=32),
 target_id UUID NOT NULL REFERENCES identity.user_account(id),capability_id UUID NOT NULL REFERENCES identity.finance_charge_capability(id) DEFERRABLE INITIALLY DEFERRED,
 original_target_version BIGINT NOT NULL CHECK(original_target_version>0),result_target_version BIGINT NOT NULL CHECK(result_target_version=original_target_version+1),
 original_version BIGINT NOT NULL CHECK(original_version>=0),result_version BIGINT NOT NULL CHECK(result_version=original_version+1),
 audit_id UUID NOT NULL UNIQUE REFERENCES identity.finance_charge_capability_audit(id) DEFERRABLE INITIALLY DEFERRED,created_at TIMESTAMPTZ NOT NULL,
 UNIQUE(actor_id,realm_id,operation_key),CHECK((operation='GRANT' AND original_version=0) OR (operation='REVOKE' AND original_version>0)));
ALTER TABLE identity.finance_charge_capability ADD FOREIGN KEY(issued_operation) REFERENCES identity.finance_charge_capability_receipt(id) DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE identity.finance_charge_capability ADD FOREIGN KEY(last_operation) REFERENCES identity.finance_charge_capability_receipt(id) DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE identity.finance_charge_capability_audit ADD FOREIGN KEY(actor_id,realm_id,operation_key) REFERENCES identity.finance_charge_capability_receipt(actor_id,realm_id,operation_key) DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE identity.finance_charge_admission_audit(
 id UUID PRIMARY KEY,request_id UUID NOT NULL UNIQUE,account_id UUID NOT NULL REFERENCES identity.user_account(id),session_id UUID NOT NULL REFERENCES identity.auth_session(id),
 permission_version CHAR(64) NOT NULL CHECK(permission_version ~ '^[a-f0-9]{64}$'),occurred_at TIMESTAMPTZ NOT NULL);
REVOKE ALL ON identity.finance_charge_capability,identity.finance_charge_capability_audit,identity.finance_charge_capability_receipt,identity.finance_charge_admission_audit FROM PUBLIC,"${runtimeRole}";
GRANT SELECT ON identity.finance_charge_capability TO "${runtimeRole}";

CREATE FUNCTION identity.guard_finance_charge_capability() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
 IF current_user<>'identity_staff_writer' OR TG_OP='DELETE' THEN RAISE EXCEPTION 'FINANCE_CAPABILITY_IMMUTABLE' USING ERRCODE='42501';END IF;
 IF TG_OP='UPDATE' AND (OLD.state<>'ACTIVE' OR NEW.state<>'REVOKED' OR NEW.version<>OLD.version+1 OR NEW.last_operation=OLD.last_operation
  OR (to_jsonb(NEW)-'state'-'version'-'last_operation'-'revoked_at') IS DISTINCT FROM (to_jsonb(OLD)-'state'-'version'-'last_operation'-'revoked_at')) THEN
  RAISE EXCEPTION 'FINANCE_CAPABILITY_IMMUTABLE' USING ERRCODE='23514';END IF;
 IF TG_OP='INSERT' AND (NEW.state<>'ACTIVE' OR NEW.version<>1 OR NEW.issued_operation<>NEW.last_operation OR NOT identity.finance_staff_eligible(NEW.account_id)
  OR NEW.realm_id IS DISTINCT FROM identity.workforce_realm((SELECT environment FROM identity.local_staff_principal WHERE account_id=NEW.account_id))
  OR NOT (CASE WHEN NEW.scope_kind IN('ORGANIZATION','FACILITY') THEN merchant.finance_charge_scope_bound(NEW.scope_kind,NEW.scope_id,NEW.organization_id,(SELECT environment FROM identity.local_staff_principal WHERE account_id=NEW.account_id))
    ELSE finance.charge_obligation_scope_bound(NEW.scope_kind,NEW.scope_id) END)) THEN RAISE EXCEPTION 'FINANCE_SCOPE_REQUIRED' USING ERRCODE='23514';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER finance_charge_capability_immutable BEFORE INSERT OR UPDATE OR DELETE ON identity.finance_charge_capability FOR EACH ROW EXECUTE FUNCTION identity.guard_finance_charge_capability();
CREATE FUNCTION identity.guard_finance_charge_evidence() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
 IF current_user<>'identity_staff_writer' OR TG_OP<>'INSERT' THEN RAISE EXCEPTION 'FINANCE_EVIDENCE_IMMUTABLE' USING ERRCODE='42501';END IF;
 IF NOT identity.workforce_actor_bound(NEW.actor_id,NEW.session_id,NEW.actor_auth_version,NEW.realm_id,NEW.environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER finance_charge_audit_immutable BEFORE INSERT OR UPDATE OR DELETE ON identity.finance_charge_capability_audit FOR EACH ROW EXECUTE FUNCTION identity.guard_finance_charge_evidence();
CREATE TRIGGER finance_charge_receipt_immutable BEFORE INSERT OR UPDATE OR DELETE ON identity.finance_charge_capability_receipt FOR EACH ROW EXECUTE FUNCTION identity.guard_finance_charge_evidence();
CREATE FUNCTION identity.check_finance_charge_evidence() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE c identity.finance_charge_capability;r identity.finance_charge_capability_receipt;target UUID;
BEGIN
 IF TG_TABLE_NAME='finance_charge_capability' THEN target:=NEW.id;ELSE target:=NEW.capability_id;END IF;
 SELECT * INTO c FROM identity.finance_charge_capability WHERE id=target;
 SELECT * INTO r FROM identity.finance_charge_capability_receipt WHERE id=c.last_operation;
 IF c.id IS NULL OR r.id IS NULL OR r.capability_id<>c.id OR r.target_id<>c.account_id OR r.realm_id<>c.realm_id OR r.result_version<>c.version
  OR (c.state='ACTIVE' AND r.operation<>'GRANT') OR (c.state='REVOKED' AND r.operation<>'REVOKE')
  OR NOT EXISTS(SELECT 1 FROM identity.finance_charge_capability_receipt g WHERE g.id=c.issued_operation AND g.capability_id=c.id AND g.target_id=c.account_id AND g.realm_id=c.realm_id AND g.operation='GRANT' AND g.result_version=1 AND g.created_at=c.created_at)
  OR NOT EXISTS(SELECT 1 FROM identity.finance_charge_capability_audit a WHERE a.id=r.audit_id AND a.actor_id=r.actor_id AND a.session_id=r.session_id AND a.actor_auth_version=r.actor_auth_version AND a.realm_id=r.realm_id AND a.environment=r.environment AND a.operation_key=r.operation_key AND a.target_id=r.target_id AND a.capability_id=r.capability_id AND a.operation=r.operation AND a.occurred_at=r.created_at)
  THEN RAISE EXCEPTION 'FINANCE_CAPABILITY_EVIDENCE_REQUIRED' USING ERRCODE='23514';END IF;
 IF TG_TABLE_NAME='finance_charge_capability_receipt' THEN
  SELECT * INTO r FROM identity.finance_charge_capability_receipt WHERE id=NEW.id;
  IF NOT EXISTS(SELECT 1 FROM identity.user_account a WHERE a.id=r.target_id AND a.auth_version>=r.result_target_version)
   OR EXISTS(SELECT 1 FROM identity.auth_session s WHERE s.account_id=r.target_id AND s.audience='FINANCE' AND s.auth_version<r.result_target_version AND s.revoked_at IS NULL)
   OR EXISTS(SELECT 1 FROM identity.refresh_token t JOIN identity.auth_session s ON s.id=t.session_id WHERE s.account_id=r.target_id AND s.audience='FINANCE' AND s.auth_version<r.result_target_version AND t.revoked_at IS NULL)
   THEN RAISE EXCEPTION 'FINANCE_SECURITY_CHANGE_INCOMPLETE' USING ERRCODE='23514';END IF;
 END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER finance_charge_capability_complete AFTER INSERT OR UPDATE ON identity.finance_charge_capability DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION identity.check_finance_charge_evidence();
CREATE CONSTRAINT TRIGGER finance_charge_receipt_complete AFTER INSERT ON identity.finance_charge_capability_receipt DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION identity.check_finance_charge_evidence();
CREATE CONSTRAINT TRIGGER finance_charge_audit_complete AFTER INSERT ON identity.finance_charge_capability_audit DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION identity.check_finance_charge_evidence();

CREATE FUNCTION identity.change_finance_charge_capability(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE a identity.user_account;sp identity.local_staff_principal;c identity.finance_charge_capability;r identity.finance_charge_capability_receipt;
 target UUID;expected BIGINT;action TEXT;reason TEXT;kind TEXT;scope UUID;organization UUID;starts TIMESTAMPTZ;ends TIMESTAMPTZ;cap UUID;cap_expected BIGINT;
 h BYTEA;stamp TIMESTAMPTZ;receipt UUID;audit UUID;granting BOOLEAN;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.workforce_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 BEGIN
  IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_input IS NULL OR jsonb_typeof(p_input)<>'object' THEN RAISE EXCEPTION 'INVALID';END IF;
  target:=(p_input->>'accountId')::UUID;expected:=(p_input->>'expectedTargetVersion')::BIGINT;action:=p_input->>'operation';reason:=p_input->>'reason';granting:=action='GRANT';
  IF target IS NULL OR target='00000000-0000-0000-0000-000000000000' OR expected IS NULL OR expected<1 OR action IS NULL OR action NOT IN('GRANT','REVOKE')
   OR reason IS NULL OR reason<>btrim(reason) OR length(reason) NOT BETWEEN 1 AND 500 OR reason ~ '[[:cntrl:]]' THEN RAISE EXCEPTION 'INVALID';END IF;
  IF granting THEN
   IF (SELECT array_agg(key ORDER BY key) FROM jsonb_object_keys(p_input) key)<>ARRAY['accountId','effectiveFrom','effectiveTo','expectedTargetVersion','operation','organizationId','permission','reason','scopeId','scopeKind'] THEN RAISE EXCEPTION 'INVALID';END IF;
   kind:=p_input->>'scopeKind';scope:=(p_input->>'scopeId')::UUID;organization:=(p_input->>'organizationId')::UUID;
   starts:=(p_input->>'effectiveFrom')::TIMESTAMPTZ;ends:=(p_input->>'effectiveTo')::TIMESTAMPTZ;
   IF kind IS NULL OR kind NOT IN('ORGANIZATION','FACILITY','PERSONAL_OBLIGATION','BUSINESS_OBLIGATION') OR scope IS NULL OR scope='00000000-0000-0000-0000-000000000000'
    OR p_input->>'permission' IS DISTINCT FROM 'FINANCE_CHARGES_READ' OR starts IS NULL OR ends IS NULL OR NOT isfinite(starts) OR NOT isfinite(ends) OR ends<=starts OR ends-starts>INTERVAL '24 hours'
    OR (kind='FACILITY' AND (organization IS NULL OR organization='00000000-0000-0000-0000-000000000000')) OR (kind<>'FACILITY' AND organization IS NOT NULL) THEN RAISE EXCEPTION 'INVALID';END IF;
  ELSE
   IF (SELECT array_agg(key ORDER BY key) FROM jsonb_object_keys(p_input) key)<>ARRAY['accountId','capabilityId','expectedTargetVersion','expectedVersion','operation','reason'] THEN RAISE EXCEPTION 'INVALID';END IF;
   cap:=(p_input->>'capabilityId')::UUID;cap_expected:=(p_input->>'expectedVersion')::BIGINT;
   IF cap IS NULL OR cap_expected IS NULL OR cap_expected<1 THEN RAISE EXCEPTION 'INVALID';END IF;
  END IF;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END;
 SELECT * INTO a FROM identity.user_account WHERE id=target FOR UPDATE;
 SELECT * INTO sp FROM identity.local_staff_principal WHERE account_id=target;
 IF target=p_actor OR sp.account_id IS NULL OR sp.purpose<>'FINANCE' OR sp.environment<>p_environment THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 h:=sha256(convert_to(jsonb_build_array('FINANCE_CHARGES_V1',p_actor,p_realm,p_environment,p_input)::text,'UTF8'));
 SELECT * INTO r FROM identity.finance_charge_capability_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
 IF FOUND THEN
  IF r.payload_digest<>h OR r.target_id<>target OR r.operation<>action THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('operationId',p_key,'targetId',target,'capabilityId',r.capability_id,'operation',r.operation,'committedVersion',r.result_target_version,'capabilityVersion',r.result_version,'outcome','COMMITTED','replayed',TRUE);
 END IF;
 IF a.auth_version<>expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF sp.state<>'ACTIVE' OR a.status NOT IN('ACTIVE','DISABLED') OR NOT identity.workforce_credential_version_bound(target) THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();receipt:=gen_random_uuid();audit:=gen_random_uuid();
 IF granting THEN
  IF NOT identity.finance_staff_eligible(target) THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
  IF ends<=stamp OR ends>stamp+INTERVAL '24 hours' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  IF NOT (CASE WHEN kind IN('ORGANIZATION','FACILITY') THEN merchant.finance_charge_scope_bound(kind,scope,organization,p_environment) ELSE finance.charge_obligation_scope_bound(kind,scope) END) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  IF (SELECT count(*) FROM identity.finance_charge_capability WHERE account_id=target AND state='ACTIVE')>=128 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  IF EXISTS(SELECT 1 FROM identity.finance_charge_capability q WHERE q.account_id=target AND q.realm_id=p_realm AND q.scope_kind=kind AND q.scope_id=scope AND q.organization_id IS NOT DISTINCT FROM organization AND q.state='ACTIVE') THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
  cap:=gen_random_uuid();cap_expected:=0;
  INSERT INTO identity.finance_charge_capability VALUES(cap,target,p_realm,kind,scope,organization,'FINANCE_CHARGES_READ','ACTIVE',1,starts,ends,receipt,receipt,stamp,NULL);
 ELSE
  SELECT * INTO c FROM identity.finance_charge_capability WHERE id=cap AND account_id=target AND realm_id=p_realm FOR UPDATE;
  IF c.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  IF c.state<>'ACTIVE' OR c.version<>cap_expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
  UPDATE identity.finance_charge_capability SET state='REVOKED',version=c.version+1,last_operation=receipt,revoked_at=stamp WHERE id=cap;
 END IF;
 INSERT INTO identity.finance_charge_capability_audit VALUES(audit,p_actor,p_session,p_auth,p_realm,p_environment,p_key,target,cap,action,reason,stamp);
 INSERT INTO identity.finance_charge_capability_receipt VALUES(receipt,p_actor,p_session,p_auth,p_realm,p_environment,p_key,action,h,target,cap,a.auth_version,a.auth_version+1,cap_expected,cap_expected+1,audit,stamp);
 UPDATE identity.user_account SET auth_version=auth_version+1,updated_at=stamp WHERE id=target;
 UPDATE identity.auth_session SET revoked_at=stamp WHERE account_id=target AND audience='FINANCE' AND revoked_at IS NULL;
 UPDATE identity.refresh_token SET revoked_at=stamp WHERE session_id IN(SELECT id FROM identity.auth_session WHERE account_id=target AND audience='FINANCE') AND revoked_at IS NULL;
 RETURN jsonb_build_object('operationId',p_key,'targetId',target,'capabilityId',cap,'operation',action,'committedVersion',a.auth_version+1,'capabilityVersion',cap_expected+1,'outcome','COMMITTED','replayed',FALSE);
END $$;

CREATE FUNCTION identity.read_finance_charge_capabilities(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_request UUID,p_target UUID,p_key UUID)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE result JSONB;r identity.finance_charge_capability_receipt;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.workforce_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 -- Reuse current Workforce detail admission and its scoped read audit.
 PERFORM identity.read_workforce(p_actor,p_session,p_auth,p_realm,p_environment,p_request,p_target,NULL,NULL,NULL,1);
 IF NOT EXISTS(SELECT 1 FROM identity.local_staff_principal WHERE account_id=p_target AND purpose='FINANCE' AND environment=p_environment) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF p_key IS NOT NULL THEN
  SELECT * INTO r FROM identity.finance_charge_capability_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND target_id=p_target AND operation_key=p_key;
  IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('operationId',p_key,'targetId',p_target,'capabilityId',r.capability_id,'operation',r.operation,'committedVersion',r.result_target_version,'capabilityVersion',r.result_version,'outcome','COMMITTED','replayed',TRUE);
 END IF;
 SELECT coalesce(jsonb_agg(jsonb_build_object('id',c.id,'scopeKind',c.scope_kind,'scopeId',c.scope_id,'organizationId',c.organization_id,'permission',c.permission,'version',c.version,'effectiveFrom',c.effective_from,'effectiveTo',c.effective_to) ORDER BY c.id),'[]'::JSONB) INTO result
 FROM identity.finance_charge_capability c WHERE c.account_id=p_target AND c.realm_id=p_realm AND c.state='ACTIVE';
 RETURN jsonb_build_object('accountId',p_target,'targetVersion',(SELECT auth_version FROM identity.user_account WHERE id=p_target),'items',result);
END $$;
CREATE FUNCTION identity.audit_finance_charge_admission(p_request UUID,p_account UUID,p_session UUID,p_version TEXT) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 IF p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000' OR p_version IS NULL OR p_version !~ '^[a-f0-9]{64}$'
  OR NOT identity.finance_staff_eligible(p_account) OR NOT EXISTS(SELECT 1 FROM identity.auth_session s JOIN identity.user_account a ON a.id=s.account_id
  WHERE s.id=p_session AND s.account_id=p_account AND s.audience='FINANCE' AND s.revoked_at IS NULL AND s.auth_version=a.auth_version AND s.absolute_expires_at>clock_timestamp() AND s.idle_expires_at>clock_timestamp()) THEN RAISE EXCEPTION 'FINANCE_ADMISSION_REQUIRED' USING ERRCODE='42501';END IF;
 INSERT INTO identity.finance_charge_admission_audit VALUES(gen_random_uuid(),p_request,p_account,p_session,p_version,clock_timestamp());
END $$;
CREATE FUNCTION identity.reject_finance_charge_admission_rewrite() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN RAISE EXCEPTION 'FINANCE_EVIDENCE_IMMUTABLE' USING ERRCODE='23514';END $$;
CREATE TRIGGER finance_charge_admission_immutable BEFORE UPDATE OR DELETE ON identity.finance_charge_admission_audit FOR EACH ROW EXECUTE FUNCTION identity.reject_finance_charge_admission_rewrite();

REVOKE ALL ON FUNCTION identity.guard_finance_charge_capability(),identity.guard_finance_charge_evidence(),identity.check_finance_charge_evidence(),identity.change_finance_charge_capability(UUID,UUID,BIGINT,UUID,TEXT,UUID,JSONB),identity.read_finance_charge_capabilities(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,UUID),identity.audit_finance_charge_admission(UUID,UUID,UUID,TEXT),identity.reject_finance_charge_admission_rewrite() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.change_finance_charge_capability(UUID,UUID,BIGINT,UUID,TEXT,UUID,JSONB),identity.read_finance_charge_capabilities(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,UUID),identity.audit_finance_charge_admission(UUID,UUID,UUID,TEXT) TO "${runtimeRole}";
ALTER FUNCTION identity.guard_finance_charge_capability() OWNER TO identity_staff_writer;
ALTER FUNCTION identity.guard_finance_charge_evidence() OWNER TO identity_staff_writer;
ALTER FUNCTION identity.check_finance_charge_evidence() OWNER TO identity_staff_writer;
ALTER FUNCTION identity.change_finance_charge_capability(UUID,UUID,BIGINT,UUID,TEXT,UUID,JSONB) OWNER TO identity_staff_writer;
ALTER FUNCTION identity.read_finance_charge_capabilities(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,UUID) OWNER TO identity_staff_writer;
ALTER FUNCTION identity.audit_finance_charge_admission(UUID,UUID,UUID,TEXT) OWNER TO identity_staff_writer;
ALTER FUNCTION identity.reject_finance_charge_admission_rewrite() OWNER TO identity_staff_writer;
ALTER TABLE identity.finance_charge_capability OWNER TO identity_staff_writer;
ALTER TABLE identity.finance_charge_capability_audit OWNER TO identity_staff_writer;
ALTER TABLE identity.finance_charge_capability_receipt OWNER TO identity_staff_writer;
ALTER TABLE identity.finance_charge_admission_audit OWNER TO identity_staff_writer;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;

-- Preserve every V53 Workforce, Courier recovery and Pricing guard branch.
CREATE OR REPLACE FUNCTION identity.guard_local_staff_account() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN

 IF TG_OP='UPDATE' AND current_user='identity_staff_writer' AND OLD.status IN('ACTIVE','DISABLED')
  AND EXISTS(SELECT 1 FROM identity.local_staff_principal WHERE account_id=OLD.id AND purpose='FINANCE' AND state='ACTIVE')
  AND NEW.auth_version=OLD.auth_version+1 AND NEW.updated_at>=OLD.updated_at
  AND (to_jsonb(NEW)-'auth_version'-'updated_at')=(to_jsonb(OLD)-'auth_version'-'updated_at') THEN
  IF NOT EXISTS(SELECT 1 FROM identity.finance_charge_capability_receipt r
   JOIN identity.finance_charge_capability c ON c.id=r.capability_id AND c.last_operation=r.id
   JOIN identity.finance_charge_capability_audit a ON a.id=r.audit_id
   WHERE r.target_id=OLD.id AND c.account_id=OLD.id AND c.realm_id=r.realm_id AND c.version=r.result_version
    AND r.original_target_version=OLD.auth_version AND r.result_target_version=NEW.auth_version AND r.created_at=NEW.updated_at
    AND r.xmin::text=pg_current_xact_id()::text AND a.actor_id=r.actor_id AND a.session_id=r.session_id
    AND a.actor_auth_version=r.actor_auth_version AND a.realm_id=r.realm_id AND a.environment=r.environment
    AND a.operation_key=r.operation_key AND a.target_id=r.target_id AND a.capability_id=c.id AND a.operation=r.operation AND a.occurred_at=r.created_at
    AND ((c.state='ACTIVE' AND r.operation='GRANT') OR (c.state='REVOKED' AND r.operation='REVOKE'))
    AND identity.workforce_actor_bound(r.actor_id,r.session_id,r.actor_auth_version,r.realm_id,r.environment))
   THEN RAISE EXCEPTION 'FINANCE_SECURITY_RECEIPT_REQUIRED' USING ERRCODE='42501';END IF;
  RETURN NEW;
 END IF;
 IF TG_OP='UPDATE' AND current_user='identity_staff_writer' THEN
  IF identity.workforce_account_transition_bound(OLD,NEW) THEN RETURN NEW;END IF;
 END IF;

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
