-- ADR0026/M0-v1: explicit SYSTEM IAM workforce authority, LOCAL/TEST only.
-- No automatic account/grant, new purpose, issuer membership or historical rewrite.
-- Earlier migrations may RESET ROLE in grouped migration mode. Use the existing
-- canonical owner consistently for both grouped-fresh and ordinary upgrade runs.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
GRANT SELECT ON identity.account_grant,identity.local_admin_principal TO identity_staff_writer;
CREATE FUNCTION identity.workforce_realm(p_environment TEXT) RETURNS UUID
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT e.realm_id FROM identity.local_admin_environment e JOIN identity.realm r ON r.id=e.realm_id
 WHERE p_environment IN('LOCAL','TEST') AND e.singleton AND e.state='ACTIVE' AND e.environment=p_environment AND r.status='ACTIVE'
  AND identity.local_admin_environment_matches(p_environment) AND identity.local_staff_environment_matches(p_environment)
$$;
REVOKE ALL ON FUNCTION identity.workforce_realm(TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.workforce_realm(TEXT) TO "${runtimeRole}";
ALTER FUNCTION identity.workforce_realm(TEXT) OWNER TO identity_staff_writer;
CREATE FUNCTION identity.workforce_actor_bound(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT)
RETURNS BOOLEAN LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT p_environment IN('LOCAL','TEST') AND identity.local_staff_environment_matches(p_environment)
  AND identity.local_admin_environment_matches(p_environment) AND EXISTS(
   SELECT 1 FROM identity.local_admin_environment e JOIN identity.realm realm ON realm.id=e.realm_id
   JOIN identity.user_account a ON a.id=p_actor JOIN identity.auth_session s ON s.account_id=a.id AND s.id=p_session
   WHERE e.singleton AND e.state='ACTIVE' AND e.realm_id=p_realm AND e.environment=p_environment AND realm.status='ACTIVE'
    AND a.status='ACTIVE' AND a.email_verified AND a.password_hash IS NOT NULL AND a.auth_version=p_auth
    AND s.audience='SYSTEM' AND s.auth_version=a.auth_version AND s.revoked_at IS NULL
    AND s.created_at<=clock_timestamp() AND s.last_activity_at<=clock_timestamp()
    AND s.absolute_expires_at>clock_timestamp() AND s.idle_expires_at>clock_timestamp()
    AND (SELECT count(*) FROM identity.account_grant g WHERE g.account_id=a.id)=1
    AND EXISTS(SELECT 1 FROM identity.account_grant g WHERE g.account_id=a.id AND g.role_code='IDENTITY_MANAGEMENT' AND g.scope_type='IDENTITY' AND g.scope_id=p_realm)
    AND NOT EXISTS(SELECT 1 FROM identity.local_staff_principal sp WHERE sp.account_id=a.id)
    AND NOT EXISTS(SELECT 1 FROM identity.local_admin_principal ap WHERE ap.account_id=a.id))
$$;
REVOKE ALL ON FUNCTION identity.workforce_actor_bound(UUID,UUID,BIGINT,UUID,TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.workforce_actor_bound(UUID,UUID,BIGINT,UUID,TEXT) TO "${runtimeRole}";
ALTER FUNCTION identity.workforce_actor_bound(UUID,UUID,BIGINT,UUID,TEXT) OWNER TO identity_staff_writer;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;

-- New receipt/audit namespace preserves ordinary IAM and offline Staff semantics.
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
GRANT SELECT ON identity.customer_enrollment TO identity_staff_writer;
CREATE TABLE identity.workforce_audit(
 id UUID PRIMARY KEY,actor_id UUID NOT NULL REFERENCES identity.user_account(id),session_id UUID NOT NULL REFERENCES identity.auth_session(id),
 actor_auth_version BIGINT NOT NULL CHECK(actor_auth_version>0),realm_id UUID NOT NULL REFERENCES identity.realm(id),
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),target_id UUID REFERENCES identity.user_account(id),
 operation TEXT NOT NULL CHECK(operation IN('LIST','DETAIL','INVITE','RESEND','CANCEL','DISABLE','REACTIVATE','GRANT_SITE','REVOKE_SITE')),
 operation_key UUID,payload_digest BYTEA NOT NULL CHECK(octet_length(payload_digest)=32),reason TEXT,
 occurred_at TIMESTAMPTZ NOT NULL,CHECK(reason IS NULL OR (length(reason) BETWEEN 1 AND 500 AND reason=btrim(reason) AND reason !~ '[[:cntrl:]]')),
 CHECK((operation IN('LIST','DETAIL') AND operation_key IS NULL) OR (operation NOT IN('LIST','DETAIL') AND operation_key IS NOT NULL)));
CREATE TABLE identity.workforce_command_receipt(
 actor_id UUID NOT NULL REFERENCES identity.user_account(id),realm_id UUID NOT NULL REFERENCES identity.realm(id),operation_key UUID NOT NULL,
 session_id UUID NOT NULL REFERENCES identity.auth_session(id),actor_auth_version BIGINT NOT NULL CHECK(actor_auth_version>0),
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),operation TEXT NOT NULL CHECK(operation IN('INVITE','RESEND','CANCEL','DISABLE','REACTIVATE','GRANT_SITE','REVOKE_SITE')),
 payload_digest BYTEA NOT NULL CHECK(octet_length(payload_digest)=32),target_id UUID NOT NULL REFERENCES identity.user_account(id),
 resource_id UUID NOT NULL,original_version BIGINT CHECK(original_version>0),result_version BIGINT NOT NULL CHECK(result_version>0),
 result_status SMALLINT NOT NULL CHECK(result_status IN(200,201)),legacy_request_id UUID REFERENCES identity.local_staff_operator_receipt(request_id),
 audit_id UUID NOT NULL UNIQUE REFERENCES identity.workforce_audit(id) DEFERRABLE INITIALLY DEFERRED,created_at TIMESTAMPTZ NOT NULL,
 PRIMARY KEY(actor_id,realm_id,operation_key));
