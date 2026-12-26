-- TEST only. A Pickup intake and a Release/Handback pair are not line-haul legs.
-- Keep the original held set, auth, cursor, routing proof and commit re-read.
DO $mixed$
DECLARE
 fn regprocedure:='dispatch.destination_delivery_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure;
 definition text; frozen jsonb;
BEGIN
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR current_user::regrole::oid IS DISTINCT FROM (SELECT nspowner FROM pg_namespace WHERE nspname='dispatch')
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
    OR NOT EXISTS(SELECT FROM platform.flyway_schema_history WHERE version='105' AND success)
    OR EXISTS(SELECT FROM platform.flyway_schema_history WHERE success AND version::numeric>105)
 THEN RAISE EXCEPTION 'MIXED_DELIVERY_EXACT_TEST105_REQUIRED' USING ERRCODE='42501'; END IF;
 SELECT replace(pg_get_functiondef(oid),E'\r',''),jsonb_build_array(proowner,prosecdef,proconfig,proacl)
 INTO STRICT definition,frozen FROM pg_proc WHERE oid=fn AND proowner=current_user::regrole
   AND prosecdef AND prorettype='jsonb'::regtype AND proconfig=ARRAY['search_path=pg_catalog']
   AND md5(replace(prosrc,E'\r',''))='c98bcac73dc8bef2fb6fd22b645d071c'
   AND has_function_privilege('${runtimeRole}',oid,'EXECUTE');

 definition:=replace(definition,'cases JSONB;', 'cases JSONB; local_receipt UUID; returned RECORD;');
 definition:=replace(definition,'IF c.custody_version%2<>1 THEN', $pickup$
  local_receipt:=NULL;
  IF p_environment='TEST' AND c.custody_version=2 AND c.pickup_proof_id IS NOT NULL THEN
   SELECT m.id INTO STRICT local_receipt FROM dispatch.custody_movement m
   JOIN dispatch.custody_movement_item i ON i.movement_id=m.id AND i.parcel_id=c.parcel_id
   JOIN dispatch.pickup_receiving_receipt pr ON pr.id=m.pickup_receipt_id AND pr.movement_id=m.id
   JOIN dispatch.pickup_receiving_item pi ON pi.receipt_id=pr.id AND pi.parcel_id=i.parcel_id
   WHERE m.id=c.current_movement_id AND m.movement_kind='PICKUP_STATION_RECEIVING'
    AND m.environment=p_environment AND pr.environment=m.environment AND pr.courier_id=m.driver_id
    AND pr.proof_id=c.pickup_proof_id AND pr.station_code=site.code AND c.station_code=site.code
    AND i.shipment_id=c.shipment_id AND i.previous_version=1 AND i.current_version=2;
  ELSIF c.custody_version%2<>1 THEN$pickup$);
 definition:=replace(definition,'expected_version:=2;', 'expected_version:=CASE WHEN local_receipt IS NULL THEN 2 ELSE 3 END;');
 definition:=replace(definition,'expected_version:=expected_version+1;', $handback$
   expected_version:=expected_version+1;
   -- Only consume a complete adjacent delivery round trip after a verified inbound leg.
   IF p_environment='TEST' AND receiving IS NOT NULL AND local_receipt IS NULL
      AND expected_version+1<=c.custody_version THEN
    SELECT h.id,h.movement_id,rel.id AS release_id,station.code INTO returned
    FROM dispatch.custody_movement_item ri0
    JOIN dispatch.custody_movement rel ON rel.id=ri0.movement_id AND rel.movement_kind='STATION_DELIVERY_RELEASE'
     AND rel.environment=p_environment AND rel.origin_site_id=chain.destination_site_id
    JOIN dispatch.station_handback_item hi ON hi.parcel_id=ri0.parcel_id AND hi.previous_version=ri0.current_version
     AND hi.current_version=hi.previous_version+1
    JOIN dispatch.station_handback_receipt h ON h.id=hi.receipt_id AND h.request_id=hi.request_id
     AND h.movement_id=hi.movement_id AND h.shipment_id=ri0.shipment_id AND h.courier_id=rel.driver_id
    JOIN dispatch.carrier_site station ON station.id=h.site_id AND station.type='STATION'
    JOIN dispatch.custody_movement back ON back.id=h.movement_id AND back.movement_kind='STATION_HANDBACK'
     AND back.driver_id=h.courier_id AND back.environment=p_environment
    JOIN dispatch.custody_movement_item bi ON bi.movement_id=back.id AND bi.parcel_id=hi.parcel_id
     AND bi.shipment_id=h.shipment_id AND bi.previous_version=hi.previous_version AND bi.current_version=hi.current_version
    WHERE ri0.parcel_id=c.parcel_id AND ri0.shipment_id=c.shipment_id
     AND ri0.previous_version=expected_version-1 AND ri0.current_version=expected_version;
    IF FOUND THEN
     local_receipt:=returned.movement_id;current_code:=returned.code;expected_version:=expected_version+2;
     revision:=sha256(revision||sha256(convert_to(jsonb_build_array('HANDBACK',returned.release_id,
       returned.id,local_receipt)::TEXT,'UTF8')));
     receiving:=NULL;
    END IF;
   END IF;$handback$);
 definition:=replace(definition,
  $old$OR(c.custody_version>1 AND(receiving IS NULL OR(receiving->>'movementId')::UUID IS DISTINCT FROM c.current_movement_id))$old$,
  $new$OR(c.custody_version>1 AND (c.current_movement_id IS NULL OR
   coalesce((receiving->>'movementId')::UUID,local_receipt) IS DISTINCT FROM c.current_movement_id))$new$);
 definition:=replace(definition,$old$'receiving',receiving,'completedLegs',(c.custody_version-1)/2,$old$,
   $new$'receiving',CASE WHEN local_receipt IS NULL THEN receiving END,
   'completedLegs',(c.custody_version-1)/2-CASE WHEN local_receipt IS NOT NULL AND c.custody_version>2 THEN 1 ELSE 0 END,$new$);
 EXECUTE definition;
 IF frozen IS DISTINCT FROM(SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl) FROM pg_proc WHERE oid=fn)
 THEN RAISE EXCEPTION 'MIXED_DELIVERY_AUTHORITY_CHANGED' USING ERRCODE='42501'; END IF;
END $mixed$;
