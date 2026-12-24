-- M52-REATTEMPT-POD-COMPATIBILITY-1, Owner-approved exact TEST amendment.
-- Keep the two existing owners, signatures, ACLs and all historical migrations.
DO $binding$
DECLARE writer name;
BEGIN
 SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR current_user IS DISTINCT FROM writer
    OR writer IS DISTINCT FROM (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='orders')
    OR NOT EXISTS(SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin AND NOT rolsuper
          AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
    OR pg_has_role('${runtimeRole}',writer,'MEMBER')
    OR NOT EXISTS(SELECT FROM platform.flyway_schema_history WHERE version='99' AND success)
    OR EXISTS(SELECT FROM platform.flyway_schema_history WHERE success AND version::numeric>99)
 THEN RAISE EXCEPTION 'REATTEMPT_POD_EXACT_TEST99_REQUIRED' USING ERRCODE='42501'; END IF;
END $binding$;
SET LOCAL ROLE identity_staff_writer;
DO $environment$ BEGIN
 IF identity.local_staff_environment_matches('TEST') IS NOT TRUE
 THEN RAISE EXCEPTION 'REATTEMPT_POD_TEST_REQUIRED' USING ERRCODE='42501'; END IF;
 EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));
END $environment$;

DO $patch$
DECLARE fn regprocedure:='dispatch.delivery_release_courier_read(uuid,uuid,bigint,text,text,jsonb)'::regprocedure;
 original text; amended text; metadata text;