CREATE INDEX workforce_receipt_target ON identity.workforce_command_receipt(target_id,created_at);
CREATE INDEX workforce_audit_actor ON identity.workforce_audit(realm_id,actor_id,occurred_at,id);
ALTER TABLE identity.workforce_audit ADD CONSTRAINT fk_workforce_audit_receipt FOREIGN KEY(actor_id,realm_id,operation_key)
 REFERENCES identity.workforce_command_receipt(actor_id,realm_id,operation_key) DEFERRABLE INITIALLY DEFERRED;
CREATE FUNCTION identity.guard_workforce_evidence() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF TG_OP<>'INSERT' OR current_user<>'identity_staff_writer' OR NOT identity.workforce_actor_bound(NEW.actor_id,NEW.session_id,NEW.actor_auth_version,NEW.realm_id,NEW.environment) THEN
  RAISE EXCEPTION 'WORKFORCE_EVIDENCE_DENIED' USING ERRCODE='42501';END IF;RETURN NEW;
END $$;
CREATE TRIGGER workforce_audit_immutable BEFORE INSERT OR UPDATE OR DELETE ON identity.workforce_audit FOR EACH ROW EXECUTE FUNCTION identity.guard_workforce_evidence();
CREATE TRIGGER workforce_receipt_immutable BEFORE INSERT OR UPDATE OR DELETE ON identity.workforce_command_receipt FOR EACH ROW EXECUTE FUNCTION identity.guard_workforce_evidence();

CREATE FUNCTION identity.reserve_workforce_invitation(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_name TEXT,p_email TEXT,p_purpose TEXT,p_reason TEXT,p_request UUID)
RETURNS TABLE(account_id UUID,proof_id UUID,message_id UUID,legacy_request_id UUID,created_at TIMESTAMPTZ,expires_at TIMESTAMPTZ,version BIGINT,replayed BOOLEAN)
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE old identity.workforce_command_receipt;e identity.local_staff_environment;h BYTEA;target UUID;proof UUID;message UUID;legacy UUID;old_audit UUID;new_audit UUID;stamp TIMESTAMPTZ;namespace TEXT;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.workforce_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_request IS NULL OR p_purpose IS NULL OR p_purpose NOT IN('SUPPORT','OPERATIONS','COURIER')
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
 namespace:=CASE p_purpose WHEN 'SUPPORT' THEN 'CSKH_IDENTITY_V1' WHEN 'OPERATIONS' THEN 'OPS_IDENTITY_V1' ELSE 'COURIER_IDENTITY_V1' END;
 INSERT INTO identity.user_account(id,username,display_name,email,status,created_at,updated_at) VALUES(target,lower(p_purpose)||'-'||target,p_name,p_email,'PENDING_ACTIVATION',stamp,stamp);
 INSERT INTO identity.local_staff_principal VALUES(target,p_email,p_purpose,e.environment,'PENDING',1,legacy,stamp,stamp);
 INSERT INTO identity.audit_entry(id,target_id,event_type,source,reason,request_id,occurred_at) VALUES(old_audit,target,'STAFF_PROVISIONED','IDENTITY_STAFF','Runtime workforce command; see scoped workforce audit',legacy::text,stamp);
 INSERT INTO identity.local_staff_operator_receipt VALUES(legacy,namespace,session_user,e.environment,e.system_identifier,e.database_oid,e.database_name,'PROVISION',h,target,proof,message,old_audit,'PENDING_VERIFICATION','Runtime workforce command; see scoped workforce audit',stamp);
 INSERT INTO identity.workforce_command_receipt VALUES(p_actor,p_realm,p_key,p_session,p_auth,p_environment,'INVITE',h,target,target,NULL,1,201,legacy,new_audit,stamp);
 INSERT INTO identity.workforce_audit VALUES(new_audit,p_actor,p_session,p_auth,p_realm,p_environment,target,'INVITE',p_key,h,p_reason,stamp);
 RETURN QUERY SELECT target,proof,message,legacy,stamp,stamp+INTERVAL '24 hours',1::BIGINT,FALSE;
END $$;

CREATE FUNCTION identity.seal_workforce_invitation(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_legacy UUID,p_verifier TEXT,p_encryptor TEXT,p_hash BYTEA,p_nonce BYTEA,p_cipher BYTEA)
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
 SELECT exact_email INTO destination FROM identity.local_staff_principal WHERE account_id=receipt.target_id AND purpose IN('SUPPORT','OPERATIONS','COURIER') AND state='PENDING';
 IF destination IS NULL THEN RAISE EXCEPTION 'WORKFORCE_SEAL_REJECTED' USING ERRCODE='23514';END IF;
 INSERT INTO identity.action_proof(id,account_id,purpose,token_hash,created_at,expires_at,verifier_key_id) VALUES(legacy.proof_id,legacy.account_id,'STAFF_INV',p_hash,legacy.created_at,legacy.created_at+INTERVAL '24 hours',p_verifier);
 INSERT INTO identity.invitation_outbox(id,proof_id,account_id,realm_id,purpose,destination,format_version,verifier_key_id,encryption_key_id,created_at,expires_at,status,next_attempt_at,nonce,ciphertext)
 VALUES(legacy.message_id,legacy.proof_id,legacy.account_id,NULL,'STAFF_INV',destination,2,p_verifier,p_encryptor,legacy.created_at,legacy.created_at+INTERVAL '24 hours','PENDING',legacy.created_at,p_nonce,p_cipher);
END $$;

REVOKE ALL ON identity.workforce_audit,identity.workforce_command_receipt FROM PUBLIC,"${runtimeRole}";
REVOKE ALL ON FUNCTION identity.guard_workforce_evidence(),identity.reserve_workforce_invitation(UUID,UUID,BIGINT,UUID,TEXT,UUID,TEXT,TEXT,TEXT,TEXT,UUID),identity.seal_workforce_invitation(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,TEXT,BYTEA,BYTEA,BYTEA) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.reserve_workforce_invitation(UUID,UUID,BIGINT,UUID,TEXT,UUID,TEXT,TEXT,TEXT,TEXT,UUID),identity.seal_workforce_invitation(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,TEXT,BYTEA,BYTEA,BYTEA) TO "${runtimeRole}";
ALTER FUNCTION identity.guard_workforce_evidence() OWNER TO identity_staff_writer;
ALTER FUNCTION identity.reserve_workforce_invitation(UUID,UUID,BIGINT,UUID,TEXT,UUID,TEXT,TEXT,TEXT,TEXT,UUID) OWNER TO identity_staff_writer;
ALTER FUNCTION identity.seal_workforce_invitation(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,TEXT,BYTEA,BYTEA,BYTEA) OWNER TO identity_staff_writer;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;

