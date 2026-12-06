-- Coordinated assignment compatibility fragment, NOT a standalone Flyway migration.
-- Triet integrates once into reserved V72 after V70/V71. Apply inside its
-- existing migration transaction with the existing ${runtimeRole} placeholder.
-- Exactly two permission codes; no new object, EXECUTE grant, role or membership.
-- Last-mile assignment uses existing LINEHAUL_RECEIVING-capable Site gates.
-- No provisioning, target/environment activation or current-source initialization.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;


DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;

ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE'));

SET LOCAL ROLE dispatch_network_writer;

ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;

ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE'));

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
   IF (p_input->>'siteId')::UUID IS NULL OR p_input->>'grantId' IS NOT NULL OR p_input->>'permission' IS NULL OR p_input->>'permission' NOT IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE')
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
  OR (action='GRANT_SITE' AND sp.purpose='COURIER' AND p_input->>'permission' NOT IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','DELIVERY_ASSIGNMENT_READ')) OR(action='GRANT_SITE' AND sp.purpose='OPERATIONS' AND p_input->>'permission' IN('LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT')) THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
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
  OR(p_permission IN('RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE') AND 'LINEHAUL_RECEIVING'=ANY(version.capabilities))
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
  OR(NEW.permission IN('RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE') AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities))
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


-- Assignment persistence under the existing NOLOGIN Dispatch owner.
-- Owner-approved bounded LOCAL/TEST assignment increment, 2026-12-06.
-- Native permission compatibility is coordinated with Hoang in PR119.
-- Assignment metadata never moves custody or creates Delivery/POD facts.
CREATE TABLE dispatch.delivery_assignment (
 id UUID NOT NULL CHECK(id<>'00000000-0000-0000-0000-000000000000'::uuid),
 version BIGINT NOT NULL CHECK(version BETWEEN 1 AND 9007199254740991),
 site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 courier_id UUID NOT NULL REFERENCES identity.user_account(id),
 environment TEXT NOT NULL CHECK(environment IN ('LOCAL','TEST')),
 state TEXT NOT NULL CHECK(state IN ('ASSIGNED','REVOKED')),
 operation TEXT NOT NULL CHECK(operation IN ('CREATE','REASSIGN','REVOKE')),
 actor_id UUID NOT NULL REFERENCES identity.user_account(id),
 session_id UUID NOT NULL CHECK(session_id<>'00000000-0000-0000-0000-000000000000'::uuid),
 security_version BIGINT NOT NULL CHECK(security_version BETWEEN 1 AND 9007199254740991),
 operation_key UUID NOT NULL CHECK(operation_key<>'00000000-0000-0000-0000-000000000000'::uuid),
 receipt_id UUID NOT NULL UNIQUE CHECK(receipt_id<>'00000000-0000-0000-0000-000000000000'::uuid),
 payload_digest BYTEA NOT NULL CHECK(octet_length(payload_digest)=32),
 courier_truth JSONB,
 created_at TIMESTAMPTZ NOT NULL,
 PRIMARY KEY(id,version),
 UNIQUE(environment,actor_id,site_id,operation_key)
);
CREATE INDEX delivery_assignment_site_current ON dispatch.delivery_assignment(environment,site_id,id,version DESC);
CREATE TABLE dispatch.delivery_assignment_item (
 assignment_id UUID NOT NULL,
 assignment_version BIGINT NOT NULL,
 parcel_id UUID NOT NULL REFERENCES orders.pilot_parcel(id),
 shipment_id UUID NOT NULL REFERENCES orders.pilot_shipment(id),
 custody_version BIGINT NOT NULL CHECK(custody_version BETWEEN 1 AND 9007199254740991),
 physical_source JSONB NOT NULL,
 PRIMARY KEY(assignment_id,assignment_version,parcel_id),
 FOREIGN KEY(assignment_id,assignment_version) REFERENCES dispatch.delivery_assignment(id,version)
);
ALTER TABLE dispatch.delivery_assignment_revision
 ADD COLUMN assignment_id UUID,
 ADD COLUMN assignment_version BIGINT,
 ADD CONSTRAINT delivery_assignment_revision_owner_fk FOREIGN KEY(assignment_id,assignment_version)
  REFERENCES dispatch.delivery_assignment(id,version);
ALTER TABLE dispatch.delivery_assignment_revision DROP CONSTRAINT delivery_assignment_revision_revision_check;
ALTER TABLE dispatch.delivery_assignment_revision ADD CONSTRAINT delivery_assignment_revision_revision_check
 CHECK(revision BETWEEN 1 AND 9007199254740991);