BEGIN
 SELECT prosrc,jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text INTO STRICT original,metadata FROM pg_proc
 WHERE oid=fn AND proowner=(SELECT nspowner FROM pg_namespace WHERE nspname='dispatch') AND prosecdef
   AND proconfig=ARRAY['search_path=pg_catalog'] AND md5(prosrc)='087739656eed7fdf3a5eb1120bd0319f'
   AND has_function_privilege('${runtimeRole}',oid,'EXECUTE')
   AND NOT EXISTS(SELECT FROM aclexplode(coalesce(proacl,acldefault('f',proowner))) a
       WHERE a.grantee NOT IN(proowner,(SELECT oid FROM pg_roles WHERE rolname='${runtimeRole}')) OR a.is_grantable);
 amended:=replace(original,'DECLARE key UUID;',
   'DECLARE successor dispatch.delivery_reattempt_link; current_assignment dispatch.delivery_assignment;'
   ||' admission jsonb; driver_truth jsonb; assignment_source dispatch.delivery_assignment_source;'
   ||' movement dispatch.custody_movement; stamp timestamptz; key UUID;');
 amended:=replace(amended,$old$
  -- Authenticate before resolving private assignment existence. Site comes from
$old$,$new$
  -- V94 retains original physical custody. Resolve only its committed one-item successor.
  IF EXISTS(SELECT FROM dispatch.delivery_reattempt_link l WHERE l.assignment_id=assignment) THEN
   IF p_environment<>'TEST' THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514'; END IF;
   PERFORM pg_advisory_xact_lock_shared(730021,1);
   PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||parcel::text,0));
   PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||parcel::text,0));
   SELECT l.* INTO successor FROM dispatch.delivery_reattempt_link l
    WHERE l.assignment_id=assignment AND l.assignment_version=expected AND l.parcel_id=parcel AND l.shipment_id=shipment
      AND l.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid;
   SELECT a.* INTO current_assignment FROM dispatch.delivery_assignment a
    WHERE a.id=assignment AND a.version=expected AND a.environment=p_environment AND a.courier_id=p_actor
      AND a.state='ASSIGNED' AND a.operation='CREATE' AND a.version=1
      AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
      AND NOT EXISTS(SELECT FROM dispatch.delivery_assignment v WHERE v.id=a.id AND v.version>a.version);
   IF successor.assignment_id IS NULL OR current_assignment.id IS NULL
   THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514'; END IF;
   site:=current_assignment.site_id;
   PERFORM pg_advisory_xact_lock_shared(hashtextextended('dispatch.delivery_assignment_site/v1:'||p_environment||':'||site::text,0));
   PERFORM pg_advisory_xact_lock_shared(hashtextextended('dispatch.delivery_assignment/v1:'||assignment::text,0));
   PERFORM pg_advisory_xact_lock_shared(hashtextextended('dispatch.delivery_assignment_revision/v1:'||parcel::text,0));
   admission:=dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,site,'DELIVERY');
   driver_truth:=identity.linehaul_driver_snapshot(p_actor,p_environment);
   SELECT s.* INTO assignment_source FROM dispatch.delivery_assignment_source s WHERE s.environment=p_environment;
   IF driver_truth IS NULL OR assignment_source.reference IS NULL OR assignment_source.revision<>1
      OR assignment_source.schema_version<>'DELIVERY_ASSIGNMENT_SOURCE_1'
      OR assignment_source.policy_reference<>'M4-CURRENT-DELIVERY-FACTS-20261206' OR assignment_source.policy_version<>'1'
      OR (SELECT count(*) FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=assignment AND i.assignment_version=expected)<>1
      OR NOT EXISTS(SELECT FROM dispatch.delivery_assignment_item i JOIN dispatch.delivery_assignment_revision r
          ON r.parcel_id=i.parcel_id AND r.shipment_id=i.shipment_id AND r.assignment_id=i.assignment_id AND r.assignment_version=i.assignment_version
         WHERE i.assignment_id=assignment AND i.assignment_version=expected AND i.parcel_id=parcel AND i.shipment_id=shipment
           AND i.custody_version=successor.custody_version AND r.observation='ACTIVE' AND r.source_reference=assignment_source.reference
           AND r.revision=(SELECT max(v.revision) FROM dispatch.delivery_assignment_revision v WHERE v.parcel_id=parcel))
   THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514'; END IF;
   SELECT m.* INTO movement FROM dispatch.custody_movement m
    JOIN dispatch.delivery_assignment a ON a.id=successor.original_id AND a.version=successor.original_version
      AND a.site_id=site AND a.environment=p_environment AND a.courier_id=p_actor AND a.state='ASSIGNED'
    JOIN dispatch.delivery_assignment_item i ON i.assignment_id=a.id AND i.assignment_version=a.version
      AND i.parcel_id=parcel AND i.shipment_id=shipment
    JOIN dispatch.custody_movement_item moved ON moved.movement_id=m.id AND moved.parcel_id=parcel AND moved.shipment_id=shipment
      AND moved.previous_version=i.custody_version AND moved.current_version=i.custody_version+1 AND moved.current_version=successor.custody_version
    JOIN dispatch.pilot_custody held ON held.parcel_id=parcel AND held.shipment_id=shipment
      AND held.current_holder_kind='COURIER' AND held.current_courier_id=p_actor AND held.current_site_code IS NULL
      AND held.current_movement_id=m.id AND held.custody_version=moved.current_version
    JOIN dispatch.delivery_release_confirmation o ON o.id=m.release_ops_confirmation_id AND o.side='OPS'
      AND o.assignment_id=a.id AND o.assignment_version=a.version AND o.site_id=site AND o.environment=p_environment
      AND o.operation_key=successor.release_operation_id
    JOIN dispatch.delivery_release_confirmation c ON c.id=m.release_courier_confirmation_id AND c.side='COURIER'
      AND c.assignment_id=a.id AND c.assignment_version=a.version AND c.site_id=site AND c.environment=p_environment
      AND c.actor_id=p_actor AND c.actor_id<>o.actor_id
    JOIN dispatch.station_command_receipt r ON r.actor_id=o.actor_id AND r.site_id=o.site_id AND r.operation_key=o.operation_key
      AND r.operation='RELEASE_OPS_CONFIRM' AND r.target_id=a.id AND r.result_version=a.version
      AND (r.facts->>'movementId')::uuid=m.id
    JOIN dispatch.station_command_audit audit ON audit.id=r.audit_id
      AND ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
       IS NOT DISTINCT FROM ROW(r.actor_id,r.site_id,r.operation_key,r.session_id,r.security_version,r.request_id,r.operation,r.target_id,r.result_version,r.input_digest,r.created_at)
    WHERE m.id=successor.movement_id AND m.movement_kind='STATION_DELIVERY_RELEASE' AND m.environment=p_environment
      AND m.delivery_assignment_id=a.id AND m.delivery_assignment_version=a.version AND m.origin_site_id=site AND m.driver_id=p_actor
      AND NOT EXISTS(SELECT FROM dispatch.delivery_assignment v WHERE v.id=a.id AND v.version>a.version);
   IF movement.id IS NULL THEN RAISE EXCEPTION 'RELEASE_UNAVAILABLE' USING ERRCODE='23514'; END IF;
   IF admission IS DISTINCT FROM dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,site,'DELIVERY')
      OR driver_truth IS DISTINCT FROM identity.linehaul_driver_snapshot(p_actor,p_environment)
   THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
   RETURN jsonb_build_object('snapshot',jsonb_build_object('reference',jsonb_build_object('assignmentId',assignment,'assignmentVersion',expected),
     'siteId',site,'courierId',p_actor,'movementId',movement.id,'releasedAt',movement.occurred_at,
     'items',jsonb_build_array(jsonb_build_object('binding',jsonb_build_object('parcelId',parcel,'shipmentId',shipment),'custodyVersion',successor.custody_version))),
     'authorityFingerprint',encode(sha256(convert_to(jsonb_build_array(admission,driver_truth,assignment_source.reference,
        assignment_source.revision,to_jsonb(successor),movement.id,movement.occurred_at)::text,'UTF8')),'hex'));
  END IF;
  IF EXISTS(SELECT FROM dispatch.delivery_reattempt_link l WHERE l.original_id=assignment AND l.parcel_id=parcel)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514'; END IF;
  -- Authenticate before resolving private assignment existence. Site comes from
