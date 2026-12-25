-- Prepared only. Apply solely after exact Owner approval, on an owned disposable Source TEST DB.
DO $origin_call$
DECLARE
 return_owner name;
 predicate_owner name;
 predicate regprocedure := 'merchant.application_origin_admitted(uuid)'::regprocedure;
 frozen jsonb;
BEGIN
 SELECT pg_get_userbyid(nspowner) INTO STRICT return_owner FROM pg_namespace WHERE nspname='dispatch';
 SELECT pg_get_userbyid(proowner),jsonb_build_array(proowner,prosecdef,provolatile,proconfig,prosrc)
 INTO STRICT predicate_owner,frozen FROM pg_proc WHERE oid=predicate
   AND prosecdef AND provolatile='s' AND prorettype='boolean'::regtype
   AND proconfig=ARRAY['search_path=pg_catalog']
   AND md5(replace(prosrc,E'\r',''))='52f0aaf52f5718d4711dd7cf6506cbe6';
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR current_user IS DISTINCT FROM return_owner
    OR predicate_owner IS DISTINCT FROM 'merchant_governance_writer'
    OR NOT EXISTS(SELECT FROM pg_roles WHERE rolname=return_owner AND NOT rolcanlogin
         AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
    OR pg_has_role('${runtimeRole}',return_owner,'MEMBER')
    OR NOT pg_has_role(current_user,predicate_owner,'SET')
    OR NOT EXISTS(SELECT FROM platform.flyway_schema_history WHERE version='103' AND success)
    OR EXISTS(SELECT FROM platform.flyway_schema_history WHERE success AND version::numeric>103)
    OR NOT has_function_privilege('${runtimeRole}',predicate,'EXECUTE')
    OR EXISTS(SELECT FROM pg_proc p CROSS JOIN LATERAL aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a
         WHERE p.oid=predicate AND a.grantee=0 AND a.privilege_type='EXECUTE')
 THEN RAISE EXCEPTION 'RETURN_ORIGIN_EXACT_TEST103_REQUIRED' USING ERRCODE='42501'; END IF;
 EXECUTE format('SET LOCAL ROLE %I',predicate_owner);
 EXECUTE format('GRANT EXECUTE ON FUNCTION merchant.application_origin_admitted(uuid) TO %I',return_owner);
 EXECUTE format('SET LOCAL ROLE %I',return_owner);
 IF NOT has_function_privilege(return_owner,predicate,'EXECUTE')
    OR frozen IS DISTINCT FROM(SELECT jsonb_build_array(proowner,prosecdef,provolatile,proconfig,prosrc)
                              FROM pg_proc WHERE oid=predicate)
 THEN RAISE EXCEPTION 'RETURN_ORIGIN_CALL_METADATA_CHANGED' USING ERRCODE='42501'; END IF;
END $origin_call$;
