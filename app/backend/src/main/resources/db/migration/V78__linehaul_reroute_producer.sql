-- V78 WIP: complete the exact accepted Actual Reroute producer after frozen V77.
-- No new table, role, membership, target activation or policy seed.
-- This context stage adds one finite Ops action and one of the accepted two closed Runtime entrypoints.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;


DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;

ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE'));

SET LOCAL ROLE dispatch_network_writer;

ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;

ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE'));

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity'));END $$;

GRANT CREATE ON SCHEMA identity TO identity_staff_writer;

SET LOCAL ROLE identity_staff_writer;

CREATE OR REPLACE FUNCTION identity.prepare_workforce_site_change(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE a identity.user_account;sp identity.local_staff_principal;receipt identity.workforce_command_receipt;intent identity.workforce_scope_intent;
 target UUID;resource UUID;expected BIGINT;action TEXT;reason TEXT;h BYTEA;audit UUID;stamp TIMESTAMPTZ;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.workforce_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_input IS NULL OR jsonb_typeof(p_input)<>'object'
  OR (SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['accountId','effectiveFrom','effectiveTo','expectedVersion','grantId','operation','permission','reason','siteId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 BEGIN target:=(p_input->>'accountId')::UUID;expected:=(p_input->>'expectedVersion')::BIGINT;action:=p_input->>'operation';reason:=p_input->>'reason';
  IF target IS NULL OR target='00000000-0000-0000-0000-000000000000' OR expected IS NULL OR expected<1 OR action IS NULL OR action NOT IN('GRANT_SITE','REVOKE_SITE') OR reason IS NULL OR reason<>btrim(reason) OR length(reason) NOT BETWEEN 1 AND 500 OR reason ~ '[[:cntrl:]]' THEN RAISE EXCEPTION 'INVALID_SCOPE_INPUT';END IF;
  IF action='GRANT_SITE' THEN
   IF (p_input->>'siteId')::UUID IS NULL OR p_input->>'grantId' IS NOT NULL OR p_input->>'permission' IS NULL OR p_input->>'permission' NOT IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE')
    OR (p_input->>'effectiveFrom')::TIMESTAMPTZ IS NULL OR (p_input->>'effectiveTo')::TIMESTAMPTZ IS NULL OR (p_input->>'effectiveTo')::TIMESTAMPTZ<=(p_input->>'effectiveFrom')::TIMESTAMPTZ THEN RAISE EXCEPTION 'INVALID_SCOPE_INPUT';END IF;
  ELSE
   IF (p_input->>'grantId')::UUID IS NULL OR p_input->>'siteId' IS NOT NULL OR p_input->>'permission' IS NOT NULL OR p_input->>'effectiveFrom' IS NOT NULL OR p_input->>'effectiveTo' IS NOT NULL THEN RAISE EXCEPTION 'INVALID_SCOPE_INPUT';END IF;
  END IF;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END;
 IF target=p_actor THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 h:=sha256(convert_to(jsonb_build_array('WORKFORCE_SITE_V1',p_actor,p_realm,p_environment,p_input)::text,'UTF8'));
 SELECT * INTO receipt FROM identity.workforce_command_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
 IF receipt.operation_key IS NOT NULL THEN
  IF receipt.operation<>action OR receipt.target_id<>target OR receipt.payload_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  SELECT * INTO intent FROM identity.workforce_scope_intent WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
  RETURN jsonb_build_object('receipt',jsonb_build_object('operationId',p_key,'targetId',target,'operation',action,'committedVersion',receipt.result_version,'outcome','COMMITTED','replayed',TRUE),'assignmentId',receipt.resource_id,'purpose',intent.purpose);
 END IF;
 SELECT * INTO a FROM identity.user_account WHERE id=target FOR UPDATE;SELECT * INTO sp FROM identity.local_staff_principal WHERE account_id=target;
 IF sp.account_id IS NULL OR sp.purpose NOT IN('OPERATIONS','COURIER') OR sp.environment<>p_environment THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF action='GRANT_SITE' AND a.auth_version<>expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF sp.state<>'ACTIVE' OR a.status NOT IN('ACTIVE','DISABLED') OR (action='GRANT_SITE' AND a.status<>'ACTIVE') OR NOT identity.workforce_credential_version_bound(target)
  OR (action='GRANT_SITE' AND sp.purpose='COURIER' AND p_input->>'permission' NOT IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','DELIVERY_ASSIGNMENT_READ','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT')) OR(action='GRANT_SITE' AND sp.purpose='OPERATIONS' AND p_input->>'permission' IN('LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT')) THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
 resource:=CASE action WHEN 'GRANT_SITE' THEN gen_random_uuid() ELSE (p_input->>'grantId')::UUID END;stamp:=clock_timestamp();audit:=gen_random_uuid();
 INSERT INTO identity.workforce_command_receipt VALUES(p_actor,p_realm,p_key,p_session,p_auth,p_environment,action,h,target,resource,a.auth_version,a.auth_version+1,CASE action WHEN 'GRANT_SITE' THEN 201 ELSE 200 END,NULL,audit,stamp);
 INSERT INTO identity.workforce_audit VALUES(audit,p_actor,p_session,p_auth,p_realm,p_environment,target,action,p_key,h,reason,stamp);
 INSERT INTO identity.workforce_account_change VALUES(target,a.version,a.version+1,a.auth_version,a.auth_version+1,p_actor,p_realm,p_key,action,a.status,a.status,stamp);
 INSERT INTO identity.workforce_scope_intent VALUES(p_actor,p_realm,p_key,target,resource,sp.purpose,p_input);
 UPDATE identity.user_account SET version=version+1,auth_version=auth_version+1,updated_at=stamp WHERE id=target;
 UPDATE identity.auth_session SET revoked_at=stamp WHERE account_id=target AND revoked_at IS NULL;
 UPDATE identity.refresh_token SET revoked_at=stamp WHERE session_id IN(SELECT id FROM identity.auth_session WHERE account_id=target) AND revoked_at IS NULL;
 RETURN jsonb_build_object('receipt',jsonb_build_object('operationId',p_key,'targetId',target,'operation',action,'committedVersion',a.auth_version+1,'outcome','COMMITTED','replayed',FALSE),'assignmentId',resource,'purpose',sp.purpose);
END $$;

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity'));END $$;

REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;

SET LOCAL ROLE dispatch_network_writer;

CREATE OR REPLACE FUNCTION dispatch.grant_workforce_site(p_actor UUID,p_realm UUID,p_key UUID,p_target UUID,p_assignment UUID,p_site UUID,p_permission TEXT,p_from TIMESTAMPTZ,p_to TIMESTAMPTZ) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE stamp TIMESTAMPTZ;env TEXT;
BEGIN
 IF NOT identity.workforce_scope_intent_bound(p_actor,p_realm,p_key,p_target,p_assignment,p_site,p_permission,p_from,p_to,0) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);stamp:=clock_timestamp();env:=CASE WHEN identity.local_staff_environment_matches('LOCAL') THEN 'LOCAL' WHEN identity.local_staff_environment_matches('TEST') THEN 'TEST' END;
 IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site WHERE id=p_site) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF env IS NULL OR EXISTS(SELECT 1 FROM dispatch.operational_site_assignment WHERE account_id=p_target AND site_id=p_site AND permission=p_permission AND state='ACTIVE')
  OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version version WHERE version.site_id=p_site AND version.environment=env AND version.state='ACTIVE' AND (
  (p_permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE') AND 'SITE_READ'=ANY(version.capabilities))
  OR(p_permission='STATION_INTAKE' AND 'STATION_INTAKE'=ANY(version.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=p_site AND resource.type='STATION'))
  OR(p_permission IN('RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM') AND 'LINEHAUL_RECEIVING'=ANY(version.capabilities))
  OR(p_permission IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','TRANSFER_HANDOVER') AND(
   ('LINEHAUL_RECEIVING'=ANY(version.capabilities)) OR('STATION_INTAKE'=ANY(version.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=p_site AND resource.type='STATION')))))
   AND version.effective_from<=stamp AND (version.effective_to IS NULL OR version.effective_to>stamp)
   AND version.version=(SELECT max(v.version) FROM dispatch.carrier_site_version v WHERE v.site_id=p_site AND v.effective_from<=stamp)) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 INSERT INTO dispatch.workforce_assignment_receipt VALUES(p_actor,p_realm,p_key,p_target,p_assignment,p_site,p_permission,p_from,p_to,'GRANT_SITE',0,1,stamp);
 INSERT INTO dispatch.operational_site_assignment VALUES(p_assignment,p_target,p_site,p_permission,'ACTIVE',p_from,p_to,1);
 PERFORM identity.seal_workforce_site_change(p_actor,p_realm,p_key,p_target,p_assignment,1);
END $$;

CREATE OR REPLACE FUNCTION dispatch.guard_operational_site_assignment() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF current_user<>'dispatch_network_writer' OR TG_OP='DELETE' THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_WRITE_DENIED' USING ERRCODE='42501';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.workforce_assignment_receipt r WHERE r.assignment_id=NEW.id AND r.target_id=NEW.account_id AND r.site_id=NEW.site_id AND r.permission=NEW.permission
  AND r.effective_from=NEW.effective_from AND r.effective_to=NEW.effective_to AND r.result_version=NEW.version AND r.xmin::text=pg_current_xact_id()::text
  AND NEW.state=CASE r.operation WHEN 'GRANT_SITE' THEN 'ACTIVE' ELSE 'REVOKED' END
  AND identity.workforce_scope_intent_bound(r.actor_id,r.realm_id,r.operation_key,r.target_id,r.assignment_id,r.site_id,r.permission,r.effective_from,r.effective_to,r.original_version)) THEN
  PERFORM identity.lock_local_operations_staff_subject(NEW.account_id,TG_OP='INSERT');
 END IF;PERFORM pg_advisory_xact_lock(730021,1);
 IF TG_OP='INSERT' THEN
  IF NEW.state<>'ACTIVE' OR NEW.version<>1 OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version v WHERE v.site_id=NEW.site_id AND v.state='ACTIVE' AND (
  (NEW.permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE') AND 'SITE_READ'=ANY(v.capabilities))
  OR(NEW.permission='STATION_INTAKE' AND 'STATION_INTAKE'=ANY(v.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=NEW.site_id AND resource.type='STATION'))
  OR(NEW.permission IN('RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM') AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities))
  OR(NEW.permission IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','TRANSFER_HANDOVER') AND(
   ('LINEHAUL_RECEIVING'=ANY(v.capabilities)) OR('STATION_INTAKE'=ANY(v.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=NEW.site_id AND resource.type='STATION')))))
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=v.site_id AND x.effective_from<=NEW.effective_from) AND (v.effective_to IS NULL OR v.effective_to>NEW.effective_from)) THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_INVALID' USING ERRCODE='23514';END IF;
 ELSE
  IF OLD.state<>'ACTIVE' OR NEW.state<>'REVOKED' OR NEW.version<>OLD.version+1
  OR ROW(NEW.id,NEW.account_id,NEW.site_id,NEW.permission,NEW.effective_from,NEW.effective_to) IS DISTINCT FROM ROW(OLD.id,OLD.account_id,OLD.site_id,OLD.permission,OLD.effective_from,OLD.effective_to) THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_IMMUTABLE' USING ERRCODE='23514';END IF;
 END IF;RETURN NEW;
