-- a71542d5 / existing C-T14 SOURCE/TEST inputs, forward composition after101.
-- No Main location, target activation, data seed, new runtime ABI or IAM grant.
DO $binding$
BEGIN
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR current_user::regrole::oid IS DISTINCT FROM (SELECT nspowner FROM pg_namespace WHERE nspname='dispatch')
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
    OR NOT EXISTS(SELECT FROM platform.flyway_schema_history WHERE version='101' AND success)
    OR EXISTS(SELECT FROM platform.flyway_schema_history WHERE success AND version::numeric>101)
 THEN RAISE EXCEPTION 'RETURN_REVERSE_EXACT_TEST101_REQUIRED' USING ERRCODE='42501'; END IF;
END $binding$;

-- Existing reviewed input: handback-migration/V95_18__return_planning_check.sql
-- Original SHA256: 3e497579b6646258878d7c6e2a089105043796a3c65d3bb31f6ea264c6d54991
-- TEST only. The existing Handback entry point keeps its owner and Runtime ACL.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT EXISTS (SELECT FROM pg_proc f JOIN pg_roles r ON r.oid=f.proowner
            WHERE r.rolname=writer AND NOT f.prosecdef AND f.prorettype='boolean'::regtype
            AND f.oid=to_regprocedure('orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)'))
       OR has_function_privilege('${runtimeRole}','orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)','EXECUTE')
       OR NOT has_function_privilege('${runtimeRole}','dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)','EXECUTE')
       OR NOT EXISTS (SELECT FROM pg_proc f JOIN pg_roles r ON r.oid=f.proowner
            WHERE r.rolname=writer AND f.prosecdef
            AND f.oid=to_regprocedure('dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)'))
    THEN RAISE EXCEPTION 'T14_PLANNING_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Only the fixture owner assigns duties. No grants or assignments are seeded.
CREATE TABLE dispatch.return_planning_assignment (
    actor_id uuid NOT NULL REFERENCES identity.user_account(id),
    station_id uuid NOT NULL REFERENCES dispatch.carrier_site(id),
    action_id uuid NOT NULL CHECK(action_id <> '00000000-0000-0000-0000-000000000000'),
    action_revision bigint NOT NULL CHECK(action_revision=2),
    valid_from timestamptz NOT NULL CHECK(isfinite(valid_from)),
    valid_until timestamptz NOT NULL CHECK(isfinite(valid_until) AND valid_from < valid_until),
    revoked_at timestamptz CHECK(isfinite(revoked_at)),
    PRIMARY KEY (actor_id,station_id,action_id,action_revision)
);
REVOKE ALL ON dispatch.return_planning_assignment FROM PUBLIC,"${runtimeRole}";


CREATE OR REPLACE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    selected_action uuid;
    action_revision bigint;
    shipment uuid;
    expected jsonb;
    parcel uuid;
    stamp timestamptz;
    proof jsonb;
    planning boolean := p_mode IS NOT DISTINCT FROM 'T14_PLAN';
    duty_end timestamptz;
    grants_end timestamptz;
