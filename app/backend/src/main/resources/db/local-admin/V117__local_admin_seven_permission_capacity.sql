-- Opt-in LOCAL/TEST only. V56 already names the six reads and NETWORK_WRITE.
-- Change only the cardinality check. Neither operator ACLs nor grants are introduced.
DO $$
DECLARE
 migration_owner name := current_user;
 original_limit CONSTANT text := 'cardinality(p_permissions) NOT BETWEEN 1 AND 6';
 expanded_limit CONSTANT text := 'cardinality(p_permissions) NOT BETWEEN 1 AND 7';
 op record;
 body text;
BEGIN
 IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR has_schema_privilege('identity_admin_writer','identity','CREATE') THEN
   RAISE EXCEPTION 'AON_ISOLATED_DATABASE_REQUIRED' USING ERRCODE='42501';
 END IF;
 GRANT CREATE ON SCHEMA identity TO identity_admin_writer;
 SET LOCAL ROLE identity_admin_writer;
 -- Fresh portable Compose binds after migrations. A previously bound installation
 -- must still match the database, cluster, environment and active purpose.
 IF EXISTS(SELECT 1 FROM identity.local_admin_environment)
    AND NOT (identity.local_admin_environment_matches('LOCAL') OR identity.local_admin_environment_matches('TEST')) THEN
   RAISE EXCEPTION 'AON_ENVIRONMENT_DENIED' USING ERRCODE='42501';
 END IF;

 FOR op IN SELECT * FROM (VALUES
   ('identity.provision_local_admin(uuid,uuid,text,text,text[],text)'::regprocedure,
    '5bfa39f0697470f613bd730748a3aa6ab5bb51115a94b1130602c1a5267857d5', false),
   ('identity.configure_local_admin_permissions(uuid,uuid,bigint,text[],text)'::regprocedure,
    '63eb8b7b0aa44adbd4a3c5aba230941b74f6ef35fb4e27e77df5c3d24a08f970', true)
 ) AS approved(signature, v56_sha256, accepts_v96_3)
 LOOP
   SELECT replace(p.prosrc, E'\r\n', E'\n') INTO body FROM pg_proc p
    WHERE p.oid=op.signature AND p.proowner='identity_admin_writer'::regrole
      AND p.prosecdef AND p.proconfig=ARRAY['search_path=pg_catalog']
      AND has_function_privilege('elogistics_local_admin_operator', p.oid, 'EXECUTE')
      AND NOT has_function_privilege('${runtimeRole}', p.oid, 'EXECUTE');
   -- V96.3 amended only configure on a subset of TEST installations.
   IF body IS NULL OR encode(sha256(convert_to(
       CASE WHEN op.accepts_v96_3 THEN replace(body, expanded_limit, original_limit) ELSE body END,
       'UTF8')), 'hex') <> op.v56_sha256 THEN
     RAISE EXCEPTION 'AON_OPERATOR_SOURCE_DRIFT' USING ERRCODE='23514';
   END IF;
   IF position(original_limit IN body) > 0 THEN
     EXECUTE replace(pg_get_functiondef(op.signature), original_limit, expanded_limit);
   END IF;
 END LOOP;
 EXECUTE format('SET LOCAL ROLE %I',migration_owner);
 REVOKE CREATE ON SCHEMA identity FROM identity_admin_writer;
END $$;
