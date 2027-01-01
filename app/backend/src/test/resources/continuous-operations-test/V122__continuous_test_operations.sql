-- Opt-in Flyway location for an isolated TEST database only. All other installations
-- retain V107 / V119. Keep creation prospective, even for a currently bookable slot.
SET LOCAL ROLE identity_staff_writer;
DO $binding$ BEGIN
  IF identity.local_staff_environment_matches('TEST') IS NOT TRUE
  THEN RAISE EXCEPTION 'CONTINUOUS_TEST_REQUIRED' USING ERRCODE='42501'; END IF;
  EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));
END $binding$;

DO $calendar$
DECLARE
  previous text;
  revised text;
  signature regprocedure;
BEGIN
  IF current_database() IS DISTINCT FROM '${isolatedRoadTestDatabase}'
     OR current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
     OR current_database()='argopost_admin_uat_d3ff333adcef'
     OR NOT EXISTS (SELECT FROM platform.flyway_schema_history WHERE version='121' AND success)
     OR '${isolatedRestore}' IS DISTINCT FROM 'true'
     OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
     OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
     OR current_user::regrole::oid IS DISTINCT FROM (SELECT nspowner FROM pg_namespace WHERE nspname='merchant')
  THEN RAISE EXCEPTION 'ISOLATED_CONTINUOUS_TEST_REQUIRED' USING ERRCODE='42501'; END IF;

  signature:='dispatch.require_service_intake()'::regprocedure;
  previous:=replace(pg_get_functiondef(signature),E'\r','');
  -- Only the local opening interval changes. Keep the exact route, TEST environment,
  -- complete measurements, transactional lineage and active publication checks.
  revised:=replace(previous,$old$OR (receipt.occurred_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::time<time '08:00'
    OR (receipt.occurred_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::time>=time '18:00'$old$,
    $new$OR isfinite(receipt.occurred_at) IS NOT TRUE$new$);
  IF revised=previous THEN RAISE EXCEPTION 'V107_CALENDAR_MISMATCH'; END IF;
  EXECUTE revised;

  signature:='merchant.write_pickup_calendar(uuid,uuid,bigint,uuid,text,uuid,uuid,jsonb)'::regprocedure;
  previous:=replace(pg_get_functiondef(signature),E'\r','');
  -- Ordinary windows keep the site schedule. Extra windows cover a single even
  -- two-hour interval, including [22:00, next midnight). Never spill into tomorrow.
  revised:=replace(previous,' OR (ends AT TIME ZONE site.timezone)::date<>day_date','');
  IF revised=previous THEN RAISE EXCEPTION 'V119_END_DATE_MISMATCH'; END IF;
  previous:=revised;
  revised:=replace(previous,$old$OR NOT EXISTS (SELECT FROM jsonb_array_elements_text(site.operating_hours->upper(to_char(day_date,'Dy'))) h(hours)
          WHERE (starts AT TIME ZONE site.timezone)::time>=left(hours,5)::time
            AND (ends AT TIME ZONE site.timezone)::time<=right(hours,5)::time)$old$,
    $new$OR NOT (
        (site.timezone='Asia/Ho_Chi_Minh' AND places=10 AND ends=starts+interval '2 hours'
         AND (starts AT TIME ZONE site.timezone)=date_bin(interval '2 hours', starts AT TIME ZONE site.timezone, day_date::timestamp))
        OR ((ends AT TIME ZONE site.timezone)::date=day_date AND EXISTS
          (SELECT FROM jsonb_array_elements_text(site.operating_hours->upper(to_char(day_date,'Dy'))) h(hours)
           WHERE (starts AT TIME ZONE site.timezone)::time>=left(hours,5)::time
             AND (ends AT TIME ZONE site.timezone)::time<=right(hours,5)::time)))$new$);
  IF previous=revised THEN RAISE EXCEPTION 'V119_CALENDAR_MISMATCH'; END IF;
  EXECUTE revised;
END
$calendar$;
