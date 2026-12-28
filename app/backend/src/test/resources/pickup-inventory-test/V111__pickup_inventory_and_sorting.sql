-- BL-405. The V90 collection has its own receipt, item set and physical movement.
-- Never synthesize a counter acceptance or expose the private proof to the application.
DO $pickup$
DECLARE
 fn regprocedure;
 original text;
 changed text;
 security jsonb;
 anchor text;
 replacement text;
 expected int;
 -- Same initial Station evidence on every leg, separate from the current holder.
 -- All four owning functions already verify the current Site before returning a result.
 evidence text := $evidence$LATERAL (
   SELECT counter.site_id,counter.shipment_id,counter.environment,counter.provenance
   FROM dispatch.pilot_intake_acceptance counter
   WHERE counter.id=held.acceptance_id AND counter.shipment_id=held.shipment_id
   UNION ALL
   SELECT pr.site_id,pr.shipment_id,pr.environment,sv.provenance
   FROM dispatch.pickup_receiving_receipt pr
   JOIN dispatch.pickup_receiving_item pi ON pi.receipt_id=pr.id AND pi.parcel_id=held.parcel_id
   JOIN dispatch.custody_movement pickup_movement ON pickup_movement.id=pr.movement_id AND pickup_movement.pickup_receipt_id=pr.id
   JOIN dispatch.carrier_site_version sv ON sv.site_id=pr.site_id AND sv.version=pr.site_version
   WHERE p_environment='TEST' AND pr.environment=p_environment AND sv.environment=p_environment
     AND sv.provenance='SIMULATION' AND pr.station_code=held.station_code
     AND pr.proof_id=held.pickup_proof_id AND pr.shipment_id=held.shipment_id
     AND held.acceptance_id IS NULL AND held.scan_id IS NULL AND held.custody_version>=2
     AND pickup_movement.movement_kind='PICKUP_STATION_RECEIVING' AND pickup_movement.driver_id=pr.courier_id
     AND pickup_movement.environment=p_environment AND pickup_movement.occurred_at=pr.occurred_at
     AND (held.custody_version>2 OR held.current_movement_id=pickup_movement.id)
 )$evidence$;
BEGIN
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR '${isolatedRestore}' IS DISTINCT FROM 'true'
    OR current_user::regrole::oid IS DISTINCT FROM (SELECT nspowner FROM pg_namespace WHERE nspname='dispatch')
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
    OR coalesce((SELECT max(version::numeric) FROM platform.flyway_schema_history WHERE success),0) NOT IN (109,110)
 THEN RAISE EXCEPTION 'ISOLATED_PICKUP_INVENTORY_REQUIRED' USING ERRCODE='42501'; END IF;

 FOREACH fn IN ARRAY ARRAY[
   'dispatch.station_require_sort_facts(uuid,text,jsonb)'::regprocedure,
   'dispatch.station_sort_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure,
   'dispatch.station_manifest_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure,
   'dispatch.linehaul_source(uuid,uuid,bigint,uuid,text,boolean)'::regprocedure]
 LOOP
   SELECT replace(pg_get_functiondef(oid),E'\r',''),jsonb_build_array(proowner,prosecdef,proconfig,proacl)
   INTO STRICT original,security FROM pg_proc WHERE oid=fn AND proowner=current_user::regrole
     AND proconfig=ARRAY['search_path=pg_catalog'];
   expected:=1;
   IF fn='dispatch.station_manifest_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure THEN
     anchor:='dispatch.pilot_intake_acceptance intake ON intake.id=held.acceptance_id AND intake.shipment_id=held.shipment_id';
     replacement:=evidence||' intake ON TRUE';
     expected:=2; -- count and keyset page
   ELSIF fn='dispatch.linehaul_source(uuid,uuid,bigint,uuid,text,boolean)'::regprocedure THEN
     anchor:='dispatch.pilot_intake_acceptance ia ON ia.id=c.acceptance_id';
     replacement:=replace(evidence,'held.','c.')||' ia ON TRUE';
   ELSE
     anchor:='dispatch.pilot_intake_acceptance a ON a.id=c.acceptance_id';
     replacement:=replace(evidence,'held.','c.')||' a ON TRUE';
     IF fn='dispatch.station_require_sort_facts(uuid,text,jsonb)'::regprocedure THEN
       replacement:=replacement||$origin$ AND (c.pickup_proof_id IS NULL OR c.station_code=p_facts->>'dropOffCode')$origin$;
     END IF;
   END IF;
   IF cardinality(string_to_array(original,anchor))<>expected+1
   THEN RAISE EXCEPTION 'PICKUP_INVENTORY_BASELINE_MISMATCH %',fn; END IF;
   changed:=replace(original,anchor,replacement);
   IF fn='dispatch.linehaul_source(uuid,uuid,bigint,uuid,text,boolean)'::regprocedure THEN
     -- Missing initial evidence on the LEFT JOIN must fail, including SQL NULL.
     anchor:='ia.environment<>p_environment OR ia.provenance<>''SIMULATION''';
     IF cardinality(string_to_array(changed,anchor))<>2 THEN RAISE EXCEPTION 'PICKUP_LINEHAUL_GUARD_CHANGED'; END IF;
     changed:=replace(changed,anchor,'ia.environment IS DISTINCT FROM p_environment OR ia.provenance IS DISTINCT FROM ''SIMULATION''');
   END IF;
   EXECUTE changed;
   IF security IS DISTINCT FROM (SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl) FROM pg_proc WHERE oid=fn)
   THEN RAISE EXCEPTION 'PICKUP_INVENTORY_AUTHORITY_CHANGED' USING ERRCODE='42501'; END IF;
 END LOOP;
END $pickup$;