END $$;

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;



CREATE FUNCTION dispatch.linehaul_reroute_original_trip_json(p_trip UUID,p_version BIGINT) RETURNS JSONB
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('id',t.id,'code',t.code,'version',r.version,'state',dispatch.linehaul_lifecycle_state(t.id,r.version),'manifestId',t.manifest_id,'manifestVersion',t.manifest_version,
 'seal',jsonb_build_object('id',s.id,'manifestVersion',s.manifest_version,'sealedAt',s.sealed_at),'route',m.route,
 'assignment',jsonb_build_object('id',a.id,'version',a.version,'driverId',a.driver_id,'driverDisplayName',a.driver_name),
 'items',(SELECT jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'shipmentId',i.shipment_id,'barcode',NULL) ORDER BY i.parcel_id) FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id),
 'createdAt',t.created_at,'updatedAt',r.recorded_at,'provenance','LOCAL_TEST')
 FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_trip_revision r ON r.trip_id=t.id AND r.version=p_version
 JOIN dispatch.linehaul_trip_assignment a ON a.id=r.assignment_id AND a.trip_id=t.id
 JOIN dispatch.station_manifest m ON m.id=t.manifest_id JOIN dispatch.station_manifest_seal s ON s.id=t.seal_id WHERE t.id=p_trip
