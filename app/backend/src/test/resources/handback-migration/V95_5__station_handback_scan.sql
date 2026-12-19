DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- TEST only. Scan admission must reuse the saved confirmation, never its current holder as proof.
-- Keep both external signatures. Separate private implementations have no Runtime privileges.
ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_original_read;
REVOKE ALL ON FUNCTION dispatch.handback_original_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
ALTER FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    RENAME TO handback_courier_command;
REVOKE ALL ON FUNCTION dispatch.handback_courier_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    command jsonb;
    operation_id uuid;
    expected jsonb;
    confirmation dispatch.handback_courier_confirmation;
    parcel uuid;
    receipt dispatch.station_command_receipt;
    original dispatch.station_handback_scan;
    result jsonb;
BEGIN
    IF p_mode IS DISTINCT FROM 'SCAN_RECEIPT' THEN
        RETURN dispatch.handback_original_read(p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false);
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR octet_length(p_input::text)>8192
       OR jsonb_typeof(p_input->'command') IS DISTINCT FROM 'object'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    command:=p_input->'command';
    operation_id:=(p_input->>'key')::uuid;
    parcel:=(command->>'parcel')::uuid;
    IF operation_id IS NULL OR operation_id='00000000-0000-0000-0000-000000000000' OR parcel IS NULL
       OR p_input IS DISTINCT FROM jsonb_build_object('key',operation_id,'command',command)
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.station_command_receipt/v1:'||
        p_actor::text||':'||p_site::text||':'||operation_id::text,0));
    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.handback_request/v1:'||
        (command->>'request')::uuid::text,0));
    SELECT c.* INTO confirmation FROM dispatch.handback_courier_confirmation c
      WHERE c.id=(command->>'confirmation')::uuid AND c.request_id=(command->>'request')::uuid
        AND c.courier_id<>p_actor AND c.site_id=p_site AND c.environment=p_environment
        AND c.site_version=(admission->>'stationVersion')::bigint
        AND c.xmin<>pg_current_xact_id()::xid AND c.confirmed_at<=transaction_timestamp();
    IF NOT FOUND THEN RAISE EXCEPTION 'HANDBACK_CONFIRMATION_REQUIRED' USING ERRCODE='23514'; END IF;
    expected:=dispatch.handback_designation(confirmation.request_id,p_site,confirmation.site_version,confirmation.courier_id);
    IF expected IS NULL OR jsonb_array_length(expected->'items')<>confirmation.item_count
       OR expected->>'shipment'<>confirmation.shipment_id::text
       OR NOT EXISTS (SELECT FROM jsonb_array_elements(expected->'items') x WHERE x->>'parcel'=parcel::text)
       OR command IS DISTINCT FROM jsonb_build_object('confirmation',confirmation.id,'request',confirmation.request_id,
            'requestVersion',confirmation.request_revision,'stationVersion',confirmation.site_version,
            'shipment',confirmation.shipment_id,'parcel',parcel,
            'labelSha256',encode(sha256(convert_to('AP-P-'||replace(parcel::text,'-',''),'UTF8')),'hex'))
    THEN RAISE EXCEPTION 'HANDBACK_SCAN_MISMATCH' USING ERRCODE='23514'; END IF;

    SELECT r.* INTO receipt FROM dispatch.station_command_receipt r
     WHERE (r.actor_id,r.site_id,r.operation_key)=(p_actor,p_site,operation_id);
    IF NOT FOUND THEN
        IF EXISTS(SELECT FROM dispatch.station_command_audit a
                  WHERE (a.actor_id,a.site_id,a.operation_key)=(p_actor,p_site,operation_id))
           OR EXISTS(SELECT FROM dispatch.station_handback_scan s WHERE s.clerk_id=p_actor
               AND ((s.site_id=p_site AND s.operation_key=operation_id)
                    OR (s.confirmation_id=confirmation.id AND s.parcel_id=parcel)))
           OR EXISTS(SELECT FROM dispatch.station_handback_receipt r WHERE r.request_id=confirmation.request_id)
        THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
        result:=jsonb_build_object('state','VERIFIED_UNUSED','observedAt',transaction_timestamp());
    ELSE
        IF receipt.operation<>'HANDBACK_SCAN' OR receipt.target_id<>confirmation.request_id
           OR receipt.permission<>'STATION_HANDBACK_CONFIRM' OR receipt.environment<>p_environment
           OR receipt.facts->'command' IS DISTINCT FROM command
           OR receipt.facts->'admission'->'stationVersion' IS DISTINCT FROM admission->'stationVersion'
           OR receipt.input_digest IS DISTINCT FROM sha256(convert_to(jsonb_build_array(
                  'STATION_HANDBACK_1',p_actor,p_site,p_environment,'HANDBACK_SCAN',command)::text,'UTF8'))
        THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
        SELECT s.* INTO original FROM dispatch.station_handback_scan s
          JOIN dispatch.station_command_audit a ON a.id=receipt.audit_id
            AND (a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,
                 a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at)
              =(p_actor,p_site,operation_id,receipt.session_id,receipt.security_version,receipt.request_id,
                receipt.operation,receipt.target_id,receipt.result_version,receipt.input_digest,receipt.created_at)
         WHERE s.clerk_id=p_actor AND s.site_id=p_site AND s.operation_key=operation_id
           AND s.confirmation_id=confirmation.id AND s.parcel_id=parcel AND s.scanned_at=receipt.created_at
           AND s.label_sha256=command->>'labelSha256';
        IF NOT FOUND OR receipt.result->>'id' IS DISTINCT FROM original.id::text
           OR (receipt.result->>'scannedAt')::timestamptz IS DISTINCT FROM original.scanned_at
           OR (receipt.result-'id'-'scannedAt') IS DISTINCT FROM '{}'::jsonb
        THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
        result:=jsonb_build_object('state','RECORDED','result',receipt.result);
    END IF;
    IF admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false)
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN result;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM',
 'TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM',
 'RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM',
 'LINEHAUL_INCIDENT_REPORT','LINEHAUL_INCIDENT_HANDLE','LINEHAUL_REROUTE_APPROVE',
 'PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM','HANDBACK_COURIER_CONFIRM','HANDBACK_SCAN'));

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER',
 'LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM',
 'LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_CONFIRM',
 'DELIVERY_HANDBACK_CONFIRM','STATION_HANDBACK_CONFIRM'));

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
 (operation='HANDBACK_COURIER_CONFIRM' AND permission='DELIVERY_HANDBACK_CONFIRM') OR
 (operation='HANDBACK_SCAN' AND permission='STATION_HANDBACK_CONFIRM'));