ALTER TABLE dispatch.delivery_assignment_revision DROP CONSTRAINT delivery_assignment_revision_observation_check;
ALTER TABLE dispatch.delivery_assignment_revision ADD CONSTRAINT delivery_assignment_revision_observation_check CHECK(
 (assignment_id IS NULL AND assignment_version IS NULL AND observation='NONE')
 OR (assignment_id IS NOT NULL AND assignment_version BETWEEN 1 AND 9007199254740991 AND observation IN ('NONE','ACTIVE')));
CREATE UNIQUE INDEX delivery_assignment_revision_command_parcel
 ON dispatch.delivery_assignment_revision(assignment_id,assignment_version,parcel_id) WHERE assignment_id IS NOT NULL;

CREATE FUNCTION dispatch.guard_delivery_assignment()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE previous dispatch.delivery_assignment; stamp TIMESTAMPTZ:=clock_timestamp();BEGIN
 IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_IMMUTABLE' USING ERRCODE='23514';END IF;
 -- Same prefix as the original native admission, before registry/assignment locks.
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT coalesce(identity.station_operations_session_bound(NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment),FALSE) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);
 NEW.courier_truth:=CASE WHEN NEW.state='ASSIGNED' THEN identity.linehaul_driver_snapshot(NEW.courier_id,NEW.environment) ELSE NULL END;
 IF NEW.state='ASSIGNED' AND NEW.courier_truth IS NULL THEN
  RAISE EXCEPTION 'DELIVERY_COURIER_SCOPE_REQUIRED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(pg_catalog.hashtextextended('dispatch.delivery_assignment_command/v1:'||NEW.environment||':'||NEW.actor_id::text||':'||NEW.site_id::text||':'||NEW.operation_key::text,0));
 PERFORM pg_advisory_xact_lock(pg_catalog.hashtextextended('dispatch.delivery_assignment_site/v1:'||NEW.environment||':'||NEW.site_id::text,0));
 PERFORM pg_advisory_xact_lock(pg_catalog.hashtextextended('dispatch.delivery_assignment/v1:'||NEW.id::text,0));
 IF NEW.created_at>stamp OR NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a
   WHERE a.account_id=NEW.actor_id AND a.site_id=NEW.site_id AND a.permission='SITE_READ' AND a.state='ACTIVE'
    AND a.effective_from<=stamp AND a.effective_to>stamp)
  OR NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a
   WHERE a.account_id=NEW.actor_id AND a.site_id=NEW.site_id AND a.permission='DELIVERY_ASSIGNMENT_WRITE' AND a.state='ACTIVE'
    AND a.effective_from<=stamp AND a.effective_to>stamp) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 SELECT * INTO previous FROM dispatch.delivery_assignment WHERE id=NEW.id ORDER BY version DESC LIMIT 1;
 IF previous.id IS NULL THEN
  IF NEW.version<>1 OR NEW.operation<>'CREATE' OR NEW.state<>'ASSIGNED' THEN
   RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_TRANSITION_INVALID' USING ERRCODE='23514';END IF;
 ELSE
  IF NEW.version<>previous.version+1 OR previous.state<>'ASSIGNED' OR NEW.operation NOT IN('REASSIGN','REVOKE')
   OR NEW.site_id<>previous.site_id OR NEW.environment<>previous.environment OR NEW.created_at<previous.created_at
   OR (NEW.operation='REASSIGN' AND (NEW.state<>'ASSIGNED' OR NEW.courier_id=previous.courier_id))
   OR (NEW.operation='REVOKE' AND (NEW.state<>'REVOKED' OR NEW.courier_id<>previous.courier_id)) THEN
   RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_TRANSITION_INVALID' USING ERRCODE='23514';END IF;
 END IF;
 IF NEW.state='ASSIGNED' AND (NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a
   WHERE a.account_id=NEW.courier_id AND a.site_id=NEW.site_id AND a.permission='SITE_READ' AND a.state='ACTIVE'
    AND a.effective_from<=stamp AND a.effective_to>stamp)
  OR NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a
   WHERE a.account_id=NEW.courier_id AND a.site_id=NEW.site_id AND a.permission='DELIVERY_ASSIGNMENT_READ' AND a.state='ACTIVE'
    AND a.effective_from<=stamp AND a.effective_to>stamp)) THEN
  RAISE EXCEPTION 'DELIVERY_COURIER_SCOPE_REQUIRED' USING ERRCODE='42501';END IF;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION dispatch.guard_delivery_assignment() FROM PUBLIC;
