-- SERVICE-DB-1. Explicit disposable PG18 fixture only. No shared installation or activation.
DO $test$
BEGIN
 IF current_database() IS DISTINCT FROM '${isolatedRoadTestDatabase}'
    OR current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() = 'argopost_admin_uat_d3ff333adcef'
    OR NOT EXISTS (SELECT FROM platform.flyway_schema_history WHERE version='106' AND success)
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
 THEN RAISE EXCEPTION 'ISOLATED_ROAD_TEST_REQUIRED' USING ERRCODE='42501'; END IF;
END $test$;

ALTER TABLE merchant.pilot_route DROP CONSTRAINT pilot_route_service_code_check,
 ADD CONSTRAINT pilot_route_service_code_check CHECK (
  service_code='ROAD_STANDARD' OR (service_code IN ('ROAD_ECO','ROAD_EXPRESS')
    AND dataset_version='ARGO-SIM-COVERAGE-1' AND classification='INTRA'
    AND (origin_code,destination_code) IN (('SIM-A1','SIM-A2'),('SIM-A2','SIM-A1'))));
ALTER TABLE pricing.pilot_tariff_version DROP CONSTRAINT pilot_tariff_version_service_code_check,
 ADD CONSTRAINT pilot_tariff_version_service_code_check CHECK (service_code IN ('ROAD_STANDARD','ROAD_ECO','ROAD_EXPRESS')),
 ADD UNIQUE(version,service_code);

INSERT INTO merchant.pilot_route(dataset_version,origin_code,destination_code,service_code,classification)
 SELECT dataset_version,origin_code,destination_code,service,classification
 FROM merchant.pilot_route CROSS JOIN (VALUES ('ROAD_ECO'),('ROAD_EXPRESS')) services(service)
 WHERE dataset_version='ARGO-SIM-COVERAGE-1' AND service_code='ROAD_STANDARD'
 AND (origin_code,destination_code) IN (('SIM-A1','SIM-A2'),('SIM-A2','SIM-A1'));
INSERT INTO pricing.pilot_tariff_version(version,service_code,approval_ref,effective_from,
 intra_first_vnd,intra_step_vnd,inter_first_vnd,inter_step_vnd,step_grams,volumetric_divisor,max_parcels,
 max_actual_grams,max_dimension_mm,max_girth_mm,quote_ttl_seconds,tax_treatment)
 VALUES ('ARGO-ROAD-ECO-1','ROAD_ECO','SERVICE-DB-1',transaction_timestamp(),
         20000,2500,30000,4000,500,5000,5,20000,1000,2000,900,'SIMULATION_NOT_TAX_INVOICE'),
        ('ARGO-ROAD-EXPRESS-1','ROAD_EXPRESS','SERVICE-DB-1',transaction_timestamp(),
         33000,4000,50000,6500,500,5000,5,20000,1000,2000,900,'SIMULATION_NOT_TAX_INVOICE');

CREATE TABLE pricing.organization_contract_service (
 contract_id uuid NOT NULL, contract_version bigint NOT NULL, organization_id uuid NOT NULL,
 service_code text NOT NULL CHECK(service_code IN ('ROAD_ECO','ROAD_EXPRESS')),
 tariff_version text NOT NULL, effective_from timestamptz NOT NULL, effective_to timestamptz NOT NULL,
 CHECK(effective_from<effective_to), PRIMARY KEY(contract_id,contract_version,service_code),
 FOREIGN KEY(contract_id,contract_version,organization_id) REFERENCES pricing.organization_pilot_contract(id,version,organization_id),
 FOREIGN KEY(tariff_version,service_code) REFERENCES pricing.pilot_tariff_version(version,service_code)
);
CREATE TABLE dispatch.intake_measurement (
 acceptance_id uuid NOT NULL, shipment_id uuid NOT NULL, parcel_id uuid PRIMARY KEY, actor_id uuid NOT NULL,
 station_code text NOT NULL, scan_id uuid NOT NULL UNIQUE,
 weight_grams integer NOT NULL CHECK(weight_grams BETWEEN 1 AND 20000),
 length_mm integer NOT NULL CHECK(length_mm BETWEEN 1 AND 1000),
 width_mm integer NOT NULL CHECK(width_mm BETWEEN 1 AND 1000),
 height_mm integer NOT NULL CHECK(height_mm BETWEEN 1 AND 1000),
 CHECK(length_mm+2*(width_mm+height_mm)<=2000),
 FOREIGN KEY(acceptance_id,shipment_id,station_code,actor_id)
 REFERENCES dispatch.pilot_intake_acceptance(id,shipment_id,station_code,actor_id),
 FOREIGN KEY(scan_id,parcel_id,shipment_id,station_code,actor_id)
 REFERENCES dispatch.pilot_intake_scan(id,parcel_id,shipment_id,station_code,actor_id)
);
REVOKE ALL ON pricing.organization_contract_service,dispatch.intake_measurement FROM PUBLIC,"${runtimeRole}";
GRANT SELECT ON pricing.organization_contract_service TO "${runtimeRole}";
GRANT SELECT,INSERT ON dispatch.intake_measurement TO "${runtimeRole}";
CREATE TRIGGER fixed_contract_service BEFORE UPDATE OR DELETE ON pricing.organization_contract_service
 FOR EACH ROW EXECUTE FUNCTION merchant.reject_pilot_catalog_rewrite();
