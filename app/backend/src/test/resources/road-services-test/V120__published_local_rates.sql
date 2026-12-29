-- PRICING-V120. Disposable road cohort only. Keep the original virtual rates for V108.
DO $$ BEGIN
 IF current_database() IS DISTINCT FROM '${isolatedRoadTestDatabase}'
 OR current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
 OR current_database()='argopost_admin_uat_d3ff333adcef'
 OR NOT EXISTS (SELECT FROM platform.flyway_schema_history WHERE version='119' AND success)
 THEN RAISE EXCEPTION 'ISOLATED_ROAD_TEST_REQUIRED' USING ERRCODE='42501'; END IF;
END $$;

ALTER TABLE pricing.pilot_tariff_version
 ADD COLUMN published_local_first_vnd bigint,
 ADD COLUMN published_local_step_vnd bigint,
 ADD CONSTRAINT published_local_rate_pair CHECK (
  (published_local_first_vnd IS NULL AND published_local_step_vnd IS NULL)
  OR (published_local_first_vnd IS NOT NULL AND published_local_step_vnd IS NOT NULL
   AND published_local_first_vnd>0 AND published_local_step_vnd>0
   AND version NOT IN ('ARGO-ROAD-ECO-1','ARGO-ROAD-TARIFF-1','ARGO-ROAD-EXPRESS-1')));
-- PG18 does not support SET EXPRESSION with table checks. Replace only V108's
-- two virtual projections, never a stored value or a dependent object.
DO $$ BEGIN
 IF (SELECT count(*) FROM pg_attribute WHERE attrelid='pricing.pilot_tariff_version'::regclass
     AND attname IN ('local_first_vnd','local_step_vnd') AND attgenerated='v' AND attacl IS NULL)<>2
 THEN RAISE EXCEPTION 'V108_VIRTUAL_RATES_REQUIRED'; END IF;
END $$;
ALTER TABLE pricing.pilot_tariff_version DROP COLUMN local_first_vnd, DROP COLUMN local_step_vnd;
ALTER TABLE pricing.pilot_tariff_version
 ADD COLUMN local_first_vnd bigint GENERATED ALWAYS AS (CASE version
   WHEN 'ARGO-ROAD-ECO-1' THEN 15000 WHEN 'ARGO-ROAD-TARIFF-1' THEN 19000 WHEN 'ARGO-ROAD-EXPRESS-1' THEN 26000 ELSE published_local_first_vnd END) VIRTUAL,
 ADD COLUMN local_step_vnd bigint GENERATED ALWAYS AS (CASE version
   WHEN 'ARGO-ROAD-ECO-1' THEN 2000 WHEN 'ARGO-ROAD-TARIFF-1' THEN 2500 WHEN 'ARGO-ROAD-EXPRESS-1' THEN 3500 ELSE published_local_step_vnd END) VIRTUAL;

