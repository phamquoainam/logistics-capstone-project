-- L011 LOCAL/TEST. Source assembly after storage, scope and read only. No target activation.

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM',
 'TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM',
 'RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM','LINEHAUL_INCIDENT_REPORT','LINEHAUL_INCIDENT_HANDLE','LINEHAUL_REROUTE_APPROVE',
 'PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM'));


ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_CONFIRM'));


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
 (operation='LINEHAUL_INCIDENT_HANDLE' AND permission='TRANSFER_INCIDENT_HANDLE') OR(operation='LINEHAUL_REROUTE_APPROVE' AND permission='TRANSFER_REROUTE') OR
 (operation IN('PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM') AND permission='PICKUP_RECEIVING_CONFIRM'));

-- L011. Project PickupReceivingHistory.Entry from immutable observations only.
-- Never re-resolve the current holder when replaying a committed response.
CREATE FUNCTION dispatch.pickup_station_entry(p_actor uuid,p_site uuid,p_key uuid,p_operation text,p_proof uuid)
RETURNS jsonb LANGUAGE plpgsql SET search_path=pg_catalog SET timezone='UTC' AS $$
DECLARE
    a dispatch.pickup_assignment;
    p dispatch.pickup_attempt;
    r dispatch.pickup_receiving_receipt;
    receiving jsonb;
    handoff jsonb;
    booked jsonb;
    collected jsonb;
    scans jsonb;
    items jsonb;
    receipt jsonb;
BEGIN
    SELECT * INTO STRICT p FROM dispatch.pickup_attempt
    WHERE action_id=p_proof AND kind='COLLECT' AND received;
    SELECT * INTO STRICT a FROM dispatch.pickup_assignment
    WHERE assignment_id=p.assignment_id AND assignment_version=p.assignment_version AND station_id=p_site;
    receiving:=jsonb_build_object('proofId',p_proof,'stationId',p_site,'actorId',p_actor);
    handoff:=jsonb_build_object('request',jsonb_build_object('id',a.request_id,'version',a.request_revision),
             'assignment',jsonb_build_object('id',a.assignment_id,'version',a.assignment_version),
             'shipmentId',a.shipment_id,'courierId',p.courier_id,'receivingStationId',p_site);
    SELECT jsonb_agg(jsonb_build_object('parcelId',parcel_id,'shipmentId',shipment_id) ORDER BY parcel_id)
      INTO booked FROM dispatch.pickup_assignment_item WHERE entry_id=a.entry_id;
    SELECT jsonb_agg(jsonb_build_object('parcel',jsonb_build_object('parcelId',parcel_id,'shipmentId',shipment_id),
             'courierId',p.courier_id,'custodyVersion',1) ORDER BY parcel_id)
      INTO collected FROM dispatch.pickup_attempt_item WHERE proof_id=p_proof;
    IF booked IS NULL OR collected IS NULL OR jsonb_array_length(booked)<>jsonb_array_length(collected)
    THEN RAISE EXCEPTION 'PICKUP_PROOF_REQUIRED' USING ERRCODE='23514'; END IF;

    IF p_operation='PICKUP_RECEIVING_CONFIRM' THEN
        SELECT * INTO STRICT r FROM dispatch.pickup_receiving_receipt
         WHERE actor_id=p_actor AND site_id=p_site AND operation_key=p_key AND proof_id=p_proof;
        SELECT jsonb_agg(jsonb_build_object('scanId',scan_id,
                   'parcel',jsonb_build_object('parcelId',parcel_id,'shipmentId',shipment_id),
                   'previousVersion',previous_version,'currentVersion',current_version) ORDER BY parcel_id)
          INTO items FROM dispatch.pickup_receiving_item WHERE receipt_id=r.id;
        IF items IS NULL OR jsonb_array_length(items)<>jsonb_array_length(booked)
        THEN RAISE EXCEPTION 'PICKUP_STATION_EXACT_SET_REQUIRED' USING ERRCODE='23514'; END IF;
        receipt:=jsonb_build_object('id',r.id,'movementId',r.movement_id,'receiving',receiving,
                 'handoff',handoff,'confirmedAt',r.occurred_at,'items',items);
    ELSIF p_operation IS DISTINCT FROM 'PICKUP_RECEIVING_SCAN' THEN
        RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
    END IF;
    SELECT jsonb_agg(jsonb_build_object('id',s.id,'receiving',receiving,
             'parcel',jsonb_build_object('parcelId',s.parcel_id,'shipmentId',s.shipment_id),
             'observedAt',s.observed_at,'labelSha256',s.label_sha256) ORDER BY s.parcel_id)
    INTO scans FROM dispatch.pickup_receiving_scan s
    WHERE s.proof_id=p_proof AND s.site_id=p_site AND s.actor_id=p_actor AND s.site_version=a.station_version
      AND ((r.id IS NULL AND s.operation_key=p_key)
       OR EXISTS(SELECT FROM dispatch.pickup_receiving_item i WHERE i.receipt_id=r.id AND i.scan_id=s.id));
    IF scans IS NULL OR jsonb_array_length(scans)<>coalesce(jsonb_array_length(items),1)
    THEN RAISE EXCEPTION 'PICKUP_SCAN_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN jsonb_build_object('key',p_key,'operation',p_operation,
        'target',jsonb_build_object('actorId',p_actor,'station',jsonb_build_object('id',p_site,'version',a.station_version),
           'request',handoff->'request','assignment',handoff->'assignment','proofId',p_proof,
           'attempt',jsonb_build_object('id',p.attempt_id,'version',p.attempt_version)),
        'proofCommittedAt',p.recorded_at,
        'proof',jsonb_build_object('proofId',p_proof,'handoff',handoff,'parcels',collected),
        'booked',booked,'scans',scans,'receipt',receipt,
        'tracking',CASE WHEN r.id IS NOT NULL THEN jsonb_build_object(
            'eventId',r.tracking_event_id,'shipmentId',r.shipment_id,'stationCode',r.station_code,
            'actorId',r.actor_id,'environment',r.environment,'occurredAt',r.occurred_at) END);