CREATE TRIGGER delivery_assignment_guard BEFORE INSERT OR UPDATE OR DELETE ON dispatch.delivery_assignment
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_delivery_assignment();

CREATE FUNCTION dispatch.guard_delivery_assignment_item()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE header dispatch.delivery_assignment; original dispatch.delivery_assignment_revision; page JSONB;held JSONB;BEGIN
 IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_ITEM_IMMUTABLE' USING ERRCODE='23514';END IF;
 SELECT * INTO header FROM dispatch.delivery_assignment WHERE id=NEW.assignment_id AND version=NEW.assignment_version;
 IF header.id IS NULL OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment h WHERE h.id=header.id AND h.version=header.version
   AND h.xmin=pg_catalog.pg_current_xact_id()::xid) THEN
  RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_ORIGINAL_COMMAND_REQUIRED' USING ERRCODE='23514';END IF;
 SELECT * INTO original FROM dispatch.delivery_assignment_revision WHERE parcel_id=NEW.parcel_id ORDER BY revision DESC LIMIT 1;
 IF original.parcel_id IS NULL OR original.shipment_id<>NEW.shipment_id THEN
  RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_BINDING_REQUIRED' USING ERRCODE='23514';END IF;
 -- Reuse the complete owning V70 physical proof, never a copied eligibility page.
 page:=dispatch.destination_delivery_read(header.actor_id,header.session_id,header.security_version,header.environment,
   header.site_id,'DETAIL',jsonb_build_object('parcelId',NEW.parcel_id));
 held:=page->'items'->0;
 IF page->'site'->>'type' IS DISTINCT FROM 'STATION' OR jsonb_array_length(page->'items') IS DISTINCT FROM 1
  OR (held->>'parcelId')::UUID IS DISTINCT FROM NEW.parcel_id OR (held->>'shipmentId')::UUID IS DISTINCT FROM NEW.shipment_id
  OR (held->>'custodyVersion')::BIGINT IS DISTINCT FROM NEW.custody_version OR held->'receiving' IS NULL
  OR held->'receiving'='null'::JSONB OR jsonb_array_length(held->'discrepancies') IS DISTINCT FROM 0 THEN
  RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_PHYSICAL_SOURCE_REQUIRED' USING ERRCODE='23514';END IF;
 NEW.physical_source:=page;
 IF header.version>1 AND NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=NEW.assignment_id
   AND i.assignment_version=NEW.assignment_version-1 AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id
   AND i.custody_version=NEW.custody_version) THEN
  RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_SET_CHANGED' USING ERRCODE='23514';END IF;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION dispatch.guard_delivery_assignment_item() FROM PUBLIC;
CREATE TRIGGER delivery_assignment_item_guard BEFORE INSERT OR UPDATE OR DELETE ON dispatch.delivery_assignment_item
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_delivery_assignment_item();