$$;

-- Current source proof only. Approval mutation/deferred completion follows later.
CREATE FUNCTION dispatch.linehaul_reroute_admit(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_sites UUID[])
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF p_environment IS NULL OR p_environment NOT IN('LOCAL','TEST')
  OR NOT coalesce(identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment),FALSE)
 THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);
 IF p_sites IS NULL OR cardinality(p_sites) NOT BETWEEN 1 AND 1803 OR array_position(p_sites,NULL) IS NOT NULL
  OR array_position(p_sites,'00000000-0000-0000-0000-000000000000'::UUID) IS NOT NULL
  OR EXISTS(SELECT 1 FROM unnest(p_sites)s(id) WHERE NOT EXISTS(
   SELECT 1 FROM dispatch.carrier_site resource JOIN dispatch.carrier_site_version v ON v.site_id=resource.id
   WHERE resource.id=s.id AND resource.type IN('STATION','HUB') AND v.environment=p_environment AND v.state='ACTIVE'
    AND v.provenance='SIMULATION' AND 'SITE_READ'=ANY(v.capabilities)
    AND v.effective_from<=clock_timestamp() AND(v.effective_to IS NULL OR v.effective_to>clock_timestamp())
    AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=resource.id AND x.effective_from<=clock_timestamp())))
  OR EXISTS(SELECT 1 FROM unnest(p_sites)s(id) CROSS JOIN unnest(ARRAY['SITE_READ','TRANSFER_READ','TRANSFER_REROUTE'])n(permission)
   WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.site_id=s.id
    AND g.permission=n.permission AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()))
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_reroute_effective_json(p_trip UUID,p_version BIGINT) RETURNS JSONB
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;revision dispatch.linehaul_trip_revision;a dispatch.linehaul_trip_assignment;
 m dispatch.station_manifest;route dispatch.linehaul_reroute_revision;leg JSONB;continuations JSONB;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;
 SELECT * INTO revision FROM dispatch.linehaul_trip_revision WHERE trip_id=p_trip AND version=p_version;
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=revision.assignment_id AND trip_id=p_trip;
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
 IF t.id IS NULL OR revision.id IS NULL OR a.id IS NULL OR m.id IS NULL
  OR revision.reroute_revision_id IS DISTINCT FROM dispatch.linehaul_reroute_at_version(p_trip,p_version)
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 IF revision.reroute_revision_id IS NULL THEN leg:=m.route;continuations:='[]'::JSONB;
 ELSE
  SELECT * INTO route FROM dispatch.linehaul_reroute_revision WHERE id=revision.reroute_revision_id AND trip_id=t.id;
  SELECT jsonb_agg(jsonb_build_object('finalSiteId',i.original_final_site_id,'hops',i.continuation) ORDER BY i.shipment_id)
   INTO continuations FROM dispatch.linehaul_reroute_item i WHERE i.reroute_revision_id=route.id;
  IF route.id IS NULL OR continuations IS NULL THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;leg:=route.effective_leg;
 END IF;
 RETURN jsonb_build_object('schemaVersion','LINEHAUL_EFFECTIVE_ROUTE_2','tripId',t.id,'tripVersion',p_version,
  'assignmentId',a.id,'assignmentVersion',a.version,'manifestId',t.manifest_id,'manifestVersion',t.manifest_version,'sealId',t.seal_id,
  'routeKind',CASE WHEN route.id IS NULL THEN 'ORIGINAL' ELSE 'REROUTED' END,'routeVersion',coalesce(route.route_version,0),
  'routeRevisionId',route.id,'originalDestinationSiteId',t.destination_site_id,'effectiveLeg',leg,
  'continuationStatus',CASE WHEN route.id IS NULL THEN 'NOT_CAPTURED' ELSE 'APPROVED' END,'continuations',continuations);