END $$;
REVOKE ALL ON FUNCTION dispatch.pickup_station_entry(uuid,uuid,uuid,text,uuid) FROM PUBLIC,"${runtimeRole}";

-- Orders supplies the generated Pickup-only event key and reciprocal constraint.
-- Until both validated bindings exist even a privileged caller cannot confirm a load.
CREATE FUNCTION dispatch.pickup_tracking_bound() RETURNS boolean
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT EXISTS (
   SELECT FROM pg_constraint back_link
    JOIN pg_constraint forward_link ON forward_link.conrelid=back_link.confrelid
                                  AND forward_link.confrelid=back_link.conrelid
    JOIN pg_attribute generated_key ON generated_key.attrelid=back_link.confrelid
                                  AND generated_key.attnum=back_link.confkey[1]
   WHERE back_link.contype='f' AND back_link.convalidated AND back_link.condeferrable
     AND back_link.condeferred AND forward_link.contype='f' AND forward_link.convalidated
     AND back_link.conrelid='dispatch.pickup_receiving_receipt'::regclass
     AND back_link.confrelid='orders.pilot_tracking_event'::regclass
     AND generated_key.attgenerated IN ('s','v') AND generated_key.atttypid='uuid'::regtype
     AND (SELECT array_agg(attname::text ORDER BY pos) FROM unnest(back_link.conkey) WITH ORDINALITY k(num,pos)
          JOIN pg_attribute ON attrelid=back_link.conrelid AND attnum=k.num)
          =ARRAY['tracking_event_id','shipment_id']
     AND (SELECT array_agg(attname::text ORDER BY pos) FROM unnest(back_link.confkey) WITH ORDINALITY k(num,pos)
          JOIN pg_attribute ON attrelid=back_link.confrelid AND attnum=k.num)
          =ARRAY[generated_key.attname::text,'shipment_id']
     AND (SELECT array_agg(attname::text ORDER BY pos) FROM unnest(forward_link.conkey) WITH ORDINALITY k(num,pos)
          JOIN pg_attribute ON attrelid=forward_link.conrelid AND attnum=k.num)
          =ARRAY[generated_key.attname::text,'shipment_id','station_code','actor_id','environment','occurred_at']
     AND (SELECT array_agg(attname::text ORDER BY pos) FROM unnest(forward_link.confkey) WITH ORDINALITY k(num,pos)
          JOIN pg_attribute ON attrelid=forward_link.confrelid AND attnum=k.num)
          =ARRAY['tracking_event_id','shipment_id','station_code','actor_id','environment','occurred_at']
 )
