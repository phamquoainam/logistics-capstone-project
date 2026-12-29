-- V121. Read only on a disposable road database, after admission by the owning workflow.
DO $binding$
DECLARE writer name;
BEGIN
 SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
 IF current_database() IS DISTINCT FROM '${isolatedRoadTestDatabase}'
    OR current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database()='argopost_admin_uat_d3ff333adcef' OR current_user IS DISTINCT FROM writer
    OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin AND NOT rolsuper
                   AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
    OR pg_has_role('${runtimeRole}',writer,'MEMBER')
    OR NOT EXISTS (SELECT FROM platform.flyway_schema_history WHERE version='120' AND success)
 THEN RAISE EXCEPTION 'ISOLATED_ROAD_TEST_REQUIRED' USING ERRCODE='42501'; END IF;
END $binding$;

CREATE FUNCTION dispatch.shipment_movements(p_shipments uuid[])
RETURNS TABLE(shipment_id uuid,parcel_id uuid,movement_kind text,occurred_at timestamptz,
              site_id uuid,site_code text,manifest_id uuid,courier_id uuid)
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path=pg_catalog AS $read$
BEGIN
 IF current_database() IS DISTINCT FROM '${isolatedRoadTestDatabase}'
    OR p_shipments IS NULL OR cardinality(p_shipments) NOT BETWEEN 1 AND 100
    OR array_ndims(p_shipments)<>1 OR array_position(p_shipments,NULL) IS NOT NULL
    OR '00000000-0000-0000-0000-000000000000'::uuid=ANY(p_shipments)
 THEN RAISE EXCEPTION 'SHIPMENT_SCOPE_REQUIRED' USING ERRCODE='22023'; END IF;
 RETURN QUERY
 SELECT i.shipment_id,i.parcel_id,e.kind,e.stamp,s.id,s.code::text,
        t.manifest_id,m.driver_id
 FROM dispatch.custody_movement_item i
 JOIN dispatch.custody_movement m ON m.id=i.movement_id AND m.environment='TEST'
 LEFT JOIN dispatch.linehaul_trip t ON t.id=m.trip_id
 CROSS JOIN LATERAL (
    SELECT m.movement_kind::text AS kind,m.occurred_at AS stamp
    UNION ALL SELECT o.event_type,o.occurred_at FROM dispatch.linehaul_shipment_occurrence o
     WHERE m.movement_kind='OUTBOUND_HANDOVER' AND o.event_type='DEPARTED' AND o.environment='TEST'
       AND o.trip_id=m.trip_id AND o.movement_id=m.id AND o.shipment_id=i.shipment_id AND i.parcel_id=ANY(o.parcel_ids)
 ) e
 LEFT JOIN dispatch.linehaul_receiving_receipt r ON r.movement_id=m.id
 LEFT JOIN dispatch.pickup_receiving_receipt p ON p.movement_id=m.id AND p.shipment_id=i.shipment_id
 LEFT JOIN dispatch.station_handback_receipt h ON h.movement_id=m.id AND h.shipment_id=i.shipment_id
 LEFT JOIN dispatch.return_handover_receipt f ON f.movement_id=m.id AND f.shipment_id=i.shipment_id
 JOIN dispatch.carrier_site s ON s.id=CASE m.movement_kind
    WHEN 'DESTINATION_RECEIVING' THEN r.site_id
    WHEN 'PICKUP_STATION_RECEIVING' THEN p.site_id
    WHEN 'STATION_HANDBACK' THEN h.site_id
    WHEN 'RETURN_TO_SENDER' THEN f.site_id
    ELSE m.origin_site_id END
 WHERE i.shipment_id=ANY(p_shipments)
 ORDER BY i.shipment_id,i.parcel_id,i.current_version,e.stamp;
END $read$;
REVOKE ALL ON FUNCTION dispatch.shipment_movements(uuid[]) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.shipment_movements(uuid[]) TO "${runtimeRole}";
