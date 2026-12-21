-- BC-077 isolated TEST. V93 names the exact failed subset, V94 may have replaced
-- the assignment without changing the original Release or the physical holder.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)','EXECUTE')
       OR has_function_privilege('${runtimeRole}',
          'dispatch.handback_designation(uuid,uuid,bigint,uuid)','EXECUTE')
       OR NOT EXISTS (SELECT FROM pg_trigger WHERE tgrelid='dispatch.station_command_receipt'::regclass
           AND tgname='station_command_completion' AND tgdeferrable AND tginitdeferred AND tgqual IS NULL
           AND tgfoid='dispatch.check_station_command_completion()'::regprocedure)
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Private predicate. Never invoked by historical recovery. The existing Orders
-- callbacks still independently witness the exact release, restrictions and failure.
CREATE FUNCTION dispatch.require_handback_possession(p_request uuid,p_site uuid,p_courier uuid,p_stamp timestamptz)
RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE parcels uuid[]; item uuid; shipment uuid; owner_kind text; matched integer;
BEGIN
    SELECT array_agg(i.parcel_id ORDER BY i.parcel_id),r.shipment_id,s.owner_type
      INTO parcels,shipment,owner_kind
      FROM orders.handback_request r
      JOIN orders.handback_request_item i ON i.request_id=r.id
      JOIN orders.pilot_shipment s ON s.id=r.shipment_id AND s.booking_state='CONFIRMED'
     WHERE r.id=p_request AND r.courier_id=p_courier AND r.station_id=p_site AND r.created_at<=p_stamp
     GROUP BY r.shipment_id,s.owner_type,r.item_count HAVING count(*)=r.item_count;
    IF parcels IS NULL OR owner_kind IS NULL OR owner_kind NOT IN ('PERSONAL','BUSINESS')
       OR p_stamp IS NULL OR NOT isfinite(p_stamp)
    THEN RAISE EXCEPTION 'HANDBACK_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    IF owner_kind='BUSINESS' AND NOT EXISTS (
        SELECT FROM orders.pilot_shipment s
        JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.organization_id=s.organization_id
        JOIN orders.organization_booking_receipt b ON b.target_id=s.id AND b.quote_id=q.id
          AND b.organization_id=s.organization_id
        WHERE s.id=shipment AND q.owner_type='BUSINESS' AND q.consumed_by=s.id AND q.consumed_at IS NOT NULL
          AND q.cod_selection IS NULL AND NOT (s.quote_snapshot ? 'codSelection')
    ) OR EXISTS(SELECT FROM finance.cod_obligation f WHERE f.shipment_id=shipment)
    THEN RAISE EXCEPTION 'HANDBACK_NON_COD_REQUIRED' USING ERRCODE='23514'; END IF;

    FOREACH item IN ARRAY parcels LOOP
        PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||item::text,0));
    END LOOP;
    FOREACH item IN ARRAY parcels LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||item::text,0));
    END LOOP;
    FOREACH item IN ARRAY parcels LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment_revision/v1:'||item::text,0));
        PERFORM 1 FROM dispatch.pilot_custody h WHERE h.parcel_id=item FOR UPDATE;
    END LOOP;

    SELECT count(*) INTO matched
      FROM orders.handback_request_item i
      JOIN orders.failed_delivery_source f ON f.id=i.source_id AND f.environment='TEST'
      JOIN orders.failed_delivery_attempt a ON a.id=i.attempt_id AND a.source_id=f.id
        AND a.courier_confirmed AND a.failed_at<=p_stamp
      JOIN orders.failed_delivery_disposition d ON d.attempt_id=a.id AND d.request_id=i.request_id
        AND d.kind='HANDBACK' AND d.decided_at<=p_stamp
      JOIN orders.terminal_delivery_revision t ON t.parcel_id=i.parcel_id AND t.shipment_id=i.shipment_id
        AND t.revision=1 AND t.observation='NONE'
      JOIN orders.terminal_delivery_source ts ON ts.reference=t.source_reference AND ts.environment='TEST'
        AND ts.schema_version='TERMINAL_DELIVERY_SOURCE_1' AND ts.revision=1
        AND ts.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND ts.policy_version='1'
      JOIN LATERAL (SELECT rr.* FROM orders.delivery_restriction_revision rr
          WHERE rr.parcel_id=i.parcel_id AND rr.shipment_id=i.shipment_id
          ORDER BY rr.revision DESC LIMIT 1) restriction ON true
      JOIN dispatch.delivery_assignment_revision ar ON ar.parcel_id=i.parcel_id AND ar.shipment_id=i.shipment_id
        AND ar.assignment_id=a.assignment_id AND ar.assignment_version=a.assignment_version AND ar.observation='ACTIVE'
        AND ar.revision=(SELECT max(x.revision) FROM dispatch.delivery_assignment_revision x WHERE x.parcel_id=i.parcel_id)
      JOIN dispatch.delivery_assignment_source src ON src.reference=ar.source_reference AND src.environment='TEST'
        AND src.schema_version='DELIVERY_ASSIGNMENT_SOURCE_1' AND src.revision=1
        AND src.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND src.policy_version='1'
      JOIN dispatch.delivery_assignment active ON active.id=a.assignment_id AND active.version=a.assignment_version
        AND active.environment='TEST' AND active.state='ASSIGNED' AND active.site_id=p_site AND active.courier_id=p_courier
      JOIN dispatch.delivery_assignment original ON original.id=f.assignment_id AND original.version=f.assignment_version
        AND original.environment='TEST' AND original.state='ASSIGNED' AND original.site_id=p_site AND original.courier_id=p_courier
      JOIN dispatch.delivery_assignment_item load ON load.assignment_id=original.id AND load.assignment_version=original.version
        AND load.parcel_id=i.parcel_id AND load.shipment_id=i.shipment_id
      JOIN dispatch.custody_movement m ON m.id=f.movement_id AND m.delivery_assignment_id=original.id
        AND m.delivery_assignment_version=original.version AND m.movement_kind='STATION_DELIVERY_RELEASE'
        AND m.origin_site_id=p_site AND m.driver_id=p_courier AND m.environment='TEST' AND m.occurred_at<=a.failed_at
      JOIN dispatch.custody_movement_item moved ON moved.movement_id=m.id AND moved.parcel_id=i.parcel_id
        AND moved.shipment_id=i.shipment_id AND moved.previous_version=load.custody_version
        AND moved.current_version=load.custody_version+1 AND moved.current_version=f.custody_version
      JOIN dispatch.pilot_custody held ON held.parcel_id=i.parcel_id AND held.shipment_id=i.shipment_id
        AND held.current_movement_id=m.id AND held.custody_version=moved.current_version
        AND held.current_holder_kind='COURIER' AND held.current_courier_id=p_courier AND held.current_site_code IS NULL
      JOIN dispatch.delivery_release_confirmation o ON o.id=m.release_ops_confirmation_id AND o.side='OPS'
        AND o.assignment_id=original.id AND o.assignment_version=original.version AND o.operation_key=f.release_operation_id
      JOIN dispatch.delivery_release_confirmation c ON c.id=m.release_courier_confirmation_id AND c.side='COURIER'
        AND c.assignment_id=original.id AND c.assignment_version=original.version AND c.actor_id=p_courier
      JOIN dispatch.station_command_receipt r ON r.actor_id=o.actor_id AND r.site_id=p_site
        AND r.operation_key=o.operation_key AND r.operation='RELEASE_OPS_CONFIRM'
        AND r.target_id=original.id AND r.result_version=original.version AND (r.facts->>'movementId')::uuid=m.id
     WHERE i.request_id=p_request AND i.courier_id=p_courier AND i.shipment_id=shipment
       AND restriction.policy_reference='M3-OPS09A-LOCAL-20261204' AND restriction.policy_version='1'
       AND restriction.restriction_disposition='CLEAR' AND restriction.hold_disposition='CLEAR'
       AND restriction.cancellation_disposition='CLEAR' AND restriction.return_disposition='CLEAR'
       AND NOT EXISTS(SELECT FROM orders.terminal_delivery_revision x WHERE x.parcel_id=i.parcel_id AND x.revision<>1)
       AND NOT EXISTS(SELECT FROM orders.delivery_pod_evidence x WHERE x.parcel_id=i.parcel_id)
       AND NOT EXISTS(SELECT FROM orders.delivery_attempt x WHERE x.parcel_id=i.parcel_id)
       AND NOT EXISTS(SELECT FROM dispatch.delivery_assignment x
                       WHERE (x.id=active.id AND x.version>active.version) OR (x.id=original.id AND x.version>original.version))
       AND ((a.attempt_number=1 AND active.id=original.id AND active.version=original.version)
         OR (a.attempt_number=2 AND EXISTS(
             SELECT FROM dispatch.delivery_reattempt_link link
             JOIN orders.failed_delivery_attempt first_failure ON first_failure.id=link.attempt_id
               AND first_failure.attempt_number=1 AND first_failure.source_id=f.id
             JOIN orders.failed_delivery_disposition approval ON approval.id=link.decision_id
               AND approval.attempt_id=first_failure.id AND approval.kind='REATTEMPT_APPROVED'
             WHERE link.assignment_id=active.id AND link.assignment_version=active.version
               AND link.original_id=original.id AND link.original_version=original.version
               AND link.source_id=f.id AND link.parcel_id=i.parcel_id AND link.shipment_id=i.shipment_id
               AND link.movement_id=m.id AND link.custody_version=f.custody_version
               AND link.release_operation_id=f.release_operation_id)));
    IF matched<>cardinality(parcels)
    THEN RAISE EXCEPTION 'HANDBACK_POSSESSION_REQUIRED' USING ERRCODE='23514'; END IF;