BEGIN
    IF NOT planning AND p_mode IS DISTINCT FROM 'T14_CURRENT' THEN
        RETURN dispatch.handback_before_current_return(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    IF current_setting('transaction_isolation')<>'read committed'
       OR p_environment IS DISTINCT FROM 'TEST' OR p_site IS NULL
       OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
       OR jsonb_typeof(p_input->'expected') IS DISTINCT FROM 'array'
       OR jsonb_array_length(p_input->'expected')=0
    THEN RAISE EXCEPTION 'RETURN_SELECTION_REQUIRED' USING ERRCODE='42501'; END IF;
    selected_action:=(p_input->>'actionId')::uuid;
    action_revision:=(p_input->>'revision')::bigint;
    shipment:=(p_input->>'shipmentId')::uuid;
    expected:=p_input->'expected';
    IF p_input IS DISTINCT FROM jsonb_build_object('actionId',selected_action,'revision',action_revision,
            'shipmentId',shipment,'expected',expected)
    THEN RAISE EXCEPTION 'RETURN_SELECTION_REQUIRED' USING ERRCODE='42501'; END IF;
    IF planning THEN
        IF action_revision IS DISTINCT FROM 2
           OR identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_PLANNER_REQUIRED' USING ERRCODE='42501'; END IF;

        SELECT d.valid_until INTO duty_end FROM dispatch.return_planning_assignment d
         WHERE d.actor_id=p_actor AND d.station_id=p_site AND d.action_id=selected_action
           AND d.action_revision=2 AND d.revoked_at IS NULL AND d.valid_from<=clock_timestamp()
           AND d.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid FOR SHARE;
        IF NOT FOUND OR duty_end<=clock_timestamp() THEN
            RAISE EXCEPTION 'RETURN_PLANNER_REQUIRED' USING ERRCODE='42501';
        END IF;
        -- Exact preflight permissions. This does not grant inventory, manifest or trip access.
        SELECT min(g.effective_to) INTO grants_end FROM (
            SELECT a.effective_to FROM dispatch.operational_site_assignment a
             WHERE a.site_id=p_site AND a.account_id=p_actor AND a.state='ACTIVE'
               AND a.permission IN ('SITE_READ','TRANSFER_READ','TRANSFER_PREPARE')
               AND a.effective_from<=clock_timestamp() AND isfinite(a.effective_to)
               AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
             ORDER BY a.permission FOR SHARE
        ) g HAVING count(*)=3;
        IF NOT FOUND OR grants_end<=clock_timestamp() OR duty_end<=clock_timestamp()
           OR identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_PLANNER_REQUIRED' USING ERRCODE='42501'; END IF;
        IF orders.require_current_return_routing(p_actor,selected_action,action_revision,shipment,expected) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_ROUTING_REQUIRED' USING ERRCODE='42501'; END IF;
    ELSE
        IF identity.require_current_return_decider(p_actor,p_session,p_auth,p_environment,
                selected_action,action_revision) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
        IF orders.require_current_return_action(p_actor,selected_action,action_revision,shipment,expected) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_ACTION_REQUIRED' USING ERRCODE='42501'; END IF;
    END IF;

    -- Orders holds restriction and terminal locks. Take assignment and custody
    -- locks in PostgreSQL UUID order, then take a fresh snapshot for the proof.
    PERFORM pg_advisory_xact_lock_shared(730021,1);
    FOR parcel IN SELECT (item->>'parcelId')::uuid FROM jsonb_array_elements(expected) item ORDER BY 1
    LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment_revision/v1:'||parcel::text,0));
        PERFORM 1 FROM dispatch.pilot_custody c WHERE c.parcel_id=parcel AND c.shipment_id=shipment FOR UPDATE;
        IF NOT FOUND THEN RAISE EXCEPTION 'RETURN_CUSTODY_REQUIRED' USING ERRCODE='42501'; END IF;
    END LOOP;

    stamp:=clock_timestamp();
    SELECT jsonb_agg(jsonb_build_object(
        'shipmentId',r.shipment_id,'parcelId',i.parcel_id,'designationId',r.request_id,
        'designationVersion',c.request_revision,'receiptId',r.id,'stationId',r.site_id,
        'stationVersion',r.site_version,'movementId',r.movement_id,'custodyVersion',i.current_version,
        'confirmedAt',r.confirmed_at) ORDER BY i.parcel_id) INTO proof
    FROM jsonb_array_elements(expected) e
    JOIN dispatch.station_handback_item i ON i.parcel_id=(e->>'parcelId')::uuid
        AND i.request_id=(e->>'designationId')::uuid
    JOIN dispatch.station_handback_receipt r ON r.id=i.receipt_id AND r.shipment_id=shipment
        AND r.site_id=p_site AND r.confirmed_at<=stamp
        AND (NOT planning OR r.id=(e->>'receiptId')::uuid)
    JOIN dispatch.handback_courier_confirmation c ON c.id=r.confirmation_id
        AND c.environment='TEST' AND c.request_revision=(e->>'designationVersion')::bigint
        AND c.confirmed_at<=r.confirmed_at
    JOIN dispatch.carrier_site s ON s.id=r.site_id AND s.type='STATION'
    JOIN dispatch.carrier_site_version v ON v.site_id=s.id AND v.version=r.site_version
        AND v.state='ACTIVE' AND v.environment='TEST' AND v.effective_from<=stamp
        AND (v.effective_to IS NULL OR v.effective_to>stamp)
        AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                        WHERE x.site_id=s.id AND x.effective_from<=stamp)
    JOIN dispatch.custody_movement m ON m.id=r.movement_id AND m.movement_kind='STATION_HANDBACK'
        AND m.driver_id=r.courier_id AND m.environment='TEST' AND m.occurred_at=r.confirmed_at
    JOIN dispatch.custody_movement_item b ON b.movement_id=m.id AND b.parcel_id=i.parcel_id
        AND b.shipment_id=shipment AND b.previous_version=i.previous_version AND b.current_version=i.current_version
    JOIN dispatch.pilot_custody h ON h.parcel_id=i.parcel_id AND h.shipment_id=shipment
        AND h.current_holder_kind='SITE' AND h.current_site_code=s.code AND h.current_courier_id IS NULL
        AND h.current_movement_id=r.movement_id AND h.custody_version=i.current_version
    WHERE pg_current_xact_id()::xid NOT IN (r.xmin,i.xmin,c.xmin,m.xmin,b.xmin,h.xmin);
    IF jsonb_array_length(proof) IS DISTINCT FROM jsonb_array_length(expected)
    THEN RAISE EXCEPTION 'RETURN_PROOF_REQUIRED' USING ERRCODE='42501'; END IF;
    IF planning THEN
        IF duty_end<=clock_timestamp() OR grants_end<=clock_timestamp()
           OR identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_PLANNER_REQUIRED' USING ERRCODE='42501'; END IF;
        -- No receipt details leave the physical owner for a planning check.
        RETURN 'true'::jsonb;
    END IF;
    IF identity.require_current_return_decider(p_actor,p_session,p_auth,p_environment,
            selected_action,action_revision) IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_PROOF_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN proof;
END $$;
RESET ROLE;