$$;
REVOKE ALL ON FUNCTION dispatch.pickup_tracking_bound() FROM PUBLIC,"${runtimeRole}";

CREATE OR REPLACE FUNCTION dispatch.check_station_command_completion() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;r dispatch.station_manifest_revision;items JSONB;ref JSONB;BEGIN
 IF NEW.operation IN ('PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM') THEN
  IF NEW.permission IS DISTINCT FROM 'PICKUP_RECEIVING_CONFIRM'
    OR NEW.facts->'admission' IS DISTINCT FROM dispatch.pickup_receiving_admit(
      NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,NEW.site_id,TRUE)
    OR NEW.input_digest IS DISTINCT FROM sha256(convert_to(jsonb_build_array(
      'PICKUP_STATION_1',NEW.actor_id,NEW.site_id,NEW.environment,NEW.operation,NEW.facts->'command')::text,'UTF8'))
    OR NEW.result IS DISTINCT FROM dispatch.pickup_station_entry(
      NEW.actor_id,NEW.site_id,NEW.operation_key,NEW.operation,NEW.target_id)
    OR NOT EXISTS(SELECT FROM dispatch.station_command_audit a WHERE a.id=NEW.audit_id
      AND (a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,
           a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at)
        =(NEW.actor_id,NEW.site_id,NEW.operation_key,NEW.session_id,NEW.security_version,NEW.request_id,
           NEW.operation,NEW.target_id,NEW.result_version,NEW.input_digest,NEW.created_at))
  THEN RAISE EXCEPTION 'PICKUP_COMMAND_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
  IF NEW.operation='PICKUP_RECEIVING_SCAN' THEN
    IF NOT EXISTS(SELECT FROM dispatch.pickup_receiving_scan s WHERE s.operation_key=NEW.operation_key
       AND s.actor_id=NEW.actor_id AND s.site_id=NEW.site_id AND s.proof_id=NEW.target_id
       AND s.observed_at=NEW.created_at AND s.xmin=pg_current_xact_id()::xid)
    THEN RAISE EXCEPTION 'PICKUP_SCAN_REQUIRED' USING ERRCODE='23514'; END IF;
  ELSIF NOT dispatch.pickup_tracking_bound() OR NOT EXISTS(
       SELECT FROM dispatch.pickup_receiving_receipt pr WHERE pr.operation_key=NEW.operation_key
        AND pr.actor_id=NEW.actor_id AND pr.site_id=NEW.site_id AND pr.proof_id=NEW.target_id
        AND pr.occurred_at=NEW.created_at AND pr.xmin=pg_current_xact_id()::xid)
  THEN RAISE EXCEPTION 'PICKUP_STATION_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
  RETURN NULL;
 END IF;
 IF NEW.operation='LINEHAUL_REROUTE_APPROVE' THEN PERFORM dispatch.linehaul_reroute_complete(NEW);RETURN NULL;END IF;
 IF NEW.operation='LINEHAUL_INCIDENT_HANDLE' THEN PERFORM dispatch.linehaul_incident_case_complete(NEW);RETURN NULL;END IF;
 IF NEW.operation='LINEHAUL_INCIDENT_REPORT' THEN PERFORM dispatch.linehaul_incident_complete(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') THEN PERFORM dispatch.station_release_complete_command(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') THEN PERFORM dispatch.linehaul_complete_transport(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') THEN PERFORM dispatch.linehaul_complete_receiving(NEW);RETURN NULL;END IF;
 IF NEW.operation LIKE 'HANDOVER_%' THEN PERFORM dispatch.linehaul_complete_handover(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('TRIP_CREATE','TRIP_REASSIGN') THEN PERFORM dispatch.linehaul_complete_command(NEW);RETURN NULL;END IF;
 PERFORM dispatch.station_require_authority(NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,NEW.site_id,NEW.permission);
 IF NEW.operation='SORT_CONFIRM' THEN
  PERFORM dispatch.station_require_sort_facts(NEW.site_id,NEW.environment,NEW.facts);
  IF NOT EXISTS(SELECT 1 FROM dispatch.station_sort_decision d WHERE d.id=NEW.target_id AND d.site_id=NEW.site_id AND d.actor_id=NEW.actor_id AND d.operation_key=NEW.operation_key AND d.version=NEW.result_version AND d.facts=NEW.facts AND d.decided_at=NEW.created_at) THEN RAISE EXCEPTION 'SORT_DECISION_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 ELSE
  PERFORM dispatch.station_require_coverage_window(NEW.facts->'coverage');
  SELECT * INTO m FROM dispatch.station_manifest WHERE id=NEW.target_id AND site_id=NEW.site_id;
  SELECT * INTO r FROM dispatch.station_manifest_revision WHERE manifest_id=NEW.target_id AND version=NEW.result_version;
  IF m.id IS NULL OR r.id IS NULL OR r.actor_id<>NEW.actor_id OR r.operation_key<>NEW.operation_key OR r.recorded_at<>NEW.created_at OR m.revision_id<>r.id OR m.version<>r.version OR m.state<>r.state OR m.route<>r.route THEN RAISE EXCEPTION 'MANIFEST_REVISION_REQUIRED' USING ERRCODE='23514';END IF;
  ref:=dispatch.station_manifest_reference(NEW.facts->'route');
  IF NOT dispatch.station_manifest_same_route(dispatch.station_manifest_route(NEW.site_id,NEW.environment,ref),r.route) THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
  SELECT coalesce(jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'decisionId',i.decision_id,'decisionVersion',i.decision_version,'handlingVersion',i.handling_version) ORDER BY i.parcel_id),'[]'::JSONB) INTO items FROM dispatch.station_manifest_item i WHERE i.revision_id=r.id;
  PERFORM dispatch.station_require_manifest_items(NEW.site_id,NEW.environment,r.route,items,NEW.facts->'items');
  IF EXISTS(SELECT 1 FROM dispatch.station_manifest_item i LEFT JOIN dispatch.station_parcel_allocation a ON a.parcel_id=i.parcel_id WHERE i.revision_id=r.id AND(a.parcel_id IS NULL OR a.manifest_id<>m.id OR a.site_id<>m.site_id OR a.decision_id<>i.decision_id OR a.decision_version<>i.decision_version OR a.state<>m.state))
   OR(SELECT count(*) FROM dispatch.station_parcel_allocation a WHERE a.manifest_id=m.id)<>jsonb_array_length(items)
   OR NEW.result->'manifest' IS DISTINCT FROM dispatch.station_manifest_json(m.id,r.id) THEN RAISE EXCEPTION 'MANIFEST_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
  IF(NEW.operation='MANIFEST_SEAL')<>(r.state='SEALED') OR(r.state='SEALED' AND(jsonb_array_length(items)=0 OR NOT EXISTS(SELECT 1 FROM dispatch.station_manifest_seal s WHERE s.manifest_id=m.id AND s.revision_id=r.id AND s.manifest_version=r.version AND s.actor_id=NEW.actor_id AND s.operation_key=NEW.operation_key AND s.sealed_at=NEW.created_at))) THEN RAISE EXCEPTION 'MANIFEST_SEAL_REQUIRED' USING ERRCODE='23514';END IF;
 END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit a WHERE a.id=NEW.audit_id AND ROW(a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at) IS NOT DISTINCT FROM ROW(NEW.actor_id,NEW.site_id,NEW.operation_key,NEW.session_id,NEW.security_version,NEW.request_id,NEW.operation,NEW.target_id,NEW.result_version,NEW.input_digest,NEW.created_at)) THEN RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;RETURN NULL;
