-- V98 already applied in isolated TEST. Preserve both owners, signatures and ACLs.
-- V44's eligibility helper belongs to identity_staff_writer. Use the existing V59
-- bridge for a specific authenticated OPS session, never any session of the actor.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege(writer,'identity.station_operations_session_bound(uuid,uuid,bigint,text)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.counter_transaction_revision','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'COUNTER_TEST_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

DO $fix$
DECLARE
    reader regprocedure:='dispatch.lock_counter_revision(uuid,bigint,uuid,bigint,uuid)'::regprocedure;
    recorder regprocedure:='dispatch.record_counter_revision(uuid,uuid,bigint,uuid,bigint,uuid,bigint,uuid,boolean,boolean,text,bytea,uuid,bytea)'::regprocedure;
    read_body text:=pg_get_functiondef(reader);
    record_body text:=pg_get_functiondef(recorder);
    old_check text:='identity.operations_staff_eligible(p_operator) IS NOT TRUE';
    old_lock text:='PERFORM pg_advisory_xact_lock_shared(730021,1);';
    old_read text:='PERFORM dispatch.lock_counter_revision(p_transaction,latest.transaction_version,p_site,p_site_version,p_operator);';
    -- These local parameters carry identifiers from the verified callback only.
    -- Never treat them as a grant. Missing or stale bindings fail at V59.
    checked text:=$check$identity.station_operations_session_bound(p_operator,
              nullif(current_setting('argopost.counter_ops_session',true),'')::uuid,
              nullif(current_setting('argopost.counter_ops_auth',true),'')::bigint,'TEST') IS NOT TRUE$check$;
BEGIN
    IF (SELECT count(*) FROM pg_proc WHERE oid IN (reader,recorder)
          AND proowner=current_user::regrole AND prosecdef AND proconfig @> ARRAY['search_path=pg_catalog'])<>2
       OR cardinality(string_to_array(read_body,old_check))<>2
       OR cardinality(string_to_array(read_body,old_lock))<>2
       OR cardinality(string_to_array(record_body,old_read))<>2
       OR NOT has_function_privilege('${runtimeRole}',reader,'EXECUTE')
       OR NOT has_function_privilege('${runtimeRole}',recorder,'EXECUTE')
    THEN RAISE EXCEPTION 'COUNTER_V98_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    -- Check both before waiting and after acquiring the locks.
    EXECUTE replace(replace(read_body,old_check,checked),old_lock,
        'IF '||checked||' THEN RAISE EXCEPTION ''COUNTER_ADMISSION_REQUIRED'' USING ERRCODE=''42501''; END IF; '||old_lock);
    EXECUTE replace(record_body,old_read,
        $binding$PERFORM set_config('argopost.counter_ops_session',p_session::text,true);
    PERFORM set_config('argopost.counter_ops_auth',p_auth::text,true);
    $binding$||old_read);
END $fix$;
RESET ROLE;