$new$);
 IF amended=original OR position('V94 retains original physical custody' IN amended)=0
 THEN RAISE EXCEPTION 'REATTEMPT_POD_EXACT_READER_REQUIRED' USING ERRCODE='23514'; END IF;
 EXECUTE replace(pg_get_functiondef(fn),original,amended);
 IF metadata IS DISTINCT FROM (SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text FROM pg_proc WHERE oid=fn)
 THEN RAISE EXCEPTION 'REATTEMPT_POD_READER_AUTHORITY_CHANGED' USING ERRCODE='42501'; END IF;
END $patch$;

DO $patch$
DECLARE fn regprocedure:='orders.guard_courier_delivery_metadata()'::regprocedure;
 original text; amended text; metadata text;
BEGIN
 SELECT prosrc,jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text INTO STRICT original,metadata FROM pg_proc
 WHERE oid=fn AND proowner=(SELECT nspowner FROM pg_namespace WHERE nspname='orders') AND NOT prosecdef
   AND proconfig=ARRAY['search_path=pg_catalog'] AND md5(prosrc)='c9e883d4706a544c3d7e9be50be0c4e4'
   AND NOT EXISTS(SELECT FROM aclexplode(coalesce(proacl,acldefault('f',proowner))) a WHERE a.grantee<>proowner OR a.is_grantable);
 amended:=replace(original,$old$
 snapshot:=proof->'snapshot';
$old$,$new$
 -- Enforce persisted failure history even if the application feature is subsequently disabled.
 IF EXISTS(SELECT FROM orders.failed_delivery_source s WHERE s.parcel_id=NEW.parcel_id AND s.shipment_id=NEW.shipment_id) THEN
  IF NOT EXISTS(SELECT FROM orders.failed_delivery_source s
    WHERE s.parcel_id=NEW.parcel_id AND s.shipment_id=NEW.shipment_id AND s.environment=NEW.environment
      AND s.courier_id=NEW.actor_id AND s.movement_id=NEW.release_movement_id AND s.custody_version=NEW.custody_version
      AND s.policy_reference='CUR-07' AND s.policy_version='2026-12-15'
      AND s.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
      AND NOT EXISTS(SELECT FROM orders.handback_request_item h WHERE h.source_id=s.id)
      AND (
       (s.assignment_id=NEW.assignment_id AND s.assignment_version=NEW.assignment_version
        AND NOT EXISTS(SELECT FROM orders.failed_delivery_attempt a WHERE a.source_id=s.id))
       OR EXISTS(SELECT FROM orders.failed_delivery_attempt a
         JOIN orders.failed_delivery_disposition d ON d.source_id=s.id AND d.attempt_id=a.id
         JOIN dispatch.delivery_reattempt_link l ON l.source_id=s.id AND l.attempt_id=a.id AND l.decision_id=d.id
          AND l.assignment_id=NEW.assignment_id AND l.assignment_version=NEW.assignment_version
          AND l.original_id=s.assignment_id AND l.original_version=s.assignment_version AND l.parcel_id=s.parcel_id AND l.shipment_id=s.shipment_id
          AND l.movement_id=s.movement_id AND l.custody_version=s.custody_version AND l.release_operation_id=s.release_operation_id
        WHERE a.source_id=s.id AND a.attempt_number=1 AND a.history_version=2 AND a.completion_version=1 AND a.courier_confirmed
          AND a.assignment_id=s.assignment_id AND a.assignment_version=s.assignment_version
          AND a.reason IN('RECIPIENT_ABSENT','RECIPIENT_RESCHEDULED')
          AND d.kind='REATTEMPT_APPROVED' AND d.revision=3 AND d.attempt_history=2
          AND d.decided_at>=a.failed_at AND d.decided_at<a.failed_at+interval '24 hours'
          AND d.decided_at<=clock_timestamp() AND clock_timestamp()<a.failed_at+interval '24 hours'
          AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
          AND d.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
          AND l.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
          AND NOT EXISTS(SELECT FROM orders.failed_delivery_attempt later WHERE later.source_id=s.id AND later.attempt_number<>1))
      )) THEN RAISE EXCEPTION 'COURIER_COMPLETION_FAILED_HISTORY_CONFLICT' USING ERRCODE='23514'; END IF;
 END IF;
 snapshot:=proof->'snapshot';
$new$);
 IF amended=original THEN RAISE EXCEPTION 'REATTEMPT_POD_EXACT_GUARD_REQUIRED' USING ERRCODE='23514'; END IF;
 EXECUTE replace(pg_get_functiondef(fn),original,amended);
 IF metadata IS DISTINCT FROM (SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text FROM pg_proc WHERE oid=fn)
 THEN RAISE EXCEPTION 'REATTEMPT_POD_GUARD_AUTHORITY_CHANGED' USING ERRCODE='42501'; END IF;
END $patch$;