END $$;
REVOKE ALL ON FUNCTION dispatch.require_handback_possession(uuid,uuid,uuid,timestamptz)
    FROM PUBLIC,"${runtimeRole}";

-- The existing V90 definitions are preserved for every other operation.
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM',
 'TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM',
 'RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM',
 'LINEHAUL_INCIDENT_REPORT','LINEHAUL_INCIDENT_HANDLE','LINEHAUL_REROUTE_APPROVE',
 'PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM','HANDBACK_COURIER_CONFIRM'));

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER',
 'LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM',
 'LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_CONFIRM',
 'DELIVERY_HANDBACK_CONFIRM'));

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_operation_permission;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_operation_permission CHECK(
 (operation='SORT_CONFIRM' AND permission='STATION_SORT_WRITE') OR
 (operation IN('MANIFEST_CREATE','MANIFEST_REPLACE') AND permission='STATION_MANIFEST_WRITE') OR
 (operation='MANIFEST_SEAL' AND permission='STATION_MANIFEST_SEAL') OR
 (operation IN('TRIP_CREATE','TRIP_REASSIGN') AND permission='TRANSFER_PREPARE') OR
 (operation IN('HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM') AND permission='TRANSFER_HANDOVER') OR
 (operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM') AND permission='LINEHAUL_HANDOVER') OR
 (operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') AND permission='LINEHAUL_TRANSPORT') OR
 (operation IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') AND permission='RECEIVING_CONFIRM') OR
 (operation IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM') AND permission='DELIVERY_RELEASE') OR
 (operation IN('RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') AND permission='DELIVERY_LOAD_CONFIRM') OR
 (operation='LINEHAUL_INCIDENT_REPORT' AND permission='LINEHAUL_INCIDENT_REPORT') OR
 (operation='LINEHAUL_INCIDENT_HANDLE' AND permission='TRANSFER_INCIDENT_HANDLE') OR
 (operation='LINEHAUL_REROUTE_APPROVE' AND permission='TRANSFER_REROUTE') OR
 (operation IN('PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM') AND permission='PICKUP_RECEIVING_CONFIRM') OR
 (operation='HANDBACK_COURIER_CONFIRM' AND permission='DELIVERY_HANDBACK_CONFIRM'));

CREATE FUNCTION dispatch.check_courier_handback_commit() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE recovered jsonb;
BEGIN
    PERFORM dispatch.require_handback_possession(NEW.target_id,NEW.site_id,NEW.actor_id,NEW.created_at);
    recovered:=dispatch.station_handback_read(NEW.actor_id,NEW.session_id,NEW.security_version,
        NEW.environment,NEW.site_id,'COURIER_RECEIPT',
        jsonb_build_object('key',NEW.operation_key,'command',NEW.facts->'command'));
    IF recovered IS DISTINCT FROM jsonb_build_object('state','RECORDED','result',NEW.result)
       OR NEW.result_version<>1 OR NEW.created_at<>transaction_timestamp()
       OR NEW.facts->'admission' IS DISTINCT FROM dispatch.handback_admit(
          NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,NEW.site_id,true)
       OR NOT EXISTS(SELECT FROM dispatch.handback_courier_confirmation c WHERE c.request_id=NEW.target_id
                     AND c.xmin=pg_current_xact_id()::xid AND c.id=(NEW.result->>'id')::uuid)
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.check_courier_handback_commit() FROM PUBLIC,"${runtimeRole}";

DROP TRIGGER station_command_completion ON dispatch.station_command_receipt;
CREATE CONSTRAINT TRIGGER station_command_completion AFTER INSERT ON dispatch.station_command_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.operation<>'HANDBACK_COURIER_CONFIRM')
 EXECUTE FUNCTION dispatch.check_station_command_completion();
CREATE CONSTRAINT TRIGGER courier_handback_completion AFTER INSERT ON dispatch.station_command_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.operation='HANDBACK_COURIER_CONFIRM')
 EXECUTE FUNCTION dispatch.check_courier_handback_commit();

-- Only the Courier arm is admitted in this increment. Scans and Station
-- confirmation remain closed. The holder is untouched.
CREATE FUNCTION dispatch.station_handback_command(p_actor uuid,p_session uuid,p_auth bigint,p_correlation uuid,
    p_environment text,p_site uuid,p_key uuid,p_operation text,p_command jsonb)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    selection jsonb;
    checked jsonb;
    admission jsonb;
    request_id uuid;
    confirmation uuid:=gen_random_uuid();
    audit uuid:=gen_random_uuid();
    stamp timestamptz:=transaction_timestamp();
    result jsonb;
    digest bytea;
BEGIN
    IF p_operation IS DISTINCT FROM 'HANDBACK_COURIER_CONFIRM' OR p_correlation IS NULL
       OR p_correlation='00000000-0000-0000-0000-000000000000'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    selection:=jsonb_build_object('key',p_key,'command',p_command);
    checked:=dispatch.station_handback_read(p_actor,p_session,p_auth,p_environment,p_site,'COURIER_RECEIPT',selection);
    IF checked->>'state'='RECORDED' THEN
        RETURN jsonb_build_object('replayed',true,'entry',checked->'result');
    END IF;
    IF checked->>'state' IS DISTINCT FROM 'VERIFIED_UNUSED'
       OR (checked->>'observedAt')::timestamptz IS DISTINCT FROM stamp
    THEN RAISE EXCEPTION 'HANDBACK_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    request_id:=(p_command->>'request')::uuid;
    PERFORM dispatch.require_handback_possession(request_id,p_site,p_actor,stamp);
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,true);
    IF admission->'stationVersion' IS DISTINCT FROM p_command->'stationVersion'
    THEN RAISE EXCEPTION 'HANDBACK_STATION_CHANGED' USING ERRCODE='23514'; END IF;
    result:=jsonb_build_object('id',confirmation,'confirmedAt',stamp);
    digest:=sha256(convert_to(jsonb_build_array(
         'STATION_HANDBACK_1',p_actor,p_site,p_environment,p_operation,p_command)::text,'UTF8'));
    INSERT INTO dispatch.handback_courier_confirmation(id,request_id,request_revision,shipment_id,courier_id,
        site_id,site_version,item_count,environment,operation_key,confirmed_at)
    VALUES(confirmation,request_id,1,(p_command->>'shipment')::uuid,p_actor,p_site,
        (p_command->>'stationVersion')::bigint,jsonb_array_length(p_command->'items'),p_environment,p_key,stamp);
    INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_correlation,
        p_environment,p_operation,'DELIVERY_HANDBACK_CONFIRM',digest,request_id,1,result,
        jsonb_build_object('command',p_command,'admission',admission),audit,stamp);
    INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,p_site,p_key,p_session,p_auth,p_correlation,
        p_operation,request_id,1,digest,stamp);
    checked:=dispatch.station_handback_read(p_actor,p_session,p_auth,p_environment,p_site,'COURIER_RECEIPT',selection);
    IF checked IS DISTINCT FROM jsonb_build_object('state','RECORDED','result',result)
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN jsonb_build_object('replayed',false,'entry',result);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;
