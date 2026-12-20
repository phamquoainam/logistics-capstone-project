-- Isolated TEST upgrade. The saved route is a PL/pgSQL local, not a
-- second reference to station_manifest.route. Keep strict name resolution.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
    THEN RAISE EXCEPTION 'RETURN_RECEIPT_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

DO $fix$
DECLARE definition text;
BEGIN
    SELECT pg_get_functiondef(p.oid) INTO STRICT definition
      FROM pg_proc p
     WHERE p.oid='dispatch.check_return_receipt(dispatch.station_command_receipt,uuid,bigint,text,jsonb)'::regprocedure
       AND p.proowner=current_user::regrole AND NOT p.prosecdef AND p.prorettype='void'::regtype
       AND NOT has_function_privilege('${runtimeRole}',p.oid,'EXECUTE');
    IF cardinality(string_to_array(definition,'DECLARE'))<>2
       OR cardinality(string_to_array(definition,'m.route=route;'))<>2
       OR position('<<receipt_check>>' IN definition)>0
    THEN RAISE EXCEPTION 'RETURN_RECEIPT_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;

    definition:=replace(definition,'DECLARE',E'<<receipt_check>>\nDECLARE');
    EXECUTE replace(definition,'m.route=route;','m.route=receipt_check.route;');
END $fix$;

RESET ROLE;