END $$;

CREATE FUNCTION dispatch.linehaul_reroute_context(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,
 p_site UUID,p_trip UUID,p_report UUID,p_checked UUID[]) RETURNS JSONB
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;m dispatch.station_manifest;r dispatch.linehaul_incident_report;
 policy dispatch.linehaul_reroute_policy;item RECORD;cargo JSONB;visited UUID[];effective JSONB;finals JSONB;observation JSONB;
 expected_count INTEGER;destination UUID;BEGIN
 PERFORM dispatch.linehaul_reroute_admit(p_actor,p_session,p_auth,p_environment,ARRAY[p_site]);
 IF current_setting('transaction_isolation')<>'read committed' OR current_setting('transaction_read_only')<>'off'
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 policy:=dispatch.linehaul_reroute_current_policy(p_environment);
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip AND origin_site_id=p_site FOR UPDATE;
 IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF t.state NOT IN('ASSIGNED','HANDOVER_CONFIRMED','IN_TRANSIT')
  OR EXISTS(SELECT 1 FROM dispatch.linehaul_transport_event e WHERE e.trip_id=t.id AND e.kind='ARRIVE')
  OR EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.trip_id=t.id)
  OR EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_receipt x WHERE x.trip_id=t.id)
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id AND trip_id=t.id;
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
 IF a.id IS NULL OR m.id IS NULL OR t.current_reroute_revision_id IS DISTINCT FROM dispatch.linehaul_reroute_at_version(t.id,t.version)
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_handover_manifest(t.id);
 observation:=dispatch.linehaul_incident_observation(t);
 effective:=dispatch.linehaul_reroute_effective_json(t.id,t.version);
 destination:=(effective->'effectiveLeg'->>'destinationSiteId')::UUID;
 IF p_checked IS NULL OR cardinality(p_checked)>policy.max_parcels*(2*policy.max_continuation_links+1)
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_reroute_admit(p_actor,p_session,p_auth,p_environment,ARRAY[t.origin_site_id,t.destination_site_id,destination]||p_checked);
 IF dispatch.linehaul_driver(a.driver_id,p_environment,t.origin_site_id,destination) IS NULL
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 SELECT * INTO r FROM dispatch.linehaul_incident_report WHERE id=p_report AND trip_id=t.id AND environment=p_environment;
 IF r.id IS NULL OR r.actor_id<>a.driver_id OR r.assignment_id<>a.id OR r.assignment_version<>a.version
  OR r.trip_version>t.version OR r.reroute_revision_id IS DISTINCT FROM t.current_reroute_revision_id
 THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF (r.evidence->>'manifestId')::UUID IS DISTINCT FROM t.manifest_id
  OR(r.evidence->>'manifestVersion')::BIGINT IS DISTINCT FROM t.manifest_version
  OR(r.evidence->>'sealId')::UUID IS DISTINCT FROM t.seal_id
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 expected_count:=(SELECT count(*) FROM dispatch.station_manifest_item x WHERE x.revision_id=m.revision_id);
 IF expected_count NOT BETWEEN 1 AND policy.max_parcels THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM c.parcel_id FROM dispatch.pilot_custody c JOIN dispatch.station_manifest_item x
  ON x.parcel_id=c.parcel_id AND x.shipment_id=c.shipment_id WHERE x.revision_id=m.revision_id ORDER BY c.parcel_id FOR UPDATE OF c;
 IF EXISTS(SELECT 1 FROM dispatch.station_manifest_item x LEFT JOIN dispatch.pilot_custody c ON c.parcel_id=x.parcel_id AND c.shipment_id=x.shipment_id
   LEFT JOIN dispatch.station_parcel_allocation allocation ON allocation.parcel_id=x.parcel_id
   WHERE x.revision_id=m.revision_id AND(c.parcel_id IS NULL OR allocation.parcel_id IS NULL
    OR allocation.manifest_id<>m.id OR allocation.state<>'SEALED'
    OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site initial WHERE initial.code=c.station_code)
    OR(SELECT count(*) FROM dispatch.custody_movement_item history WHERE history.parcel_id=c.parcel_id)<>c.custody_version-1))
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 IF t.state='ASSIGNED' THEN
  IF EXISTS(SELECT 1 FROM dispatch.station_manifest_item x JOIN dispatch.pilot_custody c ON c.parcel_id=x.parcel_id AND c.shipment_id=x.shipment_id
   WHERE x.revision_id=m.revision_id AND(c.current_holder_kind<>'SITE' OR c.current_site_code<>(SELECT code FROM dispatch.carrier_site WHERE id=t.origin_site_id)))
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 ELSE
  IF cardinality(dispatch.linehaul_transport_held(t.id))<>expected_count
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
 SELECT jsonb_agg(jsonb_build_object('parcelId',c.parcel_id,'shipmentId',c.shipment_id,'custodyVersion',c.custody_version,
   'holderKind',c.current_holder_kind,'siteCode',c.current_site_code,'courierId',c.current_courier_id,'movementId',c.current_movement_id) ORDER BY c.parcel_id)
  INTO cargo FROM dispatch.station_manifest_item x JOIN dispatch.pilot_custody c ON c.parcel_id=x.parcel_id AND c.shipment_id=x.shipment_id WHERE x.revision_id=m.revision_id;
 SELECT array_agg(DISTINCT actual.site_id ORDER BY actual.site_id) INTO visited FROM(
  SELECT initial.id AS site_id FROM dispatch.station_manifest_item x JOIN dispatch.pilot_custody c ON c.parcel_id=x.parcel_id
   JOIN dispatch.carrier_site initial ON initial.code=c.station_code WHERE x.revision_id=m.revision_id
  UNION SELECT cm.origin_site_id FROM dispatch.station_manifest_item x JOIN dispatch.custody_movement_item history ON history.parcel_id=x.parcel_id
   JOIN dispatch.custody_movement cm ON cm.id=history.movement_id WHERE x.revision_id=m.revision_id
  UNION SELECT received.site_id FROM dispatch.station_manifest_item x JOIN dispatch.custody_movement_item history ON history.parcel_id=x.parcel_id
   JOIN dispatch.custody_movement cm ON cm.id=history.movement_id JOIN dispatch.linehaul_receiving_receipt received ON received.id=cm.receiving_receipt_id
   WHERE x.revision_id=m.revision_id
 )actual;
 IF cargo IS NULL OR jsonb_array_length(cargo)<>expected_count OR visited IS NULL OR NOT(t.origin_site_id=ANY(visited))
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 SELECT coalesce(jsonb_agg(jsonb_build_object('shipmentId',x.shipment_id,'finalSiteId',x.original_final_site_id,
   'finalSiteVersion',x.original_final_site_version,'originalContinuation',x.original_continuation) ORDER BY x.shipment_id),'[]'::JSONB)
  INTO finals FROM dispatch.linehaul_reroute_item x WHERE x.reroute_revision_id=t.current_reroute_revision_id;
 PERFORM dispatch.linehaul_reroute_admit(p_actor,p_session,p_auth,p_environment,ARRAY[t.origin_site_id,t.destination_site_id,destination]||p_checked);
 PERFORM dispatch.linehaul_reroute_current_policy(p_environment);
 RETURN jsonb_build_object('schemaVersion','LINEHAUL_REROUTE_CONTEXT_1','trip',dispatch.linehaul_reroute_original_trip_json(t.id,t.version),
  'effectiveRoute',effective,'policy',jsonb_build_object('version',policy.version,'profile',policy.profile,
   'maxContinuationLinks',policy.max_continuation_links,'maxParcels',policy.max_parcels,'expiresAt',policy.expires_at),
  'basis',jsonb_build_object('reportId',r.id,'tripVersion',r.trip_version,'assignmentId',r.assignment_id,'assignmentVersion',r.assignment_version,
   'kind',r.kind,'reportedAt',r.reported_at,'routeRevisionId',r.reroute_revision_id),
  'cargo',cargo,'cargoRevision',encode(sha256(convert_to(cargo::TEXT,'UTF8')),'hex'),'visitedSiteIds',to_jsonb(visited),'originalFinals',finals);
