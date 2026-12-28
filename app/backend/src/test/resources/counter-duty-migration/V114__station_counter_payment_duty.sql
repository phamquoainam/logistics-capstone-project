-- Disposable J3 TEST only. Flyway executes this file in one PostgreSQL transaction.
DO $owner$
DECLARE
    schema_owner name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT schema_owner FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR to_regclass('dispatch.counter_transaction_revision') IS NULL
       OR to_regclass('finance.freight_transaction') IS NULL
       OR (SELECT count(*) FROM pg_roles WHERE rolname IN (schema_owner,'dispatch_network_writer')
           AND NOT rolcanlogin AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb
           AND NOT rolreplication AND NOT rolbypassrls) <> 2
       OR pg_has_role('${runtimeRole}',schema_owner,'MEMBER')
       OR pg_has_role('${runtimeRole}','dispatch_network_writer','MEMBER')
       OR has_schema_privilege('dispatch_network_writer','dispatch','CREATE')
       OR has_schema_privilege('${runtimeRole}','dispatch','CREATE')
    THEN RAISE EXCEPTION 'COUNTER_DUTY_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',schema_owner);
END $owner$;

-- Preserve the installed permission catalogue, including Pickup and COD.
DO $allowlist$
DECLARE existing text;
BEGIN
    SELECT pg_get_expr(conbin,conrelid) INTO STRICT existing FROM pg_constraint
     WHERE conrelid='dispatch.operational_site_assignment'::regclass AND contype='c' AND convalidated
       AND conname='operational_site_assignment_permission_check';
    ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;
    EXECUTE format('ALTER TABLE dispatch.operational_site_assignment
        ADD CONSTRAINT operational_site_assignment_permission_check CHECK ((%s) OR permission=%L)',
        existing,'FREIGHT_PAYMENT_RECORD');
END $allowlist$;

GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;
SET LOCAL ROLE dispatch_network_writer;

-- Keep V45 operator admission, audit, replay and exact-version revocation.
-- Extend only V91's INSERT branch, after the existing staff and 730021/1 locks.
DO $duty$
DECLARE
    issuer regprocedure:='dispatch.configure_local_operational_assignment(uuid,uuid,uuid,text,text,timestamptz,timestamptz,bigint,text)'::regprocedure;
    guard regprocedure:='dispatch.guard_operational_site_assignment()'::regprocedure;
    issue_body text:=pg_get_functiondef(issuer);
    guard_body text:=pg_get_functiondef(guard);
    allowed text:=$old$p_permission NOT IN ('SITE_READ','STATION_INTAKE')$old$;
    intake text:=$old$OR(NEW.permission='STATION_INTAKE' AND$old$;
BEGIN
    IF (SELECT count(*) FROM pg_proc WHERE oid IN (issuer,guard) AND proowner=current_user::regrole
         AND prosecdef=(oid=issuer) AND proconfig @> ARRAY['search_path=pg_catalog']) <> 2
       OR array_length(string_to_array(issue_body,allowed),1) IS DISTINCT FROM 2
       OR array_length(string_to_array(guard_body,intake),1) IS DISTINCT FROM 2
    THEN RAISE EXCEPTION 'COUNTER_DUTY_SOURCE_MISMATCH' USING ERRCODE='42501'; END IF;

    EXECUTE replace(issue_body,allowed,$new$(p_permission NOT IN ('SITE_READ','STATION_INTAKE')
        AND NOT (p_permission='FREIGHT_PAYMENT_RECORD' AND env='TEST'
                 AND current_database() ~ '^argopost_admin_uat_[a-f0-9]{12}$'))$new$);

    EXECUTE replace(guard_body,intake,$new$
  OR (NEW.permission='FREIGHT_PAYMENT_RECORD' AND v.environment='TEST'
      AND current_database() ~ '^argopost_admin_uat_[a-f0-9]{12}$'
      AND identity.local_staff_environment_matches('TEST') IS TRUE
      AND v.capabilities @> ARRAY['SITE_READ','STATION_INTAKE']::text[]
      AND EXISTS (SELECT FROM dispatch.carrier_site s WHERE s.id=NEW.site_id AND s.type='STATION')
      AND isfinite(NEW.effective_from) AND isfinite(NEW.effective_to)
      AND NEW.effective_from<=clock_timestamp() AND NEW.effective_to>clock_timestamp()
      AND NEW.effective_to<=NEW.effective_from + interval '5 minutes'
      AND (v.effective_to IS NULL OR NEW.effective_to<=v.effective_to)
      AND NOT EXISTS (SELECT FROM dispatch.carrier_site_version later
                       WHERE later.site_id=v.site_id AND later.version>v.version
                         AND later.effective_from<NEW.effective_to)
      AND 2=(SELECT count(DISTINCT a.permission) FROM dispatch.operational_site_assignment a
              WHERE a.account_id=NEW.account_id AND a.site_id=NEW.site_id AND a.state='ACTIVE'
                AND a.permission IN ('SITE_READ','STATION_INTAKE')
                AND isfinite(a.effective_from) AND isfinite(a.effective_to)
                AND a.effective_from<=NEW.effective_from AND NEW.effective_to<a.effective_to))
  $new$ || intake);
END $duty$;

DO $owner$ BEGIN
    EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));
END $owner$;
REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;
DO $closure$
BEGIN
    IF has_schema_privilege('dispatch_network_writer','dispatch','CREATE')
       OR has_schema_privilege('${runtimeRole}','dispatch','CREATE')
       OR has_function_privilege('${runtimeRole}',
          'dispatch.configure_local_operational_assignment(uuid,uuid,uuid,text,text,timestamptz,timestamptz,bigint,text)','EXECUTE')
    THEN RAISE EXCEPTION 'COUNTER_DUTY_ACL_MISMATCH' USING ERRCODE='42501'; END IF;
END $closure$;
-- The existing BEFORE and deferred triggers share this INVOKER function.
-- lock_counter_revision has acquired the grant writer's shared transaction lock.
DO $payment_duty$
DECLARE
    payment regprocedure := 'finance.guard_station_payment()'::regprocedure;
    body text := pg_get_functiondef(payment);
    marker text := 'IF proof.input_fingerprint IS DISTINCT FROM due.counter_input_fingerprint';
BEGIN
    IF NOT EXISTS (SELECT FROM pg_proc WHERE oid=payment AND proowner=current_user::regrole
                   AND NOT prosecdef AND proconfig @> ARRAY['search_path=pg_catalog'])
       OR array_length(string_to_array(body,marker),1) IS DISTINCT FROM 2
       OR strpos(body,'dispatch.lock_counter_revision(') NOT BETWEEN 1 AND strpos(body,marker)-1
    THEN RAISE EXCEPTION 'COUNTER_PAYMENT_GUARD_MISMATCH' USING ERRCODE='42501'; END IF;
    EXECUTE replace(body,marker,$check$IF NOT EXISTS (
        SELECT FROM dispatch.operational_site_assignment a
        WHERE a.site_id=NEW.site_id AND a.account_id=NEW.actor_id
          AND a.permission='FREIGHT_PAYMENT_RECORD' AND a.state='ACTIVE'
          AND isfinite(a.effective_from) AND isfinite(a.effective_to)
          AND a.effective_from<=clock_timestamp() AND clock_timestamp()<a.effective_to
    ) THEN RAISE EXCEPTION 'COUNTER_DUTY_REQUIRED' USING ERRCODE='42501'; END IF;
    $check$ || marker);
END $payment_duty$;
RESET ROLE;