-- Patch the existing V55 bodies in place, retaining OIDs, ACLs, ownership and transaction guards.
DO $patch$
DECLARE f text;
BEGIN
 f:=pg_get_functiondef('pricing.valid_tariff_draft_snapshot(jsonb)'::regprocedure);
 f:=replace(f,'jsonb_object_keys(policy))=13','jsonb_object_keys(policy - ''local''))=13');
 f:=replace(f,'jsonb_object_keys(rate))=4','jsonb_object_keys(rate - ''local''))=4');
 f:=replace(f,$old$r->>'classification' IN ('INTRA','INTER')$old$,
    $new$(r->>'classification' IN ('INTRA','INTER') OR (r->>'classification'='LOCAL' AND rate ? 'local'))$new$);
 f:=replace(f,'IF greatest((rate',$new$IF (policy ? 'local')<>(rate ? 'local') THEN RETURN FALSE; END IF;
 IF rate ? 'local' THEN
  FOREACH v IN ARRAY ARRAY[policy->'local',rate->'local'] LOOP
   IF (jsonb_typeof(v)='object' AND (SELECT count(*) FROM jsonb_object_keys(v))=2) IS NOT TRUE THEN RETURN FALSE; END IF;
   FOREACH k IN ARRAY ARRAY['firstVnd','stepVnd'] LOOP
    IF (jsonb_typeof(v->k)='number' AND (v->>k)~'^[1-9][0-9]{0,15}$') IS NOT TRUE THEN RETURN FALSE; END IF;
   END LOOP;
   IF ((v->>'firstVnd')::numeric+(steps-1)*(v->>'stepVnd')::numeric)*(policy->>'maxParcels')::numeric>9007199254740991 THEN RETURN FALSE; END IF;
  END LOOP;
 END IF;
 IF greatest((rate$new$);
 IF position('jsonb_object_keys(rate -' in f)=0 OR position('jsonb_object_keys(policy -' in f)=0
  OR position('''LOCAL''' in f)=0 OR position('firstVnd' in f)=0 THEN RAISE EXCEPTION 'V55_VALIDATOR_CHANGED'; END IF;
 EXECUTE f;
END $patch$;

-- Same bounded DDL as V55. Flyway runs this migration in one transaction.
DO $$ BEGIN
 IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname='pricing_tariff_writer' AND NOT rolcanlogin AND NOT rolsuper)
 OR has_schema_privilege('pricing_tariff_writer','pricing','CREATE')
 OR pg_has_role('${runtimeRole}','pricing_tariff_writer','MEMBER')
 THEN RAISE EXCEPTION 'V55_WRITER_PREREQUISITE_REQUIRED'; END IF;
END $$;
GRANT CREATE ON SCHEMA pricing TO pricing_tariff_writer;
SET LOCAL ROLE pricing_tariff_writer;
DO $patch$
DECLARE f text;
BEGIN
 f:=pg_get_functiondef('pricing.commit_tariff_mutation(jsonb,jsonb,jsonb,jsonb,uuid,uuid,uuid,text)'::regprocedure);
 f:=replace(f,$old$IF p_after->'catalog'->'policy' IS DISTINCT FROM policy$old$,
 $new$IF r.service_code<>service OR r.local_first_vnd IS NULL OR r.local_step_vnd IS NULL
    OR r.version IS DISTINCT FROM (SELECT version FROM pricing.pilot_tariff_version
       WHERE service_code=service AND effective_from<=clock_timestamp() AND (effective_to IS NULL OR effective_to>clock_timestamp())
       ORDER BY effective_from DESC LIMIT 1)
 THEN RAISE EXCEPTION 'TARIFF_POLICY_REQUIRED' USING ERRCODE='23514';END IF;
 policy=policy||jsonb_build_object('local',jsonb_build_object('firstVnd',r.local_first_vnd,'stepVnd',r.local_step_vnd));
 IF p_after->'catalog'->'policy' IS DISTINCT FROM policy$new$);
 f:=replace(f,'INSERT INTO pricing.pilot_tariff_version VALUES(',
 $new$IF published !~ ('^ARGO-'||replace(service,'_','-')||'-[0-9A-F]{8}(-[0-9A-F]{4}){3}-[0-9A-F]{12}$')
 THEN RAISE EXCEPTION 'TARIFF_SERVICE_VERSION_REQUIRED' USING ERRCODE='23514'; END IF;
  INSERT INTO pricing.pilot_tariff_version(version,service_code,approval_ref,effective_from,effective_to,
   intra_first_vnd,intra_step_vnd,inter_first_vnd,inter_step_vnd,step_grams,volumetric_divisor,max_parcels,
   max_actual_grams,max_dimension_mm,max_girth_mm,quote_ttl_seconds,tax_treatment,published_local_first_vnd,published_local_step_vnd) VALUES($new$);
 f:=replace(f,'r.quote_ttl_seconds,r.tax_treatment);',
 $new$r.quote_ttl_seconds,r.tax_treatment,
   (expected_rules->'local'->>'firstVnd')::bigint,(expected_rules->'local'->>'stepVnd')::bigint);$new$);
 IF position('r.local_first_vnd' in f)=0 OR position('published_local_first_vnd' in f)=0
  OR position('''stepVnd'')::bigint' in f)=0 THEN RAISE EXCEPTION 'V55_WRITER_CHANGED'; END IF;
 EXECUTE f;
END $patch$;
RESET ROLE;
DO $$ DECLARE canonical name; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO STRICT canonical FROM pg_namespace WHERE nspname='pricing';
 EXECUTE format('SET LOCAL ROLE %I',canonical);
END $$;
REVOKE CREATE ON SCHEMA pricing FROM pricing_tariff_writer;
DO $$ BEGIN
 IF has_schema_privilege('pricing_tariff_writer','pricing','CREATE')
 THEN RAISE EXCEPTION 'V55_WRITER_CREATE_NOT_REVOKED'; END IF;
END $$;