CREATE FUNCTION dispatch.check_handback_scan_commit() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE recovered jsonb; confirmed_by uuid;
BEGIN
    SELECT courier_id INTO STRICT confirmed_by FROM dispatch.station_handback_scan s
     WHERE s.id=(NEW.result->>'id')::uuid AND s.xmin=pg_current_xact_id()::xid;
    PERFORM dispatch.require_handback_possession(NEW.target_id,NEW.site_id,confirmed_by,NEW.created_at);
    recovered:=dispatch.station_handback_read(NEW.actor_id,NEW.session_id,NEW.security_version,
        NEW.environment,NEW.site_id,'SCAN_RECEIPT',
        jsonb_build_object('key',NEW.operation_key,'command',NEW.facts->'command'));
    IF recovered IS DISTINCT FROM jsonb_build_object('state','RECORDED','result',NEW.result)
       OR NEW.result_version<>1 OR NEW.created_at<>transaction_timestamp()
       OR NEW.facts->'admission' IS DISTINCT FROM dispatch.handback_admit(
          NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,NEW.site_id,false)
       OR EXISTS(SELECT FROM dispatch.station_handback_receipt r WHERE r.request_id=NEW.target_id)
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.check_handback_scan_commit() FROM PUBLIC,"${runtimeRole}";

DROP TRIGGER station_command_completion ON dispatch.station_command_receipt;
CREATE CONSTRAINT TRIGGER station_command_completion AFTER INSERT ON dispatch.station_command_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.operation NOT IN ('HANDBACK_COURIER_CONFIRM','HANDBACK_SCAN'))
 EXECUTE FUNCTION dispatch.check_station_command_completion();
