-- PERSISTENT-TEST-NETWORK-COVERAGE-WRITE-1 compatibility, explicit TEST-only location.
-- Opt-in forward amendment; never rewrite V56 or add a permission code/ACL.
-- Source/test verification only until exact target migration activation is approved.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
GRANT CREATE ON SCHEMA identity TO identity_admin_writer;
SET LOCAL ROLE identity_admin_writer;
DO $$ DECLARE original TEXT; BEGIN
 IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
  OR NOT identity.local_admin_environment_matches('TEST')
  OR NOT EXISTS(SELECT 1 FROM identity.local_admin_environment WHERE singleton AND environment='TEST')
 THEN RAISE EXCEPTION 'PERSISTENT_ADMIN_TEST_BINDING_REQUIRED' USING ERRCODE='42501';END IF;
 SELECT prosrc INTO original FROM pg_proc WHERE oid='identity.configure_local_admin_permissions(uuid,uuid,bigint,text[],text)'::regprocedure;
 IF original IS NULL OR position('cardinality(p_permissions) NOT BETWEEN 1 AND 6' IN original)=0
 THEN RAISE EXCEPTION 'PERSISTENT_ADMIN_FROZEN_CAPACITY_REQUIRED' USING ERRCODE='23514';END IF;
END $$;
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

 IF p_permissions IS NULL OR cardinality(p_permissions) NOT BETWEEN 1 AND 7 OR array_position(p_permissions,NULL) IS NOT NULL THEN RAISE EXCEPTION 'AON_READ_SET_INVALID' USING ERRCODE='22023';END IF;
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
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity')); END $$;
REVOKE CREATE ON SCHEMA identity FROM identity_admin_writer;
