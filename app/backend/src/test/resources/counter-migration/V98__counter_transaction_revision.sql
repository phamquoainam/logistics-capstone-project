-- J3 Station. Isolated TEST only. No Partner, COD, Customer identity or authority to collect.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR (SELECT count(*) FROM pg_namespace WHERE nspname IN ('dispatch','orders','pricing')
               AND pg_get_userbyid(nspowner)=writer) <> 3
       OR NOT has_function_privilege(writer,'identity.station_operations_session_bound(uuid,uuid,bigint,text)','EXECUTE')
    THEN RAISE EXCEPTION 'COUNTER_TEST_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

CREATE TABLE dispatch.counter_transaction_revision (
    transaction_id uuid NOT NULL CHECK(transaction_id <> '00000000-0000-0000-0000-000000000000'),
    transaction_version bigint NOT NULL CHECK(transaction_version > 0),
    site_id uuid NOT NULL,
    site_version bigint NOT NULL,
    operator_id uuid NOT NULL REFERENCES identity.user_account(id),
    contact_checked_in_person boolean NOT NULL CHECK(contact_checked_in_person),
    consent_recorded boolean NOT NULL CHECK(consent_recorded),
    verified_at timestamptz NOT NULL CHECK(isfinite(verified_at)),
    input_fingerprint_key_id text COLLATE "C" NOT NULL CHECK(input_fingerprint_key_id ~ '^[A-Za-z0-9_-]{1,64}$'),
    input_fingerprint bytea NOT NULL CHECK(octet_length(input_fingerprint)=32),
    operation_key uuid NOT NULL CHECK(operation_key <> '00000000-0000-0000-0000-000000000000'),
    command_digest bytea NOT NULL CHECK(octet_length(command_digest)=32),
    PRIMARY KEY(transaction_id,transaction_version),
    UNIQUE(operator_id,operation_key),
    UNIQUE(transaction_id,transaction_version,site_id,site_version,operator_id,input_fingerprint),
    FOREIGN KEY(site_id,site_version) REFERENCES dispatch.carrier_site_version(site_id,version)
);
REVOKE ALL ON dispatch.counter_transaction_revision FROM PUBLIC,"${runtimeRole}";

-- An intake row is still subject to V45 authority, V48 Shipment ownership and
-- the original deferred scan, custody and tracking guards. V98.1 binds WALK_IN.
ALTER TABLE dispatch.pilot_intake_acceptance DROP CONSTRAINT intake_owner_policy,
    ADD CONSTRAINT intake_owner_policy CHECK(
        (owner_type='PERSONAL' AND policy_version='BR13-LOCAL-INTAKE-01') OR
        (owner_type='BUSINESS' AND policy_version='BR13-BUSINESS-INTAKE-01'
           AND operational_assignment_id IS NOT NULL AND assignment_id IS NULL) OR
        (owner_type='WALK_IN' AND policy_version='BR13-WALK-IN-INTAKE-01' AND environment='TEST'
           AND operational_assignment_id IS NOT NULL AND assignment_id IS NULL
           AND site_id IS NOT NULL AND site_version_id IS NOT NULL));

-- Called on the admitted OPS transaction. The proof is a locator, never a session.
-- Quote and Booking verify its MAC against the normalized inputs on that transaction.
CREATE FUNCTION dispatch.lock_counter_revision(
    p_transaction uuid,p_version bigint,p_site uuid,p_site_version bigint,p_operator uuid
) RETURNS TABLE(verified_at timestamptz,input_fingerprint_key_id text,input_fingerprint bytea)
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    latest dispatch.counter_transaction_revision;
    stamp timestamptz;
BEGIN
    IF current_setting('transaction_isolation') <> 'read committed'
       OR p_transaction IS NULL OR p_version IS NULL OR p_version < 1
    THEN RAISE EXCEPTION 'COUNTER_REVISION_REQUIRED' USING ERRCODE='42501'; END IF;
    PERFORM pg_advisory_xact_lock_shared(730021,1);
    PERFORM pg_advisory_xact_lock(hashtextextended('J3/' || p_transaction::text,0));
    SELECT r.* INTO latest FROM dispatch.counter_transaction_revision r
      WHERE r.transaction_id=p_transaction ORDER BY r.transaction_version DESC LIMIT 1 FOR SHARE;
    IF NOT FOUND OR latest.transaction_version<>p_version OR latest.site_id IS DISTINCT FROM p_site
       OR latest.site_version IS DISTINCT FROM p_site_version OR latest.operator_id IS DISTINCT FROM p_operator
    THEN RAISE EXCEPTION 'COUNTER_REVISION_REQUIRED' USING ERRCODE='42501'; END IF;
    stamp:=clock_timestamp();
    IF NOT EXISTS (
        SELECT FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
         WHERE s.id=p_site AND s.type='STATION' AND v.version=p_site_version AND v.environment='TEST'
           AND v.state='ACTIVE' AND v.capabilities @> ARRAY['SITE_READ','STATION_INTAKE']::text[]
           AND (v.effective_to IS NULL OR v.effective_to>stamp)
           AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                           WHERE x.site_id=s.id AND x.effective_from<=stamp))
       OR (SELECT count(*) FROM dispatch.operational_site_assignment a
            WHERE a.site_id=p_site AND a.account_id=p_operator AND a.state='ACTIVE'
              AND a.permission IN ('SITE_READ','STATION_INTAKE')
              AND isfinite(a.effective_from) AND isfinite(a.effective_to)
              AND a.effective_from<=stamp AND a.effective_to>stamp)<>2
       OR identity.operations_staff_eligible(p_operator) IS NOT TRUE
    THEN RAISE EXCEPTION 'COUNTER_SCOPE_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN QUERY SELECT latest.verified_at,latest.input_fingerprint_key_id,latest.input_fingerprint;