-- Private, short-lived paging state contains masked records only. Opaque page tokens
-- bind a current actor/security version, Realm, filters, limit and unchanged snapshot.
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
CREATE TABLE identity.workforce_query_snapshot(
 id UUID PRIMARY KEY,actor_id UUID NOT NULL REFERENCES identity.user_account(id),realm_id UUID NOT NULL REFERENCES identity.realm(id),
 actor_auth_version BIGINT NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),purpose TEXT,state TEXT,page_limit INTEGER NOT NULL CHECK(page_limit BETWEEN 1 AND 50),
 items JSONB NOT NULL CHECK(jsonb_typeof(items)='array'),fingerprint BYTEA NOT NULL CHECK(octet_length(fingerprint)=32),expires_at TIMESTAMPTZ NOT NULL);
CREATE TABLE identity.workforce_query_page(token UUID PRIMARY KEY,snapshot_id UUID NOT NULL REFERENCES identity.workforce_query_snapshot(id) ON DELETE CASCADE,start_index INTEGER NOT NULL CHECK(start_index>0),UNIQUE(snapshot_id,start_index));
REVOKE ALL ON identity.workforce_query_snapshot,identity.workforce_query_page FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION identity.read_workforce(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_request UUID,p_target UUID,p_purpose TEXT,p_state TEXT,p_after UUID,p_limit INTEGER)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE rows JSONB;result JSONB;page JSONB;h BYTEA;snapshot identity.workforce_query_snapshot;position INTEGER:=0;next UUID;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.workforce_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_request IS NULL OR p_limit IS NULL OR p_limit NOT BETWEEN 1 AND 50 OR (p_purpose IS NOT NULL AND p_purpose NOT IN('SUPPORT','OPERATIONS','COURIER'))
  OR (p_state IS NOT NULL AND p_state NOT IN('PENDING_ACTIVATION','ACTIVE','DISABLED'))
  OR (p_target IS NOT NULL AND (p_purpose IS NOT NULL OR p_state IS NOT NULL OR p_after IS NOT NULL)) THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 SELECT coalesce(jsonb_agg(record ORDER BY account_id),'[]'::jsonb) INTO rows FROM(
  SELECT a.id account_id,jsonb_build_object('accountId',a.id,'displayName',a.display_name,
   'maskedEmail',left(a.email,1)||'•••'||substring(a.email FROM strpos(a.email,'@')),'purpose',sp.purpose,'accountStatus',a.status,'version',a.auth_version) record
  FROM identity.local_staff_principal sp JOIN identity.user_account a ON a.id=sp.account_id AND a.email COLLATE "C"=sp.exact_email
  WHERE sp.environment=p_environment AND sp.purpose IN('SUPPORT','OPERATIONS','COURIER') AND a.id<>p_actor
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

CREATE FUNCTION identity.read_workforce_receipt(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt identity.workforce_command_receipt;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.workforce_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 SELECT * INTO receipt FROM identity.workforce_command_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key AND environment=p_environment;
 IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 INSERT INTO identity.workforce_audit VALUES(gen_random_uuid(),p_actor,p_session,p_auth,p_realm,p_environment,receipt.target_id,'DETAIL',NULL,
  sha256(convert_to(jsonb_build_array('WORKFORCE_RECEIPT_READ_V1',p_key)::text,'UTF8')),NULL,clock_timestamp());
 RETURN jsonb_build_object('operationId',p_key,'targetId',receipt.target_id,'operation',receipt.operation,'committedVersion',receipt.result_version,'outcome','COMMITTED','replayed',TRUE);
END $$;
REVOKE ALL ON FUNCTION identity.read_workforce(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,TEXT,UUID,INTEGER),identity.read_workforce_receipt(UUID,UUID,BIGINT,UUID,TEXT,UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.read_workforce(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,TEXT,UUID,INTEGER),identity.read_workforce_receipt(UUID,UUID,BIGINT,UUID,TEXT,UUID) TO "${runtimeRole}";
ALTER FUNCTION identity.read_workforce(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,TEXT,UUID,INTEGER) OWNER TO identity_staff_writer;
ALTER FUNCTION identity.read_workforce_receipt(UUID,UUID,BIGINT,UUID,TEXT,UUID) OWNER TO identity_staff_writer;


REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;

-- Verified Staff state/scope changes extend the immutable credential version chain.
-- Principal ACTIVE means verified identity; account ACTIVE/DISABLED controls access.
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
CREATE TABLE identity.workforce_account_change(
 target_id UUID NOT NULL REFERENCES identity.user_account(id),original_version BIGINT NOT NULL CHECK(original_version>0),result_version BIGINT NOT NULL CHECK(result_version=original_version+1),
 original_auth_version BIGINT NOT NULL CHECK(original_auth_version>0),result_auth_version BIGINT NOT NULL CHECK(result_auth_version=original_auth_version+1),
 actor_id UUID NOT NULL,realm_id UUID NOT NULL,operation_key UUID NOT NULL,operation TEXT NOT NULL CHECK(operation IN('DISABLE','REACTIVATE','GRANT_SITE','REVOKE_SITE')),
 old_state TEXT NOT NULL CHECK(old_state IN('ACTIVE','DISABLED')),new_state TEXT NOT NULL CHECK(new_state IN('ACTIVE','DISABLED')),occurred_at TIMESTAMPTZ NOT NULL,
 PRIMARY KEY(target_id,result_version),UNIQUE(actor_id,realm_id,operation_key),FOREIGN KEY(actor_id,realm_id,operation_key) REFERENCES identity.workforce_command_receipt(actor_id,realm_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 CHECK((operation='DISABLE' AND old_state='ACTIVE' AND new_state='DISABLED') OR (operation='REACTIVATE' AND old_state='DISABLED' AND new_state='ACTIVE') OR (operation IN('GRANT_SITE','REVOKE_SITE') AND old_state=new_state)));
REVOKE ALL ON identity.workforce_account_change FROM PUBLIC,"${runtimeRole}";
CREATE FUNCTION identity.guard_workforce_account_change() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE receipt identity.workforce_command_receipt;
BEGIN
 IF TG_OP<>'INSERT' OR current_user<>'identity_staff_writer' THEN RAISE EXCEPTION 'WORKFORCE_CHANGE_IMMUTABLE' USING ERRCODE='42501';END IF;
 SELECT * INTO receipt FROM identity.workforce_command_receipt WHERE actor_id=NEW.actor_id AND realm_id=NEW.realm_id AND operation_key=NEW.operation_key;
 IF receipt.operation_key IS NULL OR receipt.target_id<>NEW.target_id OR receipt.operation<>NEW.operation OR receipt.original_version<>NEW.original_auth_version OR receipt.result_version<>NEW.result_auth_version
  OR receipt.created_at<>NEW.occurred_at OR NOT identity.workforce_actor_bound(receipt.actor_id,receipt.session_id,receipt.actor_auth_version,receipt.realm_id,receipt.environment) THEN RAISE EXCEPTION 'WORKFORCE_CHANGE_DENIED' USING ERRCODE='42501';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER workforce_account_change_immutable BEFORE INSERT OR UPDATE OR DELETE ON identity.workforce_account_change FOR EACH ROW EXECUTE FUNCTION identity.guard_workforce_account_change();

CREATE FUNCTION identity.check_workforce_security_change() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 IF NEW.operation IN('GRANT_SITE','REVOKE_SITE') THEN
  IF NOT EXISTS(SELECT 1 FROM identity.workforce_scope_completion completed JOIN identity.workforce_command_receipt receipt USING(actor_id,realm_id,operation_key)
   WHERE completed.actor_id=NEW.actor_id AND completed.realm_id=NEW.realm_id AND completed.operation_key=NEW.operation_key AND completed.target_id=NEW.target_id AND completed.assignment_id=receipt.resource_id
    AND completed.xmin::text=pg_current_xact_id()::text) THEN RAISE EXCEPTION 'WORKFORCE_SCOPE_FACT_REQUIRED' USING ERRCODE='23514';END IF;
 END IF;
 IF NOT identity.workforce_credential_version_bound(NEW.target_id) OR EXISTS(SELECT 1 FROM identity.auth_session WHERE account_id=NEW.target_id AND auth_version<=NEW.result_auth_version AND revoked_at IS NULL)
  OR EXISTS(SELECT 1 FROM identity.refresh_token token JOIN identity.auth_session session ON session.id=token.session_id WHERE session.account_id=NEW.target_id AND session.auth_version<=NEW.result_auth_version AND token.revoked_at IS NULL) THEN RAISE EXCEPTION 'WORKFORCE_SECURITY_CHANGE_INCOMPLETE' USING ERRCODE='23514';END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER workforce_security_change_complete AFTER INSERT ON identity.workforce_account_change DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION identity.check_workforce_security_change();

CREATE FUNCTION identity.workforce_credential_version_bound(p_account UUID) RETURNS BOOLEAN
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
  JOIN identity.local_staff_principal sp ON sp.account_id=a.id AND sp.purpose IN('SUPPORT','OPERATIONS','COURIER') AND sp.state='ACTIVE'
  WHERE a.status IN('ACTIVE','DISABLED') AND a.email_verified AND a.password_hash IS NOT NULL AND a.activated_at IS NOT NULL)
$$;

CREATE FUNCTION identity.workforce_account_transition_bound(p_old identity.user_account,p_new identity.user_account) RETURNS BOOLEAN
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT p_new.version=p_old.version+1 AND p_new.auth_version=p_old.auth_version+1 AND p_new.updated_at>=p_old.updated_at
  AND (to_jsonb(p_new)-'status'-'disabled_at'-'version'-'auth_version'-'updated_at')=(to_jsonb(p_old)-'status'-'disabled_at'-'version'-'auth_version'-'updated_at')
  AND EXISTS(SELECT 1 FROM identity.workforce_account_change change JOIN identity.workforce_command_receipt receipt USING(actor_id,realm_id,operation_key)
   JOIN identity.local_staff_principal sp ON sp.account_id=change.target_id AND sp.purpose IN('SUPPORT','OPERATIONS','COURIER') AND sp.state='ACTIVE'
   WHERE change.target_id=p_old.id AND change.original_version=p_old.version AND change.result_version=p_new.version AND change.original_auth_version=p_old.auth_version AND change.result_auth_version=p_new.auth_version
    AND change.old_state=p_old.status AND change.new_state=p_new.status AND change.occurred_at=p_new.updated_at AND change.xmin::text=pg_current_xact_id()::text AND receipt.xmin::text=pg_current_xact_id()::text
    AND ((p_new.status='DISABLED' AND p_new.disabled_at IS NOT NULL) OR (p_new.status='ACTIVE' AND p_new.disabled_at IS NULL))
    AND identity.workforce_actor_bound(receipt.actor_id,receipt.session_id,receipt.actor_auth_version,receipt.realm_id,receipt.environment))
$$;

CREATE FUNCTION identity.change_workforce_state(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_target UUID,p_expected BIGINT,p_state TEXT,p_reason TEXT)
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
 IF sp.account_id IS NULL OR sp.purpose NOT IN('SUPPORT','OPERATIONS','COURIER') OR sp.environment<>p_environment THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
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
REVOKE ALL ON FUNCTION identity.guard_workforce_account_change(),identity.workforce_credential_version_bound(UUID),identity.workforce_account_transition_bound(identity.user_account,identity.user_account),identity.change_workforce_state(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,BIGINT,TEXT,TEXT) FROM PUBLIC;
REVOKE ALL ON FUNCTION identity.check_workforce_security_change() FROM PUBLIC;
ALTER FUNCTION identity.check_workforce_security_change() OWNER TO identity_staff_writer;
GRANT EXECUTE ON FUNCTION identity.change_workforce_state(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,BIGINT,TEXT,TEXT) TO "${runtimeRole}";
ALTER FUNCTION identity.guard_workforce_account_change() OWNER TO identity_staff_writer;
ALTER FUNCTION identity.change_workforce_state(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,BIGINT,TEXT,TEXT) OWNER TO identity_staff_writer;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;

-- Preserve every existing branch, including R28 Pricing and Courier recovery guards.
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
ALTER FUNCTION identity.workforce_credential_version_bound(UUID) OWNER TO identity_staff_writer;
ALTER FUNCTION identity.workforce_account_transition_bound(identity.user_account,identity.user_account) OWNER TO identity_staff_writer;
SET LOCAL ROLE identity_staff_writer;
DO $$ DECLARE owner_name NAME; BEGIN
 FOR owner_name IN SELECT DISTINCT pg_get_userbyid(proowner) FROM pg_proc WHERE oid IN('identity.guard_local_staff_account()'::regprocedure,'identity.check_local_staff_evidence()'::regprocedure) LOOP
  EXECUTE format('GRANT EXECUTE ON FUNCTION identity.workforce_account_transition_bound(identity.user_account,identity.user_account),identity.workforce_credential_version_bound(UUID) TO %I',owner_name);
 END LOOP;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;
CREATE OR REPLACE FUNCTION identity.guard_local_staff_account() RETURNS TRIGGER
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
BEGIN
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

GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
ALTER TABLE identity.workforce_audit OWNER TO identity_staff_writer;
ALTER TABLE identity.workforce_command_receipt OWNER TO identity_staff_writer;
ALTER TABLE identity.workforce_query_snapshot OWNER TO identity_staff_writer;
ALTER TABLE identity.workforce_query_page OWNER TO identity_staff_writer;
ALTER TABLE identity.workforce_account_change OWNER TO identity_staff_writer;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;

GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
CREATE FUNCTION identity.reserve_workforce_disposition(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_target UUID,p_expected BIGINT,p_action TEXT,p_reason TEXT,p_request UUID)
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
 IF sp.account_id IS NULL OR sp.purpose NOT IN('SUPPORT','OPERATIONS','COURIER') OR sp.environment<>p_environment THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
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
 legacy:=gen_random_uuid();legacy_audit:=gen_random_uuid();audit:=gen_random_uuid();namespace:=CASE sp.purpose WHEN 'SUPPORT' THEN 'CSKH_IDENTITY_V1' WHEN 'OPERATIONS' THEN 'OPS_IDENTITY_V1' ELSE 'COURIER_IDENTITY_V1' END;
 INSERT INTO identity.audit_entry(id,target_id,event_type,source,reason,request_id,occurred_at) VALUES(legacy_audit,p_target,CASE p_action WHEN 'CANCEL' THEN 'STAFF_INVITATION_CANCELLED' ELSE 'STAFF_INVITATION_RESENT' END,'IDENTITY_STAFF','Runtime workforce command; see scoped workforce audit',legacy::text,stamp);
 INSERT INTO identity.local_staff_operator_receipt VALUES(legacy,namespace,session_user,e.environment,e.system_identifier,e.database_oid,e.database_name,p_action,h,p_target,proof,message,legacy_audit,CASE p_action WHEN 'CANCEL' THEN 'CANCELLED' ELSE 'RESENT' END,'Runtime workforce command; see scoped workforce audit',stamp);
 INSERT INTO identity.workforce_command_receipt VALUES(p_actor,p_realm,p_key,p_session,p_auth,p_environment,p_action,h,p_target,p_target,a.auth_version,result_version,200,legacy,audit,stamp);
 INSERT INTO identity.workforce_audit VALUES(audit,p_actor,p_session,p_auth,p_realm,p_environment,p_target,p_action,p_key,h,p_reason,stamp);
 RETURN QUERY SELECT p_target,proof,message,legacy,stamp,CASE WHEN proof IS NOT NULL THEN stamp+INTERVAL '24 hours' END,result_version,FALSE,sp.exact_email;
END $$;
REVOKE ALL ON FUNCTION identity.reserve_workforce_disposition(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,BIGINT,TEXT,TEXT,UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION identity.reserve_workforce_disposition(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,BIGINT,TEXT,TEXT,UUID) TO "${runtimeRole}";
ALTER FUNCTION identity.reserve_workforce_disposition(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,BIGINT,TEXT,TEXT,UUID) OWNER TO identity_staff_writer;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;

-- Workflow joins two owning public ports. Dispatch alone can seal a matching
-- Identity intent after writing its canonical assignment; runtime cannot seal it.
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
SET LOCAL ROLE identity_staff_writer;
CREATE TABLE identity.workforce_scope_intent(
 actor_id UUID NOT NULL,realm_id UUID NOT NULL,operation_key UUID NOT NULL,target_id UUID NOT NULL,assignment_id UUID NOT NULL,
 purpose TEXT NOT NULL CHECK(purpose IN('OPERATIONS','COURIER')),payload JSONB NOT NULL CHECK(jsonb_typeof(payload)='object'),
 PRIMARY KEY(actor_id,realm_id,operation_key),FOREIGN KEY(actor_id,realm_id,operation_key) REFERENCES identity.workforce_command_receipt(actor_id,realm_id,operation_key));
CREATE TABLE identity.workforce_scope_completion(
 actor_id UUID NOT NULL,realm_id UUID NOT NULL,operation_key UUID NOT NULL,target_id UUID NOT NULL,assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL CHECK(assignment_version>0),
 PRIMARY KEY(actor_id,realm_id,operation_key),FOREIGN KEY(actor_id,realm_id,operation_key) REFERENCES identity.workforce_scope_intent(actor_id,realm_id,operation_key));
REVOKE ALL ON identity.workforce_scope_intent,identity.workforce_scope_completion FROM PUBLIC,"${runtimeRole}";
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;

CREATE FUNCTION identity.guard_workforce_scope_evidence() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE receipt identity.workforce_command_receipt;
BEGIN
 IF TG_OP<>'INSERT' OR current_user<>'identity_staff_writer' THEN RAISE EXCEPTION 'WORKFORCE_SCOPE_EVIDENCE_IMMUTABLE' USING ERRCODE='42501';END IF;
 SELECT * INTO receipt FROM identity.workforce_command_receipt WHERE actor_id=NEW.actor_id AND realm_id=NEW.realm_id AND operation_key=NEW.operation_key;
 IF receipt.operation_key IS NULL OR receipt.operation NOT IN('GRANT_SITE','REVOKE_SITE') OR receipt.target_id<>NEW.target_id OR receipt.resource_id<>NEW.assignment_id
  OR NOT identity.workforce_actor_bound(receipt.actor_id,receipt.session_id,receipt.actor_auth_version,receipt.realm_id,receipt.environment) THEN RAISE EXCEPTION 'WORKFORCE_SCOPE_EVIDENCE_DENIED' USING ERRCODE='42501';END IF;
 RETURN NEW;
END $$;
SET LOCAL ROLE identity_staff_writer;
CREATE TRIGGER workforce_scope_intent_immutable BEFORE INSERT OR UPDATE OR DELETE ON identity.workforce_scope_intent FOR EACH ROW EXECUTE FUNCTION identity.guard_workforce_scope_evidence();
CREATE TRIGGER workforce_scope_completion_immutable BEFORE INSERT OR UPDATE OR DELETE ON identity.workforce_scope_completion FOR EACH ROW EXECUTE FUNCTION identity.guard_workforce_scope_evidence();
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;

CREATE FUNCTION identity.prepare_workforce_site_change(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_input JSONB)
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
   IF (p_input->>'siteId')::UUID IS NULL OR p_input->>'grantId' IS NOT NULL OR p_input->>'permission' IS NULL OR p_input->>'permission' NOT IN('SITE_READ','STATION_INTAKE')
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
  OR (action='GRANT_SITE' AND sp.purpose='COURIER' AND p_input->>'permission'<>'SITE_READ') THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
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

CREATE FUNCTION identity.workforce_scope_intent_bound(p_actor UUID,p_realm UUID,p_key UUID,p_target UUID,p_assignment UUID,p_site UUID,p_permission TEXT,p_from TIMESTAMPTZ,p_to TIMESTAMPTZ,p_grant_version BIGINT)
RETURNS BOOLEAN LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT EXISTS(SELECT 1 FROM identity.workforce_scope_intent intent JOIN identity.workforce_command_receipt receipt USING(actor_id,realm_id,operation_key)
  JOIN identity.user_account target ON target.id=intent.target_id AND target.auth_version=receipt.result_version
  JOIN identity.local_staff_principal principal ON principal.account_id=target.id AND principal.purpose=intent.purpose AND principal.state='ACTIVE' AND principal.environment=receipt.environment
  WHERE intent.actor_id=p_actor AND intent.realm_id=p_realm AND intent.operation_key=p_key AND intent.target_id=p_target AND intent.assignment_id=p_assignment
   AND intent.xmin::text=pg_current_xact_id()::text AND receipt.xmin::text=pg_current_xact_id()::text
   AND identity.workforce_actor_bound(receipt.actor_id,receipt.session_id,receipt.actor_auth_version,receipt.realm_id,receipt.environment)
   AND ((receipt.operation='GRANT_SITE' AND target.status='ACTIVE' AND (intent.payload->>'siteId')::UUID=p_site AND intent.payload->>'permission'=p_permission
      AND (intent.payload->>'effectiveFrom')::TIMESTAMPTZ=p_from AND (intent.payload->>'effectiveTo')::TIMESTAMPTZ=p_to AND p_grant_version=0)
    OR (receipt.operation='REVOKE_SITE' AND target.status IN('ACTIVE','DISABLED') AND (intent.payload->>'grantId')::UUID=p_assignment AND (intent.payload->>'expectedVersion')::BIGINT=p_grant_version)))
$$;
CREATE FUNCTION identity.seal_workforce_site_change(p_actor UUID,p_realm UUID,p_key UUID,p_target UUID,p_assignment UUID,p_version BIGINT) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 IF p_version IS NULL OR p_version<1 OR NOT EXISTS(SELECT 1 FROM identity.workforce_scope_intent intent JOIN identity.workforce_command_receipt receipt USING(actor_id,realm_id,operation_key)
  WHERE intent.actor_id=p_actor AND intent.realm_id=p_realm AND intent.operation_key=p_key AND intent.target_id=p_target AND intent.assignment_id=p_assignment AND intent.xmin::text=pg_current_xact_id()::text
   AND ((receipt.operation='GRANT_SITE' AND p_version=1) OR (receipt.operation='REVOKE_SITE' AND p_version=(intent.payload->>'expectedVersion')::BIGINT+1))
   AND identity.workforce_actor_bound(receipt.actor_id,receipt.session_id,receipt.actor_auth_version,receipt.realm_id,receipt.environment)) THEN RAISE EXCEPTION 'WORKFORCE_SCOPE_SEAL_DENIED' USING ERRCODE='42501';END IF;
 INSERT INTO identity.workforce_scope_completion VALUES(p_actor,p_realm,p_key,p_target,p_assignment,p_version);
END $$;
REVOKE ALL ON FUNCTION identity.guard_workforce_scope_evidence(),identity.prepare_workforce_site_change(UUID,UUID,BIGINT,UUID,TEXT,UUID,JSONB),identity.workforce_scope_intent_bound(UUID,UUID,UUID,UUID,UUID,UUID,TEXT,TIMESTAMPTZ,TIMESTAMPTZ,BIGINT),identity.seal_workforce_site_change(UUID,UUID,UUID,UUID,UUID,BIGINT) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION identity.prepare_workforce_site_change(UUID,UUID,BIGINT,UUID,TEXT,UUID,JSONB) TO "${runtimeRole}";
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
ALTER FUNCTION identity.guard_workforce_scope_evidence() OWNER TO identity_staff_writer;
ALTER FUNCTION identity.prepare_workforce_site_change(UUID,UUID,BIGINT,UUID,TEXT,UUID,JSONB) OWNER TO identity_staff_writer;
ALTER FUNCTION identity.workforce_scope_intent_bound(UUID,UUID,UUID,UUID,UUID,UUID,TEXT,TIMESTAMPTZ,TIMESTAMPTZ,BIGINT) OWNER TO identity_staff_writer;
ALTER FUNCTION identity.seal_workforce_site_change(UUID,UUID,UUID,UUID,UUID,BIGINT) OWNER TO identity_staff_writer;
SET LOCAL ROLE identity_staff_writer;
GRANT EXECUTE ON FUNCTION identity.workforce_scope_intent_bound(UUID,UUID,UUID,UUID,UUID,UUID,TEXT,TIMESTAMPTZ,TIMESTAMPTZ,BIGINT),identity.seal_workforce_site_change(UUID,UUID,UUID,UUID,UUID,BIGINT) TO dispatch_network_writer;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;

-- Dispatch keeps canonical assignment IDs and its own immutable runtime receipts.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')); END $$;
CREATE TABLE dispatch.workforce_assignment_receipt(
 actor_id UUID NOT NULL,realm_id UUID NOT NULL,operation_key UUID NOT NULL,target_id UUID NOT NULL,assignment_id UUID NOT NULL,
 site_id UUID NOT NULL,permission TEXT NOT NULL CHECK(permission IN('SITE_READ','STATION_INTAKE')),effective_from TIMESTAMPTZ NOT NULL,effective_to TIMESTAMPTZ NOT NULL CHECK(effective_to>effective_from),
 operation TEXT NOT NULL CHECK(operation IN('GRANT_SITE','REVOKE_SITE')),original_version BIGINT NOT NULL CHECK(original_version>=0),result_version BIGINT NOT NULL CHECK(result_version=original_version+1),
 occurred_at TIMESTAMPTZ NOT NULL,PRIMARY KEY(actor_id,realm_id,operation_key),UNIQUE(assignment_id,result_version),
 FOREIGN KEY(assignment_id,target_id,site_id) REFERENCES dispatch.operational_site_assignment(id,account_id,site_id) DEFERRABLE INITIALLY DEFERRED,
 CHECK((operation='GRANT_SITE' AND original_version=0) OR (operation='REVOKE_SITE' AND original_version>0)));
REVOKE ALL ON dispatch.workforce_assignment_receipt FROM PUBLIC,"${runtimeRole}";
GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;
CREATE FUNCTION dispatch.guard_workforce_assignment_receipt() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF TG_OP<>'INSERT' OR current_user<>'dispatch_network_writer' THEN RAISE EXCEPTION 'WORKFORCE_ASSIGNMENT_RECEIPT_IMMUTABLE' USING ERRCODE='42501';END IF;
 IF NOT identity.workforce_scope_intent_bound(NEW.actor_id,NEW.realm_id,NEW.operation_key,NEW.target_id,NEW.assignment_id,NEW.site_id,NEW.permission,NEW.effective_from,NEW.effective_to,NEW.original_version) THEN RAISE EXCEPTION 'WORKFORCE_ASSIGNMENT_AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER workforce_assignment_receipt_immutable BEFORE INSERT OR UPDATE OR DELETE ON dispatch.workforce_assignment_receipt FOR EACH ROW EXECUTE FUNCTION dispatch.guard_workforce_assignment_receipt();

CREATE FUNCTION dispatch.workforce_assignment_version_bound(p_id UUID,p_version BIGINT) RETURNS BOOLEAN
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT EXISTS(SELECT 1 FROM dispatch.workforce_assignment_receipt receipt JOIN dispatch.operational_site_assignment assignment ON assignment.id=receipt.assignment_id
  WHERE receipt.assignment_id=p_id AND receipt.result_version=p_version AND receipt.xmin::text=pg_current_xact_id()::text
   AND assignment.version=receipt.result_version AND assignment.account_id=receipt.target_id AND assignment.site_id=receipt.site_id AND assignment.permission=receipt.permission
   AND assignment.effective_from=receipt.effective_from AND assignment.effective_to=receipt.effective_to
   AND assignment.state=CASE receipt.operation WHEN 'GRANT_SITE' THEN 'ACTIVE' ELSE 'REVOKED' END
   AND identity.workforce_scope_intent_bound(receipt.actor_id,receipt.realm_id,receipt.operation_key,receipt.target_id,receipt.assignment_id,receipt.site_id,receipt.permission,receipt.effective_from,receipt.effective_to,receipt.original_version))
$$;
CREATE FUNCTION dispatch.check_workforce_assignment_receipt() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 IF NOT dispatch.workforce_assignment_version_bound(NEW.assignment_id,NEW.result_version) THEN RAISE EXCEPTION 'WORKFORCE_ASSIGNMENT_FACT_REQUIRED' USING ERRCODE='23514';END IF;RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER workforce_assignment_receipt_complete AFTER INSERT ON dispatch.workforce_assignment_receipt DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_workforce_assignment_receipt();

CREATE FUNCTION dispatch.grant_workforce_site(p_actor UUID,p_realm UUID,p_key UUID,p_target UUID,p_assignment UUID,p_site UUID,p_permission TEXT,p_from TIMESTAMPTZ,p_to TIMESTAMPTZ) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE stamp TIMESTAMPTZ;env TEXT;
BEGIN
 IF NOT identity.workforce_scope_intent_bound(p_actor,p_realm,p_key,p_target,p_assignment,p_site,p_permission,p_from,p_to,0) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);stamp:=clock_timestamp();env:=CASE WHEN identity.local_staff_environment_matches('LOCAL') THEN 'LOCAL' WHEN identity.local_staff_environment_matches('TEST') THEN 'TEST' END;
 IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site WHERE id=p_site) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF env IS NULL OR EXISTS(SELECT 1 FROM dispatch.operational_site_assignment WHERE account_id=p_target AND site_id=p_site AND permission=p_permission AND state='ACTIVE')
  OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version version WHERE version.site_id=p_site AND version.environment=env AND version.state='ACTIVE' AND p_permission=ANY(version.capabilities)
   AND version.effective_from<=stamp AND (version.effective_to IS NULL OR version.effective_to>stamp)
   AND version.version=(SELECT max(v.version) FROM dispatch.carrier_site_version v WHERE v.site_id=p_site AND v.effective_from<=stamp)) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 INSERT INTO dispatch.workforce_assignment_receipt VALUES(p_actor,p_realm,p_key,p_target,p_assignment,p_site,p_permission,p_from,p_to,'GRANT_SITE',0,1,stamp);
 INSERT INTO dispatch.operational_site_assignment VALUES(p_assignment,p_target,p_site,p_permission,'ACTIVE',p_from,p_to,1);
 PERFORM identity.seal_workforce_site_change(p_actor,p_realm,p_key,p_target,p_assignment,1);
END $$;
CREATE FUNCTION dispatch.revoke_workforce_site(p_actor UUID,p_realm UUID,p_key UUID,p_target UUID,p_assignment UUID,p_expected BIGINT) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ DECLARE assignment dispatch.operational_site_assignment;stamp TIMESTAMPTZ;
BEGIN
 IF NOT identity.workforce_scope_intent_bound(p_actor,p_realm,p_key,p_target,p_assignment,NULL,NULL,NULL,NULL,p_expected) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);SELECT * INTO assignment FROM dispatch.operational_site_assignment WHERE id=p_assignment AND account_id=p_target FOR UPDATE;
 IF assignment.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF assignment.version<>p_expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF assignment.state<>'ACTIVE' THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();INSERT INTO dispatch.workforce_assignment_receipt VALUES(p_actor,p_realm,p_key,p_target,p_assignment,assignment.site_id,assignment.permission,assignment.effective_from,assignment.effective_to,'REVOKE_SITE',assignment.version,assignment.version+1,stamp);
 UPDATE dispatch.operational_site_assignment SET state='REVOKED',version=version+1 WHERE id=p_assignment;
 PERFORM identity.seal_workforce_site_change(p_actor,p_realm,p_key,p_target,p_assignment,assignment.version+1);
