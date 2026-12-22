-- Group E / T14-CURRENT-ISOLATED-1. Test-only Orders prerequisites for
-- Dispatch's T14_CURRENT mode. Never a Station receipt or a Return approval.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='orders';
    IF current_database() !~ '^(task_c_[a-f0-9]{32}|argopost_admin_uat_[a-f0-9]{12})$'
       OR writer IS DISTINCT FROM (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR to_regclass('orders.handback_request_item') IS NULL
       OR NOT has_function_privilege('${runtimeRole}','pg_catalog.pg_advisory_xact_lock(bigint)','EXECUTE')
    THEN RAISE EXCEPTION 'RETURN_ACTION_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

CREATE TABLE orders.shipment_action_revision (
    revision_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    action_id uuid NOT NULL,
    revision bigint NOT NULL CHECK (revision>0),
    kind text NOT NULL CHECK (kind IN ('CANCEL','RETURN')),
    shipment_id uuid NOT NULL REFERENCES orders.pilot_shipment(id),
    current_booking_ref uuid NOT NULL,
    source_ref uuid NOT NULL,
    source_version bigint NOT NULL CHECK (source_version>0),
    reason_code text NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    decision text NOT NULL,
    origin_kind text,
    origin_ref uuid,
    origin_version bigint,
    requester_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    original_key uuid NOT NULL,
    content_digest bytea NOT NULL CHECK (octet_length(content_digest)=32),
    audit_id uuid NOT NULL UNIQUE,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (action_id,revision),
    UNIQUE (revision_id,shipment_id),
    UNIQUE (actor_id,original_key),
    CHECK ('00000000-0000-0000-0000-000000000000'::uuid NOT IN
        (revision_id,action_id,shipment_id,current_booking_ref,source_ref,requester_id,actor_id,original_key,audit_id)),
    CHECK (((kind='CANCEL' AND num_nonnulls(origin_kind,origin_ref,origin_version)=0)
        OR (kind='RETURN' AND origin_kind IN ('DROP_OFF','PICKUP') AND origin_ref IS NOT NULL
            AND origin_ref<>'00000000-0000-0000-0000-000000000000'::uuid AND origin_version>0)) IS TRUE)
);

CREATE TABLE orders.shipment_action_item (
    revision_id uuid NOT NULL,
    shipment_id uuid NOT NULL,
    parcel_id uuid NOT NULL,
    restriction_revision bigint NOT NULL,
    previous_decision_ref uuid REFERENCES orders.shipment_action_revision(revision_id),
    handback_receipt_ref uuid,
    PRIMARY KEY (revision_id,parcel_id),
    FOREIGN KEY (revision_id,shipment_id) REFERENCES orders.shipment_action_revision(revision_id,shipment_id),
    FOREIGN KEY (parcel_id,shipment_id) REFERENCES orders.pilot_parcel(id,shipment_id),
    FOREIGN KEY (parcel_id,restriction_revision) REFERENCES orders.delivery_restriction_revision(parcel_id,revision)
);
CREATE INDEX action_item_parcel ON orders.shipment_action_item(parcel_id,revision_id);

-- Only a request may be staged in this increment. No caller can append a
-- decision, claim a physical receipt, or add items after the request commits.
CREATE FUNCTION orders.guard_shipment_action() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
DECLARE item record;
BEGIN
    IF TG_OP<>'INSERT' OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'ACTION_IMMUTABLE' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='shipment_action_item' THEN
        IF NEW.previous_decision_ref IS NOT NULL OR NEW.handback_receipt_ref IS NOT NULL OR NOT EXISTS (
            SELECT FROM orders.shipment_action_revision a
            WHERE a.revision_id=NEW.revision_id AND a.shipment_id=NEW.shipment_id
              AND a.xmin=pg_current_xact_id()::xid)
        THEN RAISE EXCEPTION 'ACTION_ITEM_NOT_CURRENT' USING ERRCODE='23514'; END IF;
        RETURN NEW;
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
                WHERE i.parcel_id=item.parcel_id AND i.revision_id<>NEW.revision_id AND a.decision='REQUESTED'
                  AND NOT EXISTS (SELECT FROM orders.shipment_action_revision b
                                  WHERE b.action_id=a.action_id AND b.revision>a.revision))
        THEN RAISE EXCEPTION 'ACTION_PARCEL_CONFLICT' USING ERRCODE='23514'; END IF;
    END LOOP;
    RETURN NULL;
END $guard$;
REVOKE ALL ON FUNCTION orders.guard_shipment_action() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER action_request BEFORE INSERT ON orders.shipment_action_revision
    FOR EACH ROW EXECUTE FUNCTION orders.guard_shipment_action();
CREATE TRIGGER action_item BEFORE INSERT ON orders.shipment_action_item
    FOR EACH ROW EXECUTE FUNCTION orders.guard_shipment_action();
CREATE CONSTRAINT TRIGGER action_complete AFTER INSERT ON orders.shipment_action_revision
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION orders.guard_shipment_action();
CREATE TRIGGER immutable_action BEFORE UPDATE OR DELETE OR TRUNCATE ON orders.shipment_action_revision
    FOR EACH STATEMENT EXECUTE FUNCTION orders.guard_shipment_action();
CREATE TRIGGER immutable_action_item BEFORE UPDATE OR DELETE OR TRUNCATE ON orders.shipment_action_item
    FOR EACH STATEMENT EXECUTE FUNCTION orders.guard_shipment_action();

REVOKE ALL ON orders.shipment_action_revision,orders.shipment_action_item FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON orders.shipment_action_revision,orders.shipment_action_item TO "${runtimeRole}";

-- Identity must lock the session and the exact duty first. This function
-- proves only the Orders prerequisite. Dispatch independently verifies
-- committed receipt, Station, movement and current physical custody next.
CREATE FUNCTION orders.require_current_return_action(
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
                  WHERE r.action_id=p_action AND r.revision>p_revision)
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
REVOKE ALL ON FUNCTION orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)
    FROM PUBLIC,"${runtimeRole}";