END $$;

CREATE FUNCTION dispatch.linehaul_reroute_record_admit(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_revision UUID)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE revision dispatch.linehaul_reroute_revision;sites UUID[];BEGIN
 SELECT * INTO revision FROM dispatch.linehaul_reroute_revision WHERE id=p_revision AND environment=p_environment;
 IF revision.id IS NULL THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 BEGIN
 SELECT array_agg(DISTINCT x.id ORDER BY x.id) INTO sites FROM(
  SELECT unnest(ARRAY[revision.origin_site_id,revision.previous_destination_site_id,revision.destination_site_id]) AS id
  UNION SELECT i.original_final_site_id FROM dispatch.linehaul_reroute_item i WHERE i.reroute_revision_id=revision.id
  UNION SELECT (link->>'originSiteId')::UUID FROM dispatch.linehaul_reroute_item i CROSS JOIN LATERAL jsonb_array_elements(i.original_continuation||i.continuation)link WHERE i.reroute_revision_id=revision.id
  UNION SELECT (link->>'destinationSiteId')::UUID FROM dispatch.linehaul_reroute_item i CROSS JOIN LATERAL jsonb_array_elements(i.original_continuation||i.continuation)link WHERE i.reroute_revision_id=revision.id
 )x;
 EXCEPTION WHEN invalid_text_representation THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END;
 PERFORM dispatch.linehaul_reroute_admit(p_actor,p_session,p_auth,p_environment,sites);