CREATE OR REPLACE FUNCTION dispatch.guard_delivery_assignment_revision()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE s orders.pilot_shipment; fresh_receipt BOOLEAN; header dispatch.delivery_assignment; prior dispatch.delivery_assignment_revision;
BEGIN
 IF TG_OP<>'INSERT' THEN
  RAISE EXCEPTION 'CURRENT_DELIVERY_REVISION_IMMUTABLE' USING ERRCODE='23514';
 END IF;
 PERFORM pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended('dispatch.delivery_assignment_revision/v1:'||NEW.parcel_id::text,0));
 IF NEW.assignment_id IS NOT NULL THEN
  SELECT * INTO header FROM dispatch.delivery_assignment WHERE id=NEW.assignment_id AND version=NEW.assignment_version;
  SELECT * INTO prior FROM dispatch.delivery_assignment_revision WHERE parcel_id=NEW.parcel_id ORDER BY revision DESC LIMIT 1;
  IF header.id IS NULL OR prior.parcel_id IS NULL OR prior.shipment_id<>NEW.shipment_id
   OR NEW.revision<>prior.revision+1 OR NEW.source_reference<>prior.source_reference
   OR NEW.booking_operation_key<>prior.booking_operation_key OR NEW.created_at<>header.created_at
   OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment h WHERE h.id=header.id AND h.version=header.version
     AND h.xmin=pg_catalog.pg_current_xact_id()::xid)
   OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment_source c WHERE c.reference=NEW.source_reference AND c.environment=header.environment)
   OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=header.id AND i.assignment_version=header.version
     AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id)
   OR NEW.observation<>(CASE header.state WHEN 'ASSIGNED' THEN 'ACTIVE' ELSE 'NONE' END)
   OR (header.operation='CREATE' AND prior.observation<>'NONE')
   OR (header.operation<>'CREATE' AND (prior.observation<>'ACTIVE' OR prior.assignment_id IS DISTINCT FROM header.id
      OR prior.assignment_version IS DISTINCT FROM header.version-1)) THEN
   RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_SOURCE_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN NEW;
 END IF;

 SELECT * INTO s FROM orders.pilot_shipment WHERE id=NEW.shipment_id;
 IF s.id IS NULL OR s.booking_state<>'CONFIRMED' OR s.carrier_state<>'NOT_ACCEPTED'
  OR NOT EXISTS(SELECT 1 FROM orders.pilot_shipment x WHERE x.id=s.id AND x.xmin=pg_catalog.pg_current_xact_id()::xid)
  OR NOT EXISTS(SELECT 1 FROM orders.pilot_parcel p WHERE p.id=NEW.parcel_id AND p.shipment_id=s.id
    AND p.xmin=pg_catalog.pg_current_xact_id()::xid) THEN
  RAISE EXCEPTION 'CURRENT_DELIVERY_FRESH_BOOKING_REQUIRED' USING ERRCODE='23514';
 END IF;
 IF s.owner_type='PERSONAL' THEN
  SELECT EXISTS(SELECT 1 FROM orders.pilot_booking_receipt r WHERE r.owner_id=s.owner_id
   AND r.shipment_id=s.id AND r.quote_id=s.quote_id AND r.draft_id=s.draft_id AND r.draft_version=s.draft_version
   AND r.operation_key=NEW.booking_operation_key AND r.xmin=pg_catalog.pg_current_xact_id()::xid) INTO fresh_receipt;
 ELSIF s.owner_type='BUSINESS' THEN
  SELECT EXISTS(SELECT 1 FROM orders.organization_booking_receipt r WHERE r.organization_id=s.organization_id
   AND r.actor_account_id=s.creator_account_id AND r.target_id=s.id AND r.quote_id=s.quote_id
   AND r.preparation_id=s.organization_preparation_id AND r.expected_version=s.organization_preparation_version
   AND r.operation_key=NEW.booking_operation_key AND r.xmin=pg_catalog.pg_current_xact_id()::xid) INTO fresh_receipt;
 ELSE fresh_receipt:=FALSE;
 END IF;
 IF NOT coalesce(fresh_receipt,FALSE) OR NEW.revision IS DISTINCT FROM 1 OR NEW.observation IS DISTINCT FROM 'NONE'
  OR NEW.created_at<s.created_at OR NEW.created_at>clock_timestamp() THEN
  RAISE EXCEPTION 'CURRENT_DELIVERY_BOOKING_BASELINE_REQUIRED' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;


CREATE FUNCTION dispatch.require_complete_delivery_assignment()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE item dispatch.delivery_assignment_item; stamp TIMESTAMPTZ:=clock_timestamp();
BEGIN
 IF (SELECT count(DISTINCT a.permission) FROM dispatch.operational_site_assignment a WHERE a.account_id=NEW.actor_id
     AND a.site_id=NEW.site_id AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_WRITE') AND a.state='ACTIVE'
     AND a.effective_from<=stamp AND a.effective_to>stamp)<>2
  OR (NEW.state='ASSIGNED' AND (SELECT count(DISTINCT a.permission) FROM dispatch.operational_site_assignment a WHERE a.account_id=NEW.courier_id
     AND a.site_id=NEW.site_id AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ') AND a.state='ACTIVE'
     AND a.effective_from<=stamp AND a.effective_to>stamp)<>2) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF NOT coalesce(identity.station_operations_session_bound(NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment),FALSE)
  OR (NEW.state='ASSIGNED' AND NEW.courier_truth IS DISTINCT FROM identity.linehaul_driver_snapshot(NEW.courier_id,NEW.environment)) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 FOR item IN SELECT * FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=NEW.id AND i.assignment_version=NEW.version ORDER BY i.parcel_id LOOP
  IF item.physical_source IS DISTINCT FROM dispatch.destination_delivery_read(NEW.actor_id,NEW.session_id,NEW.security_version,
    NEW.environment,NEW.site_id,'DETAIL',jsonb_build_object('parcelId',item.parcel_id)) THEN
   RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_PHYSICAL_SOURCE_CHANGED' USING ERRCODE='23514';END IF;
 END LOOP;
 IF NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=NEW.id AND i.assignment_version=NEW.version)
  OR EXISTS(SELECT 1 FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=NEW.id AND i.assignment_version=NEW.version
   AND NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment_revision r WHERE r.parcel_id=i.parcel_id AND r.shipment_id=i.shipment_id
    AND r.assignment_id=NEW.id AND r.assignment_version=NEW.version
    AND r.revision=(SELECT max(x.revision) FROM dispatch.delivery_assignment_revision x WHERE x.parcel_id=i.parcel_id)
    AND r.observation=CASE NEW.state WHEN 'ASSIGNED' THEN 'ACTIVE' ELSE 'NONE' END))
  OR (NEW.version>1 AND (SELECT count(*) FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=NEW.id AND i.assignment_version=NEW.version)
   <>(SELECT count(*) FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=NEW.id AND i.assignment_version=NEW.version-1)) THEN
  RAISE EXCEPTION 'DELIVERY_ASSIGNMENT_SET_INCOMPLETE' USING ERRCODE='23514';END IF;
 RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.require_complete_delivery_assignment() FROM PUBLIC;