CREATE CONSTRAINT TRIGGER handback_scan_completion AFTER INSERT ON dispatch.station_command_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.operation='HANDBACK_SCAN')
 EXECUTE FUNCTION dispatch.check_handback_scan_commit();

-- Scan ID is generated by StationHandbackScans *after* locking the original key.
-- It is not part of the user's semantic input. The same key always returns the first ID.
CREATE FUNCTION dispatch.station_handback_command(p_actor uuid,p_session uuid,p_auth bigint,p_correlation uuid,
    p_environment text,p_site uuid,p_key uuid,p_operation text,p_command jsonb)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    command jsonb;
    selection jsonb;
    checked jsonb;
    admission jsonb;
    confirmation dispatch.handback_courier_confirmation;
    scan uuid;
    audit uuid:=gen_random_uuid();
    stamp timestamptz:=transaction_timestamp();
    result jsonb;
    digest bytea;
BEGIN
    IF p_operation IS DISTINCT FROM 'HANDBACK_SCAN' THEN
        RETURN dispatch.handback_courier_command(p_actor,p_session,p_auth,p_correlation,
            p_environment,p_site,p_key,p_operation,p_command);
    END IF;
    IF p_correlation IS NULL OR p_correlation='00000000-0000-0000-0000-000000000000'
       OR jsonb_typeof(p_command) IS DISTINCT FROM 'object'
       OR jsonb_typeof(p_command->'scan') IS DISTINCT FROM 'string'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    scan:=(p_command->>'scan')::uuid;
    IF scan='00000000-0000-0000-0000-000000000000' OR scan::text<>p_command->>'scan'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    command:=p_command-'scan';
    selection:=jsonb_build_object('key',p_key,'command',command);
    checked:=dispatch.station_handback_read(p_actor,p_session,p_auth,p_environment,p_site,'SCAN_RECEIPT',selection);
    IF checked->>'state'='RECORDED' THEN
        RETURN jsonb_build_object('replayed',true,'entry',checked->'result');
    END IF;
    IF checked->>'state' IS DISTINCT FROM 'VERIFIED_UNUSED'
       OR (checked->>'observedAt')::timestamptz IS DISTINCT FROM stamp
    THEN RAISE EXCEPTION 'HANDBACK_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    SELECT c.* INTO STRICT confirmation FROM dispatch.handback_courier_confirmation c
     WHERE c.id=(command->>'confirmation')::uuid;
    PERFORM dispatch.require_handback_possession(confirmation.request_id,p_site,confirmation.courier_id,stamp);
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false);
    IF admission->'stationVersion' IS DISTINCT FROM command->'stationVersion'
    THEN RAISE EXCEPTION 'HANDBACK_STATION_CHANGED' USING ERRCODE='23514'; END IF;
    result:=jsonb_build_object('id',scan,'scannedAt',stamp);
    digest:=sha256(convert_to(jsonb_build_array(
        'STATION_HANDBACK_1',p_actor,p_site,p_environment,p_operation,command)::text,'UTF8'));
    INSERT INTO dispatch.station_handback_scan(id,confirmation_id,request_id,shipment_id,parcel_id,courier_id,
        site_id,site_version,clerk_id,operation_key,label_sha256,scanned_at)
    VALUES(scan,confirmation.id,confirmation.request_id,confirmation.shipment_id,(command->>'parcel')::uuid,
        confirmation.courier_id,p_site,confirmation.site_version,p_actor,p_key,command->>'labelSha256',stamp);
    INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_correlation,
        p_environment,p_operation,'STATION_HANDBACK_CONFIRM',digest,confirmation.request_id,1,result,
        jsonb_build_object('command',command,'admission',admission),audit,stamp);
    INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,p_site,p_key,p_session,p_auth,p_correlation,
        p_operation,confirmation.request_id,1,digest,stamp);
    RETURN jsonb_build_object('replayed',false,'entry',result);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;