END $$;

CREATE FUNCTION dispatch.linehaul_reroute_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE trip UUID;report UUID;key UUID;checked UUID[];after_version BIGINT;page_limit INTEGER;history_row dispatch.linehaul_reroute_revision;
 receipt dispatch.station_command_receipt;result JSONB;BEGIN
 PERFORM dispatch.linehaul_reroute_admit(p_actor,p_session,p_auth,p_environment,ARRAY[p_site]);
 BEGIN
  IF p_mode IS NULL OR p_mode NOT IN('CONTEXT','HISTORY','COMMAND') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  IF p_mode='COMMAND' THEN
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['key']::TEXT[] OR jsonb_typeof(p_input->'key') IS DISTINCT FROM 'string'
   THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;key:=(p_input->>'key')::UUID;
   IF key='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  ELSE
   IF jsonb_typeof(p_input->'tripId') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
   trip:=(p_input->>'tripId')::UUID;IF trip='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
   IF p_mode='CONTEXT' THEN
    IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['checkedSites','reportId','tripId']::TEXT[]
     OR jsonb_typeof(p_input->'reportId') IS DISTINCT FROM 'string' OR jsonb_typeof(p_input->'checkedSites') IS DISTINCT FROM 'array'
     OR jsonb_array_length(p_input->'checkedSites')>1800
     OR EXISTS(SELECT 1 FROM jsonb_array_elements(p_input->'checkedSites')x WHERE jsonb_typeof(x)<>'string')
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
    report:=(p_input->>'reportId')::UUID;SELECT coalesce(array_agg(x::UUID),'{}'::UUID[]) INTO checked FROM jsonb_array_elements_text(p_input->'checkedSites')x;
    IF report='00000000-0000-0000-0000-000000000000' OR array_position(checked,'00000000-0000-0000-0000-000000000000'::UUID) IS NOT NULL
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
   ELSE
    IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['afterRouteVersion','limit','tripId']::TEXT[]
     OR jsonb_typeof(p_input->'afterRouteVersion') IS DISTINCT FROM 'number' OR p_input->>'afterRouteVersion' !~ '^(0|[1-9][0-9]*)$'
     OR jsonb_typeof(p_input->'limit') IS DISTINCT FROM 'number' OR p_input->>'limit' !~ '^[1-9][0-9]*$'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
    after_version:=(p_input->>'afterRouteVersion')::BIGINT;page_limit:=(p_input->>'limit')::INTEGER;
    IF after_version NOT BETWEEN 0 AND 9007199254740991 OR page_limit NOT BETWEEN 1 AND 50 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
   END IF;
  END IF;
 EXCEPTION WHEN invalid_text_representation OR numeric_value_out_of_range THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END;
 IF p_mode='CONTEXT' THEN RETURN dispatch.linehaul_reroute_context(p_actor,p_session,p_auth,p_environment,p_site,trip,report,checked);END IF;
 IF p_mode='COMMAND' THEN
  SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=key AND operation='LINEHAUL_REROUTE_APPROVE';
  SELECT * INTO history_row FROM dispatch.linehaul_reroute_revision WHERE actor_id=p_actor AND origin_site_id=p_site AND operation_key=key;
  IF receipt.operation_key IS NULL OR history_row.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  PERFORM dispatch.linehaul_reroute_record_admit(p_actor,p_session,p_auth,p_environment,history_row.id);
  IF receipt.target_id<>history_row.trip_id OR receipt.result_version<>history_row.trip_version
   OR(receipt.result->'revision'->>'id')::UUID IS DISTINCT FROM history_row.id
  THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
  RETURN jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB);
 END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip WHERE id=trip AND origin_site_id=p_site) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF EXISTS(SELECT 1 FROM dispatch.linehaul_reroute_revision r LEFT JOIN dispatch.station_command_receipt c
  ON c.actor_id=r.actor_id AND c.site_id=r.origin_site_id AND c.operation_key=r.operation_key
  WHERE r.trip_id=trip AND(c.operation_key IS NULL OR c.operation<>'LINEHAUL_REROUTE_APPROVE' OR c.target_id<>r.trip_id OR c.result_version<>r.trip_version
   OR(c.result->'revision'->>'id')::UUID IS DISTINCT FROM r.id))
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 -- Attest every retained row's endpoint scope before paging, never hide denied rows into empty.
 FOR history_row IN SELECT * FROM dispatch.linehaul_reroute_revision WHERE trip_id=trip ORDER BY route_version LOOP
  PERFORM dispatch.linehaul_reroute_record_admit(p_actor,p_session,p_auth,p_environment,history_row.id);
 END LOOP;
 SELECT coalesce(jsonb_agg(x.result ORDER BY x.route_version),'[]'::JSONB) INTO result FROM(
  SELECT r.route_version,c.result FROM dispatch.linehaul_reroute_revision r JOIN dispatch.station_command_receipt c
   ON c.actor_id=r.actor_id AND c.site_id=r.origin_site_id AND c.operation_key=r.operation_key AND c.operation='LINEHAUL_REROUTE_APPROVE'
   WHERE r.trip_id=trip AND r.route_version>after_version ORDER BY r.route_version LIMIT page_limit+1
 )x;
 IF jsonb_array_length(result)>page_limit THEN
  RETURN jsonb_build_object('items',result-page_limit,'nextRouteVersion',((result->(page_limit-1))->'revision'->>'routeVersion')::BIGINT);
 END IF;
 RETURN jsonb_build_object('items',result,'nextRouteVersion',NULL);
END $$;

-- All added helpers stay private. Exactly one of the accepted two Runtime
-- entrypoints is implemented at this context stage; approval is not enabled.
DO $$ DECLARE f RECORD;BEGIN
 FOR f IN SELECT p.oid::regprocedure AS signature FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
  WHERE n.nspname='dispatch' AND p.proname LIKE 'linehaul_reroute_%' LOOP
  EXECUTE format('REVOKE ALL ON FUNCTION %s FROM PUBLIC,"${runtimeRole}"',f.signature);
 END LOOP;
END $$;
GRANT EXECUTE ON FUNCTION dispatch.linehaul_reroute_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB) TO "${runtimeRole}";
