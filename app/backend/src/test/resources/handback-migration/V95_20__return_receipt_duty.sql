-- V95.19 closes REQUESTED v1. Only the duty can still be checked here.
-- Orders owns the actor/key, command digest and committed APPROVED v2 receipt.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege(writer,'identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)','EXECUTE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Preserve V95.18 and the existing function identity and ACL. No input or
-- configuration is interpolated into this fixed DDL fragment.
DO $migration$
DECLARE
    definition text;
    anchor constant text := '    IF NOT planning AND p_mode IS DISTINCT FROM ''T14_CURRENT'' THEN';
    admission constant text := $branch$    IF p_mode='T14_RECEIPT_DUTY' THEN
        IF current_setting('transaction_isolation')<>'read committed'
           OR p_environment IS DISTINCT FROM 'TEST' OR p_site IS NOT NULL
           OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
        THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
        selected_action:=(p_input->>'actionId')::uuid;
        IF selected_action IS NULL OR p_input IS DISTINCT FROM jsonb_build_object('actionId',selected_action,'revision',1)
           OR identity.require_current_return_decider(p_actor,p_session,p_auth,p_environment,selected_action,1) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
        RETURN 'true'::jsonb;
    END IF;
$branch$;
BEGIN
    SELECT pg_get_functiondef(p.oid) INTO STRICT definition FROM pg_proc p
     WHERE p.oid='dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure
       AND p.proowner=current_user::regrole AND p.prosecdef AND p.prorettype='jsonb'::regtype
       AND has_function_privilege('${runtimeRole}',p.oid,'EXECUTE');
    IF cardinality(string_to_array(definition,anchor))<>2 OR position('T14_RECEIPT_DUTY' IN definition)>0
    THEN RAISE EXCEPTION 'RETURN_RECEIPT_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE replace(definition,anchor,admission||anchor);
END $migration$;
RESET ROLE;