END $$;
REVOKE ALL ON FUNCTION dispatch.guard_workforce_assignment_receipt(),dispatch.workforce_assignment_version_bound(UUID,BIGINT),dispatch.check_workforce_assignment_receipt(),dispatch.grant_workforce_site(UUID,UUID,UUID,UUID,UUID,UUID,TEXT,TIMESTAMPTZ,TIMESTAMPTZ),dispatch.revoke_workforce_site(UUID,UUID,UUID,UUID,UUID,BIGINT) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.grant_workforce_site(UUID,UUID,UUID,UUID,UUID,UUID,TEXT,TIMESTAMPTZ,TIMESTAMPTZ),dispatch.revoke_workforce_site(UUID,UUID,UUID,UUID,UUID,BIGINT) TO "${runtimeRole}";
ALTER FUNCTION dispatch.guard_workforce_assignment_receipt() OWNER TO dispatch_network_writer;
ALTER FUNCTION dispatch.workforce_assignment_version_bound(UUID,BIGINT) OWNER TO dispatch_network_writer;
ALTER FUNCTION dispatch.check_workforce_assignment_receipt() OWNER TO dispatch_network_writer;
ALTER FUNCTION dispatch.grant_workforce_site(UUID,UUID,UUID,UUID,UUID,UUID,TEXT,TIMESTAMPTZ,TIMESTAMPTZ) OWNER TO dispatch_network_writer;
ALTER FUNCTION dispatch.revoke_workforce_site(UUID,UUID,UUID,UUID,UUID,BIGINT) OWNER TO dispatch_network_writer;
ALTER TABLE dispatch.workforce_assignment_receipt OWNER TO dispatch_network_writer;
REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;

