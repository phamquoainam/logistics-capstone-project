-- Isolated T14 fixture only. No Runtime entry point and no seeded authority.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='identity';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_namespace WHERE nspname='dispatch' AND pg_get_userbyid(nspowner)=writer)
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege(writer,'identity.station_operations_session_bound(uuid,uuid,bigint,text)','EXECUTE')
       OR to_regprocedure('dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)') IS NULL
    THEN RAISE EXCEPTION 'T14_TEST_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Only the fixture owner manages assignments. One row per principal and action revision
-- prevents a concurrent second assignment appearing under a READ COMMITTED reader.
CREATE TABLE identity.return_decision_assignment (
    id uuid PRIMARY KEY CHECK(id <> '00000000-0000-0000-0000-000000000000'),
    version bigint NOT NULL CHECK(version > 0),
    realm_id uuid NOT NULL REFERENCES identity.realm(id),
    actor_id uuid NOT NULL REFERENCES identity.user_account(id),
    action_id uuid NOT NULL CHECK(action_id <> '00000000-0000-0000-0000-000000000000'),
    action_revision bigint NOT NULL CHECK(action_revision > 0),
    permission text NOT NULL CHECK(permission='ORDER_RETURN_DECIDE'),
    valid_from timestamptz NOT NULL CHECK(isfinite(valid_from)),
    valid_until timestamptz NOT NULL CHECK(isfinite(valid_until) AND valid_from < valid_until),
    revoked_at timestamptz CHECK(isfinite(revoked_at)),
    UNIQUE(realm_id,actor_id,action_id,action_revision)
);
REVOKE ALL ON identity.return_decision_assignment FROM PUBLIC,"${runtimeRole}";

-- The existing Dispatch DEFINER and this INVOKER share the verified NOLOGIN owner.
-- Recheck time after taking the locks, including on the caller's final pre-commit read.
CREATE FUNCTION identity.require_current_return_decider(
    p_actor uuid, p_session uuid, p_auth bigint, p_environment text, p_action uuid, p_revision bigint
) RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE
    duty identity.return_decision_assignment;
    stamp timestamptz;
BEGIN
    IF p_environment IS DISTINCT FROM 'TEST'
       OR identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) IS NOT TRUE
    THEN RETURN false; END IF;

    PERFORM 1 FROM identity.user_account a
      JOIN identity.local_staff_principal p ON p.account_id=a.id
      JOIN identity.auth_session s ON s.account_id=a.id
     WHERE a.id=p_actor AND a.auth_version=p_auth AND p.purpose='OPERATIONS'
       AND p.environment='TEST' AND p.state='ACTIVE' AND s.id=p_session
       AND s.audience='OPS' AND s.auth_version=p_auth AND s.revoked_at IS NULL
       AND s.last_activity_at<=clock_timestamp()
       FOR SHARE OF a,p,s;
    IF NOT FOUND THEN RETURN false; END IF;

    -- V59 verifies the Staff environment's physical database binding. Require that
    -- same database and system identifier on the active TEST realm.
    SELECT d.* INTO duty FROM identity.return_decision_assignment d
      JOIN identity.local_admin_environment e ON e.realm_id=d.realm_id
      JOIN identity.realm r ON r.id=e.realm_id
      JOIN identity.local_staff_environment f ON f.singleton AND f.enabled
       AND f.environment=e.environment AND f.database_oid=e.database_oid
       AND f.database_name=e.database_name AND f.system_identifier::text=e.system_identifier
     WHERE e.singleton AND e.environment='TEST' AND e.state='ACTIVE' AND r.status='ACTIVE'
       AND d.actor_id=p_actor AND d.action_id=p_action AND d.action_revision=p_revision
       AND d.permission='ORDER_RETURN_DECIDE' AND d.revoked_at IS NULL
       FOR SHARE OF d,e,r,f;
    IF NOT FOUND THEN RETURN false; END IF;
    stamp:=clock_timestamp();
    RETURN duty.valid_from<=stamp AND stamp<duty.valid_until
       AND identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) IS TRUE;
END $$;
REVOKE ALL ON FUNCTION identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)
    FROM PUBLIC,"${runtimeRole}";
RESET ROLE;
