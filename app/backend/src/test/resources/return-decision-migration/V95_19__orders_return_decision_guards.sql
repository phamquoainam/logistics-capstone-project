-- TEST only. Keep the existing INVOKER signatures and table privileges.
-- There is no Orders-side authority to produce a physical handback.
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
       OR NOT has_function_privilege('${runtimeRole}','pg_catalog.set_config(text,text,boolean)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','orders.guard_shipment_action()','EXECUTE')
    THEN RAISE EXCEPTION 'RETURN_DECISION_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

CREATE OR REPLACE FUNCTION orders.guard_shipment_action() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
DECLARE
    item record;
    parent orders.shipment_action_revision;
    station uuid;
    session_ref uuid;
    auth_version bigint;
    expected jsonb;
    proof jsonb;
    supplied jsonb;
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'ACTION_IMMUTABLE' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='shipment_action_item' THEN
        SELECT * INTO parent FROM orders.shipment_action_revision a
         WHERE a.revision_id=NEW.revision_id AND a.shipment_id=NEW.shipment_id
           AND a.xmin=pg_current_xact_id()::xid;
        IF NOT FOUND OR NOT (
            (parent.decision='REQUESTED' AND NEW.previous_decision_ref IS NULL AND NEW.handback_receipt_ref IS NULL)
            OR (parent.decision='APPROVED' AND NEW.handback_receipt_ref IS NOT NULL
                AND NEW.handback_receipt_ref<>'00000000-0000-0000-0000-000000000000'::uuid AND EXISTS (
                SELECT FROM orders.shipment_action_revision p
                JOIN orders.shipment_action_item j ON j.revision_id=p.revision_id
                WHERE p.action_id=parent.action_id AND p.revision=1 AND p.decision='REQUESTED'
                  AND j.revision_id=NEW.previous_decision_ref AND j.parcel_id=NEW.parcel_id
                  AND j.restriction_revision=NEW.restriction_revision))
        ) THEN RAISE EXCEPTION 'ACTION_ITEM_NOT_CURRENT' USING ERRCODE='23514'; END IF;
        RETURN NEW;
    END IF;

    IF NEW.decision='APPROVED' THEN
        IF NEW.revision<>2 OR NEW.kind<>'RETURN' OR NEW.actor_id=NEW.requester_id
           OR NEW.reason_code<>'FAILED_DELIVERY'
        THEN RAISE EXCEPTION 'RETURN_APPROVAL_INVALID' USING ERRCODE='23514'; END IF;
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||NEW.action_id::text,0));
        SELECT * INTO parent FROM orders.shipment_action_revision p
          WHERE p.action_id=NEW.action_id AND p.revision=1 AND p.decision='REQUESTED'
            AND p.xmin<>pg_current_xact_id()::xid AND p.actor_id=p.requester_id
            AND (p.kind,p.shipment_id,p.requester_id,p.current_booking_ref,p.reason_code,p.source_ref,
                 p.source_version,p.origin_kind,p.origin_ref,p.origin_version) =
                (NEW.kind,NEW.shipment_id,NEW.requester_id,NEW.current_booking_ref,NEW.reason_code,NEW.source_ref,
                 NEW.source_version,NEW.origin_kind,NEW.origin_ref,NEW.origin_version);
        IF NOT FOUND OR EXISTS (
              SELECT FROM orders.shipment_action_revision a WHERE a.action_id=NEW.action_id
               AND a.revision>1 AND (TG_WHEN='BEFORE' OR a.revision_id<>NEW.revision_id))
        THEN RAISE EXCEPTION 'RETURN_REQUEST_STALE' USING ERRCODE='23514'; END IF;

        -- The local settings carry references only. T14_CURRENT verifies the real Identity session,
        -- current assignment to this case, original point, V69/V71, Station, movement and custody.
        session_ref:=nullif(current_setting('argopost.return_session',true),'')::uuid;
        auth_version:=nullif(current_setting('argopost.return_auth',true),'')::bigint;
        IF session_ref IS NULL OR auth_version IS NULL OR auth_version<1
           OR to_regprocedure('dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)') IS NULL
           OR to_regprocedure('identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)') IS NULL
        THEN RAISE EXCEPTION 'RETURN_PROOF_REQUIRED' USING ERRCODE='42501'; END IF;

        SELECT h.station_id,jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'designationId',h.id,
               'designationVersion',h.revision) ORDER BY i.parcel_id)
          INTO STRICT station,expected
          FROM orders.shipment_action_item i
          JOIN orders.handback_request_item b ON b.parcel_id=i.parcel_id AND b.shipment_id=i.shipment_id
          JOIN orders.handback_request h ON h.id=b.request_id AND h.shipment_id=b.shipment_id
         WHERE i.revision_id=parent.revision_id GROUP BY h.station_id;
        proof:=dispatch.station_handback_read(NEW.actor_id,session_ref,auth_version,'TEST',station,'T14_CURRENT',
                jsonb_build_object('actionId',parent.action_id,'revision',parent.revision,
                                   'shipmentId',parent.shipment_id,'expected',expected));
        IF jsonb_typeof(proof) IS DISTINCT FROM 'array'
           OR jsonb_array_length(proof)<>(SELECT count(*) FROM orders.shipment_action_item
                                         WHERE revision_id=parent.revision_id)
           OR jsonb_array_length(proof)=0
        THEN RAISE EXCEPTION 'RETURN_PROOF_REQUIRED' USING ERRCODE='42501'; END IF;
        IF TG_WHEN='BEFORE' THEN
            NEW.recorded_at:=clock_timestamp();
            RETURN NEW;
        END IF;

        -- Matching just receipt count is insufficient: one genuine receipt may cover many parcels.
        SELECT jsonb_agg(jsonb_build_array(i.parcel_id,i.handback_receipt_ref) ORDER BY i.parcel_id)
          INTO supplied FROM orders.shipment_action_item i WHERE i.revision_id=NEW.revision_id;
        IF supplied IS DISTINCT FROM (
            SELECT jsonb_agg(jsonb_build_array((e->>'parcelId')::uuid,(e->>'receiptId')::uuid)
                             ORDER BY (e->>'parcelId')::uuid) FROM jsonb_array_elements(proof) e)
        THEN RAISE EXCEPTION 'RETURN_RECEIPT_MISMATCH' USING ERRCODE='23514'; END IF;
        RETURN NULL;
    END IF;
    IF TG_WHEN='BEFORE' THEN
        IF NEW.revision<>1 OR NEW.decision<>'REQUESTED' OR NEW.actor_id<>NEW.requester_id
        THEN RAISE EXCEPTION 'ACTION_REQUEST_ONLY' USING ERRCODE='23514'; END IF;
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||NEW.action_id::text,0));
        IF NOT EXISTS (
            SELECT FROM orders.pilot_shipment s JOIN pricing.pilot_quote q ON q.id=s.quote_id
            WHERE s.id=NEW.shipment_id AND s.booking_state='CONFIRMED' AND q.consumed_by=s.id
              AND NEW.source_ref=coalesce(s.draft_id,s.organization_preparation_id)
              AND NEW.source_version=s.draft_version AND q.owner_type=s.owner_type AND to_jsonb(q)->>'cod_selection' IS NULL
              AND ((s.owner_type='PERSONAL' AND s.owner_id=NEW.requester_id AND EXISTS (
                    SELECT FROM orders.pilot_booking_receipt b WHERE b.shipment_id=s.id
                      AND b.owner_id=s.owner_id AND b.quote_id=q.id AND b.operation_key=NEW.current_booking_ref))
                OR (s.owner_type='BUSINESS' AND EXISTS (
                    SELECT FROM orders.organization_booking_receipt b WHERE b.target_id=s.id
                      AND b.organization_id=s.organization_id AND b.quote_id=q.id AND b.operation_key=NEW.current_booking_ref))))
        THEN RAISE EXCEPTION 'ACTION_BOOKING_REQUIRED' USING ERRCODE='23514'; END IF;
        NEW.recorded_at:=clock_timestamp();
        RETURN NEW;
    END IF;
    IF NOT EXISTS (SELECT FROM orders.shipment_action_item WHERE revision_id=NEW.revision_id)
    THEN RAISE EXCEPTION 'ACTION_ITEMS_REQUIRED' USING ERRCODE='23514'; END IF;
    FOR item IN SELECT * FROM orders.shipment_action_item WHERE revision_id=NEW.revision_id ORDER BY parcel_id LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.delivery_restriction_revision/v1:'||item.parcel_id::text,0));
        IF NOT EXISTS (SELECT FROM orders.delivery_restriction_revision r WHERE r.shipment_id=NEW.shipment_id
                AND r.parcel_id=item.parcel_id AND r.revision=item.restriction_revision
                AND r.booking_operation_key=NEW.current_booking_ref)
           OR EXISTS (SELECT FROM orders.delivery_restriction_revision r WHERE r.parcel_id=item.parcel_id
                AND r.revision>item.restriction_revision)
           OR EXISTS (SELECT FROM orders.shipment_action_item i
                JOIN orders.shipment_action_revision a ON a.revision_id=i.revision_id
                WHERE i.parcel_id=item.parcel_id AND i.revision_id<>NEW.revision_id AND a.decision IN ('REQUESTED','APPROVED')
                  AND NOT EXISTS (SELECT FROM orders.shipment_action_revision b
                                  WHERE b.action_id=a.action_id AND b.revision>a.revision))
        THEN RAISE EXCEPTION 'ACTION_PARCEL_CONFLICT' USING ERRCODE='23514'; END IF;
    END LOOP;
    RETURN NULL;
