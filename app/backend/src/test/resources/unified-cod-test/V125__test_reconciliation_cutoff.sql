-- Optional G4.1 cutoff, only on an isolated unified TEST database. No ACL change or business clock.
SET LOCAL ROLE identity_staff_writer;
DO $binding$ BEGIN
 IF identity.local_staff_environment_matches('TEST') IS NOT TRUE THEN
    RAISE EXCEPTION 'UNIFIED_TEST_REQUIRED' USING ERRCODE='42501';
 END IF;
 EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='finance'));
END $binding$;

DO $scope$ BEGIN
 IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR current_database() IS DISTINCT FROM '${unifiedCodTestDatabase}'
    OR current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database()='argopost_admin_uat_d3ff333adcef'
    OR '${isolatedRestore}' IS DISTINCT FROM 'true'
    OR (SELECT max(version::numeric) FROM platform.flyway_schema_history WHERE success) IS DISTINCT FROM 124
    OR to_regprocedure('finance.e_test_business_now(uuid)') IS NOT NULL
    OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=current_user AND NOT rolcanlogin AND NOT rolsuper
                   AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
    OR NOT EXISTS (SELECT FROM pg_trigger WHERE tgrelid='finance.cod_reconciliation_period'::regclass
                   AND tgname='cod_reconciliation_period_guard' AND tgenabled='O'
                   AND tgfoid='finance.guard_reconciliation_write()'::regprocedure)
 THEN RAISE EXCEPTION 'UNIFIED_CUTOFF_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
END $scope$;

ALTER TABLE finance.cod_reconciliation_period
    ADD COLUMN demo_cutoff boolean NOT NULL DEFAULT false,
    DROP CONSTRAINT cod_reconciliation_period_check,
    ADD CONSTRAINT cod_reconciliation_window CHECK (
        isfinite(starts_at) AND starts_at<=business_date::timestamp AT TIME ZONE zone_id
        AND ends_at>business_date::timestamp AT TIME ZONE zone_id
        AND ends_at<=(business_date+1)::timestamp AT TIME ZONE zone_id
        AND demo_cutoff=(ends_at<(business_date+1)::timestamp AT TIME ZONE zone_id)
        AND closed_at>=ends_at AND isfinite(closed_at)
        AND (NOT demo_cutoff OR closed_at<(business_date+1)::timestamp AT TIME ZONE zone_id));

-- Runs after V123 has serialized the beneficiary, checked uniqueness and stamped closed_at.
CREATE FUNCTION finance.guard_reconciliation_window() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $window$
DECLARE
    carry timestamptz;
    marker text;
BEGIN
    SELECT CASE WHEN demo_cutoff THEN ends_at END INTO carry FROM finance.cod_reconciliation_period
       WHERE organization_id=NEW.organization_id ORDER BY business_date DESC LIMIT 1;
    IF NEW.starts_at IS DISTINCT FROM coalesce(carry,NEW.business_date::timestamp AT TIME ZONE NEW.zone_id) THEN
        RAISE EXCEPTION 'RECONCILIATION_WINDOW_DISCONTINUITY' USING ERRCODE='23514';
    END IF;
    IF NEW.ends_at<(NEW.business_date+1)::timestamp AT TIME ZONE NEW.zone_id THEN
        -- A consistency check on the reviewed write. Identity and preview admission remain server-side.
        marker:=NEW.organization_id::text||'/'||NEW.actor_id::text||'/'||encode(NEW.snapshot_digest,'hex')
            ||'/'||(extract(epoch FROM NEW.ends_at)*1000000)::bigint::text;
        IF current_setting('finance.demo_preview',true) IS DISTINCT FROM marker THEN
            RAISE EXCEPTION 'RECONCILIATION_PREVIEW_REQUIRED' USING ERRCODE='23514';
        END IF;
        NEW.demo_cutoff:=true;
    END IF;
    RETURN NEW;
END $window$;
REVOKE ALL ON FUNCTION finance.guard_reconciliation_window() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER cod_reconciliation_window_guard BEFORE INSERT ON finance.cod_reconciliation_period
    FOR EACH ROW EXECUTE FUNCTION finance.guard_reconciliation_window();
RESET ROLE;
