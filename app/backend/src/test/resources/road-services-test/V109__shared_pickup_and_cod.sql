-- SERVICE-PICKUP-COD-TEST-3. Only a disposable V108 fixture.
DO $patch$
DECLARE old text; f text;
BEGIN
 IF current_database() IS DISTINCT FROM '${isolatedRoadTestDatabase}'
 OR current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
 OR current_database()='argopost_admin_uat_d3ff333adcef'
 OR NOT EXISTS (SELECT FROM platform.flyway_schema_history WHERE version='108' AND success)
 THEN RAISE EXCEPTION 'ISOLATED_ROAD_TEST_REQUIRED' USING ERRCODE='42501'; END IF;

 SELECT pg_get_functiondef('pricing.require_service_booking()'::regprocedure) INTO STRICT old;
 f:=replace(old,'IF NEW.pickup_selection IS NOT NULL OR NEW.cod_selection IS NOT NULL',
    $sql$IF (NEW.pickup_selection IS NOT NULL AND NEW.cod_selection IS NOT NULL)
    OR (NEW.cod_selection IS NOT NULL AND NEW.owner_type IS DISTINCT FROM 'BUSINESS')$sql$);
 IF f=old THEN RAISE EXCEPTION 'METHOD_GUARD_CHANGED'; END IF;
 old:=f;
 f:=replace(old,$sql$'SIM-A2'::varchar,'SIM-DROP-A1'::varchar,'INTRA'::varchar$sql$,
    $sql$'SIM-A2'::varchar,CASE WHEN NEW.pickup_selection IS NULL THEN 'SIM-DROP-A1'::varchar END,'INTRA'::varchar$sql$);
 IF f=old THEN RAISE EXCEPTION 'ROUTE_GUARD_CHANGED'; END IF;
 EXECUTE f;

 SELECT pg_get_functiondef('pricing.guard_pickup_selection()'::regprocedure) INTO STRICT old;
 f:=replace(old,$sql$slot.service_code <> 'ROAD_STANDARD'$sql$,
   $sql$slot.service_code IS DISTINCT FROM (SELECT service_code FROM pricing.pilot_tariff_version WHERE version=NEW.tariff_version)
      OR (slot.service_code <> 'ROAD_STANDARD' AND (slot.environment<>'TEST'
          OR slot.service_code NOT IN ('ROAD_ECO','ROAD_EXPRESS') OR slot.capacity<>10
          OR NEW.origin_code<>'SIM-A1' OR NEW.destination_code<>'SIM-A2'))$sql$);
 IF f=old THEN RAISE EXCEPTION 'SLOT_GUARD_CHANGED'; END IF;
 EXECUTE f;

 -- Retain the original slot lock. Serialize the physical window before the count,
 -- including competing admissions for other services at the same counter.
 SELECT pg_get_functiondef('orders.guard_pickup_revision()'::regprocedure) INTO STRICT old;
 f:=replace(old,'observed := clock_timestamp();',
    $sql$PERFORM pg_advisory_xact_lock(hashtextextended('pickup-window:'||slot.station_id::text||':'||
          slot.area_code||':'||extract(epoch FROM slot.starts_at)::text||':'||extract(epoch FROM slot.ends_at)::text,0));
        observed := clock_timestamp();$sql$);
 IF f=old THEN RAISE EXCEPTION 'ADMISSION_GUARD_CHANGED'; END IF;
 old:=f;
 f:=replace(old,'FROM orders.pickup_request_revision r WHERE r.slot_id=NEW.slot_id',
   $sql$FROM orders.pickup_request_revision r
               JOIN merchant.pickup_slot_revision s ON (s.slot_id,s.revision)=(r.slot_id,r.slot_version)
               WHERE (s.station_id,s.area_code,s.starts_at,s.ends_at)=(slot.station_id,slot.area_code,slot.starts_at,slot.ends_at)$sql$);
 IF f=old THEN RAISE EXCEPTION 'CAPACITY_GUARD_CHANGED'; END IF;
 EXECUTE f;
END $patch$;
