-- a71542d5: preserve immutable booked DropOff while validating a separately published reverse leg.
-- The physical consistency helper grants no authority. Closed commands and the deferred Return
-- receipt guard still require the exact current actor, plan, duty and complete two-Parcel proof.
DO $return_facts$
DECLARE
 definition text;
 frozen jsonb;
 fn regprocedure := 'dispatch.station_require_sort_facts(uuid,text,jsonb)'::regprocedure;
 anchor text := 'AND l.drop_off_code=p_facts->>''dropOffCode''';
BEGIN
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR current_user::regrole::oid IS DISTINCT FROM (SELECT nspowner FROM pg_namespace WHERE nspname='dispatch')
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
    OR NOT EXISTS(SELECT FROM platform.flyway_schema_history WHERE version='104' AND success)
    OR EXISTS(SELECT FROM platform.flyway_schema_history WHERE success AND version::numeric>104)
 THEN RAISE EXCEPTION 'RETURN_FACTS_EXACT_TEST104_REQUIRED' USING ERRCODE='42501'; END IF;
 SELECT pg_get_functiondef(oid),jsonb_build_array(proowner,prosecdef,proconfig,proacl)
 INTO STRICT definition,frozen FROM pg_proc WHERE oid=fn AND proowner=current_user::regrole
   AND NOT prosecdef AND prorettype='void'::regtype AND proconfig=ARRAY['search_path=pg_catalog']
   AND md5(replace(prosrc,E'\r',''))='83dc57e8f1ef0d9c63499a0596225fa1'
   AND NOT has_function_privilege('${runtimeRole}',oid,'EXECUTE');
 IF cardinality(string_to_array(definition,anchor))<>2
 THEN RAISE EXCEPTION 'RETURN_FACTS_FROZEN_BASELINE_REQUIRED' USING ERRCODE='23514'; END IF;
 EXECUTE replace(definition,anchor,$physical$
    AND (l.drop_off_code=p_facts->>'dropOffCode' OR (
      p_environment='TEST' AND os.type='STATION' AND ds.type='STATION'
      AND l.drop_off_code=os.code AND l.area_code=o.area_code
      AND l.dataset_version=p_facts->>'bookingDatasetVersion'
      AND ds.code=p_facts->>'dropOffCode' AND EXISTS(
        SELECT FROM dispatch.pilot_custody held
        JOIN dispatch.station_handback_receipt h ON h.movement_id=held.current_movement_id
          AND h.site_id=p_site AND h.site_version=o.version AND h.shipment_id=held.shipment_id
        JOIN dispatch.station_handback_item hi ON hi.receipt_id=h.id AND hi.parcel_id=held.parcel_id
          AND hi.current_version=held.custody_version
        JOIN orders.shipment_action_item i ON i.handback_receipt_ref=h.id
          AND i.parcel_id=held.parcel_id AND i.shipment_id=held.shipment_id
        JOIN orders.shipment_action_revision a ON a.revision_id=i.revision_id AND a.shipment_id=i.shipment_id
          AND a.kind='RETURN' AND a.revision=2 AND a.decision='APPROVED'
          AND a.origin_kind='DROP_OFF' AND a.origin_ref=ds.id AND a.origin_version=d.version
        JOIN dispatch.return_planning_assignment duty ON duty.action_id=a.action_id AND duty.action_revision=a.revision
          AND duty.station_id=p_site AND duty.actor_id<>a.actor_id AND duty.revoked_at IS NULL
          AND duty.valid_from<=clock_timestamp() AND duty.valid_until>clock_timestamp()
        WHERE held.parcel_id=(p_facts->>'parcelId')::uuid AND held.shipment_id=(p_facts->>'shipmentId')::uuid
          AND held.current_holder_kind='SITE' AND held.current_site_code=os.code
          AND NOT EXISTS(SELECT FROM orders.shipment_action_revision n WHERE n.action_id=a.action_id AND n.revision>a.revision)
          AND pg_current_xact_id()::xid NOT IN(h.xmin,hi.xmin,i.xmin,a.xmin,duty.xmin)
      )))
 $physical$);
 IF frozen IS DISTINCT FROM(SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl) FROM pg_proc WHERE oid=fn)
 THEN RAISE EXCEPTION 'RETURN_FACTS_AUTHORITY_CHANGED' USING ERRCODE='42501'; END IF;
END $return_facts$;
