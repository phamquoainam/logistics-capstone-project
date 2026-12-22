-- C-T14, isolated TEST only. Dispatch authorizes the planner and locks the current
-- physical facts and the published V68 leg. No runtime entry point or movement here.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='orders';
    IF current_database() !~ '^(task_c_[a-f0-9]{32}|argopost_admin_uat_[a-f0-9]{12})$'
       OR writer IS DISTINCT FROM (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR to_regprocedure('orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)') IS NULL
    THEN RAISE EXCEPTION 'RETURN_LEG_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

CREATE FUNCTION orders.require_current_return_leg(
    p_action uuid, p_revision bigint, p_shipment uuid, p_planner uuid, p_expected jsonb, p_route jsonb
) RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $leg$
DECLARE
    tx xid;
    approved boolean;
BEGIN
    IF num_nulls(p_action,p_revision,p_shipment,p_planner,p_expected,p_route)<>0 OR p_revision<>2
       OR jsonb_typeof(p_route) IS DISTINCT FROM 'object'
       OR jsonb_typeof(p_expected) IS DISTINCT FROM 'array' THEN RETURN FALSE; END IF;
    IF jsonb_array_length(p_expected)<>2 OR
       (SELECT array_agg(k ORDER BY k COLLATE "C") FROM jsonb_object_keys(p_route) k) IS DISTINCT FROM ARRAY[
          'datasetVersion','destinationAreaCode','destinationCode','destinationSiteId','destinationSiteVersion',
          'effectiveFrom','effectiveTo','linkId','linkVersion','originAreaCode','originSiteId','originSiteVersion',
          'serviceCode']::text[]
       OR EXISTS (SELECT FROM jsonb_each(p_route) f WHERE
            CASE WHEN f.key IN ('linkVersion','originSiteVersion','destinationSiteVersion')
                 THEN jsonb_typeof(f.value)<>'number' OR f.value::text !~ '^[1-9][0-9]{0,18}$'
                 WHEN f.key='effectiveTo' AND f.value='null'::jsonb THEN false
                 ELSE jsonb_typeof(f.value)<>'string' OR btrim(p_route->>f.key)='' END)
       OR (p_route->>'linkId') !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
       OR p_route->>'linkId'='00000000-0000-0000-0000-000000000000'
       OR p_route->>'originSiteId'=p_route->>'destinationSiteId'
       THEN RETURN FALSE; END IF;
    approved:=orders.require_current_return_routing(p_planner,p_action,p_revision,p_shipment,p_expected);
    tx:=pg_current_xact_id()::xid;
    -- Compare the historical tariff and immutable booking, never today's price or
    -- the outbound link reversed in memory. The reverse link starts at the handback site.
    RETURN approved IS TRUE AND EXISTS (
        SELECT FROM orders.shipment_action_revision a
        JOIN orders.pilot_shipment s ON s.id=a.shipment_id AND s.owner_type='BUSINESS'
          AND s.booking_state='CONFIRMED' AND s.organization_preparation_id=a.source_ref
          AND s.organization_preparation_version=a.source_version
        JOIN orders.organization_booking_receipt b ON b.target_id=s.id AND b.operation_key=a.current_booking_ref
          AND b.organization_id=s.organization_id AND b.facility_id=s.facility_id
          AND b.preparation_id=s.organization_preparation_id AND b.quote_id=s.quote_id
        JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.organization_id=s.organization_id
          AND q.owner_type='BUSINESS' AND q.consumed_by=s.id AND q.drop_off_code IS NOT NULL
          AND to_jsonb(q)->>'cod_selection' IS NULL AND to_jsonb(q)->>'pickup_selection' IS NULL
        JOIN pricing.pilot_tariff_version t ON t.version=q.tariff_version
        WHERE a.action_id=p_action AND a.revision=p_revision AND a.shipment_id=p_shipment
          AND a.kind='RETURN' AND a.decision='APPROVED' AND a.origin_kind='DROP_OFF'
          AND tx NOT IN (a.xmin,s.xmin,b.xmin,q.xmin,t.xmin)
          AND s.quote_snapshot @> jsonb_build_object('id',s.quote_id,'consumedBy',s.id,
              'organizationId',s.organization_id,'facilityId',s.facility_id,
              'preparationId',s.organization_preparation_id,'preparationVersion',s.organization_preparation_version,
              'tariffVersion',q.tariff_version)
          AND s.quote_snapshot->'route'=jsonb_build_object('datasetVersion',q.coverage_version,
              'originCode',q.origin_code,'destinationCode',q.destination_code,
              'classification',q.classification,'dropOffCode',q.drop_off_code)
          AND p_route->>'serviceCode'=t.service_code AND p_route->>'datasetVersion'=q.coverage_version
          AND p_route->>'originAreaCode'=q.destination_code AND p_route->>'destinationAreaCode'=q.origin_code
          AND p_route->>'destinationCode'=q.drop_off_code
          AND p_route->>'destinationSiteId'=a.origin_ref::text
          AND p_route->>'destinationSiteVersion'=a.origin_version::text
          AND (SELECT count(*) FROM orders.pilot_parcel WHERE shipment_id=p_shipment)=2
          AND (SELECT count(*) FROM jsonb_array_elements(p_expected) item
               JOIN orders.handback_request h ON h.id::text=item->>'designationId'
                 AND h.revision::text=item->>'designationVersion' AND h.shipment_id=p_shipment
               WHERE h.station_id::text=p_route->>'originSiteId'
                 AND h.station_version::text=p_route->>'originSiteVersion')=2
    );
END $leg$;
REVOKE ALL ON FUNCTION orders.require_current_return_leg(uuid,bigint,uuid,uuid,jsonb,jsonb)
    FROM PUBLIC,"${runtimeRole}";
RESET ROLE;