CREATE TRIGGER fixed_measurement BEFORE UPDATE OR DELETE ON dispatch.intake_measurement
 FOR EACH ROW EXECUTE FUNCTION merchant.reject_pilot_catalog_rewrite();

-- Preserve the original owners, exact signatures, search paths and grants.
-- Match V45/V56, inside this single transactional migration only.
DO $$ BEGIN
 IF has_schema_privilege('merchant_coverage_reader','merchant','CREATE')
    OR pg_has_role('${runtimeRole}','merchant_coverage_reader','MEMBER')
    OR current_user::regrole::oid<>(SELECT nspowner FROM pg_namespace WHERE nspname='merchant')
 THEN RAISE EXCEPTION 'ISOLATED_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
END $$;
GRANT CREATE ON SCHEMA merchant TO merchant_coverage_reader;
SET LOCAL ROLE merchant_coverage_reader;
DO $patch$
DECLARE f text; previous text;
BEGIN
 SELECT pg_get_functiondef('merchant.pilot_drop_off_bound(text,text,text,text)'::regprocedure) INTO STRICT previous;
 f:=replace(previous,$old$p_service='ROAD_STANDARD'$old$,$new$p_service IN ('ROAD_STANDARD','ROAD_ECO','ROAD_EXPRESS')$new$);
 IF f=previous THEN RAISE EXCEPTION 'DROP_OFF_GUARD_CHANGED'; END IF;
 EXECUTE f;
END $patch$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='merchant')); END $$;
REVOKE CREATE ON SCHEMA merchant FROM merchant_coverage_reader;

DO $patch$
DECLARE f text; previous text;
BEGIN
 SELECT pg_get_functiondef('orders.check_business_booking()'::regprocedure) INTO STRICT previous;
 f:=replace(previous,'AND c.tariff_version=q.tariff_version AND', $new$AND
    (c.tariff_version=q.tariff_version OR EXISTS (
       SELECT FROM pricing.organization_contract_service x
        WHERE (x.contract_id,x.contract_version,x.organization_id)=(c.id,c.version,c.organization_id)
          AND x.tariff_version=q.tariff_version AND x.effective_from<=q.created_at
          AND x.effective_to>clock_timestamp())) AND$new$);
 IF f=previous THEN RAISE EXCEPTION 'BUSINESS_TARIFF_GUARD_CHANGED'; END IF;
 previous:=f;
 f:=replace(previous,$old$r.service_code='ROAD_STANDARD'$old$,
   $new$r.service_code=(SELECT service_code FROM pricing.pilot_tariff_version WHERE version=q.tariff_version)$new$);
 IF f=previous THEN RAISE EXCEPTION 'BUSINESS_ROUTE_GUARD_CHANGED'; END IF;
 EXECUTE f;
END $patch$;

CREATE FUNCTION pricing.require_service_booking() RETURNS trigger LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE service text; coverage jsonb; stamp timestamptz;
BEGIN
 SELECT service_code INTO STRICT service FROM pricing.pilot_tariff_version WHERE version=NEW.tariff_version;
 IF service='ROAD_STANDARD' THEN RETURN NULL; END IF;
 PERFORM pg_advisory_xact_lock(730021,1);
 stamp:=clock_timestamp();
 IF NEW.pickup_selection IS NOT NULL OR NEW.cod_selection IS NOT NULL
    OR (NEW.owner_type='BUSINESS' AND EXISTS (
        SELECT FROM orders.organization_import_row ir WHERE ir.organization_id=NEW.organization_id
        AND ir.preparation_id=NEW.organization_preparation_id AND ir.state='CREATED'))
    OR ROW(NEW.coverage_version,NEW.origin_code,NEW.destination_code,NEW.drop_off_code,NEW.classification)
       IS DISTINCT FROM ROW('ARGO-SIM-COVERAGE-1'::varchar,'SIM-A1'::varchar,'SIM-A2'::varchar,'SIM-DROP-A1'::varchar,'INTRA'::varchar)
    OR NOT EXISTS (SELECT FROM pricing.pilot_tariff_version t WHERE t.version=NEW.tariff_version
        AND t.effective_from<=NEW.created_at AND (t.effective_to IS NULL OR NEW.created_at<t.effective_to))
    OR (NEW.owner_type='BUSINESS' AND NOT EXISTS (
        SELECT FROM pricing.organization_contract_service x JOIN pricing.organization_pilot_contract c
         ON (c.id,c.version,c.organization_id)=(x.contract_id,x.contract_version,x.organization_id)
        WHERE (x.contract_id,x.contract_version,x.organization_id)=(NEW.contract_id,NEW.contract_version,NEW.organization_id)
        AND x.tariff_version=NEW.tariff_version AND x.effective_from<=NEW.created_at AND x.effective_to>stamp
        AND c.state='ACTIVE' AND c.effective_from<=NEW.created_at AND (c.effective_to IS NULL OR c.effective_to>stamp)
        AND NOT EXISTS(SELECT FROM pricing.organization_pilot_contract n WHERE n.organization_id=c.organization_id AND n.version>c.version)))
 THEN RAISE EXCEPTION 'SERVICE_NOT_ELIGIBLE' USING ERRCODE='23514'; END IF;
 coverage:=merchant.public_network_coverage('TEST',NEW.origin_code,NEW.destination_code,service);
 IF coverage->>'available' IS DISTINCT FROM 'true' OR coverage->>'datasetVersion' IS DISTINCT FROM NEW.coverage_version
    OR coverage->>'serviceCode' IS DISTINCT FROM service
 THEN RAISE EXCEPTION 'SERVICE_NOT_PUBLISHED' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION pricing.require_service_booking() FROM PUBLIC,"${runtimeRole}";