-- Existing reviewed input: handback-migration/V95_20__return_receipt_duty.sql
-- Original SHA256: 6c5d802edb76bc67f24f94eda56938b889a781cb1c57829a0fd557a065e2d91f
-- V95.19 closes REQUESTED v1. Only the duty can still be checked here.
-- Orders owns the actor/key, command digest and committed APPROVED v2 receipt.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege(writer,'identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)','EXECUTE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Preserve V95.18 and the existing function identity and ACL. No input or
-- configuration is interpolated into this fixed DDL fragment.
DO $migration$
DECLARE
    definition text;
    anchor constant text := '    IF NOT planning AND p_mode IS DISTINCT FROM ''T14_CURRENT'' THEN';
    admission constant text := $branch$    IF p_mode='T14_RECEIPT_DUTY' THEN
        IF current_setting('transaction_isolation')<>'read committed'
           OR p_environment IS DISTINCT FROM 'TEST' OR p_site IS NOT NULL
           OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
        THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
        selected_action:=(p_input->>'actionId')::uuid;
        IF selected_action IS NULL OR p_input IS DISTINCT FROM jsonb_build_object('actionId',selected_action,'revision',1)
           OR identity.require_current_return_decider(p_actor,p_session,p_auth,p_environment,selected_action,1) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
        RETURN 'true'::jsonb;
    END IF;
$branch$;
BEGIN
    SELECT pg_get_functiondef(p.oid) INTO STRICT definition FROM pg_proc p
     WHERE p.oid='dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure
       AND p.proowner=current_user::regrole AND p.prosecdef AND p.prorettype='jsonb'::regtype
       AND has_function_privilege('${runtimeRole}',p.oid,'EXECUTE');
    IF cardinality(string_to_array(definition,anchor))<>2 OR position('T14_RECEIPT_DUTY' IN definition)>0
    THEN RAISE EXCEPTION 'RETURN_RECEIPT_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE replace(definition,anchor,admission||anchor);
END $migration$;
RESET ROLE;

-- Existing reviewed input: return-planning-migration/V95_23__orders_return_leg_binding.sql
-- Original SHA256: 904438f195c36ae18dce5e593813277422663477f8765ca7e343d988599c92c2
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

-- Existing reviewed input: return-binding-migration/V95_24__return_planning_binding.sql
-- Original SHA256: 1413f51dbe6b195bafd17904dc430cf23d1356b2d8ee4f90c3d125b4b307049d
-- Isolated TEST only. The five return operations retain the existing command,
-- audit, idempotency, allocation and access paths. No new Runtime entry point.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT EXISTS (SELECT FROM pg_proc p WHERE p.proowner=writer::regrole AND NOT p.prosecdef
             AND p.prorettype='boolean'::regtype AND p.oid=to_regprocedure(
                 'orders.require_current_return_leg(uuid,bigint,uuid,uuid,jsonb,jsonb)')
             AND NOT has_function_privilege('${runtimeRole}',p.oid,'EXECUTE'))
       OR NOT EXISTS (SELECT FROM pg_trigger WHERE tgrelid='dispatch.station_command_receipt'::regclass
             AND tgname='station_command_immutable' AND tgenabled IN ('A','O'))
    THEN RAISE EXCEPTION 'RETURN_BINDING_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- The Dispatch owner does not inherit the coverage reader. Expose just the
-- comparison; keep all coverage and publication rows private to their owner.
DO $reader$
BEGIN
    IF current_user::regrole <> (SELECT nspowner FROM pg_namespace WHERE nspname='merchant')
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname='merchant_coverage_reader' AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR has_schema_privilege('merchant_coverage_reader','merchant','CREATE')
       OR pg_has_role('${runtimeRole}','merchant_coverage_reader','MEMBER')
    THEN RAISE EXCEPTION 'RETURN_PUBLICATION_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
END $reader$;
GRANT CREATE ON SCHEMA merchant TO merchant_coverage_reader;
SET LOCAL ROLE merchant_coverage_reader;

CREATE FUNCTION merchant.require_published_return_leg(p_route jsonb,p_window jsonb)
RETURNS boolean LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $publication$
DECLARE
    observed timestamptz;
    published merchant.network_coverage_version;
BEGIN
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR current_setting('transaction_isolation')<>'read committed'
       OR jsonb_typeof(p_route) IS DISTINCT FROM 'object'
       OR jsonb_typeof(p_window) IS DISTINCT FROM 'object'
    THEN RETURN false; END IF;
    PERFORM pg_advisory_xact_lock(730021,1);
    observed:=clock_timestamp();
    -- A future, expired, ambiguous or uncommitted publication cannot authorize
    -- a leg. Compare both the original publication and the live link fact.
    BEGIN
        SELECT * INTO STRICT published FROM merchant.network_coverage_version c
         WHERE c.environment='TEST' AND c.state='PUBLISHED' AND c.version=2
           AND c.service_code=p_route->>'serviceCode'
           AND c.from_area_code=p_route->>'originAreaCode' AND c.to_area_code=p_route->>'destinationAreaCode'
           AND c.effective_from<=observed AND (c.effective_to IS NULL OR c.effective_to>observed)
           AND c.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid;
    EXCEPTION WHEN no_data_found OR too_many_rows THEN RETURN false;
    END;
    PERFORM merchant.require_network_coverage_environment('TEST');
    RETURN (published.coverage_id::text=p_window->>'coverageId'
       AND p_window->'publishedVersion'='2'::jsonb
       AND published.effective_from=(p_window->>'effectiveFrom')::timestamptz
       AND published.effective_to IS NOT DISTINCT FROM (p_window->>'effectiveTo')::timestamptz
       AND published.dataset_version=p_route->>'datasetVersion'
       AND published.origin_site_id::text=p_route->>'originSiteId'
       AND published.destination_site_id::text=p_route->>'destinationSiteId'
       AND published.link_id::text=p_route->>'linkId'
       AND published.link_fact_id=dispatch.coverage_link_reference(published.configuration,'TEST',observed)
       AND dispatch.coverage_link_revision(published.configuration,'TEST',observed)=(p_route->>'linkVersion')::bigint
       AND (published.effective_to IS NULL OR published.effective_to>clock_timestamp())) IS TRUE;
END $publication$;
REVOKE ALL ON FUNCTION merchant.require_published_return_leg(jsonb,jsonb) FROM PUBLIC,"${runtimeRole}";
DO $access$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    EXECUTE format('GRANT EXECUTE ON FUNCTION merchant.require_published_return_leg(jsonb,jsonb) TO %I',writer);
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $access$;
REVOKE CREATE ON SCHEMA merchant FROM merchant_coverage_reader;

-- The exact V95.18 selection is private. Existing immutable rows and all other
-- operations keep NULL. Never project the selection through result or audit.
ALTER TABLE dispatch.station_command_receipt ADD COLUMN return_plan jsonb
    CHECK (return_plan IS NULL OR (environment='TEST' AND jsonb_typeof(return_plan)='object'
        AND operation IN ('SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_SEAL','TRIP_CREATE')));

CREATE FUNCTION dispatch.require_return_plan(
    p_actor uuid,p_session uuid,p_auth bigint,p_env text,p_site uuid,p_op text,p_key uuid,
    p_plan jsonb,p_route jsonb,p_window jsonb,p_parcels uuid[],p_manifest uuid,p_driver uuid,
    p_stored boolean
) RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog AS $guard$
DECLARE
    expected uuid[];
    shipment uuid;
    actual jsonb;
    prior dispatch.station_command_receipt;
    assignment jsonb;
BEGIN
    -- The caller cannot opt a held handback out of the gate by omitting the plan,
    -- by replacing its draft with an empty set or by reassigning its trip.
    IF p_plan IS NULL THEN
        IF EXISTS (SELECT FROM dispatch.pilot_custody c JOIN dispatch.custody_movement m
                     ON m.id=c.current_movement_id AND m.movement_kind='STATION_HANDBACK'
                    WHERE c.parcel_id=ANY(p_parcels))
           OR EXISTS (SELECT FROM dispatch.station_command_receipt r
                       WHERE r.target_id=p_manifest AND r.operation='MANIFEST_CREATE' AND r.return_plan IS NOT NULL)
        THEN RAISE EXCEPTION 'RETURN_PLAN_REQUIRED' USING ERRCODE='42501'; END IF;
        RETURN;
    END IF;
    IF p_env IS DISTINCT FROM 'TEST' OR p_op IS NULL OR p_op NOT IN
         ('SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_SEAL','TRIP_CREATE')
       OR jsonb_typeof(p_plan) IS DISTINCT FROM 'object'
       OR p_plan->'revision' IS DISTINCT FROM '2'::jsonb
       OR jsonb_array_length(p_plan->'expected') IS DISTINCT FROM 2
       OR p_window IS NULL OR p_route IS NULL
    THEN RAISE EXCEPTION 'RETURN_PLAN_REQUIRED' USING ERRCODE='42501'; END IF;

    shipment:=(p_plan->>'shipmentId')::uuid;
    SELECT array_agg((item->>'parcelId')::uuid ORDER BY (item->>'parcelId')::uuid)
      INTO expected FROM jsonb_array_elements(p_plan->'expected') item;
    IF shipment IS NULL OR expected[1] IS NULL OR expected[2] IS NULL OR expected[1]=expected[2]
       OR (CASE WHEN p_op='SORT_CONFIRM' THEN cardinality(p_parcels)=1 AND p_parcels[1]=ANY(expected)
                ELSE p_parcels=expected END) IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_PLAN_SET_REQUIRED' USING ERRCODE='42501'; END IF;

    -- Same locks as normal operations. V95.18 takes Orders and custody locks in
    -- stable parcel order and checks the finite, committed planner duty.
    PERFORM dispatch.station_require_authority(p_actor,p_session,p_auth,p_env,p_site,'STATION_INVENTORY_READ');
    IF dispatch.station_handback_read(p_actor,p_session,p_auth,p_env,p_site,'T14_PLAN',p_plan)
        IS DISTINCT FROM 'true'::jsonb
    THEN RAISE EXCEPTION 'RETURN_PLAN_REQUIRED' USING ERRCODE='42501'; END IF;

    actual:=dispatch.station_manifest_route(p_site,p_env,dispatch.station_manifest_reference(p_route));
    IF NOT dispatch.station_manifest_same_route(actual,p_route)
       OR (actual->>'destinationSiteId')::uuid=p_site
       OR NOT EXISTS (SELECT FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
              WHERE s.id=(actual->>'destinationSiteId')::uuid AND s.type='STATION'
                AND v.version=(actual->>'destinationSiteVersion')::bigint AND v.environment=p_env
                AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities))
       OR orders.require_current_return_leg((p_plan->>'actionId')::uuid,2,shipment,p_actor,
                 p_plan->'expected',actual) IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_LEG_REQUIRED' USING ERRCODE='42501'; END IF;
    PERFORM dispatch.station_require_coverage_window(p_window);
    IF merchant.require_published_return_leg(actual,p_window) IS NOT TRUE THEN
        RAISE EXCEPTION 'RETURN_PUBLICATION_REQUIRED' USING ERRCODE='42501';
    END IF;

    IF p_op='SORT_CONFIRM' THEN
        PERFORM dispatch.station_require_authority(p_actor,p_session,p_auth,p_env,p_site,'STATION_SORT_WRITE');
        IF EXISTS (SELECT FROM dispatch.station_sort_decision d
                    JOIN dispatch.station_command_receipt r ON (r.actor_id,r.site_id,r.operation_key)=
                            (d.actor_id,d.site_id,d.operation_key)
                    WHERE d.parcel_id=p_parcels[1] AND r.return_plan IS NOT NULL
                      AND (d.actor_id,d.site_id,d.operation_key)<>(p_actor,p_site,p_key))
        THEN RAISE EXCEPTION 'RETURN_SORT_ALREADY_BOUND' USING ERRCODE='23514'; END IF;
    ELSE
        PERFORM dispatch.station_require_authority(p_actor,p_session,p_auth,p_env,p_site,'STATION_MANIFEST_READ');
        -- Both current decisions must be earlier commits for this exact return.
        IF 2<>(SELECT count(*) FROM dispatch.station_sort_current c
            JOIN dispatch.station_sort_decision d ON d.id=c.decision_id AND d.version=c.version
            JOIN dispatch.station_command_receipt r ON r.target_id=d.id AND r.operation='SORT_CONFIRM'
                AND (r.actor_id,r.site_id,r.operation_key)=(d.actor_id,d.site_id,d.operation_key)
            WHERE c.parcel_id=ANY(expected) AND d.shipment_id=shipment AND d.site_id=p_site
              AND d.actor_id=p_actor AND r.return_plan=p_plan AND r.facts->'coverage'=p_window
              AND dispatch.station_manifest_same_route(r.facts->'route',actual)
              AND r.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid)
        THEN RAISE EXCEPTION 'RETURN_SORT_SET_REQUIRED' USING ERRCODE='23514'; END IF;
        IF p_op IN ('MANIFEST_SEAL','TRIP_CREATE') THEN
            SELECT * INTO prior FROM dispatch.station_command_receipt r
             WHERE r.target_id=p_manifest AND r.actor_id=p_actor AND r.site_id=p_site
               AND r.operation=CASE WHEN p_op='MANIFEST_SEAL' THEN 'MANIFEST_CREATE' ELSE 'MANIFEST_SEAL' END
               AND r.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid;
            IF NOT FOUND OR prior.return_plan IS DISTINCT FROM p_plan OR prior.facts->'coverage' IS DISTINCT FROM p_window
               OR NOT dispatch.station_manifest_same_route(prior.facts->'route',actual)
            THEN RAISE EXCEPTION 'RETURN_MANIFEST_REQUIRED' USING ERRCODE='23514'; END IF;
        END IF;
        IF p_op='TRIP_CREATE' THEN
            PERFORM dispatch.linehaul_require_ops(p_actor,p_session,p_auth,p_env,p_site,'TRANSFER_PREPARE');
            assignment:=dispatch.linehaul_driver(p_driver,p_env,p_site,(actual->>'destinationSiteId')::uuid);
            IF assignment IS NULL OR p_actor=p_driver THEN
                RAISE EXCEPTION 'RETURN_DRIVER_REQUIRED' USING ERRCODE='42501';
            END IF;
        ELSE
            PERFORM dispatch.station_require_authority(p_actor,p_session,p_auth,p_env,p_site,
                     CASE WHEN p_op='MANIFEST_SEAL' THEN 'STATION_MANIFEST_SEAL' ELSE 'STATION_MANIFEST_WRITE' END);
        END IF;
    END IF;
    IF EXISTS (SELECT FROM dispatch.station_parcel_allocation a
               WHERE a.parcel_id=ANY(expected) AND (a.site_id<>p_site
                 OR (p_op='SORT_CONFIRM' AND NOT p_stored)
                 OR (p_op='MANIFEST_CREATE' AND NOT p_stored)
                 OR (p_op<>'SORT_CONFIRM' AND a.manifest_id IS DISTINCT FROM p_manifest)
                 OR (p_op='SORT_CONFIRM' AND NOT EXISTS (
                    SELECT FROM dispatch.station_command_receipt r WHERE r.target_id=a.manifest_id
                      AND r.operation='MANIFEST_CREATE' AND r.return_plan=p_plan AND r.actor_id=p_actor))))
    THEN RAISE EXCEPTION 'RETURN_ALLOCATION_CONFLICT' USING ERRCODE='23514'; END IF;