END $$;

-- The workflow must hold CHANGE before it observes Orders and before locking
-- any parcel. Re-check the exact persisted selection; never accept actor, time,
-- recipient or owner facts in the caller's JSON.
CREATE FUNCTION dispatch.pickup_receiving_command(
    p_actor uuid,p_session uuid,p_auth bigint,p_request uuid,p_environment text,p_site uuid,
    p_key uuid,p_operation text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    prior dispatch.station_command_receipt;
    a dispatch.pickup_assignment;
    p dispatch.pickup_attempt;
    proof uuid;
    parcel uuid;
    selected uuid[];
    expected uuid[];
    identified jsonb;
    result_entry jsonb;
    digest bytea;
    stamp timestamptz;
    receipt_id uuid:=gen_random_uuid();
    movement uuid:=gen_random_uuid();
    audit_id uuid:=gen_random_uuid();
    zero_id constant uuid:='00000000-0000-0000-0000-000000000000';
    affected integer;
BEGIN
    admission:=dispatch.pickup_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,TRUE);
    IF p_request IS NULL OR p_request=zero_id OR p_key IS NULL OR p_key=zero_id
       OR p_operation IS NULL OR p_operation NOT IN ('PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM')
       OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    digest:=sha256(convert_to(jsonb_build_array('PICKUP_STATION_1',p_actor,p_site,p_environment,p_operation,p_input)::text,'UTF8'));
    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.station_command_receipt/v1:'||
            p_actor::text||':'||p_site::text||':'||p_key::text,0));
    SELECT * INTO prior FROM dispatch.station_command_receipt
      WHERE actor_id=p_actor AND site_id=p_site AND operation_key=p_key;
    IF FOUND THEN
        IF prior.input_digest IS DISTINCT FROM digest OR prior.operation<>p_operation OR prior.environment<>p_environment
        THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
        result_entry:=dispatch.pickup_receiving_read(p_actor,p_session,p_auth,p_environment,p_site,'COMMAND',
                                                     jsonb_build_object('key',p_key));
        IF admission IS DISTINCT FROM dispatch.pickup_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,TRUE)
        THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
        -- The receipt stays immutable. A retry never asks Orders for another event.
        RETURN jsonb_build_object('replayed',true,'entry',result_entry);
    END IF;
    BEGIN
        proof:=(p_input->>'proofId')::uuid;
        IF proof IS NULL OR proof=zero_id THEN RAISE EXCEPTION 'INVALID_PROOF'; END IF;
        IF p_operation='PICKUP_RECEIVING_SCAN' THEN
            parcel:=(p_input#>>'{parcel,parcelId}')::uuid;
            IF parcel IS NULL OR parcel=zero_id OR jsonb_typeof(p_input->'labelSha256') IS DISTINCT FROM 'string'
              OR p_input->>'labelSha256' !~ '^[0-9a-f]{64}$' THEN RAISE EXCEPTION 'INVALID_SCAN'; END IF;
        ELSE
            IF jsonb_typeof(p_input->'scanIds') IS DISTINCT FROM 'array'
            THEN RAISE EXCEPTION 'INVALID_SCANS'; END IF;
            SELECT array_agg(id::uuid ORDER BY id::uuid) INTO selected FROM jsonb_array_elements_text(p_input->'scanIds') v(id);
            IF selected IS NULL OR array_position(selected,NULL) IS NOT NULL OR zero_id=ANY(selected)
              OR cardinality(selected)<>(SELECT count(DISTINCT x) FROM unnest(selected) v(x))
            THEN RAISE EXCEPTION 'INVALID_SCANS'; END IF;
        END IF;
    EXCEPTION WHEN invalid_text_representation OR raise_exception THEN
        RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
    END;
    a:=dispatch.require_pickup_station_proof(proof,p_site,(admission->>'stationVersion')::bigint,p_actor);
    SELECT * INTO STRICT p FROM dispatch.pickup_attempt WHERE action_id=proof;
    identified:=jsonb_build_object('request',jsonb_build_object('id',a.request_id,'version',a.request_revision),
        'assignment',jsonb_build_object('id',a.assignment_id,'version',a.assignment_version),
        'attempt',jsonb_build_object('id',p.attempt_id,'version',p.attempt_version),
        'proofId',proof,'stationVersion',a.station_version);
    IF p_operation='PICKUP_RECEIVING_SCAN' THEN
        identified:=identified||jsonb_build_object('parcel',jsonb_build_object('parcelId',parcel,'shipmentId',a.shipment_id),
                                                    'labelSha256',p_input->>'labelSha256');
    ELSE
        identified:=identified||jsonb_build_object('scanIds',p_input->'scanIds');
    END IF;
    IF identified IS DISTINCT FROM p_input THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514'; END IF;
    stamp:=clock_timestamp();
    IF p_operation='PICKUP_RECEIVING_SCAN' THEN
        INSERT INTO dispatch.pickup_receiving_scan(id,actor_id,site_id,site_version,operation_key,
            proof_id,assignment_id,assignment_version,shipment_id,parcel_id,label_sha256,observed_at)
        VALUES(gen_random_uuid(),p_actor,p_site,a.station_version,p_key,
            proof,a.assignment_id,a.assignment_version,a.shipment_id,parcel,p_input->>'labelSha256',stamp);
    ELSE
        SELECT array_agg(s.id ORDER BY s.id) INTO expected
        FROM dispatch.pickup_receiving_scan s WHERE s.actor_id=p_actor AND s.site_id=p_site
          AND s.site_version=a.station_version AND s.proof_id=proof AND s.xmin<>pg_current_xact_id()::xid;
        IF expected IS DISTINCT FROM selected
          OR cardinality(expected)<>(SELECT count(*) FROM dispatch.pickup_attempt_item WHERE proof_id=proof)
        THEN RAISE EXCEPTION 'PICKUP_STATION_EXACT_SET_REQUIRED' USING ERRCODE='23514'; END IF;
        IF NOT dispatch.pickup_tracking_bound()
        THEN RAISE EXCEPTION 'PICKUP_TRACKING_UNAVAILABLE' USING ERRCODE='23514'; END IF;
        INSERT INTO dispatch.pickup_receiving_receipt(id,proof_id,attempt_id,attempt_version,request_id,request_revision,
            assignment_id,assignment_version,shipment_id,courier_id,actor_id,site_id,site_version,station_code,
            environment,operation_key,occurred_at,movement_id,tracking_event_id)
        SELECT receipt_id,proof,p.attempt_id,p.attempt_version,a.request_id,a.request_revision,
            a.assignment_id,a.assignment_version,a.shipment_id,p.courier_id,p_actor,p_site,a.station_version,s.code,
            p_environment,p_key,stamp,movement,gen_random_uuid() FROM dispatch.carrier_site s WHERE s.id=p_site;
        INSERT INTO dispatch.custody_movement(id,movement_kind,driver_id,environment,occurred_at,pickup_receipt_id)
            VALUES(movement,'PICKUP_STATION_RECEIVING',p.courier_id,p_environment,stamp,receipt_id);
        INSERT INTO dispatch.custody_movement_item(movement_id,parcel_id,shipment_id,previous_version,current_version)
            SELECT movement,i.parcel_id,i.shipment_id,1,2 FROM dispatch.pickup_attempt_item i WHERE i.proof_id=proof;
        INSERT INTO dispatch.pickup_receiving_item(receipt_id,movement_id,proof_id,parcel_id,shipment_id,scan_id,
            actor_id,site_id,site_version,previous_version,current_version)
            SELECT receipt_id,movement,proof,s.parcel_id,a.shipment_id,s.id,p_actor,p_site,a.station_version,1,2
            FROM dispatch.pickup_receiving_scan s WHERE s.id=ANY(expected);
        UPDATE dispatch.pilot_custody c SET current_holder_kind='SITE',current_site_code=c.station_code,
            current_courier_id=NULL,current_movement_id=movement,custody_version=2
        WHERE c.pickup_proof_id=proof AND c.custody_version=1 AND c.current_courier_id=p.courier_id
          AND c.current_holder_kind='COURIER' AND c.shipment_id=a.shipment_id;
        GET DIAGNOSTICS affected=ROW_COUNT;
        IF affected<>cardinality(expected) THEN RAISE EXCEPTION 'PICKUP_CUSTODY_CHANGED' USING ERRCODE='23514'; END IF;
    END IF;
    result_entry:=dispatch.pickup_station_entry(p_actor,p_site,p_key,p_operation,proof);
    INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_request,p_environment,
        p_operation,'PICKUP_RECEIVING_CONFIRM',digest,proof,p.attempt_version,result_entry,
        jsonb_build_object('command',identified,'admission',admission),audit_id,stamp);
    INSERT INTO dispatch.station_command_audit VALUES(audit_id,p_actor,p_site,p_key,p_session,p_auth,p_request,
        p_operation,proof,p.attempt_version,digest,stamp);
    IF admission IS DISTINCT FROM dispatch.pickup_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,TRUE)
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN jsonb_build_object('replayed',false,'entry',result_entry);
END $$;
REVOKE ALL ON FUNCTION dispatch.pickup_receiving_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.pickup_receiving_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    TO "${runtimeRole}";