-- Preserve offline NWS semantics. Only a same-transaction, current SYSTEM
-- workforce intent admits the runtime branch on the existing assignment table.
GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;
SET LOCAL ROLE dispatch_network_writer;
CREATE OR REPLACE FUNCTION dispatch.guard_operational_site_assignment() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF current_user<>'dispatch_network_writer' OR TG_OP='DELETE' THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_WRITE_DENIED' USING ERRCODE='42501';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.workforce_assignment_receipt r WHERE r.assignment_id=NEW.id AND r.target_id=NEW.account_id AND r.site_id=NEW.site_id AND r.permission=NEW.permission
  AND r.effective_from=NEW.effective_from AND r.effective_to=NEW.effective_to AND r.result_version=NEW.version AND r.xmin::text=pg_current_xact_id()::text
  AND NEW.state=CASE r.operation WHEN 'GRANT_SITE' THEN 'ACTIVE' ELSE 'REVOKED' END
  AND identity.workforce_scope_intent_bound(r.actor_id,r.realm_id,r.operation_key,r.target_id,r.assignment_id,r.site_id,r.permission,r.effective_from,r.effective_to,r.original_version)) THEN
  PERFORM identity.lock_local_operations_staff_subject(NEW.account_id,TG_OP='INSERT');
 END IF;PERFORM pg_advisory_xact_lock(730021,1);
 IF TG_OP='INSERT' THEN
  IF NEW.state<>'ACTIVE' OR NEW.version<>1 OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version v WHERE v.site_id=NEW.site_id AND v.state='ACTIVE' AND NEW.permission=ANY(v.capabilities)
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=v.site_id AND x.effective_from<=NEW.effective_from) AND (v.effective_to IS NULL OR v.effective_to>NEW.effective_from)) THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_INVALID' USING ERRCODE='23514';END IF;
 ELSE
  IF OLD.state<>'ACTIVE' OR NEW.state<>'REVOKED' OR NEW.version<>OLD.version+1
  OR ROW(NEW.id,NEW.account_id,NEW.site_id,NEW.permission,NEW.effective_from,NEW.effective_to) IS DISTINCT FROM ROW(OLD.id,OLD.account_id,OLD.site_id,OLD.permission,OLD.effective_from,OLD.effective_to) THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_IMMUTABLE' USING ERRCODE='23514';END IF;
 END IF;RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION dispatch.guard_network_operator_evidence() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE target UUID; revision BIGINT; r dispatch.network_operator_receipt; a dispatch.network_operator_audit;
BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'NETWORK_EVIDENCE_IMMUTABLE' USING ERRCODE='42501';END IF;
 IF TG_TABLE_NAME='operational_site_assignment' THEN
  IF dispatch.workforce_assignment_version_bound(NEW.id,NEW.version) THEN RETURN NULL;END IF;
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