-- TEST only. Keep the existing INVOKER signatures and table privileges.
-- There is no Orders-side authority to produce a physical handback.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='orders';
    IF current_database() !~ '^task_c_[a-f0-9]{32}$'
       OR writer IS DISTINCT FROM (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR to_regprocedure('orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)') IS NULL
       OR NOT has_function_privilege('${runtimeRole}','pg_catalog.set_config(text,text,boolean)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','orders.guard_shipment_action()','EXECUTE')
    THEN RAISE EXCEPTION 'RETURN_DECISION_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    IF NOT has_function_privilege('${runtimeRole}','pg_catalog.pg_advisory_xact_lock(integer,integer)','EXECUTE')
    THEN RAISE EXCEPTION 'CANCEL_LOCK_REQUIRED' USING ERRCODE='42501'; END IF;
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
            (parent.decision IN ('REQUESTED','CANCELLED') AND NEW.previous_decision_ref IS NULL AND NEW.handback_receipt_ref IS NULL)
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

    -- Cancellation is effective for the whole fresh Drop-off shipment only.
    -- Intake takes the same transaction lock. Re-read after waiting and at commit.
    IF NEW.decision='CANCELLED' THEN
        IF NEW.kind<>'CANCEL' OR NEW.revision<>1 OR NEW.requester_id<>NEW.actor_id
           OR NEW.reason_code<>'CUSTOMER_REQUEST'
        THEN RAISE EXCEPTION 'CANCEL_COMMAND_INVALID' USING ERRCODE='23514'; END IF;
        session_ref:=nullif(current_setting('argopost.cancel_session',true),'')::uuid;
        IF session_ref IS NULL OR NOT EXISTS (
            SELECT FROM identity.customer_auth_session c
            JOIN identity.user_account u ON u.id=c.account_id AND u.auth_version=c.auth_version
            JOIN identity.customer_identifier i ON i.account_id=u.id AND i.exact_email=u.email
            WHERE c.id=session_ref AND u.id=NEW.actor_id AND u.status='ACTIVE' AND u.email_verified
              AND i.status='ACTIVE' AND c.revoked_at IS NULL AND c.created_at<=clock_timestamp()
              AND least(c.absolute_expires_at,c.idle_expires_at)>clock_timestamp()
            FOR SHARE OF c,u,i)
        THEN RAISE EXCEPTION 'CANCEL_SESSION_REQUIRED' USING ERRCODE='42501'; END IF;
        IF EXISTS (SELECT FROM orders.pilot_shipment WHERE id=NEW.shipment_id AND owner_type='BUSINESS') THEN
            PERFORM pg_advisory_xact_lock(730023,1);
            PERFORM pg_advisory_xact_lock(730022,1);
            PERFORM pg_advisory_xact_lock(730035,1);
        END IF;
        PERFORM pg_advisory_xact_lock(730021,1);
        -- Disposable PG only. Reject older, same-transaction and wrapped transaction
        -- IDs. The isolated pilot admits no other payment or adjustment ledger.
        IF pg_current_xact_id()::text::bigint>=4294967296
           OR EXISTS (SELECT FROM pg_class c WHERE c.relnamespace='finance'::regnamespace
                       AND c.relkind IN ('r','p','f') AND c.relname<>'pilot_shipping_obligation')
           OR NOT EXISTS (
            SELECT FROM orders.pilot_shipment s
            JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.consumed_by=s.id
            JOIN finance.pilot_shipping_obligation f ON f.shipment_id=s.id AND f.quote_id=q.id
            JOIN pg_proc g ON g.oid='orders.guard_shipment_action()'::regprocedure
            WHERE s.id=NEW.shipment_id AND s.booking_state='CONFIRMED' AND s.carrier_state='NOT_ACCEPTED'
              AND g.xmin::text::bigint>2 AND s.xmin::text::bigint>g.xmin::text::bigint
              AND s.xmin<>pg_current_xact_id()::xid
              AND nullif(btrim(q.drop_off_code),'') IS NOT NULL
              AND to_jsonb(q)->>'cod_selection' IS NULL AND to_jsonb(q)->>'pickup_selection' IS NULL
              AND f.state='UNPAID' AND f.currency='VND' AND f.amount_vnd=s.total_vnd AND f.amount_vnd=q.total_vnd
              AND f.owner_type=s.owner_type AND f.owner_id IS NOT DISTINCT FROM s.owner_id
              AND f.organization_id IS NOT DISTINCT FROM s.organization_id
              AND f.facility_id IS NOT DISTINCT FROM s.facility_id
              AND ((s.owner_type='PERSONAL' AND s.owner_id=NEW.actor_id)
                OR (s.owner_type='BUSINESS' AND EXISTS (
                    SELECT FROM merchant.facility m WHERE m.organization_id=s.organization_id
                      AND m.id=s.facility_id AND m.state='ACTIVE')
                    AND merchant.contact_scope(s.organization_id,NEW.actor_id,s.facility_id,'shipment.actions.manage')
                    AND NOT EXISTS (SELECT FROM orders.organization_claim_intake
                        WHERE organization_id=s.organization_id AND shipment_id=s.id)))
              AND NOT EXISTS (SELECT FROM dispatch.pilot_intake_acceptance WHERE shipment_id=s.id)
              AND NOT EXISTS (SELECT FROM dispatch.pilot_custody WHERE shipment_id=s.id))
        THEN RAISE EXCEPTION 'CANCEL_NOT_ELIGIBLE' USING ERRCODE='23514'; END IF;
        IF TG_WHEN='AFTER' AND EXISTS (
            SELECT FROM orders.pilot_parcel p WHERE p.shipment_id=NEW.shipment_id AND NOT EXISTS (
                SELECT FROM orders.shipment_action_item i
                JOIN orders.delivery_restriction_revision r ON r.parcel_id=i.parcel_id
                    AND r.shipment_id=i.shipment_id AND r.revision=i.restriction_revision
                WHERE i.revision_id=NEW.revision_id AND i.parcel_id=p.id
                  AND r.revision=1 AND r.source_kind='BOOKING_BASELINE'
                  AND r.policy_reference='M3-OPS09A-LOCAL-20261204' AND r.policy_version='1'
                  AND r.restriction_disposition='CLEAR' AND r.hold_disposition='CLEAR'
                  AND r.cancellation_disposition='CLEAR' AND r.return_disposition='CLEAR'))
        THEN RAISE EXCEPTION 'CANCEL_EXACT_CLEAR_PARCELS_REQUIRED' USING ERRCODE='23514'; END IF;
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
        IF NEW.revision<>1 OR NEW.decision NOT IN ('REQUESTED','CANCELLED') OR NEW.actor_id<>NEW.requester_id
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
                WHERE i.parcel_id=item.parcel_id AND i.revision_id<>NEW.revision_id AND a.decision IN ('REQUESTED','APPROVED','CANCELLED')
                  AND NOT EXISTS (SELECT FROM orders.shipment_action_revision b
                                  WHERE b.action_id=a.action_id AND b.revision>a.revision))
        THEN RAISE EXCEPTION 'ACTION_PARCEL_CONFLICT' USING ERRCODE='23514'; END IF;
    END LOOP;
    RETURN NULL;
END $guard$;
COMMENT ON FUNCTION orders.guard_shipment_action() IS 'V95.21 PRE_INTAKE_CANCEL_TEST';
RESET ROLE;