END $$;
REVOKE ALL ON FUNCTION dispatch.lock_counter_revision(uuid,bigint,uuid,bigint,uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.lock_counter_revision(uuid,bigint,uuid,bigint,uuid) TO "${runtimeRole}";

-- The TEST workflow supplies the signed OPS subject and the exact V45 version id.
-- Replay returns the original version, never permission to use a superseded Quote.
CREATE FUNCTION dispatch.record_counter_revision(
    p_operator uuid,p_session uuid,p_auth bigint,p_transaction uuid,p_expected bigint,
    p_site uuid,p_site_version bigint,p_site_version_id uuid,p_checked boolean,p_consent boolean,
    p_key_id text,p_fingerprint bytea,p_operation uuid,p_digest bytea
) RETURNS bigint LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    latest dispatch.counter_transaction_revision;
    original dispatch.counter_transaction_revision;
    result_version bigint;
BEGIN
    IF current_setting('transaction_isolation') <> 'read committed'
       OR p_transaction IS NULL OR p_expected IS NULL OR p_expected<0 OR p_expected=9223372036854775807
       OR p_checked IS NOT TRUE OR p_consent IS NOT TRUE OR p_operation IS NULL
       OR identity.station_operations_session_bound(p_operator,p_session,p_auth,'TEST') IS NOT TRUE
    THEN RAISE EXCEPTION 'COUNTER_ADMISSION_REQUIRED' USING ERRCODE='42501'; END IF;
    PERFORM 1 FROM identity.user_account a JOIN identity.auth_session s ON s.account_id=a.id
       JOIN identity.local_staff_principal p ON p.account_id=a.id
       WHERE a.id=p_operator AND s.id=p_session AND p.environment='TEST' FOR SHARE OF a,s,p;
    IF NOT FOUND THEN RAISE EXCEPTION 'COUNTER_ADMISSION_REQUIRED' USING ERRCODE='42501'; END IF;
    PERFORM pg_advisory_xact_lock_shared(730021,1);
    PERFORM pg_advisory_xact_lock(hashtextextended('J3/' || p_transaction::text,0));
    IF NOT EXISTS (SELECT FROM dispatch.carrier_site_version
                    WHERE id=p_site_version_id AND site_id=p_site AND version=p_site_version)
    THEN RAISE EXCEPTION 'COUNTER_SCOPE_REQUIRED' USING ERRCODE='42501'; END IF;

    SELECT * INTO latest FROM dispatch.counter_transaction_revision
      WHERE transaction_id=p_transaction ORDER BY transaction_version DESC LIMIT 1 FOR SHARE;
    IF FOUND AND (latest.operator_id IS DISTINCT FROM p_operator OR latest.site_id IS DISTINCT FROM p_site
                  OR latest.site_version IS DISTINCT FROM p_site_version)
    THEN RAISE EXCEPTION 'COUNTER_SCOPE_REQUIRED' USING ERRCODE='42501'; END IF;
    SELECT * INTO original FROM dispatch.counter_transaction_revision
      WHERE operator_id=p_operator AND operation_key=p_operation;
    IF FOUND THEN
        IF original.transaction_id<>p_transaction OR original.transaction_version<>p_expected+1
           OR original.command_digest IS DISTINCT FROM p_digest
           OR original.input_fingerprint_key_id IS DISTINCT FROM p_key_id
           OR original.input_fingerprint IS DISTINCT FROM p_fingerprint
        THEN RAISE EXCEPTION 'COUNTER_REPLAY_CONFLICT' USING ERRCODE='23505'; END IF;
        result_version:=original.transaction_version;
    ELSE
        -- This static statement is planned on first use. Without the Orders V98.1
        -- column it fails closed, even when no Shipment has been created yet.
        IF coalesce(latest.transaction_version,0)<>p_expected
           OR EXISTS (SELECT FROM orders.pilot_shipment WHERE counter_transaction_id=p_transaction)
        THEN RAISE EXCEPTION 'COUNTER_REVISION_CONFLICT' USING ERRCODE='23505'; END IF;
        result_version:=p_expected+1;
        INSERT INTO dispatch.counter_transaction_revision
          (transaction_id,transaction_version,site_id,site_version,operator_id,contact_checked_in_person,
           consent_recorded,verified_at,input_fingerprint_key_id,input_fingerprint,operation_key,command_digest)
          VALUES (p_transaction,result_version,p_site,p_site_version,p_operator,p_checked,p_consent,
                  clock_timestamp(),p_key_id,p_fingerprint,p_operation,p_digest);
        latest.transaction_version:=result_version;
    END IF;
    PERFORM dispatch.lock_counter_revision(p_transaction,latest.transaction_version,p_site,p_site_version,p_operator);
    IF identity.station_operations_session_bound(p_operator,p_session,p_auth,'TEST') IS NOT TRUE
    THEN RAISE EXCEPTION 'COUNTER_ADMISSION_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN result_version;
END $$;
REVOKE ALL ON FUNCTION dispatch.record_counter_revision(
    uuid,uuid,bigint,uuid,bigint,uuid,bigint,uuid,boolean,boolean,text,bytea,uuid,bytea) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.record_counter_revision(
    uuid,uuid,bigint,uuid,bigint,uuid,bigint,uuid,boolean,boolean,text,bytea,uuid,bytea) TO "${runtimeRole}";
RESET ROLE;