END $guard$;

-- Through commit, only this decider may recheck the original request while
-- its guarded approval is being staged. Committed decisions always close it.
CREATE OR REPLACE FUNCTION orders.require_current_return_action(
    p_actor uuid, p_action uuid, p_revision bigint, p_shipment uuid, p_expected jsonb
) RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $check$
DECLARE
    a orders.shipment_action_revision;
    item record;
    actual jsonb;
    matches integer;
    n integer:=0;
BEGIN
    IF current_setting('transaction_isolation')<>'read committed'
       OR num_nulls(p_actor,p_action,p_revision,p_shipment,p_expected)<>0
       OR p_actor='00000000-0000-0000-0000-000000000000'::uuid
       OR jsonb_typeof(p_expected)<>'array' THEN RETURN FALSE; END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||p_action::text,0));
    SELECT * INTO a FROM orders.shipment_action_revision r
        WHERE r.action_id=p_action AND r.xmin<>pg_current_xact_id()::xid
        ORDER BY r.revision DESC LIMIT 1;
    IF NOT FOUND OR a.revision<>p_revision OR a.shipment_id<>p_shipment
       OR a.kind<>'RETURN' OR a.decision<>'REQUESTED' OR a.requester_id=p_actor
       OR EXISTS (SELECT FROM orders.shipment_action_revision r
                  WHERE r.action_id=p_action AND r.revision>p_revision
                    AND NOT (r.xmin=pg_current_xact_id()::xid AND r.actor_id=p_actor
                             AND r.shipment_id=a.shipment_id AND r.requester_id=a.requester_id
                             AND r.revision=2 AND r.kind='RETURN' AND r.decision='APPROVED'))
    THEN RETURN FALSE; END IF;

    -- Never pick a return destination from the most recent Station.
    IF a.origin_kind='DROP_OFF' THEN
        IF NOT EXISTS (
            SELECT FROM dispatch.pilot_intake_acceptance i
            JOIN dispatch.carrier_site_version v ON (v.id,v.site_id)=(i.site_version_id,i.site_id)
            JOIN orders.pilot_shipment s ON s.id=i.shipment_id
            JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.consumed_by=s.id
            WHERE i.shipment_id=p_shipment AND i.site_id=a.origin_ref AND v.version=a.origin_version
              AND i.station_code=q.drop_off_code AND i.environment='TEST' AND i.inspection='MATCHED'
        ) THEN RETURN FALSE; END IF;
    ELSIF a.origin_kind='PICKUP' THEN
        IF to_regclass('orders.pickup_request_revision') IS NULL THEN RETURN FALSE; END IF;
        IF NOT EXISTS (SELECT FROM orders.pickup_request_revision r WHERE r.shipment_id=p_shipment
            AND r.operation='BOOK' AND r.request_id=a.origin_ref AND r.revision=a.origin_version
            AND r.revision=1 AND r.operation_key=a.current_booking_ref)
        THEN RETURN FALSE; END IF;
    ELSE RETURN FALSE;
    END IF;

    -- Read the actual set first. Never take keys or lock order from the supplied array.
    FOR item IN SELECT parcel_id FROM orders.shipment_action_item
                WHERE revision_id=a.revision_id ORDER BY parcel_id LOOP
        n:=n+1;
        PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||item.parcel_id::text,0));
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||item.parcel_id::text,0));
    END LOOP;
    IF n=0 OR n<>jsonb_array_length(p_expected) THEN RETURN FALSE; END IF;

    SELECT count(*),jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'designationId',h.id,
            'designationVersion',h.revision) ORDER BY i.parcel_id)
    INTO matches,actual
    FROM orders.shipment_action_item i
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
      AND h.xmin<>pg_current_xact_id()::xid AND d.xmin<>pg_current_xact_id()::xid
      AND r.booking_operation_key=a.current_booking_ref AND t.booking_operation_key=a.current_booking_ref
      AND r.policy_reference='M3-OPS09A-LOCAL-20261204' AND r.policy_version='1'
      AND r.restriction_disposition='CLEAR' AND r.hold_disposition='CLEAR'
      AND r.cancellation_disposition='CLEAR' AND r.return_disposition='CLEAR'
      AND t.observation='NONE' AND t.revision=1
      AND NOT EXISTS (SELECT FROM orders.delivery_restriction_revision newer
                      WHERE newer.parcel_id=i.parcel_id AND newer.revision>r.revision)
      AND NOT EXISTS (SELECT FROM orders.terminal_delivery_revision newer
                      WHERE newer.parcel_id=i.parcel_id AND newer.revision>t.revision)
      AND NOT EXISTS (SELECT FROM orders.delivery_attempt complete WHERE complete.parcel_id=i.parcel_id)
      AND NOT EXISTS (SELECT FROM orders.delivery_pod_evidence pod WHERE pod.parcel_id=i.parcel_id);
    RETURN matches=n AND (actual=p_expected) IS TRUE;
END $check$;
RESET ROLE;
