-- SERVICE-LOCAL-DB-2. The V107 cohort is disposable and must never be the persistent installation.
DO $$ BEGIN
 IF current_database() IS DISTINCT FROM '${isolatedRoadTestDatabase}'
 OR current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
 OR current_database()='argopost_admin_uat_d3ff333adcef'
 OR NOT EXISTS (SELECT FROM platform.flyway_schema_history WHERE version='107' AND success)
 THEN RAISE EXCEPTION 'ISOLATED_ROAD_TEST_REQUIRED' USING ERRCODE='42501'; END IF;
END $$;

-- Pure virtual extensions of the three approved immutable editions. No rewrite or implicit price for future editions.
ALTER TABLE pricing.pilot_tariff_version
 ADD COLUMN local_first_vnd bigint GENERATED ALWAYS AS (CASE version
   WHEN 'ARGO-ROAD-ECO-1' THEN 15000 WHEN 'ARGO-ROAD-TARIFF-1' THEN 19000 WHEN 'ARGO-ROAD-EXPRESS-1' THEN 26000 END) VIRTUAL,
 ADD COLUMN local_step_vnd bigint GENERATED ALWAYS AS (CASE version
   WHEN 'ARGO-ROAD-ECO-1' THEN 2000 WHEN 'ARGO-ROAD-TARIFF-1' THEN 2500 WHEN 'ARGO-ROAD-EXPRESS-1' THEN 3500 END) VIRTUAL;

ALTER TABLE merchant.pilot_route
 DROP CONSTRAINT pilot_route_classification_check,
 DROP CONSTRAINT pilot_route_service_code_check,
 ADD CONSTRAINT pilot_route_classification_check CHECK (classification IN ('INTRA','INTER','LOCAL')),
 ADD CONSTRAINT pilot_route_service_code_check CHECK (
    (classification='LOCAL' AND dataset_version='ARGO-SIM-COVERAGE-1'
      AND (origin_code,destination_code) IN (('SIM-A1','SIM-A3'),('SIM-A3','SIM-A1'))
      AND service_code IN ('ROAD_STANDARD','ROAD_ECO','ROAD_EXPRESS'))
    OR (classification<>'LOCAL' AND 'SIM-A3' NOT IN (origin_code,destination_code)
      AND (service_code='ROAD_STANDARD' OR (service_code IN ('ROAD_ECO','ROAD_EXPRESS')
       AND dataset_version='ARGO-SIM-COVERAGE-1' AND classification='INTRA'
       AND (origin_code,destination_code) IN (('SIM-A1','SIM-A2'),('SIM-A2','SIM-A1'))))));
ALTER TABLE pricing.pilot_quote DROP CONSTRAINT pilot_quote_classification_check,
 ADD CONSTRAINT pilot_quote_classification_check CHECK (
  (classification IN ('INTRA','INTER') AND 'SIM-A3' NOT IN (origin_code,destination_code))
  OR (classification='LOCAL' AND coverage_version='ARGO-SIM-COVERAGE-1'
   AND origin_code='SIM-A1' AND destination_code='SIM-A3' AND drop_off_code IS NOT DISTINCT FROM 'SIM-DROP-A1'
   AND pickup_selection IS NULL AND cod_selection IS NULL));

INSERT INTO merchant.pilot_area VALUES
 ('ARGO-SIM-COVERAGE-1','SIM-A3','SIM-REGION-A','Chợ Mới · An Phú','SIM-DROP-A3',FALSE);
INSERT INTO merchant.pilot_route
 SELECT 'ARGO-SIM-COVERAGE-1',a,b,service,'LOCAL'
 FROM (VALUES ('SIM-A1','SIM-A3'),('SIM-A3','SIM-A1')) legs(a,b)
 CROSS JOIN (VALUES ('ROAD_STANDARD'),('ROAD_ECO'),('ROAD_EXPRESS')) services(service);

DO $patch$
DECLARE f text; old text;
BEGIN
 SELECT pg_get_functiondef('pricing.valid_pilot_quote_breakdown(jsonb,jsonb,bigint,text,text)'::regprocedure) INTO STRICT old;
 f:=replace(old,$old$IF region NOT IN ('INTRA','INTER')$old$,$new$IF region='LOCAL' THEN
   IF rule.local_first_vnd IS NULL OR rule.local_step_vnd IS NULL THEN RETURN FALSE; END IF;
   rule.intra_first_vnd:=rule.local_first_vnd;
   rule.intra_step_vnd:=rule.local_step_vnd;
   region:='INTRA';
 END IF;
 IF region NOT IN ('INTRA','INTER')$new$);
 IF f=old THEN RAISE EXCEPTION 'BREAKDOWN_GUARD_CHANGED'; END IF;
 EXECUTE f;
 SELECT pg_get_functiondef('pricing.require_service_booking()'::regprocedure) INTO STRICT old;
 f:=replace(old,$old$IF service='ROAD_STANDARD' THEN RETURN NULL; END IF;$old$,
   $new$IF service='ROAD_STANDARD' AND NEW.classification<>'LOCAL' THEN RETURN NULL; END IF;$new$);
 IF f=old THEN RAISE EXCEPTION 'SERVICE_GUARD_CHANGED'; END IF;
 old:=f;
 f:=replace(old,'OR ROW(NEW.coverage_version','OR NEW.classification<>''LOCAL'' AND ROW(NEW.coverage_version');
 IF f=old THEN RAISE EXCEPTION 'ROUTE_GUARD_CHANGED'; END IF;
 old:=f;
 f:=replace(old,$old$OR (NEW.owner_type='BUSINESS' AND NOT EXISTS ($old$,
   $new$OR (NEW.owner_type='BUSINESS' AND service<>'ROAD_STANDARD' AND NOT EXISTS ($new$);
 IF f=old THEN RAISE EXCEPTION 'SUPPLEMENT_GUARD_CHANGED'; END IF;
 EXECUTE f;
END $patch$;