CREATE CONSTRAINT TRIGGER require_service_booking AFTER INSERT OR UPDATE OF consumed_by ON pricing.pilot_quote
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION pricing.require_service_booking();

-- Acceptance and measurements are one operation. Never attach evidence to an older receipt.
CREATE FUNCTION dispatch.require_service_intake() RETURNS trigger LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE receipt dispatch.pilot_intake_acceptance; priced pricing.pilot_quote; card pricing.pilot_tariff_version;
BEGIN
 IF TG_TABLE_NAME='intake_measurement' THEN
  SELECT * INTO STRICT receipt FROM dispatch.pilot_intake_acceptance WHERE id=NEW.acceptance_id
   AND xmin=pg_current_xact_id()::xid;
 ELSE receipt:=NEW; END IF;
 SELECT q.* INTO STRICT priced FROM orders.pilot_shipment s JOIN pricing.pilot_quote q ON q.id=s.quote_id
 WHERE s.id=receipt.shipment_id AND q.consumed_by=s.id;
 SELECT * INTO STRICT card FROM pricing.pilot_tariff_version WHERE version=priced.tariff_version;
 IF card.service_code='ROAD_STANDARD' THEN
  IF TG_TABLE_NAME='intake_measurement' THEN RAISE EXCEPTION 'MEASUREMENT_NOT_APPLICABLE' USING ERRCODE='23514'; END IF;
  RETURN NULL;
 END IF;
 IF receipt.environment<>'TEST' OR receipt.station_code IS DISTINCT FROM priced.drop_off_code
    OR (receipt.occurred_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::time<time '08:00'
    OR (receipt.occurred_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::time>=time '18:00'
    OR jsonb_array_length(priced.fee_lines)<>receipt.parcel_count
    OR (SELECT count(*) FROM dispatch.intake_measurement m
        JOIN dispatch.pilot_custody c USING (acceptance_id,parcel_id,scan_id)
        JOIN orders.pilot_parcel p ON (p.id,p.shipment_id)=(m.parcel_id,m.shipment_id)
        WHERE m.acceptance_id=receipt.id AND
          (priced.fee_lines->(p.parcel_number-1)->>'parcelNumber')::int=p.parcel_number AND
          (priced.fee_lines->(p.parcel_number-1)->>'chargeableGrams')::bigint=card.step_grams*greatest(
             (m.weight_grams+card.step_grams-1)/card.step_grams,
             ceil(m.length_mm::numeric*m.width_mm*m.height_mm/(card.volumetric_divisor*card.step_grams))))<>receipt.parcel_count
 THEN RAISE EXCEPTION 'INTAKE_MEASUREMENT_MISMATCH' USING ERRCODE='23514'; END IF;
 PERFORM pg_advisory_xact_lock(730021,1);
 IF merchant.public_network_coverage('TEST',priced.origin_code,priced.destination_code,card.service_code)->>'available'
       IS DISTINCT FROM 'true' THEN RAISE EXCEPTION 'SERVICE_NOT_PUBLISHED' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.require_service_intake() FROM PUBLIC,"${runtimeRole}";
CREATE CONSTRAINT TRIGGER require_service_intake AFTER INSERT ON dispatch.pilot_intake_acceptance
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.require_service_intake();
CREATE CONSTRAINT TRIGGER bind_service_intake AFTER INSERT ON dispatch.intake_measurement
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.require_service_intake();
