-- G4.1 TEST only. Extend the offline V35 command, never team delegation or existing grants.
SET LOCAL ROLE identity_staff_writer;
DO $binding$ BEGIN
 IF identity.local_staff_environment_matches('TEST') IS NOT TRUE THEN
   RAISE EXCEPTION 'UNIFIED_TEST_REQUIRED' USING ERRCODE='42501';
 END IF;
 EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='merchant'));
END $binding$;

DO $statement$
DECLARE
 fn regprocedure := 'merchant.configure_local_workspace(uuid,text,uuid,text,uuid,text,text[],text)'::regprocedure;
 definition text; original jsonb;
 allowlist text := $anchor$'support.notifications.manage'))$anchor$;
 locked text := 'PERFORM pg_advisory_xact_lock(730023,1);';
BEGIN
 IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR current_database() IS DISTINCT FROM '${unifiedCodTestDatabase}'
    OR current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database()='argopost_admin_uat_d3ff333adcef'
    OR '${isolatedRestore}' IS DISTINCT FROM 'true'
    OR (SELECT max(version::numeric) FROM platform.flyway_schema_history WHERE success) IS DISTINCT FROM 123
    OR to_regclass('finance.cod_beneficiary') IS NULL
    OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=current_user AND NOT rolcanlogin AND NOT rolsuper
                    AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
 THEN RAISE EXCEPTION 'UNIFIED_STATEMENT_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;

 SELECT replace(pg_get_functiondef(oid),E'\r',''),jsonb_build_array(proowner,proacl,prosecdef,proconfig)
 INTO STRICT definition,original FROM pg_proc
 WHERE oid=fn AND proowner=current_user::regrole AND NOT prosecdef
   AND cardinality(proconfig)=1 AND proconfig[1] IN ('search_path=pg_catalog, merchant','search_path=pg_catalog,merchant')
   AND NOT has_function_privilege('${runtimeRole}',oid,'EXECUTE')
   AND encode(sha256(convert_to(replace(prosrc,E'\r',''),'UTF8')),'hex')=
       '0319076d6148f72dd2136b1acc368c564baacb03fa0e051e2ff617765973783d';
 IF cardinality(string_to_array(definition,allowlist))<>2 OR cardinality(string_to_array(definition,locked))<>2 THEN
   RAISE EXCEPTION 'V35_WORKSPACE_BASELINE_MISMATCH';
 END IF;
 definition:=replace(definition,allowlist,$new$'support.notifications.manage','cod.statement.read'))$new$);
 EXECUTE replace(definition,locked,locked || $guard$
 IF 'cod.statement.read'=ANY(permissions) THEN
   IF mode<>'TEST' OR current_database()<>'${unifiedCodTestDatabase}' OR p_role<>'OWNER'
      OR NOT ((p_action='GRANT' AND cardinality(p_permissions)=2 AND 'dashboard.read'=ANY(permissions))
           OR (p_action='REVOKE' AND cardinality(p_permissions)=1))
   THEN RAISE EXCEPTION 'OWNER_STATEMENT_COMMAND_INVALID' USING ERRCODE='23514'; END IF;
   PERFORM 1 FROM merchant.organization o JOIN merchant.membership m
       ON m.id=o.initial_owner_membership_id AND m.organization_id=o.id
     WHERE o.id=p_org AND o.environment='TEST' AND o.state='ACTIVE'
       AND m.account_id=p_account AND m.role='OWNER' AND m.state='ACTIVE'
       AND (p_action='REVOKE' OR EXISTS (SELECT FROM merchant.member_grant g
           WHERE g.membership_id=m.id AND g.organization_id=o.id AND g.scope='ORGANIZATION'
             AND g.facility_id IS NULL AND g.permission='dashboard.read'))
     FOR UPDATE OF o,m;
   IF NOT FOUND THEN RAISE EXCEPTION 'ACTIVE_INITIAL_OWNER_REQUIRED' USING ERRCODE='23514'; END IF;
 END IF;$guard$);
 IF original IS DISTINCT FROM (SELECT jsonb_build_array(proowner,proacl,prosecdef,proconfig) FROM pg_proc WHERE oid=fn)
 THEN RAISE EXCEPTION 'WORKSPACE_AUTHORITY_CHANGED'; END IF;
END $statement$;
RESET ROLE;