CREATE CONSTRAINT TRIGGER delivery_assignment_complete_set AFTER INSERT ON dispatch.delivery_assignment
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.require_complete_delivery_assignment();

REVOKE ALL ON dispatch.delivery_assignment,dispatch.delivery_assignment_item FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON dispatch.delivery_assignment,dispatch.delivery_assignment_item TO "${runtimeRole}";

-- Owner Hoang approval 2026-12-06: source/test only, exactly one runtime EXECUTE.
-- Coordinated forward fragment, deliberately outside Flyway. Triet integrates
-- once after compatible V72. No shared target migration or activation authorized.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
   AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'DISPATCH_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;

CREATE FUNCTION dispatch.delivery_assignment_candidates(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_after UUID,p_limit INTEGER)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE stamp TIMESTAMPTZ; row RECORD; found_count INTEGER:=0; result JSONB:='[]'::JSONB; last_id UUID; cursor_id UUID;
BEGIN
 IF p_environment IS NULL OR p_environment NOT IN('LOCAL','TEST') OR p_site IS NULL
  OR p_site='00000000-0000-0000-0000-000000000000' OR p_limit IS NULL OR p_limit NOT BETWEEN 1 AND 50
  OR p_after='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 -- Native Identity prefix first; freeze credential/principal population to commit.
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT coalesce(identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment),FALSE)
  THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock_shared(730021,1);stamp:=clock_timestamp();
 IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site site JOIN dispatch.carrier_site_version v ON v.site_id=site.id
   WHERE site.id=p_site AND v.environment=p_environment AND v.state='ACTIVE'
    AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
    AND v.effective_from<=stamp AND(v.effective_to IS NULL OR v.effective_to>stamp)
    AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=site.id AND x.effective_from<=stamp))
  OR (SELECT count(DISTINCT permission) FROM dispatch.operational_site_assignment a
      WHERE a.account_id=p_actor AND a.site_id=p_site AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ')
       AND a.state='ACTIVE' AND a.effective_from<=stamp AND a.effective_to>stamp)<>2
  THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 FOR row IN
  WITH scoped AS(
   SELECT a.account_id FROM dispatch.operational_site_assignment a
   WHERE a.site_id=p_site AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ') AND a.state='ACTIVE'
    AND a.effective_from<=stamp AND a.effective_to>stamp AND(p_after IS NULL OR a.account_id>p_after)
   GROUP BY a.account_id HAVING count(DISTINCT a.permission)=2
  ), eligible AS MATERIALIZED(
   SELECT s.account_id,identity.linehaul_driver_snapshot(s.account_id,p_environment) AS truth FROM scoped s
  ) SELECT account_id,truth FROM eligible WHERE truth IS NOT NULL ORDER BY account_id LIMIT p_limit+1
 LOOP
  found_count:=found_count+1;
  IF found_count>p_limit THEN cursor_id:=last_id;EXIT;END IF;
  last_id:=row.account_id;
  result:=result||jsonb_build_array(jsonb_build_object('accountId',row.account_id,'displayName',row.truth->>'displayName'));
 END LOOP;
 RETURN jsonb_build_object('items',result,'nextAfter',cursor_id);
END $$;
REVOKE ALL ON FUNCTION dispatch.delivery_assignment_candidates(UUID,UUID,BIGINT,TEXT,UUID,UUID,INTEGER) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.delivery_assignment_candidates(UUID,UUID,BIGINT,TEXT,UUID,UUID,INTEGER) TO "${runtimeRole}";
