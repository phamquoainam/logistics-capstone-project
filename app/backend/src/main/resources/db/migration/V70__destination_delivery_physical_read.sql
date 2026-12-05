-- Accepted M3-OPS09A-LOCAL-20261204 V1. One bounded physical read EXECUTE.
-- V69 belongs to Nam/Orders; this resource must not be applied ahead of its
-- compatible ordered source on named targets. No physical/business initialization.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;


DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;

ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ'));

SET LOCAL ROLE dispatch_network_writer;

ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;

ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ'));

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
   IF (p_input->>'siteId')::UUID IS NULL OR p_input->>'grantId' IS NOT NULL OR p_input->>'permission' IS NULL OR p_input->>'permission' NOT IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ')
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
  OR (action='GRANT_SITE' AND sp.purpose='COURIER' AND p_input->>'permission' NOT IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT')) OR(action='GRANT_SITE' AND sp.purpose='OPERATIONS' AND p_input->>'permission' IN('LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT')) THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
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
  (p_permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT') AND 'SITE_READ'=ANY(version.capabilities))
  OR(p_permission='STATION_INTAKE' AND 'STATION_INTAKE'=ANY(version.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=p_site AND resource.type='STATION'))
  OR(p_permission IN('RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ') AND 'LINEHAUL_RECEIVING'=ANY(version.capabilities))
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
  (NEW.permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT') AND 'SITE_READ'=ANY(v.capabilities))
  OR(NEW.permission='STATION_INTAKE' AND 'STATION_INTAKE'=ANY(v.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=NEW.site_id AND resource.type='STATION'))
  OR(NEW.permission IN('RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ') AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities))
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

CREATE INDEX linehaul_discrepancy_affected_open ON dispatch.linehaul_receiving_discrepancy USING gin(held_parcel_ids) WHERE state='OPEN';

CREATE FUNCTION dispatch.destination_delivery_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE c dispatch.pilot_custody;site dispatch.carrier_site;sv dispatch.carrier_site_version;
 exact_id UUID;after_id UUID;page_size INTEGER;total BIGINT;items JSONB:='[]'::JSONB;next_id UUID;last_id UUID;seen BIGINT:=0;
 grants JSONB;current_grants JSONB;chain RECORD;expected_version BIGINT;pending_trip UUID;pending_driver UUID;
 current_code TEXT;revision BYTEA;receiving JSONB;cases JSONB;
BEGIN
 PERFORM dispatch.linehaul_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,FALSE);
 SELECT jsonb_agg(jsonb_build_array(g.id,g.version,g.permission) ORDER BY g.permission) INTO grants
 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.site_id=p_site
  AND g.permission IN('SITE_READ','STATION_INVENTORY_READ','RECEIVING_READ','DELIVERY_ELIGIBILITY_READ')
  AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp();
 IF jsonb_array_length(grants) IS DISTINCT FROM 4 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_mode IS NULL OR p_mode NOT IN('LIST','DETAIL') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 BEGIN
  IF p_mode='DETAIL' THEN
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['parcelId']::TEXT[]
    OR jsonb_typeof(p_input->'parcelId') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   exact_id:=(p_input->>'parcelId')::UUID;page_size:=1;
  ELSE
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['after','limit','parcelId']::TEXT[]
    OR jsonb_typeof(p_input->'parcelId') NOT IN('string','null') OR jsonb_typeof(p_input->'after') NOT IN('string','null')
    OR jsonb_typeof(p_input->'limit') IS DISTINCT FROM 'number' OR p_input->>'limit' !~ '^[1-9][0-9]?$'
    THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   exact_id:=(p_input->>'parcelId')::UUID;after_id:=(p_input->>'after')::UUID;page_size:=(p_input->>'limit')::INTEGER;
  END IF;
  IF page_size NOT BETWEEN 1 AND 50 OR(exact_id IS NOT NULL AND(exact_id::TEXT IS DISTINCT FROM p_input->>'parcelId'
    OR exact_id='00000000-0000-0000-0000-000000000000'))
   OR(after_id IS NOT NULL AND(after_id::TEXT IS DISTINCT FROM p_input->>'after' OR after_id='00000000-0000-0000-0000-000000000000'))
   OR(p_mode='DETAIL' AND exact_id IS NULL) THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END;
 SELECT * INTO site FROM dispatch.carrier_site s WHERE s.id=p_site;
 SELECT * INTO sv FROM dispatch.carrier_site_version v WHERE v.site_id=p_site AND v.effective_from<=clock_timestamp() ORDER BY v.version DESC LIMIT 1;
 IF site.id IS NULL OR sv.id IS NULL OR sv.environment<>p_environment OR sv.state<>'ACTIVE'
  OR(sv.effective_to IS NOT NULL AND sv.effective_to<=clock_timestamp())
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 SELECT count(*) INTO total FROM dispatch.pilot_custody held WHERE held.current_holder_kind='SITE'
  AND held.current_site_code=site.code AND(exact_id IS NULL OR held.parcel_id=exact_id);
 IF p_mode='DETAIL' AND total<>1 THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 FOR c IN SELECT held.* FROM dispatch.pilot_custody held WHERE held.current_holder_kind='SITE'
  AND held.current_site_code=site.code AND(exact_id IS NULL OR held.parcel_id=exact_id)
  AND(after_id IS NULL OR held.parcel_id>after_id) ORDER BY held.parcel_id LIMIT page_size+1 LOOP
  seen:=seen+1;IF seen>page_size THEN next_id:=last_id;EXIT;END IF;
  IF c.custody_version%2<>1 THEN RAISE EXCEPTION 'ELIGIBILITY_UNAVAILABLE' USING ERRCODE='23514';END IF;
  expected_version:=2;pending_trip:=NULL;pending_driver:=NULL;current_code:=c.station_code;receiving:=NULL;
  revision:=sha256(convert_to(jsonb_build_array('DESTINATION_PHYSICAL_PATH_1',c.parcel_id,c.shipment_id,c.acceptance_id,c.station_code)::TEXT,'UTF8'));
  FOR chain IN SELECT i.*,m.id AS movement,m.movement_kind,m.trip_id,m.trip_version,m.driver_id,m.environment,
    m.receiving_receipt_id,t.origin_site_id,t.destination_site_id,origin.code AS origin_code,destination.code AS destination_code,
    manifest.route,r.id AS receipt_id,r.site_id AS receipt_site,r.movement_id AS receipt_movement,r.trip_id AS receipt_trip,
    r.trip_version AS receipt_version,r.arrival_id,r.confirmed_at,r.accepted_parcel_ids,
    ri.current_version AS receiving_version,ri.previous_version AS receiving_previous,ri.shipment_id AS receiving_shipment,
    arrival.kind AS arrival_kind,arrival.trip_id AS arrival_trip
   FROM dispatch.custody_movement_item i JOIN dispatch.custody_movement m ON m.id=i.movement_id
   JOIN dispatch.linehaul_trip t ON t.id=m.trip_id JOIN dispatch.station_manifest manifest ON manifest.id=t.manifest_id
   JOIN dispatch.carrier_site origin ON origin.id=t.origin_site_id JOIN dispatch.carrier_site destination ON destination.id=t.destination_site_id
   LEFT JOIN dispatch.linehaul_receiving_receipt r ON r.id=m.receiving_receipt_id
   LEFT JOIN dispatch.linehaul_receiving_item ri ON ri.receipt_id=r.id AND ri.parcel_id=i.parcel_id AND ri.movement_id=m.id
   LEFT JOIN dispatch.linehaul_transport_event arrival ON arrival.id=r.arrival_id
   WHERE i.parcel_id=c.parcel_id AND i.current_version<=c.custody_version ORDER BY i.current_version LOOP
   IF chain.shipment_id<>c.shipment_id OR chain.environment<>p_environment OR chain.current_version<>expected_version
    OR chain.previous_version<>expected_version-1 THEN RAISE EXCEPTION 'ELIGIBILITY_UNAVAILABLE' USING ERRCODE='23514';END IF;
   IF expected_version%2=0 THEN
    IF chain.movement_kind<>'OUTBOUND_HANDOVER' OR chain.origin_code<>current_code OR pending_trip IS NOT NULL
     THEN RAISE EXCEPTION 'ELIGIBILITY_UNAVAILABLE' USING ERRCODE='23514';END IF;
    pending_trip:=chain.trip_id;pending_driver:=chain.driver_id;receiving:=NULL;
   ELSE
    IF chain.movement_kind<>'DESTINATION_RECEIVING' OR chain.trip_id IS DISTINCT FROM pending_trip
     OR chain.driver_id IS DISTINCT FROM pending_driver OR chain.receipt_id IS NULL
     OR chain.receipt_trip IS DISTINCT FROM chain.trip_id OR chain.receipt_movement IS DISTINCT FROM chain.movement
     OR chain.receipt_site IS DISTINCT FROM chain.destination_site_id OR chain.receipt_version IS DISTINCT FROM chain.trip_version
     OR chain.receiving_shipment IS DISTINCT FROM c.shipment_id OR chain.receiving_version IS DISTINCT FROM expected_version
     OR chain.receiving_previous IS DISTINCT FROM expected_version-1 OR NOT coalesce(c.parcel_id=ANY(chain.accepted_parcel_ids),FALSE)
     OR chain.arrival_kind IS DISTINCT FROM 'ARRIVE' OR chain.arrival_trip IS DISTINCT FROM chain.trip_id
     THEN RAISE EXCEPTION 'ELIGIBILITY_UNAVAILABLE' USING ERRCODE='23514';END IF;
    current_code:=chain.destination_code;pending_trip:=NULL;pending_driver:=NULL;
    receiving:=jsonb_build_object('receiptId',chain.receipt_id,'movementId',chain.movement,'tripId',chain.trip_id,
     'tripVersion',chain.trip_version,'arrivalId',chain.arrival_id,'confirmedAt',chain.confirmed_at,'route',chain.route);
   END IF;
   revision:=sha256(revision||sha256(convert_to(jsonb_build_array(chain.movement,chain.current_version,chain.trip_id,
    chain.trip_version,chain.receiving_receipt_id)::TEXT,'UTF8')));
   expected_version:=expected_version+1;
  END LOOP;
  IF expected_version<>c.custody_version+1 OR current_code<>site.code OR pending_trip IS NOT NULL
   OR(c.custody_version=1 AND(c.current_movement_id IS NOT NULL OR receiving IS NOT NULL))
   OR(c.custody_version>1 AND(receiving IS NULL OR(receiving->>'movementId')::UUID IS DISTINCT FROM c.current_movement_id))
   THEN RAISE EXCEPTION 'ELIGIBILITY_UNAVAILABLE' USING ERRCODE='23514';END IF;
  SELECT coalesce(jsonb_agg(jsonb_build_object('id',d.id,'kind',d.kind,'recordedAt',d.recorded_at) ORDER BY d.id),'[]'::JSONB) INTO cases
  FROM dispatch.linehaul_receiving_discrepancy d WHERE d.environment=p_environment AND d.state='OPEN'
   AND d.held_parcel_ids @> ARRAY[c.parcel_id]::UUID[];
  items:=items||jsonb_build_array(jsonb_build_object('parcelId',c.parcel_id,'shipmentId',c.shipment_id,'custodyVersion',c.custody_version,
   'currentMovementId',c.current_movement_id,'receiving',receiving,'completedLegs',(c.custody_version-1)/2,
   'physicalRevision',encode(revision,'hex'),'discrepancies',cases));
  last_id:=c.parcel_id;
 END LOOP;
 PERFORM dispatch.linehaul_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,FALSE);
 SELECT jsonb_agg(jsonb_build_array(g.id,g.version,g.permission) ORDER BY g.permission) INTO current_grants
 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.site_id=p_site
  AND g.permission IN('SITE_READ','STATION_INVENTORY_READ','RECEIVING_READ','DELIVERY_ELIGIBILITY_READ')
  AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp();
 IF current_grants IS DISTINCT FROM grants OR sv.version IS DISTINCT FROM(SELECT max(v.version) FROM dispatch.carrier_site_version v
  WHERE v.site_id=p_site AND v.effective_from<=clock_timestamp()) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 RETURN jsonb_build_object('schemaVersion','DESTINATION_DELIVERY_FACTS_1','site',jsonb_build_object('id',site.id,'code',site.code,
  'type',site.type,'areaCode',sv.area_code,'version',sv.version),'items',items,'total',total,'nextAfter',next_id);
END $$;
REVOKE ALL ON FUNCTION dispatch.destination_delivery_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.destination_delivery_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB) TO "${runtimeRole}";