END $guard$;
REVOKE ALL ON FUNCTION dispatch.require_return_plan(uuid,uuid,bigint,text,uuid,text,uuid,jsonb,jsonb,jsonb,uuid[],uuid,uuid,boolean)
    FROM PUBLIC,"${runtimeRole}";

-- Called before returning any saved response, and again by the constraint
-- trigger on a new receipt. Recovery uses the current session, never the old one.
CREATE FUNCTION dispatch.check_return_receipt(
    r dispatch.station_command_receipt,p_session uuid,p_auth bigint,p_env text,p_plan jsonb
) RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog AS $receipt$
DECLARE
    route jsonb;
    parcels uuid[];
    manifest uuid;
    driver uuid;
BEGIN
    IF p_plan IS DISTINCT FROM r.return_plan THEN
        RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';
    END IF;
    IF r.return_plan IS NULL THEN RETURN; END IF;
    IF r.environment IS DISTINCT FROM p_env THEN
        RAISE EXCEPTION 'RETURN_PLAN_REQUIRED' USING ERRCODE='42501';
    END IF;
    route:=r.facts->'route';
    IF r.operation='SORT_CONFIRM' THEN
        parcels:=ARRAY[(r.facts->>'parcelId')::uuid];
        IF NOT EXISTS (SELECT FROM dispatch.station_sort_current c WHERE c.decision_id=r.target_id
                       AND c.parcel_id=parcels[1] AND c.version=r.result_version)
        THEN RAISE EXCEPTION 'RETURN_SORT_REQUIRED' USING ERRCODE='23514'; END IF;
    ELSE
        IF r.operation='TRIP_CREATE' THEN
            manifest:=(r.facts#>>'{command,manifestId}')::uuid;
            driver:=(r.facts#>>'{command,driverId}')::uuid;
            route:=r.facts#>'{source,route}';
            IF NOT EXISTS (SELECT FROM dispatch.linehaul_trip t WHERE t.id=r.target_id
                AND t.manifest_id=manifest AND t.state='ASSIGNED' AND t.version=r.result_version)
            THEN RAISE EXCEPTION 'RETURN_TRIP_REQUIRED' USING ERRCODE='23514'; END IF;
            IF dispatch.linehaul_driver(driver,p_env,r.site_id,(route->>'destinationSiteId')::uuid)
                IS DISTINCT FROM r.facts->'driver'
               OR dispatch.linehaul_source(r.site_id,manifest,(r.facts#>>'{command,manifestVersion}')::bigint,
                   (r.facts#>>'{command,sealId}')::uuid,p_env,true) IS DISTINCT FROM r.facts->'source'
            THEN RAISE EXCEPTION 'RETURN_TRIP_CHANGED' USING ERRCODE='23514'; END IF;
        ELSE
            manifest:=r.target_id;
        END IF;
        SELECT array_agg(i.parcel_id ORDER BY i.parcel_id) INTO parcels
          FROM dispatch.station_manifest m JOIN dispatch.station_manifest_item i ON i.revision_id=m.revision_id
          JOIN dispatch.station_parcel_allocation a ON a.parcel_id=i.parcel_id AND a.manifest_id=m.id
            AND a.site_id=m.site_id AND a.decision_id=i.decision_id AND a.decision_version=i.decision_version
            AND a.state=m.state
         WHERE m.id=manifest AND m.site_id=r.site_id AND m.route=route;
    END IF;
    PERFORM dispatch.require_return_plan(r.actor_id,p_session,p_auth,p_env,r.site_id,r.operation,r.operation_key,
        r.return_plan,route,r.facts->'coverage',parcels,manifest,driver,true);
END $receipt$;
REVOKE ALL ON FUNCTION dispatch.check_return_receipt(dispatch.station_command_receipt,uuid,bigint,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.check_return_commit() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $commit$
BEGIN
    PERFORM dispatch.check_return_receipt(NEW,NEW.session_id,NEW.security_version,NEW.environment,NEW.return_plan);
    RETURN NULL;
END $commit$;
REVOKE ALL ON FUNCTION dispatch.check_return_commit() FROM PUBLIC,"${runtimeRole}";
CREATE CONSTRAINT TRIGGER station_return_completion AFTER INSERT ON dispatch.station_command_receipt
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.return_plan IS NOT NULL)
    EXECUTE FUNCTION dispatch.check_return_commit();

-- As in V95.20, retain the existing six function OIDs and ACLs. Refuse a
-- different baseline rather than installing a partial set of guards.
-- The private SQL adapter passes returnPlan alongside facts (trip: input)
-- or alongside the original key for COMMAND/REPLAY. Keep the original
-- business command and digest unchanged; compare the binding independently.
DO $wire$
DECLARE
    entry record;
    definition text;
    anchor text;
    addition text;
    receipt_lookup text;
BEGIN
    FOR entry IN SELECT * FROM (VALUES
        ('station_sort_confirm','p_facts','receipt','p_key','stamp:=clock_timestamp();',
         $sort$IF bound_plan IS NOT NULL AND p_facts->>'bookingDatasetVersion' IS DISTINCT FROM p_facts#>>'{route,datasetVersion}'
            THEN RAISE EXCEPTION 'RETURN_LEG_REQUIRED' USING ERRCODE='42501'; END IF;
            PERFORM dispatch.require_return_plan(p_actor,p_session,p_auth,p_environment,p_site,
            'SORT_CONFIRM',p_key,bound_plan,p_facts->'route',p_facts->'coverage',ARRAY[parcel],NULL,NULL,false);$sort$),
        ('station_manifest_command','p_facts','old','p_key','stamp:=clock_timestamp();version:=expected+1;',
         $manifest$PERFORM dispatch.require_return_plan(p_actor,p_session,p_auth,p_environment,p_site,
            'MANIFEST_'||p_operation,p_key,bound_plan,route,p_facts->'coverage',
            ARRAY(SELECT (i->>'parcelId')::uuid FROM jsonb_array_elements(p_command->'items') i ORDER BY 1),
            target,NULL,false);$manifest$),
        ('linehaul_trip_command','p_input','old','p_key','stamp:=clock_timestamp();version:=expected+1;',
         $trip$PERFORM dispatch.require_return_plan(p_actor,p_session,p_auth,p_environment,p_site,
            'TRIP_'||p_operation,p_key,bound_plan,m.route,coverage,
            ARRAY(SELECT i.parcel_id FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id ORDER BY 1),
            m.id,(command->>'driverId')::uuid,false);$trip$),
        ('station_sort_read','p_input','receipt','(p_input->>''key'')::UUID',NULL,NULL),
        ('station_manifest_read','p_input','receipt','(p_input->>''key'')::UUID',NULL,NULL),
        ('linehaul_trip_read','p_input','old','key',NULL,NULL)
    ) AS v(fn,arg,saved,key_expr,write_at,guard_sql)
    LOOP
        SELECT pg_get_functiondef(p.oid) INTO STRICT definition FROM pg_proc p
          WHERE p.pronamespace='dispatch'::regnamespace AND p.proname=entry.fn
            AND p.prosecdef AND p.proowner=current_user::regrole AND p.prorettype='jsonb'::regtype
            AND has_function_privilege('${runtimeRole}',p.oid,'EXECUTE');
        IF cardinality(string_to_array(definition,'DECLARE '))<>2
           OR position('BEGIN' IN definition)=0 OR position('bound_plan' IN definition)>0
        THEN RAISE EXCEPTION 'RETURN_BINDING_BASELINE_REQUIRED %',entry.fn; END IF;
        definition:=replace(definition,'DECLARE ','DECLARE bound_plan jsonb; ');
        addition:=format($input$
            IF jsonb_typeof(%1$s)='object' AND %1$s ? 'returnPlan' THEN
                bound_plan:=%1$s->'returnPlan';
                %1$s:=%1$s-'returnPlan';
                IF jsonb_typeof(bound_plan) IS DISTINCT FROM 'object' %2$s
                THEN RAISE EXCEPTION 'RETURN_PLAN_REQUIRED' USING ERRCODE='42501'; END IF;
            END IF;
        $input$,entry.arg,CASE WHEN entry.write_at IS NULL THEN
            'OR p_operation NOT IN (''COMMAND'',''REPLAY'')' ELSE '' END);
        definition:=overlay(definition PLACING addition FROM position('BEGIN' IN definition)+5 FOR 0);
        receipt_lookup:=format('SELECT * INTO %s FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=%s;',
            entry.saved,entry.key_expr);
        IF cardinality(string_to_array(definition,receipt_lookup))<>2 THEN
            RAISE EXCEPTION 'RETURN_LOOKUP_BASELINE_REQUIRED %',entry.fn;
        END IF;
        -- Do not perturb FOUND on a miss. A stored key never substitutes for authority.
        definition:=replace(definition,receipt_lookup,receipt_lookup||format($read$
            IF %1$s.operation_key IS NOT NULL THEN
                PERFORM dispatch.check_return_receipt(%1$s,p_session,p_auth,p_environment,bound_plan);
            END IF;
        $read$,entry.saved));
        IF entry.write_at IS NOT NULL THEN
            anchor:=',audit,stamp);';
            IF cardinality(string_to_array(definition,entry.write_at))<>2
               OR cardinality(string_to_array(definition,anchor))<>2
            THEN RAISE EXCEPTION 'RETURN_WRITE_BASELINE_REQUIRED %',entry.fn; END IF;
            definition:=replace(definition,entry.write_at,entry.guard_sql||chr(10)||entry.write_at);
            definition:=replace(definition,anchor,',audit,stamp,bound_plan);');
        END IF;
        EXECUTE definition;
    END LOOP;
END $wire$;
RESET ROLE;

-- Existing reviewed input: return-binding-migration/V95_25__qualify_return_receipt_route.sql
-- Original SHA256: 9fec8cd8a751b10a827ebfe01cdce8d0a4bc901e4867b7bb6d81a7bdeebc2c5a
-- Isolated TEST upgrade. The saved route is a PL/pgSQL local, not a
-- second reference to station_manifest.route. Keep strict name resolution.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
    THEN RAISE EXCEPTION 'RETURN_RECEIPT_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

DO $fix$
DECLARE definition text;
BEGIN
    SELECT pg_get_functiondef(p.oid) INTO STRICT definition
      FROM pg_proc p
     WHERE p.oid='dispatch.check_return_receipt(dispatch.station_command_receipt,uuid,bigint,text,jsonb)'::regprocedure
       AND p.proowner=current_user::regrole AND NOT p.prosecdef AND p.prorettype='void'::regtype
       AND NOT has_function_privilege('${runtimeRole}',p.oid,'EXECUTE');
    IF cardinality(string_to_array(definition,'DECLARE'))<>2
       OR cardinality(string_to_array(definition,'m.route=route;'))<>2
       OR position('<<receipt_check>>' IN definition)>0
    THEN RAISE EXCEPTION 'RETURN_RECEIPT_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;

    definition:=replace(definition,'DECLARE',E'<<receipt_check>>\nDECLARE');
    EXECUTE replace(definition,'m.route=route;','m.route=receipt_check.route;');
END $fix$;

RESET ROLE;

-- Existing reviewed input: return-handover-migration/V95_26__return_handover_guard.sql
-- Original SHA256: 2f576fde842c0f44167316d91b53bed87e827518c891b32071ca7a726d018832
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
    THEN RAISE EXCEPTION 'RETURN_HANDOVER_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Isolated TEST only. V95.25 must already be present. No client-supplied
-- return flags: only a committed trip receipt can select this path.
-- Parse and bind the physical projection at installation, including on an
-- empty database. The caller validates the two canonical Orders items first.
CREATE FUNCTION dispatch.return_handover_pair_matches(t dispatch.linehaul_trip, plan jsonb, driver uuid)
RETURNS boolean LANGUAGE sql SECURITY INVOKER SET search_path=pg_catalog
BEGIN ATOMIC
    -- The original V95.18 proof requires SITE and cannot be reused after
    -- movement. Follow both exact handback rows to their immediate successors.
    SELECT count(DISTINCT i.parcel_id)=2
      FROM jsonb_array_elements(plan->'expected') e
      JOIN dispatch.station_handback_receipt h ON h.id=(e->>'receiptId')::uuid
       AND h.site_id=t.origin_site_id AND h.shipment_id=(plan->>'shipmentId')::uuid
      JOIN dispatch.station_handback_item i ON i.receipt_id=h.id AND i.parcel_id=(e->>'parcelId')::uuid
       AND i.request_id=(e->>'designationId')::uuid
      JOIN dispatch.custody_movement_item previous ON previous.movement_id=h.movement_id
       AND previous.parcel_id=i.parcel_id AND previous.shipment_id=h.shipment_id
       AND previous.current_version=i.current_version AND previous.previous_version=i.previous_version
      JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=h.shipment_id
      JOIN dispatch.carrier_site s ON s.id=h.site_id
     WHERE (t.state='ASSIGNED' AND c.current_holder_kind='SITE' AND c.current_site_code=s.code
            AND c.current_courier_id IS NULL AND c.current_movement_id=h.movement_id
            AND c.custody_version=i.current_version)
        OR (t.state='HANDOVER_CONFIRMED' AND c.current_holder_kind='COURIER'
            AND c.current_courier_id=driver AND c.current_site_code IS NULL
            AND c.custody_version=i.current_version+1 AND EXISTS (
                SELECT FROM dispatch.custody_movement m JOIN dispatch.custody_movement_item b
                  ON b.movement_id=m.id AND b.parcel_id=c.parcel_id AND b.shipment_id=c.shipment_id
                 WHERE m.id=c.current_movement_id AND m.movement_kind='OUTBOUND_HANDOVER'
                   AND m.trip_id=t.id AND m.trip_version=t.version AND m.assignment_id=t.assignment_id
                   AND m.driver_id=driver AND b.previous_version=i.current_version
                   AND b.current_version=c.custody_version));
END;
REVOKE ALL ON FUNCTION dispatch.return_handover_pair_matches(dispatch.linehaul_trip,jsonb,uuid)
    FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.require_return_handover(t dispatch.linehaul_trip, p_env text)
RETURNS void LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
DECLARE
    r dispatch.station_command_receipt;
    plan jsonb;
    leg jsonb;
    driver uuid;
    shipment uuid;
BEGIN
    IF t.id IS NULL OR t.manifest_id IS NULL OR NOT EXISTS (
        SELECT FROM dispatch.linehaul_trip x WHERE x.id=t.id AND x.manifest_id=t.manifest_id
    ) THEN
        RAISE EXCEPTION 'RETURN_TRIP_REQUIRED' USING ERRCODE='42501';
    END IF;
    SELECT x.* INTO r FROM dispatch.station_command_receipt x
     WHERE x.target_id=t.id AND x.operation='TRIP_CREATE' AND x.return_plan IS NOT NULL;
    IF NOT FOUND THEN
        IF EXISTS (SELECT FROM dispatch.station_command_receipt m WHERE m.target_id=t.manifest_id
                   AND m.operation='MANIFEST_CREATE' AND m.return_plan IS NOT NULL)
        THEN RAISE EXCEPTION 'RETURN_TRIP_REQUIRED' USING ERRCODE='42501'; END IF;
        RETURN;
    END IF;

    plan:=r.return_plan;
    leg:=r.facts#>'{source,route}';
    driver:=(r.facts#>>'{command,driverId}')::uuid;
    shipment:=(plan->>'shipmentId')::uuid;
    IF p_env IS DISTINCT FROM 'TEST' OR r.environment IS DISTINCT FROM p_env
       OR r.actor_id IS DISTINCT FROM t.created_by OR r.site_id IS DISTINCT FROM t.origin_site_id
       OR r.result_version<>1 OR plan->'revision' IS DISTINCT FROM '2'::jsonb
       OR jsonb_array_length(plan->'expected') IS DISTINCT FROM 2
       OR t.current_reroute_revision_id IS NOT NULL
       OR NOT ((t.state='ASSIGNED' AND t.version=1) OR (t.state='HANDOVER_CONFIRMED' AND t.version=2))
       OR NOT EXISTS (SELECT FROM dispatch.linehaul_trip_assignment a
             WHERE a.id=t.assignment_id AND a.trip_id=t.id AND a.driver_id=driver AND a.version=1
               AND a.operation_key=r.operation_key AND a.actor_id=r.actor_id
               AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid)
       OR (SELECT count(*) FROM dispatch.station_command_receipt x WHERE x.target_id=t.id
            AND x.operation='TRIP_CREATE' AND x.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid)<>1
    THEN RAISE EXCEPTION 'RETURN_TRIP_REQUIRED' USING ERRCODE='42501'; END IF;

    -- The planner is the original approver-independent actor, not the driver
    -- or the clerk confirming this handover. Never replay a planner session.
    IF orders.require_current_return_leg((plan->>'actionId')::uuid,2,shipment,r.actor_id,
            plan->'expected',leg) IS NOT TRUE
       OR dispatch.station_manifest_same_route(leg,dispatch.station_manifest_route(
              r.site_id,p_env,dispatch.station_manifest_reference(leg))) IS NOT TRUE
       OR merchant.require_published_return_leg(leg,r.facts->'coverage') IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_LEG_REQUIRED' USING ERRCODE='42501'; END IF;
    PERFORM dispatch.station_require_coverage_window(r.facts->'coverage');

    -- Match V82 lock order. A stale pre-lock trip must never authorize a
    -- command after reassignment. Recovery sees the same committed pair.
    PERFORM 1 FROM dispatch.station_manifest WHERE id=t.manifest_id FOR UPDATE;
    PERFORM 1 FROM dispatch.linehaul_trip current_trip
     WHERE current_trip.id=t.id AND current_trip.version=t.version
       AND current_trip.assignment_id=t.assignment_id AND current_trip.state=t.state FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'RETURN_TRIP_CHANGED' USING ERRCODE='23514'; END IF;
    PERFORM 1 FROM dispatch.pilot_custody held WHERE held.shipment_id=shipment
       AND held.parcel_id IN (SELECT (e->>'parcelId')::uuid FROM jsonb_array_elements(plan->'expected') e)
     ORDER BY held.parcel_id FOR UPDATE;

    IF dispatch.linehaul_handover_manifest(t.id) IS DISTINCT FROM r.facts->'source'
       OR dispatch.linehaul_driver(driver,p_env,t.origin_site_id,t.destination_site_id) IS NULL
    THEN RAISE EXCEPTION 'RETURN_TRIP_CHANGED' USING ERRCODE='23514'; END IF;
    IF t.state='HANDOVER_CONFIRMED' THEN
        -- V82 verifies both confirmations, scan sets, seal, audit and assignment.
        PERFORM dispatch.linehaul_handover_origin_source_versioned(t.id,p_env,false);
    END IF;

    IF dispatch.return_handover_pair_matches(t,plan,driver) IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_CUSTODY_REQUIRED' USING ERRCODE='42501'; END IF;

    -- V95.23 is a planning proof. Neither the immutable request nor a clear
    -- delivery restriction proves current dispute and requester authority.
    -- Until Orders supplies that contract, never issue a T14 handover.
    RAISE EXCEPTION 'RETURN_HANDOVER_SOURCE_UNAVAILABLE' USING ERRCODE='42501';
END $guard$;
REVOKE ALL ON FUNCTION dispatch.require_return_handover(dispatch.linehaul_trip,text)
    FROM PUBLIC,"${runtimeRole}";

-- V82 resolves the authorized trip here for command, key recovery, replay
-- and the deferred receipt check. Keep its existing signature and ACL.
DO $bind$
DECLARE f text;
BEGIN
    SELECT pg_get_functiondef(oid) INTO STRICT f FROM pg_proc
     WHERE oid='dispatch.linehaul_handover_trip_versioned(uuid,uuid,bigint,text,text,uuid,uuid,boolean,boolean)'::regprocedure
       AND proowner=current_user::regrole AND NOT prosecdef
       AND NOT has_function_privilege('${runtimeRole}',oid,'EXECUTE');
    IF cardinality(string_to_array(f,'RETURN t;'))<>2 OR position('require_return_handover' IN f)>0
    THEN RAISE EXCEPTION 'RETURN_HANDOVER_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE replace(f,'RETURN t;',
        'IF p_write THEN PERFORM dispatch.require_return_handover(t,p_environment); END IF; RETURN t;');
END $bind$;
RESET ROLE;
