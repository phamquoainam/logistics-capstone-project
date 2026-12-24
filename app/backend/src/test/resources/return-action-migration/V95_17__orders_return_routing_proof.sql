-- TEST composition for the existing Dispatch owner. No new entry point for the runtime.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='orders';
    IF current_database() !~ '^(task_c_[a-f0-9]{32}|argopost_admin_uat_[a-f0-9]{12})$'
       OR writer IS DISTINCT FROM (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR to_regclass('orders.shipment_action_item') IS NULL
       OR to_regprocedure('orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)') IS NULL
    THEN RAISE EXCEPTION 'RETURN_ROUTE_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Dispatch must first authorize the live planner, then check its own physical facts
-- against this selection. This predicate does not authorize a trip or issue a movement.
CREATE FUNCTION orders.require_current_return_routing(
    p_planner uuid, p_action uuid, p_revision bigint, p_shipment uuid, p_expected jsonb
) RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $route$
DECLARE
    a orders.shipment_action_revision;
    parent_id uuid;
    item record;
    n integer:=0;
    actual jsonb;
    matched integer;
    tx xid:=pg_current_xact_id()::xid;
BEGIN
    IF current_setting('transaction_isolation')<>'read committed'
       OR num_nulls(p_planner,p_action,p_revision,p_shipment,p_expected)<>0 OR p_revision<>2
       OR p_planner='00000000-0000-0000-0000-000000000000'::uuid
       OR jsonb_typeof(p_expected) IS DISTINCT FROM 'array' THEN RETURN FALSE; END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||p_action::text,0));
    SELECT * INTO a FROM orders.shipment_action_revision r
      WHERE r.action_id=p_action AND r.shipment_id=p_shipment AND r.revision=p_revision
        AND r.kind='RETURN' AND r.decision='APPROVED' AND r.xmin<>tx
        AND r.actor_id NOT IN (p_planner,r.requester_id)
        AND NOT EXISTS (SELECT FROM orders.shipment_action_revision nwr
                        WHERE nwr.action_id=r.action_id AND nwr.revision>r.revision);
    IF NOT FOUND THEN RETURN FALSE; END IF;

    SELECT p.revision_id INTO parent_id FROM orders.shipment_action_revision p
      JOIN orders.pilot_shipment s ON s.id=p.shipment_id AND s.booking_state='CONFIRMED'
        AND coalesce(s.draft_id,s.organization_preparation_id)=p.source_ref AND s.draft_version=p.source_version
      WHERE p.action_id=a.action_id AND p.revision=1 AND p.xmin<>tx AND p.kind='RETURN'
        AND p.decision='REQUESTED' AND p.reason_code='FAILED_DELIVERY' AND p.actor_id=p.requester_id
        AND (p.shipment_id,p.requester_id,p.current_booking_ref,p.source_ref,p.source_version,
             p.origin_kind,p.origin_ref,p.origin_version) =
            (a.shipment_id,a.requester_id,a.current_booking_ref,a.source_ref,a.source_version,
             a.origin_kind,a.origin_ref,a.origin_version);
    IF NOT FOUND THEN RETURN FALSE; END IF;

    -- Derive lock keys from the stored decision, never from the proposed handbacks.
    FOR item IN SELECT parcel_id FROM orders.shipment_action_item
                WHERE revision_id=a.revision_id ORDER BY parcel_id LOOP
        n:=n+1;
        PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||item.parcel_id::text,0));
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||item.parcel_id::text,0));
    END LOOP;
    IF n=0 OR n<>jsonb_array_length(p_expected)
       OR n<>(SELECT count(*) FROM orders.shipment_action_item WHERE revision_id=parent_id)
    THEN RETURN FALSE; END IF;

    SELECT count(DISTINCT i.parcel_id),jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'designationId',h.id,
             'designationVersion',h.revision,'receiptId',i.handback_receipt_ref) ORDER BY i.parcel_id)
      INTO matched,actual
      FROM orders.shipment_action_item i
      JOIN orders.shipment_action_item j ON j.revision_id=parent_id AND i.previous_decision_ref=j.revision_id
           AND j.parcel_id=i.parcel_id AND j.restriction_revision=i.restriction_revision
      JOIN orders.handback_request_item b ON (b.shipment_id,b.parcel_id)=(i.shipment_id,i.parcel_id)
      JOIN orders.handback_request h ON h.id=b.request_id AND h.shipment_id=i.shipment_id
      JOIN orders.failed_delivery_disposition d ON d.request_id=h.id AND d.attempt_id=b.attempt_id
           AND d.source_id=b.source_id AND d.kind='HANDBACK'
      JOIN orders.failed_delivery_source f ON f.id=b.source_id AND f.environment='TEST'
      JOIN orders.delivery_restriction_revision r ON (r.parcel_id,r.revision)=(i.parcel_id,i.restriction_revision)
      JOIN orders.terminal_delivery_revision t ON (t.shipment_id,t.parcel_id)=(i.shipment_id,i.parcel_id)
      JOIN orders.terminal_delivery_source ts ON ts.reference=t.source_reference
           AND ts.environment='TEST' AND ts.schema_version='TERMINAL_DELIVERY_SOURCE_1'
           AND ts.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND ts.policy_version='1'
     WHERE i.revision_id=a.revision_id AND i.shipment_id=p_shipment AND r.shipment_id=p_shipment
       AND tx NOT IN (i.xmin,j.xmin,b.xmin,h.xmin,d.xmin,f.xmin,r.xmin,t.xmin,ts.xmin)
       AND i.handback_receipt_ref<>'00000000-0000-0000-0000-000000000000'::uuid
       AND r.booking_operation_key=a.current_booking_ref AND t.booking_operation_key=a.current_booking_ref
       AND r.policy_reference='M3-OPS09A-LOCAL-20261204' AND r.policy_version='1'
       AND r.restriction_disposition='CLEAR' AND r.hold_disposition='CLEAR'
       AND r.cancellation_disposition='CLEAR' AND r.return_disposition='CLEAR'
       AND t.observation='NONE' AND t.revision=1
       AND NOT EXISTS (SELECT FROM orders.delivery_restriction_revision newer
                       WHERE newer.parcel_id=i.parcel_id AND newer.revision>r.revision)
       AND NOT EXISTS (SELECT FROM orders.terminal_delivery_revision newer
                       WHERE newer.parcel_id=i.parcel_id AND newer.revision>t.revision)
       AND NOT EXISTS (SELECT FROM orders.delivery_attempt finished WHERE finished.parcel_id=i.parcel_id)
       AND NOT EXISTS (SELECT FROM orders.delivery_pod_evidence pod WHERE pod.parcel_id=i.parcel_id);
    RETURN matched=n AND (actual=p_expected) IS TRUE;
END $route$;
REVOKE ALL ON FUNCTION orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)
    FROM PUBLIC,"${runtimeRole}";
RESET ROLE;
