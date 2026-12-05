-- M3-OPS07B-LOCAL-20261204 ACCEPTED; LOCAL/TEST5743 activation only.


-- Accepted forward implementation for M3-OPS07B-LOCAL-20261204.
-- Closed native commands and deferred completion are defined below.
-- Existing acceptance/scan/site/actor/time/FKs remain immutable.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
 OR pg_has_role('${runtimeRole}',owner_name,'MEMBER')
 OR EXISTS(SELECT 1 FROM pg_class c WHERE c.oid IN('dispatch.pilot_custody'::regclass,
  'dispatch.linehaul_trip'::regclass,'dispatch.station_command_receipt'::regclass)
  AND c.relowner<>(SELECT nspowner FROM pg_namespace WHERE nspname='dispatch'))
 THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

ALTER TABLE dispatch.linehaul_trip_assignment ADD CONSTRAINT linehaul_assignment_identity UNIQUE(id,trip_id);
ALTER TABLE dispatch.linehaul_trip DROP CONSTRAINT linehaul_current_assignment;
ALTER TABLE dispatch.linehaul_trip ADD CONSTRAINT linehaul_current_assignment
 FOREIGN KEY(assignment_id,id) REFERENCES dispatch.linehaul_trip_assignment(id,trip_id) DEFERRABLE INITIALLY DEFERRED;
DO $$ DECLARE old_fk NAME;matches INTEGER; BEGIN
 SELECT count(*),min(conname::TEXT) INTO matches,old_fk FROM pg_constraint
 WHERE conrelid='dispatch.linehaul_trip_revision'::regclass AND confrelid='dispatch.linehaul_trip_assignment'::regclass
  AND contype='f' AND cardinality(conkey)=3;
 IF matches<>1 THEN RAISE EXCEPTION 'LINEHAUL_ASSIGNMENT_FK_REQUIRED';END IF;
 EXECUTE format('ALTER TABLE dispatch.linehaul_trip_revision DROP CONSTRAINT %I',old_fk);
END $$;
ALTER TABLE dispatch.linehaul_trip_revision ADD CONSTRAINT linehaul_revision_assignment
 FOREIGN KEY(assignment_id,trip_id) REFERENCES dispatch.linehaul_trip_assignment(id,trip_id) DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE dispatch.linehaul_trip DROP CONSTRAINT linehaul_trip_state_check;
ALTER TABLE dispatch.linehaul_trip ADD CONSTRAINT linehaul_trip_state_check CHECK(state IN('ASSIGNED','HANDOVER_CONFIRMED'));

ALTER TABLE dispatch.pilot_custody
 ADD COLUMN current_holder_kind TEXT,
 ADD COLUMN current_site_code TEXT,
 ADD COLUMN current_courier_id UUID REFERENCES identity.user_account(id),
 ADD COLUMN custody_version BIGINT,
 ADD COLUMN current_movement_id UUID;
-- Initial evidence is the only backfill source. No fabricated carrier-site UUID/event.
UPDATE dispatch.pilot_custody SET current_holder_kind='SITE',current_site_code=station_code,custody_version=1;
ALTER TABLE dispatch.pilot_custody
 ALTER COLUMN current_holder_kind SET NOT NULL,
 ALTER COLUMN custody_version SET NOT NULL,
 ADD CONSTRAINT custody_parcel_shipment_identity UNIQUE(parcel_id,shipment_id),
 ADD CONSTRAINT custody_current_holder_shape CHECK(
  ((current_holder_kind='SITE' AND current_site_code IS NOT NULL AND current_courier_id IS NULL)
   OR(current_holder_kind='COURIER' AND current_site_code IS NULL AND current_courier_id IS NOT NULL))
  AND custody_version BETWEEN 1 AND 9007199254740991
  AND((custody_version=1 AND current_movement_id IS NULL AND current_holder_kind='SITE' AND current_site_code=station_code)
   OR(custody_version>1 AND current_movement_id IS NOT NULL)));
CREATE INDEX custody_current_site_page ON dispatch.pilot_custody(current_site_code,parcel_id) WHERE current_holder_kind='SITE';

CREATE TABLE dispatch.linehaul_handover_scan (
 id UUID PRIMARY KEY,
 trip_id UUID NOT NULL REFERENCES dispatch.linehaul_trip(id),trip_version BIGINT NOT NULL,
 assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL,
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version>0),
 site_id UUID NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 side TEXT NOT NULL CHECK(side IN('OPS','COURIER')),
 kind TEXT NOT NULL CHECK(kind IN('SEAL','PARCEL')),scan_value TEXT NOT NULL,
 seal_id UUID NOT NULL REFERENCES dispatch.station_manifest_seal(id),parcel_id UUID,shipment_id UUID,
 operation_key UUID NOT NULL,recorded_at TIMESTAMPTZ NOT NULL,
 UNIQUE(assignment_id,actor_id,session_id,kind,scan_value),
 FOREIGN KEY(trip_id,trip_version) REFERENCES dispatch.linehaul_trip_revision(trip_id,version),
 FOREIGN KEY(assignment_id,trip_id,assignment_version) REFERENCES dispatch.linehaul_trip_assignment(id,trip_id,version),
 FOREIGN KEY(trip_id,site_id) REFERENCES dispatch.linehaul_trip(id,origin_site_id),
 FOREIGN KEY(parcel_id,shipment_id) REFERENCES dispatch.pilot_custody(parcel_id,shipment_id),
 FOREIGN KEY(actor_id,site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 CHECK((kind='SEAL' AND parcel_id IS NULL AND shipment_id IS NULL AND scan_value=seal_id::TEXT)
  OR(kind='PARCEL' AND parcel_id IS NOT NULL AND shipment_id IS NOT NULL AND scan_value ~ '^AP-P-[0-9a-f]{32}$'))
);
CREATE INDEX linehaul_scan_current_actor ON dispatch.linehaul_handover_scan(trip_id,assignment_id,actor_id,session_id);

CREATE TABLE dispatch.linehaul_handover_confirmation (
 id UUID PRIMARY KEY,trip_id UUID NOT NULL REFERENCES dispatch.linehaul_trip(id),trip_version BIGINT NOT NULL,
 assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL,
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version>0),
 site_id UUID NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 side TEXT NOT NULL CHECK(side IN('OPS','COURIER')),
 seal_id UUID NOT NULL REFERENCES dispatch.station_manifest_seal(id),scan_ids UUID[] NOT NULL,
 vehicle_checked BOOLEAN,load_checked BOOLEAN,operation_key UUID NOT NULL,confirmed_at TIMESTAMPTZ NOT NULL,
 UNIQUE(assignment_id,actor_id,session_id,side),
 FOREIGN KEY(trip_id,trip_version) REFERENCES dispatch.linehaul_trip_revision(trip_id,version),
 FOREIGN KEY(assignment_id,trip_id,assignment_version) REFERENCES dispatch.linehaul_trip_assignment(id,trip_id,version),
 FOREIGN KEY(trip_id,site_id) REFERENCES dispatch.linehaul_trip(id,origin_site_id),
 FOREIGN KEY(actor_id,site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 CHECK(cardinality(scan_ids) BETWEEN 2 AND 201 AND array_position(scan_ids,NULL) IS NULL),
 CHECK((side='COURIER' AND vehicle_checked IS TRUE AND load_checked IS TRUE)
  OR(side='OPS' AND vehicle_checked IS NULL AND load_checked IS NULL))
);

CREATE TABLE dispatch.custody_movement (
 id UUID PRIMARY KEY,trip_id UUID NOT NULL UNIQUE REFERENCES dispatch.linehaul_trip(id),
 trip_version BIGINT NOT NULL CHECK(trip_version BETWEEN 2 AND 9007199254740991),
 assignment_id UUID NOT NULL,origin_site_id UUID NOT NULL,
 driver_id UUID NOT NULL REFERENCES identity.user_account(id),
 ops_confirmation_id UUID NOT NULL UNIQUE REFERENCES dispatch.linehaul_handover_confirmation(id),
 driver_confirmation_id UUID NOT NULL UNIQUE REFERENCES dispatch.linehaul_handover_confirmation(id),
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),occurred_at TIMESTAMPTZ NOT NULL,
 UNIQUE(id,trip_id),
 FOREIGN KEY(trip_id,trip_version) REFERENCES dispatch.linehaul_trip_revision(trip_id,version) DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(assignment_id,trip_id) REFERENCES dispatch.linehaul_trip_assignment(id,trip_id),
 FOREIGN KEY(trip_id,origin_site_id) REFERENCES dispatch.linehaul_trip(id,origin_site_id),
 CHECK(ops_confirmation_id<>driver_confirmation_id)
);
CREATE TABLE dispatch.custody_movement_item (
 movement_id UUID NOT NULL REFERENCES dispatch.custody_movement(id),parcel_id UUID NOT NULL,shipment_id UUID NOT NULL,
 previous_version BIGINT NOT NULL CHECK(previous_version>0),
 current_version BIGINT NOT NULL CHECK(current_version=previous_version+1 AND current_version<=9007199254740991),
 PRIMARY KEY(movement_id,parcel_id),UNIQUE(parcel_id,current_version),UNIQUE(movement_id,parcel_id,current_version),
 FOREIGN KEY(parcel_id,shipment_id) REFERENCES dispatch.pilot_custody(parcel_id,shipment_id)
);
ALTER TABLE dispatch.pilot_custody ADD CONSTRAINT custody_current_movement
 FOREIGN KEY(current_movement_id,parcel_id,custody_version)
 REFERENCES dispatch.custody_movement_item(movement_id,parcel_id,current_version) DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE dispatch.linehaul_shipment_occurrence (
 id UUID PRIMARY KEY,position BIGINT NOT NULL UNIQUE CHECK(position BETWEEN 1 AND 9007199254740991),
 shipment_id UUID NOT NULL,movement_id UUID NOT NULL,trip_id UUID NOT NULL,
 event_type TEXT NOT NULL CHECK(event_type='HANDOVER_CONFIRMED'),
 occurred_at TIMESTAMPTZ NOT NULL,site_code TEXT NOT NULL,
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),parcel_ids UUID[] NOT NULL,
 UNIQUE(movement_id,shipment_id),
 FOREIGN KEY(movement_id,trip_id) REFERENCES dispatch.custody_movement(id,trip_id),
 CHECK(site_code ~ '^[A-Z0-9][A-Z0-9_-]{0,63}$'),
 CHECK(cardinality(parcel_ids) BETWEEN 1 AND 200 AND array_position(parcel_ids,NULL) IS NULL)
);
CREATE INDEX linehaul_occurrence_shipment_position ON dispatch.linehaul_shipment_occurrence(shipment_id,position);
REVOKE ALL ON dispatch.linehaul_handover_scan,dispatch.linehaul_handover_confirmation,
 dispatch.custody_movement,dispatch.custody_movement_item,dispatch.linehaul_shipment_occurrence FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.guard_linehaul_current_holder() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'CUSTODY_HISTORY_IMMUTABLE' USING ERRCODE='23514';END IF;
 IF TG_OP='INSERT' THEN
  IF NEW.current_holder_kind IS NOT NULL OR NEW.current_site_code IS NOT NULL OR NEW.current_courier_id IS NOT NULL
   OR NEW.custody_version IS NOT NULL OR NEW.current_movement_id IS NOT NULL THEN
   RAISE EXCEPTION 'INITIAL_CUSTODY_PROJECTION_REQUIRED' USING ERRCODE='23514';END IF;
  NEW.current_holder_kind:='SITE';NEW.current_site_code:=NEW.station_code;NEW.custody_version:=1;RETURN NEW;
 END IF;
 IF ROW(NEW.acceptance_id,NEW.parcel_id,NEW.scan_id,NEW.shipment_id,NEW.station_code,NEW.actor_id,NEW.occurred_at)
  IS DISTINCT FROM ROW(OLD.acceptance_id,OLD.parcel_id,OLD.scan_id,OLD.shipment_id,OLD.station_code,OLD.actor_id,OLD.occurred_at)
  OR NEW.custody_version<>OLD.custody_version+1
  OR OLD.current_holder_kind<>'SITE' OR NEW.current_holder_kind<>'COURIER'
  OR NEW.current_site_code IS NOT NULL OR NEW.current_courier_id IS NULL
  OR NOT EXISTS(SELECT 1 FROM dispatch.custody_movement m
   JOIN dispatch.custody_movement_item i ON i.movement_id=m.id
   JOIN dispatch.carrier_site s ON s.id=m.origin_site_id
   WHERE m.id=NEW.current_movement_id AND s.code=OLD.current_site_code AND m.driver_id=NEW.current_courier_id
    AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id
    AND i.previous_version=OLD.custody_version AND i.current_version=NEW.custody_version
    AND m.xmin::TEXT=pg_current_xact_id()::TEXT AND i.xmin::TEXT=pg_current_xact_id()::TEXT)
 THEN RAISE EXCEPTION 'TWO_SIDED_CUSTODY_MOVEMENT_REQUIRED' USING ERRCODE='23514';END IF;
 RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION dispatch.guard_linehaul_current_holder() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER custody_current_holder_guard BEFORE INSERT OR UPDATE OR DELETE ON dispatch.pilot_custody
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_linehaul_current_holder();

CREATE TRIGGER linehaul_handover_scan_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_handover_scan
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER linehaul_handover_confirmation_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_handover_confirmation
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER custody_movement_immutable BEFORE UPDATE OR DELETE ON dispatch.custody_movement
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER custody_movement_item_immutable BEFORE UPDATE OR DELETE ON dispatch.custody_movement_item
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER linehaul_shipment_occurrence_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_shipment_occurrence
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();


DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;


ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;
ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER'));


SET LOCAL ROLE dispatch_network_writer;


ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;
ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER'));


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
   IF (p_input->>'siteId')::UUID IS NULL OR p_input->>'grantId' IS NOT NULL OR p_input->>'permission' IS NULL OR p_input->>'permission' NOT IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER')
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
  OR (action='GRANT_SITE' AND sp.purpose='COURIER' AND p_input->>'permission' NOT IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER')) OR(action='GRANT_SITE' AND sp.purpose='OPERATIONS' AND p_input->>'permission' IN('LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER')) THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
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
  OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version version WHERE version.site_id=p_site AND version.environment=env AND version.state='ACTIVE' AND (CASE WHEN p_permission IN('LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER') THEN 'SITE_READ' WHEN p_permission IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','TRANSFER_HANDOVER') THEN 'STATION_INTAKE' ELSE p_permission END)=ANY(version.capabilities)
   AND (p_permission NOT IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','TRANSFER_HANDOVER') OR EXISTS(SELECT 1 FROM dispatch.carrier_site station WHERE station.id=p_site AND station.type='STATION'))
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
  IF NEW.state<>'ACTIVE' OR NEW.version<>1 OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version v WHERE v.site_id=NEW.site_id AND v.state='ACTIVE' AND (CASE WHEN NEW.permission IN('LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER') THEN 'SITE_READ' WHEN NEW.permission IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','TRANSFER_HANDOVER') THEN 'STATION_INTAKE' ELSE NEW.permission END)=ANY(v.capabilities)
   AND (NEW.permission NOT IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','TRANSFER_HANDOVER') OR EXISTS(SELECT 1 FROM dispatch.carrier_site station WHERE station.id=NEW.site_id AND station.type='STATION'))
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=v.site_id AND x.effective_from<=NEW.effective_from) AND (v.effective_to IS NULL OR v.effective_to>NEW.effective_from)) THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_INVALID' USING ERRCODE='23514';END IF;
 ELSE
  IF OLD.state<>'ACTIVE' OR NEW.state<>'REVOKED' OR NEW.version<>OLD.version+1
  OR ROW(NEW.id,NEW.account_id,NEW.site_id,NEW.permission,NEW.effective_from,NEW.effective_to) IS DISTINCT FROM ROW(OLD.id,OLD.account_id,OLD.site_id,OLD.permission,OLD.effective_from,OLD.effective_to) THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_IMMUTABLE' USING ERRCODE='23514';END IF;
 END IF;RETURN NEW;
END $$;

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;


REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;


CREATE OR REPLACE FUNCTION dispatch.linehaul_ops_allowed(p_actor UUID,p_site UUID,p_environment TEXT,p_permission TEXT) RETURNS BOOLEAN
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT p_permission IN('TRANSFER_READ','TRANSFER_PREPARE','TRANSFER_HANDOVER') AND EXISTS(
  SELECT 1 FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
  WHERE s.id=p_site AND s.type='STATION' AND v.environment=p_environment AND v.state='ACTIVE'
   AND 'STATION_INTAKE'=ANY(v.capabilities) AND v.effective_from<=clock_timestamp() AND(v.effective_to IS NULL OR v.effective_to>clock_timestamp())
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=clock_timestamp()))
 AND NOT EXISTS(SELECT 1 FROM unnest(ARRAY['SITE_READ','STATION_INVENTORY_READ','STATION_MANIFEST_READ',p_permission]) n(permission)
  WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site
   AND a.permission=n.permission AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()))
$$;

CREATE OR REPLACE FUNCTION dispatch.network_site_has_open_custody(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_code TEXT)
RETURNS BOOLEAN LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 IF NOT identity.network_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 LOCK TABLE dispatch.pilot_custody IN SHARE MODE;
 RETURN EXISTS(SELECT 1 FROM dispatch.pilot_custody WHERE current_holder_kind='SITE' AND current_site_code=p_code) OR EXISTS(SELECT 1 FROM dispatch.linehaul_trip t JOIN dispatch.carrier_site s ON s.id IN(t.origin_site_id,t.destination_site_id) WHERE s.code=p_code AND t.state='HANDOVER_CONFIRMED');
END $$;

CREATE OR REPLACE FUNCTION dispatch.station_require_sort_facts(p_site UUID,p_environment TEXT,p_facts JSONB)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE route JSONB;stamp TIMESTAMPTZ:=clock_timestamp();BEGIN
 IF p_facts IS NULL OR jsonb_typeof(p_facts)<>'object'
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_facts) k) IS DISTINCT FROM
    ARRAY['bookingDatasetVersion','coverage','dropOffCode','handlingVersion','parcelId','route','shipmentId']::TEXT[] THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_require_coverage_window(p_facts->'coverage');
 route:=p_facts->'route';
 IF jsonb_typeof(route) IS DISTINCT FROM 'object' OR
  (SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(route) k) IS DISTINCT FROM ARRAY[
   'datasetVersion','destinationAreaCode','destinationCode','destinationSiteId','destinationSiteVersion','effectiveFrom',
   'effectiveTo','linkId','linkVersion','originAreaCode','originSiteId','originSiteVersion','serviceCode']::TEXT[]
  OR p_facts->>'bookingDatasetVersion' IS NULL OR p_facts->>'bookingDatasetVersion' !~ '^[A-Z0-9][A-Z0-9_-]{0,63}$'
  OR(p_facts->>'handlingVersion')::BIGINT IS DISTINCT FROM 1 THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.pilot_custody c JOIN dispatch.pilot_intake_acceptance a ON a.id=c.acceptance_id
   JOIN dispatch.carrier_site s ON s.id=a.site_id
   WHERE c.parcel_id=(p_facts->>'parcelId')::UUID AND c.shipment_id=(p_facts->>'shipmentId')::UUID
    AND c.current_holder_kind='SITE' AND c.current_site_code=c.station_code AND a.site_id=p_site AND a.environment=p_environment AND a.provenance='SIMULATION'
    AND c.station_code=s.code AND c.shipment_id=a.shipment_id) THEN
  RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_link l
   JOIN dispatch.carrier_site os ON os.id=l.from_site_id JOIN dispatch.carrier_site ds ON ds.id=l.to_site_id
   JOIN dispatch.carrier_site_version o ON o.site_id=os.id JOIN dispatch.carrier_site_version d ON d.site_id=ds.id
   WHERE l.link_id=(route->>'linkId')::UUID AND l.version=(route->>'linkVersion')::BIGINT
    AND l.from_site_id=p_site AND p_site=(route->>'originSiteId')::UUID
    AND l.to_site_id=(route->>'destinationSiteId')::UUID AND os.type='STATION' AND ds.code=route->>'destinationCode'
    AND os.code=p_facts->>'dropOffCode' AND l.drop_off_code=os.code
    AND l.dataset_version=route->>'datasetVersion' AND l.service_code=route->>'serviceCode'
    AND l.area_code=route->>'originAreaCode' AND o.area_code=route->>'originAreaCode'
    AND d.area_code=route->>'destinationAreaCode' AND o.version=(route->>'originSiteVersion')::BIGINT
    AND d.version=(route->>'destinationSiteVersion')::BIGINT AND o.environment=p_environment AND d.environment=p_environment
    AND o.state='ACTIVE' AND d.state='ACTIVE' AND 'SITE_READ'=ANY(o.capabilities) AND 'SITE_READ'=ANY(d.capabilities)
    AND o.provenance='SIMULATION' AND d.provenance='SIMULATION'
    AND l.effective_from<=stamp AND(l.effective_to IS NULL OR l.effective_to>stamp)
    AND o.effective_from<=stamp AND(o.effective_to IS NULL OR o.effective_to>stamp)
    AND d.effective_from<=stamp AND(d.effective_to IS NULL OR d.effective_to>stamp)
    AND l.effective_from=(route->>'effectiveFrom')::TIMESTAMPTZ
    AND l.effective_to IS NOT DISTINCT FROM (route->>'effectiveTo')::TIMESTAMPTZ
    AND l.version=(SELECT max(x.version) FROM dispatch.carrier_site_link x WHERE x.link_id=l.link_id AND x.effective_from<=stamp)
    AND o.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=o.site_id AND x.effective_from<=stamp)
    AND d.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=d.site_id AND x.effective_from<=stamp)) THEN
  RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
END $$;

CREATE OR REPLACE FUNCTION dispatch.station_sort_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE parcel UUID;before_version BIGINT;page_size INTEGER;items JSONB;last_version BIGINT;receipt dispatch.station_command_receipt;h BYTEA;BEGIN
 PERFORM dispatch.station_require_authority(p_actor,p_session,p_auth,p_environment,p_site,
   CASE WHEN p_operation='REPLAY' THEN 'STATION_SORT_WRITE' ELSE 'STATION_INVENTORY_READ' END);
 IF p_input IS NULL OR jsonb_typeof(p_input)<>'object' OR p_operation IS NULL OR
  p_operation NOT IN('CURRENT','HISTORY','COMMAND','REPLAY') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation IN('COMMAND','REPLAY') THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM
    (CASE WHEN p_operation='REPLAY' THEN ARRAY['command','key'] ELSE ARRAY['key'] END)::TEXT[] THEN
   RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=(p_input->>'key')::UUID;
  IF NOT FOUND THEN IF p_operation='REPLAY' THEN RETURN NULL;END IF;RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  IF receipt.operation<>'SORT_CONFIRM' THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  IF p_operation='REPLAY' THEN
   h:=sha256(convert_to(jsonb_build_array('STATION_SORT_V1',p_actor,p_site,p_input->'command')::TEXT,'UTF8'));
   IF h<>receipt.input_digest THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  END IF;
  RETURN jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB);
 END IF;
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM
   (CASE WHEN p_operation='CURRENT' THEN ARRAY['parcelId'] ELSE ARRAY['beforeVersion','limit','parcelId'] END)::TEXT[] THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 parcel:=(p_input->>'parcelId')::UUID;
 IF NOT EXISTS(SELECT 1 FROM dispatch.pilot_custody c JOIN dispatch.pilot_intake_acceptance a ON a.id=c.acceptance_id
   WHERE c.parcel_id=parcel AND c.current_holder_kind='SITE' AND c.current_site_code=c.station_code AND a.site_id=p_site AND a.environment=p_environment) THEN
  RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF p_operation='CURRENT' THEN
  RETURN jsonb_build_object('decision',(SELECT dispatch.station_sort_json(d.decision_id) FROM dispatch.station_sort_current d WHERE d.parcel_id=parcel),
   'allocated',EXISTS(SELECT 1 FROM dispatch.station_parcel_allocation WHERE parcel_id=parcel),
   'canWrite',EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site
     AND a.permission='STATION_SORT_WRITE' AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()));
 END IF;
 before_version:=(p_input->>'beforeVersion')::BIGINT;page_size:=(p_input->>'limit')::INTEGER;
 IF page_size IS NULL OR page_size NOT BETWEEN 1 AND 50 OR before_version<1 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 SELECT coalesce(jsonb_agg(dispatch.station_sort_json(id) ORDER BY version DESC),'[]'::JSONB),min(version)
  INTO items,last_version FROM(SELECT id,version FROM dispatch.station_sort_decision WHERE parcel_id=parcel AND site_id=p_site
    AND(before_version IS NULL OR version<before_version) ORDER BY version DESC LIMIT page_size) page;
 RETURN jsonb_build_object('items',items,'nextBeforeVersion',CASE WHEN EXISTS(SELECT 1 FROM dispatch.station_sort_decision
   WHERE parcel_id=parcel AND site_id=p_site AND version<last_version) THEN last_version END);
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_source(p_site UUID,p_manifest UUID,p_version BIGINT,p_seal UUID,p_environment TEXT,p_current_route BOOLEAN)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;s dispatch.station_manifest_seal;items JSONB;BEGIN
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=p_manifest AND site_id=p_site;
 IF m.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF m.version<>p_version THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 SELECT * INTO s FROM dispatch.station_manifest_seal WHERE id=p_seal AND manifest_id=m.id AND revision_id=m.revision_id AND manifest_version=m.version AND site_id=p_site;
 IF m.state<>'SEALED' OR s.id IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 items:=dispatch.station_manifest_items(m.revision_id);
 IF jsonb_array_length(items) NOT BETWEEN 1 AND 200 OR EXISTS(
  SELECT 1 FROM dispatch.station_manifest_item i LEFT JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=i.shipment_id
  LEFT JOIN dispatch.pilot_intake_acceptance ia ON ia.id=c.acceptance_id
  LEFT JOIN dispatch.station_parcel_allocation a ON a.parcel_id=i.parcel_id
  WHERE i.revision_id=m.revision_id AND(c.parcel_id IS NULL OR ia.site_id<>p_site OR ia.environment<>p_environment OR ia.provenance<>'SIMULATION'
   OR c.current_holder_kind<>'SITE' OR c.current_site_code<>c.station_code OR a.parcel_id IS NULL OR a.manifest_id<>m.id OR a.site_id<>p_site OR a.state<>'SEALED' OR a.decision_id<>i.decision_id OR a.decision_version<>i.decision_version))
  OR(SELECT count(*) FROM dispatch.station_parcel_allocation a WHERE a.manifest_id=m.id)<>jsonb_array_length(items) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF p_current_route AND NOT dispatch.station_manifest_same_route(m.route,dispatch.station_manifest_route(p_site,p_environment,dispatch.station_manifest_reference(m.route))) THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
 RETURN jsonb_build_object('manifestId',m.id,'manifestVersion',m.version,'sealId',s.id,'revisionId',m.revision_id,'route',m.route,'items',items);
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_trip_json(p_trip UUID,p_version BIGINT) RETURNS JSONB
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('id',t.id,'code',t.code,'version',r.version,'state',CASE WHEN EXISTS(SELECT 1 FROM dispatch.custody_movement cm WHERE cm.trip_id=t.id AND cm.trip_version<=r.version) THEN 'HANDOVER_CONFIRMED' ELSE 'ASSIGNED' END,'manifestId',t.manifest_id,'manifestVersion',t.manifest_version,
 'seal',jsonb_build_object('id',s.id,'manifestVersion',s.manifest_version,'sealedAt',s.sealed_at),'route',m.route,
 'assignment',jsonb_build_object('id',a.id,'version',a.version,'driverId',a.driver_id,'driverDisplayName',a.driver_name),
 'items',(SELECT jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'shipmentId',i.shipment_id,'barcode',NULL) ORDER BY i.parcel_id) FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id),
 'createdAt',t.created_at,'updatedAt',r.recorded_at,'provenance','LOCAL_TEST')
 FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_trip_revision r ON r.trip_id=t.id AND r.version=p_version
 JOIN dispatch.linehaul_trip_assignment a ON a.id=r.assignment_id AND a.trip_id=t.id
 JOIN dispatch.station_manifest m ON m.id=t.manifest_id JOIN dispatch.station_manifest_seal s ON s.id=t.seal_id WHERE t.id=p_trip
$$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_trip_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;m dispatch.station_manifest;s dispatch.station_manifest_seal;old dispatch.station_command_receipt;
 row RECORD;size INTEGER;after_id UUID;total BIGINT:=0;seen INTEGER:=0;last_id UUID;next_id UUID;items JSONB:='[]'::JSONB;
 key UUID;op TEXT;command JSONB;h BYTEA;route JSONB;driver JSONB;source JSONB;BEGIN
 PERFORM dispatch.linehaul_require_ops(p_actor,p_session,p_auth,p_environment,p_site,
  CASE WHEN p_operation IN('REPLAY','COMMAND','DRIVERS') THEN 'TRANSFER_PREPARE' ELSE 'TRANSFER_READ' END);
 IF p_input IS NULL OR jsonb_typeof(p_input)<>'object' OR p_operation IS NULL OR p_operation NOT IN('LIST','DETAIL','ELIGIBLE','DRIVERS','COMMAND','REPLAY') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation IN('COMMAND','REPLAY') THEN
  key:=(p_input->>'key')::UUID;IF key IS NULL OR key='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO old FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=key;
  IF p_operation='COMMAND' THEN
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['key']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
   IF old.operation NOT IN('TRIP_CREATE','TRIP_REASSIGN') OR old.operation IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;RETURN old.result;
  END IF;
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['command','key','operation']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  op:=p_input->>'operation';command:=p_input->'command';PERFORM dispatch.linehaul_validate_command(op,command);
  h:=sha256(convert_to(jsonb_build_array('LINEHAUL_PLANNING_V1',p_actor,p_site,op,command)::TEXT,'UTF8'));
  IF old.operation_key IS NOT NULL THEN
   IF old.operation<>'TRIP_'||op OR old.input_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
   RETURN jsonb_build_object('result',jsonb_set(old.result,'{receipt,replayed}','true'::JSONB),'route',NULL);
  END IF;
  IF op='CREATE' THEN SELECT * INTO m FROM dispatch.station_manifest WHERE id=(command->>'manifestId')::UUID AND site_id=p_site;
  ELSE SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=(command->>'tripId')::UUID AND origin_site_id=p_site;
   SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id AND site_id=p_site;END IF;
  IF m.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('result',NULL,'route',m.route);
 END IF;
 IF p_operation='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['tripId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=(p_input->>'tripId')::UUID AND origin_site_id=p_site;
  IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  PERFORM dispatch.linehaul_source(p_site,t.manifest_id,t.manifest_version,t.seal_id,p_environment,FALSE);
  RETURN dispatch.linehaul_trip_json(t.id,t.version);
 END IF;
 size:=(p_input->>'limit')::INTEGER;after_id:=(p_input->>'after')::UUID;
 IF size IS NULL OR size NOT BETWEEN 1 AND 50 OR after_id='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation='LIST' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','code','driverId','limit']::TEXT[]
   OR length(coalesce(p_input->>'code',''))>80 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id
   WHERE lt.state='ASSIGNED' AND lt.origin_site_id=p_site AND(p_input->>'code' IS NULL OR strpos(lt.code,p_input->>'code')>0)
    AND(p_input->>'driverId' IS NULL OR a.driver_id=(p_input->>'driverId')::UUID) ORDER BY lt.id LOOP
   total:=total+1;
   IF after_id IS NULL OR t.id>after_id THEN seen:=seen+1;IF seen<=size THEN items:=items||jsonb_build_array(dispatch.linehaul_trip_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;END IF;
  END LOOP;
  RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id,'canPrepare',dispatch.linehaul_ops_allowed(p_actor,p_site,p_environment,'TRANSFER_PREPARE'));
 ELSIF p_operation='ELIGIBLE' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  FOR row IN SELECT sm.id,sm.version,sm.code,sm.route,ss.id seal_id,ss.sealed_at FROM dispatch.station_manifest sm JOIN dispatch.station_manifest_seal ss ON ss.manifest_id=sm.id
   WHERE sm.site_id=p_site AND sm.state='SEALED' AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_manifest_allocation a WHERE a.manifest_id=sm.id) ORDER BY sm.id LOOP
   IF NOT dispatch.linehaul_eligible_source(p_site,row.id,row.version,row.seal_id,p_environment) THEN CONTINUE;END IF;
   total:=total+1;IF after_id IS NULL OR row.id>after_id THEN seen:=seen+1;IF seen<=size THEN
    SELECT dispatch.station_manifest_items(sm.revision_id) INTO source FROM dispatch.station_manifest sm WHERE sm.id=row.id;
    items:=items||jsonb_build_array(jsonb_build_object('id',row.id,'code',row.code,'version',row.version,'route',row.route,
     'seal',jsonb_build_object('id',row.seal_id,'manifestVersion',row.version,'sealedAt',row.sealed_at),'itemCount',jsonb_array_length(source)));last_id:=row.id;ELSE next_id:=last_id;END IF;END IF;
  END LOOP;RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id);
 ELSE
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','limit','manifestId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO m FROM dispatch.station_manifest WHERE id=(p_input->>'manifestId')::UUID AND site_id=p_site;
  SELECT * INTO s FROM dispatch.station_manifest_seal WHERE manifest_id=m.id;
  PERFORM dispatch.linehaul_source(p_site,m.id,m.version,s.id,p_environment,TRUE);
  FOR row IN SELECT DISTINCT a.account_id FROM dispatch.operational_site_assignment a WHERE a.site_id=p_site AND a.permission='LINEHAUL_TRIP_READ' AND a.state='ACTIVE' ORDER BY a.account_id LOOP
   driver:=dispatch.linehaul_driver(row.account_id,p_environment,p_site,(m.route->>'destinationSiteId')::UUID);IF driver IS NULL THEN CONTINUE;END IF;
   total:=total+1;IF after_id IS NULL OR row.account_id>after_id THEN seen:=seen+1;IF seen<=size THEN
    items:=items||jsonb_build_array(jsonb_build_object('accountId',row.account_id,'displayName',driver->'principal'->>'displayName',
     'eligibilityRevision',encode(sha256(convert_to(driver::TEXT,'UTF8')),'hex')));last_id:=row.account_id;ELSE next_id:=last_id;END IF;END IF;
  END LOOP;RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id);
 END IF;
END $$;

CREATE OR REPLACE FUNCTION dispatch.courier_linehaul_trip_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;size INTEGER;after_id UUID;total BIGINT:=0;seen INTEGER:=0;last_id UUID;next_id UUID;items JSONB:='[]'::JSONB;BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment) THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);
 IF p_operation IS NULL OR p_operation NOT IN('LIST','DETAIL') OR p_input IS NULL OR jsonb_typeof(p_input)<>'object' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['tripId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT lt.* INTO t FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id WHERE lt.id=(p_input->>'tripId')::UUID AND a.driver_id=p_actor;
  IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  IF dispatch.linehaul_driver(p_actor,p_environment,t.origin_site_id,t.destination_site_id) IS NULL THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
  PERFORM dispatch.linehaul_source(t.origin_site_id,t.manifest_id,t.manifest_version,t.seal_id,p_environment,FALSE);
  RETURN dispatch.linehaul_trip_json(t.id,t.version);
 END IF;
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 size:=(p_input->>'limit')::INTEGER;after_id:=(p_input->>'after')::UUID;
 IF size IS NULL OR size NOT BETWEEN 1 AND 50 OR after_id='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF(SELECT count(DISTINCT a.site_id) FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.permission='LINEHAUL_TRIP_READ' AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()
  AND EXISTS(SELECT 1 FROM dispatch.operational_site_assignment b WHERE b.account_id=p_actor AND b.site_id=a.site_id AND b.permission='SITE_READ' AND b.state='ACTIVE' AND b.effective_from<=clock_timestamp() AND b.effective_to>clock_timestamp()))<2 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id WHERE a.driver_id=p_actor AND lt.state='ASSIGNED' ORDER BY lt.id LOOP
  IF dispatch.linehaul_driver(p_actor,p_environment,t.origin_site_id,t.destination_site_id) IS NULL THEN CONTINUE;END IF;
  total:=total+1;IF after_id IS NULL OR t.id>after_id THEN seen:=seen+1;IF seen<=size THEN items:=items||jsonb_build_array(dispatch.linehaul_trip_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;END IF;
 END LOOP;RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id);
END $$;

CREATE OR REPLACE FUNCTION dispatch.guard_linehaul_trip_current() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF TG_OP='DELETE' OR NEW.version<>OLD.version+1 OR OLD.state<>'ASSIGNED'
 OR ROW(NEW.id,NEW.code,NEW.manifest_id,NEW.manifest_version,NEW.seal_id,NEW.origin_site_id,NEW.destination_site_id,NEW.created_by,NEW.created_at)
 IS DISTINCT FROM ROW(OLD.id,OLD.code,OLD.manifest_id,OLD.manifest_version,OLD.seal_id,OLD.origin_site_id,OLD.destination_site_id,OLD.created_by,OLD.created_at)
 OR(NEW.state='HANDOVER_CONFIRMED' AND NEW.assignment_id<>OLD.assignment_id)
 THEN RAISE EXCEPTION 'TRIP_REVISION_REQUIRED' USING ERRCODE='23514';END IF;RETURN NEW;
END $$;

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_operation_permission;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM'));
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER','LINEHAUL_HANDOVER'));
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_operation_permission CHECK(
 (operation='SORT_CONFIRM' AND permission='STATION_SORT_WRITE') OR
 (operation IN('MANIFEST_CREATE','MANIFEST_REPLACE') AND permission='STATION_MANIFEST_WRITE') OR
 (operation='MANIFEST_SEAL' AND permission='STATION_MANIFEST_SEAL') OR
 (operation IN('TRIP_CREATE','TRIP_REASSIGN') AND permission='TRANSFER_PREPARE') OR
 (operation IN('HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM') AND permission='TRANSFER_HANDOVER') OR
 (operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM') AND permission='LINEHAUL_HANDOVER'));
CREATE UNIQUE INDEX linehaul_courier_operation_key ON dispatch.station_command_receipt(actor_id,operation_key)
 WHERE operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM');

CREATE FUNCTION dispatch.linehaul_handover_manifest(p_trip UUID) RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;m dispatch.station_manifest;s dispatch.station_manifest_seal;items JSONB;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
 SELECT * INTO s FROM dispatch.station_manifest_seal WHERE id=t.seal_id AND manifest_id=m.id AND revision_id=m.revision_id AND manifest_version=t.manifest_version;
 IF t.id IS NULL OR m.id IS NULL OR s.id IS NULL OR m.state<>'SEALED' OR m.version<>t.manifest_version
  OR m.site_id<>t.origin_site_id OR (m.route->>'destinationSiteId')::UUID<>t.destination_site_id
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_manifest_allocation x WHERE x.trip_id=t.id AND x.manifest_id=m.id AND x.seal_id=s.id)
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 items:=dispatch.station_manifest_items(m.revision_id);
 IF jsonb_array_length(items) NOT BETWEEN 1 AND 200 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 RETURN jsonb_build_object('manifestId',m.id,'manifestVersion',m.version,'sealId',s.id,'revisionId',m.revision_id,'route',m.route,'items',items);
END $$;

CREATE FUNCTION dispatch.linehaul_handover_courier_allowed(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_trip UUID,p_write BOOLEAN)
RETURNS BOOLEAN LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT coalesce(identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment)
  AND EXISTS(SELECT 1 FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_trip_assignment a ON a.id=t.assignment_id
   WHERE t.id=p_trip AND a.driver_id=p_actor
    AND dispatch.linehaul_driver(p_actor,p_environment,t.origin_site_id,t.destination_site_id) IS NOT NULL
    AND(NOT p_write OR EXISTS(SELECT 1 FROM dispatch.operational_site_assignment g
     WHERE g.account_id=p_actor AND g.site_id=t.origin_site_id AND g.permission='LINEHAUL_HANDOVER'
      AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()))),FALSE)
$$;

CREATE FUNCTION dispatch.linehaul_handover_admit(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_side TEXT,p_site UUID,p_write BOOLEAN)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF p_side='OPS' THEN
  PERFORM dispatch.linehaul_require_ops(p_actor,p_session,p_auth,p_environment,p_site,CASE WHEN p_write THEN 'TRANSFER_HANDOVER' ELSE 'TRANSFER_READ' END);
 ELSIF p_side='COURIER' THEN
  PERFORM pg_advisory_xact_lock(5279420865908921433);
  IF NOT identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment) THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
  PERFORM pg_advisory_xact_lock(730021,1);
 ELSE RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_handover_trip(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_side TEXT,p_site UUID,p_trip UUID,p_write BOOLEAN)
RETURNS dispatch.linehaul_trip LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip AND(p_side='COURIER' OR origin_site_id=p_site);
 IF t.id IS NULL OR(p_side='COURIER' AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip_assignment a WHERE a.id=t.assignment_id AND a.driver_id=p_actor))
 THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF p_side='COURIER' AND NOT dispatch.linehaul_handover_courier_allowed(p_actor,p_session,p_auth,p_environment,t.id,p_write)
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 RETURN t;
END $$;

CREATE FUNCTION dispatch.linehaul_handover_current_source(p_trip UUID,p_environment TEXT) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;m dispatch.station_manifest;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;
 IF t.state='ASSIGNED' THEN
  PERFORM dispatch.linehaul_source(t.origin_site_id,t.manifest_id,t.manifest_version,t.seal_id,p_environment,FALSE);
 ELSE
  SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
  IF NOT EXISTS(SELECT 1 FROM dispatch.custody_movement cm WHERE cm.trip_id=t.id AND cm.trip_version=t.version AND cm.environment=p_environment)
   OR EXISTS(SELECT 1 FROM dispatch.station_manifest_item i JOIN dispatch.linehaul_trip_assignment a ON a.id=t.assignment_id
    LEFT JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=i.shipment_id
    LEFT JOIN dispatch.custody_movement cm ON cm.id=c.current_movement_id AND cm.trip_id=t.id
    WHERE i.revision_id=m.revision_id AND(c.parcel_id IS NULL OR cm.id IS NULL OR c.current_holder_kind<>'COURIER' OR c.current_courier_id<>a.driver_id))
   THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_handover_workspace(p_trip UUID,p_version BIGINT,p_actor UUID,p_session UUID,p_auth BIGINT,p_side TEXT,p_environment TEXT)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;r dispatch.linehaul_trip_revision;j JSONB;scans JSONB;seal BOOLEAN;confirmed BOOLEAN;completed JSONB;can_write BOOLEAN;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;
 SELECT * INTO r FROM dispatch.linehaul_trip_revision WHERE trip_id=t.id AND version=p_version;
 j:=dispatch.linehaul_trip_json(p_trip,p_version);
 SELECT coalesce(jsonb_agg(x.parcel_id ORDER BY x.parcel_id) FILTER(WHERE x.kind='PARCEL'),'[]'::JSONB),coalesce(bool_or(x.kind='SEAL'),FALSE)
  INTO scans,seal FROM dispatch.linehaul_handover_scan x WHERE x.trip_id=t.id AND x.assignment_id=r.assignment_id
   AND x.actor_id=p_actor AND x.session_id=p_session AND x.security_version=p_auth AND x.side=p_side;
 SELECT jsonb_build_object('movementId',cm.id,'tripVersion',cm.trip_version,'confirmedAt',cm.occurred_at)
  INTO completed FROM dispatch.custody_movement cm WHERE cm.trip_id=t.id AND cm.trip_version<=p_version;
 confirmed:=completed IS NOT NULL OR EXISTS(SELECT 1 FROM dispatch.linehaul_handover_confirmation c
  WHERE c.trip_id=t.id AND c.assignment_id=r.assignment_id AND c.side='COURIER'
   AND dispatch.linehaul_handover_courier_allowed(c.actor_id,c.session_id,c.security_version,p_environment,t.id,TRUE));
 can_write:=completed IS NULL AND(CASE WHEN p_side='OPS' THEN dispatch.linehaul_ops_allowed(p_actor,t.origin_site_id,p_environment,'TRANSFER_HANDOVER')
  ELSE dispatch.linehaul_handover_courier_allowed(p_actor,p_session,p_auth,p_environment,t.id,TRUE) END);
 RETURN jsonb_build_object('trip',j,'scans',jsonb_build_object('sealVerified',seal,'parcelIds',scans),'driverConfirmed',confirmed,'handover',completed,'canHandover',can_write);
END $$;

CREATE FUNCTION dispatch.linehaul_handover_validate(p_operation TEXT,p_command JSONB,p_side TEXT) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE scan JSONB;checklist JSONB;value TEXT;BEGIN
 IF p_operation IS NULL OR p_operation NOT IN('SCAN','CONFIRM') OR jsonb_typeof(p_command) IS DISTINCT FROM 'object'
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_command) k) IS DISTINCT FROM ARRAY['checklist','expectedVersion','scan','tripId']::TEXT[]
  OR (p_command->>'tripId')::UUID IS NULL OR (p_command->>'tripId')::UUID='00000000-0000-0000-0000-000000000000'
  OR (p_command->>'expectedVersion')::BIGINT IS NULL OR (p_command->>'expectedVersion')::BIGINT NOT BETWEEN 1 AND 9007199254740990
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 scan:=p_command->'scan';checklist:=p_command->'checklist';
 IF p_operation='SCAN' THEN
  IF checklist IS DISTINCT FROM 'null'::JSONB OR jsonb_typeof(scan) IS DISTINCT FROM 'object'
   OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(scan) k) IS DISTINCT FROM ARRAY['kind','value']::TEXT[]
   OR scan->>'kind' IS NULL OR scan->>'kind' NOT IN('SEAL','PARCEL') OR jsonb_typeof(scan->'value') IS DISTINCT FROM 'string'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  value:=scan->>'value';
  IF(scan->>'kind'='SEAL' AND(value !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' OR value='00000000-0000-0000-0000-000000000000'))
   OR(scan->>'kind'='PARCEL' AND value !~ '^AP-P-[0-9a-f]{32}$') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 ELSIF scan IS DISTINCT FROM 'null'::JSONB OR(p_side='OPS' AND checklist IS DISTINCT FROM 'null'::JSONB)
  OR(p_side='COURIER' AND(jsonb_typeof(checklist) IS DISTINCT FROM 'object'
   OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(checklist) k) IS DISTINCT FROM ARRAY['loadChecked','vehicleChecked']::TEXT[]
   OR checklist->'loadChecked' IS DISTINCT FROM 'true'::JSONB OR checklist->'vehicleChecked' IS DISTINCT FROM 'true'::JSONB))
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_handover_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_side TEXT,p_site UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;receipt dispatch.station_command_receipt;command JSONB;key UUID;op TEXT;h BYTEA;page_size INTEGER;after_id UUID;
 items JSONB:='[]'::JSONB;total BIGINT:=0;seen INTEGER:=0;last_id UUID;next_id UUID;BEGIN
 PERFORM dispatch.linehaul_handover_admit(p_actor,p_session,p_auth,p_environment,p_side,p_site,p_operation IN('COMMAND','REPLAY'));
 IF p_operation IS NULL OR p_operation NOT IN('LIST','DETAIL','COMMAND','REPLAY') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation IN('COMMAND','REPLAY') THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM
   (CASE WHEN p_operation='COMMAND' THEN ARRAY['key'] ELSE ARRAY['command','key','operation'] END)::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  key:=(p_input->>'key')::UUID;IF key IS NULL OR key='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  IF p_operation='REPLAY' THEN command:=p_input->'command';op:=p_input->>'operation';PERFORM dispatch.linehaul_handover_validate(op,command,p_side);
   t:=dispatch.linehaul_handover_trip(p_actor,p_session,p_auth,p_environment,p_side,p_site,(command->>'tripId')::UUID,TRUE);
  END IF;
  SELECT x.* INTO receipt FROM dispatch.station_command_receipt x WHERE x.actor_id=p_actor AND x.operation_key=key
   AND(p_side='COURIER' AND x.operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM') OR p_side='OPS' AND x.site_id=p_site AND x.operation IN('HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM'));
  IF receipt.operation_key IS NOT NULL THEN
   t:=dispatch.linehaul_handover_trip(p_actor,p_session,p_auth,p_environment,p_side,p_site,receipt.target_id,TRUE);
   IF p_operation='REPLAY' THEN
    h:=sha256(convert_to(jsonb_build_array('LINEHAUL_HANDOVER_V1',p_side,p_actor,t.origin_site_id,op,command)::TEXT,'UTF8'));
    IF receipt.operation<>'HANDOVER_'||p_side||'_'||op OR receipt.input_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
    RETURN jsonb_build_object('result',jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB),'route',NULL);
   END IF;
   RETURN jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB);
  END IF;
  IF p_operation='COMMAND' THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('result',NULL,'route',(dispatch.linehaul_handover_manifest(t.id))->'route');
 ELSIF p_operation='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['tripId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  t:=dispatch.linehaul_handover_trip(p_actor,p_session,p_auth,p_environment,p_side,p_site,(p_input->>'tripId')::UUID,FALSE);
  PERFORM dispatch.linehaul_handover_current_source(t.id,p_environment);
  RETURN dispatch.linehaul_handover_workspace(t.id,t.version,p_actor,p_session,p_auth,p_side,p_environment);
 END IF;
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 page_size:=(p_input->>'limit')::INTEGER;after_id:=(p_input->>'after')::UUID;
 IF page_size IS NULL OR page_size NOT BETWEEN 1 AND 50 OR after_id='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_side='COURIER' AND(SELECT count(DISTINCT g.site_id) FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.permission='LINEHAUL_TRIP_READ'
  AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()
  AND EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=g.site_id AND a.permission='SITE_READ' AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()))<2
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id
  WHERE(p_side='OPS' AND lt.origin_site_id=p_site OR p_side='COURIER' AND a.driver_id=p_actor) ORDER BY lt.id LOOP
  IF p_side='COURIER' AND NOT dispatch.linehaul_handover_courier_allowed(p_actor,p_session,p_auth,p_environment,t.id,FALSE) THEN CONTINUE;END IF;
  total:=total+1;IF after_id IS NULL OR t.id>after_id THEN seen:=seen+1;IF seen<=page_size THEN items:=items||jsonb_build_array(dispatch.linehaul_trip_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;END IF;
 END LOOP;
 IF p_side='OPS' THEN RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id,'canHandover',dispatch.linehaul_ops_allowed(p_actor,p_site,p_environment,'TRANSFER_HANDOVER'));END IF;
 RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id);
END $$;

CREATE FUNCTION dispatch.linehaul_verify_handover_confirmation(p_id UUID,p_completed BOOLEAN) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE c dispatch.linehaul_handover_confirmation;t dispatch.linehaul_trip;m dispatch.station_manifest;expected INTEGER;BEGIN
 SELECT * INTO c FROM dispatch.linehaul_handover_confirmation WHERE id=p_id;
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=c.trip_id;SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
 IF c.id IS NULL OR c.assignment_id<>t.assignment_id OR c.seal_id<>t.seal_id
  OR c.trip_version<>t.version-(CASE WHEN p_completed THEN 1 ELSE 0 END)
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip_assignment a WHERE a.id=c.assignment_id AND a.version=c.assignment_version)
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_handover_admit(c.actor_id,c.session_id,c.security_version,c.environment,c.side,c.site_id,TRUE);
 IF c.side='COURIER' AND NOT dispatch.linehaul_handover_courier_allowed(c.actor_id,c.session_id,c.security_version,c.environment,t.id,TRUE)
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 expected:=(SELECT count(*) FROM dispatch.station_manifest_item WHERE revision_id=m.revision_id);
 IF cardinality(c.scan_ids)<>expected+1 OR cardinality(c.scan_ids)<>(SELECT count(DISTINCT v) FROM unnest(c.scan_ids) v)
  OR(SELECT count(*) FROM dispatch.linehaul_handover_scan s WHERE s.id=ANY(c.scan_ids) AND s.kind='SEAL' AND s.scan_value=t.seal_id::TEXT)<>1
  OR EXISTS(SELECT 1 FROM unnest(c.scan_ids) x(id) LEFT JOIN dispatch.linehaul_handover_scan s ON s.id=x.id
   WHERE s.id IS NULL OR ROW(s.trip_id,s.trip_version,s.assignment_id,s.assignment_version,s.actor_id,s.session_id,s.security_version,s.side,s.site_id,s.environment,s.seal_id)
    IS DISTINCT FROM ROW(c.trip_id,c.trip_version,c.assignment_id,c.assignment_version,c.actor_id,c.session_id,c.security_version,c.side,c.site_id,c.environment,c.seal_id)
    OR s.recorded_at>c.confirmed_at)
  OR EXISTS(SELECT 1 FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id AND NOT EXISTS(
    SELECT 1 FROM dispatch.linehaul_handover_scan s WHERE s.id=ANY(c.scan_ids) AND s.kind='PARCEL' AND s.parcel_id=i.parcel_id AND s.shipment_id=i.shipment_id))
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_handover_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_side TEXT,p_site UUID,p_key UUID,p_request UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;m dispatch.station_manifest;a dispatch.linehaul_trip_assignment;command JSONB;coverage JSONB;replay JSONB;source JSONB;
 record_id UUID:=gen_random_uuid();movement UUID;revision UUID;driver_confirmation UUID;scan_ids UUID[];scan_kind TEXT;value TEXT;parcel UUID;shipment UUID;
 stamp TIMESTAMPTZ;version BIGINT;h BYTEA;audit UUID:=gen_random_uuid();operation TEXT;result JSONB;row RECORD;position BIGINT;BEGIN
 PERFORM dispatch.linehaul_handover_admit(p_actor,p_session,p_auth,p_environment,p_side,p_site,TRUE);
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000'
  OR jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['command','coverage']::TEXT[]
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 command:=p_input->'command';coverage:=p_input->'coverage';PERFORM dispatch.linehaul_handover_validate(p_operation,command,p_side);
 replay:=dispatch.linehaul_handover_read(p_actor,p_session,p_auth,p_environment,p_side,p_site,'REPLAY',jsonb_build_object('key',p_key,'operation',p_operation,'command',command));
 IF replay->'result' IS DISTINCT FROM 'null'::JSONB THEN RETURN replay->'result';END IF;
 t:=dispatch.linehaul_handover_trip(p_actor,p_session,p_auth,p_environment,p_side,p_site,(command->>'tripId')::UUID,TRUE);
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id FOR UPDATE;
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=t.id FOR UPDATE;
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 IF t.version<>(command->>'expectedVersion')::BIGINT THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF t.state<>'ASSIGNED' THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 FOR row IN SELECT i.parcel_id FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id ORDER BY i.parcel_id LOOP
  PERFORM 1 FROM dispatch.pilot_custody WHERE parcel_id=row.parcel_id FOR UPDATE;
 END LOOP;
 source:=dispatch.linehaul_source(t.origin_site_id,t.manifest_id,t.manifest_version,t.seal_id,p_environment,p_side='OPS' AND p_operation='CONFIRM');
 IF p_side='OPS' AND p_operation='CONFIRM' THEN PERFORM dispatch.station_require_coverage_window(coverage);
 ELSIF coverage IS DISTINCT FROM 'null'::JSONB THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();version:=t.version;operation:='HANDOVER_'||p_side||'_'||p_operation;
 h:=sha256(convert_to(jsonb_build_array('LINEHAUL_HANDOVER_V1',p_side,p_actor,t.origin_site_id,p_operation,command)::TEXT,'UTF8'));
 IF p_operation='SCAN' THEN
  scan_kind:=command->'scan'->>'kind';value:=command->'scan'->>'value';
  IF scan_kind='SEAL' THEN IF value<>t.seal_id::TEXT THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  ELSE parcel:=substring(value FROM 6)::UUID;
   SELECT i.shipment_id INTO shipment FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id AND i.parcel_id=parcel;
   IF shipment IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  END IF;
  IF EXISTS(SELECT 1 FROM dispatch.linehaul_handover_scan s WHERE s.assignment_id=a.id AND s.actor_id=p_actor AND s.session_id=p_session AND s.kind=scan_kind AND s.scan_value=value)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  INSERT INTO dispatch.linehaul_handover_scan VALUES(record_id,t.id,t.version,a.id,a.version,p_actor,p_session,p_auth,t.origin_site_id,p_environment,p_side,scan_kind,value,t.seal_id,parcel,shipment,p_key,stamp);
 ELSE
  SELECT array_agg(s.id ORDER BY s.kind,s.parcel_id,s.id) INTO scan_ids FROM dispatch.linehaul_handover_scan s
   WHERE s.trip_id=t.id AND s.trip_version=t.version AND s.assignment_id=a.id AND s.actor_id=p_actor AND s.session_id=p_session AND s.security_version=p_auth AND s.side=p_side;
  IF scan_ids IS NULL OR EXISTS(SELECT 1 FROM dispatch.linehaul_handover_confirmation c WHERE c.assignment_id=a.id AND c.actor_id=p_actor AND c.session_id=p_session AND c.side=p_side)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  INSERT INTO dispatch.linehaul_handover_confirmation VALUES(record_id,t.id,t.version,a.id,a.version,p_actor,p_session,p_auth,t.origin_site_id,p_environment,p_side,t.seal_id,scan_ids,
   CASE WHEN p_side='COURIER' THEN TRUE END,CASE WHEN p_side='COURIER' THEN TRUE END,p_key,stamp);
  PERFORM dispatch.linehaul_verify_handover_confirmation(record_id,FALSE);
  IF p_side='OPS' THEN
   SELECT c.id INTO driver_confirmation FROM dispatch.linehaul_handover_confirmation c WHERE c.trip_id=t.id AND c.assignment_id=a.id AND c.side='COURIER'
    AND dispatch.linehaul_handover_courier_allowed(c.actor_id,c.session_id,c.security_version,p_environment,t.id,TRUE) ORDER BY c.confirmed_at DESC,c.id DESC LIMIT 1;
   IF driver_confirmation IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
   PERFORM dispatch.linehaul_verify_handover_confirmation(driver_confirmation,FALSE);
   movement:=gen_random_uuid();revision:=gen_random_uuid();version:=t.version+1;
   INSERT INTO dispatch.linehaul_trip_revision VALUES(revision,t.id,version,a.id,p_actor,t.origin_site_id,p_key,stamp);
   INSERT INTO dispatch.custody_movement VALUES(movement,t.id,version,a.id,t.origin_site_id,a.driver_id,record_id,driver_confirmation,p_environment,stamp);
   INSERT INTO dispatch.custody_movement_item SELECT movement,c.parcel_id,c.shipment_id,c.custody_version,c.custody_version+1 FROM dispatch.pilot_custody c
    JOIN dispatch.station_manifest_item i ON i.parcel_id=c.parcel_id AND i.shipment_id=c.shipment_id WHERE i.revision_id=m.revision_id ORDER BY c.parcel_id;
   UPDATE dispatch.pilot_custody c SET current_holder_kind='COURIER',current_site_code=NULL,current_courier_id=a.driver_id,custody_version=c.custody_version+1,current_movement_id=movement
    FROM dispatch.custody_movement_item i WHERE i.movement_id=movement AND i.parcel_id=c.parcel_id AND i.shipment_id=c.shipment_id;
   UPDATE dispatch.linehaul_trip lt SET version=lt.version+1,revision_id=revision,state='HANDOVER_CONFIRMED',updated_by=p_actor,updated_at=stamp WHERE lt.id=t.id;
   -- All physical writers hold the existing Network lock until COMMIT. A later
   -- position cannot become visible while an earlier movement is uncommitted.
   FOR row IN SELECT i.shipment_id,array_agg(i.parcel_id ORDER BY i.parcel_id) parcels FROM dispatch.custody_movement_item i WHERE i.movement_id=movement GROUP BY i.shipment_id ORDER BY i.shipment_id LOOP
    SELECT coalesce(max(e.position),0)+1 INTO position FROM dispatch.linehaul_shipment_occurrence e;
    INSERT INTO dispatch.linehaul_shipment_occurrence VALUES(gen_random_uuid(),position,row.shipment_id,movement,t.id,'HANDOVER_CONFIRMED',stamp,
     (SELECT s.code FROM dispatch.carrier_site s WHERE s.id=t.origin_site_id),p_environment,row.parcels);
   END LOOP;
  END IF;
 END IF;
 result:=jsonb_build_object('workspace',dispatch.linehaul_handover_workspace(t.id,version,p_actor,p_session,p_auth,p_side,p_environment),
  'receipt',jsonb_build_object('operationId',p_key,'targetId',t.id,'operation',operation,'committedVersion',version,'outcome','COMMITTED','replayed',FALSE));
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,t.origin_site_id,p_key,p_session,p_auth,p_request,p_environment,operation,
  CASE WHEN p_side='OPS' THEN 'TRANSFER_HANDOVER' ELSE 'LINEHAUL_HANDOVER' END,h,t.id,version,result,
  jsonb_build_object('command',command,'source',source,'coverage',coverage,'recordId',record_id,'movementId',movement),audit,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,t.origin_site_id,p_key,p_session,p_auth,p_request,operation,t.id,version,h,stamp);
 RETURN result;
END $$;

CREATE FUNCTION dispatch.linehaul_complete_handover(p_receipt dispatch.station_command_receipt) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;c dispatch.linehaul_handover_confirmation;s dispatch.linehaul_handover_scan;
 movement dispatch.custody_movement;source JSONB;command JSONB;side TEXT;op TEXT;record_id UUID;expected INTEGER;BEGIN
 side:=CASE WHEN p_receipt.operation IN('HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM') THEN 'OPS' ELSE 'COURIER' END;
 op:=CASE WHEN p_receipt.operation IN('HANDOVER_OPS_SCAN','HANDOVER_COURIER_SCAN') THEN 'SCAN' ELSE 'CONFIRM' END;
 PERFORM dispatch.linehaul_handover_admit(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,side,p_receipt.site_id,TRUE);
 t:=dispatch.linehaul_handover_trip(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,side,p_receipt.site_id,p_receipt.target_id,TRUE);
 command:=p_receipt.facts->'command';PERFORM dispatch.linehaul_handover_validate(op,command,side);
 record_id:=(p_receipt.facts->>'recordId')::UUID;source:=dispatch.linehaul_handover_manifest(t.id);
 IF source IS DISTINCT FROM p_receipt.facts->'source' OR(command->>'tripId')::UUID<>t.id
  OR p_receipt.input_digest<>sha256(convert_to(jsonb_build_array('LINEHAUL_HANDOVER_V1',side,p_receipt.actor_id,p_receipt.site_id,op,command)::TEXT,'UTF8'))
  OR p_receipt.result->'workspace'->'trip' IS DISTINCT FROM dispatch.linehaul_trip_json(t.id,p_receipt.result_version)
  OR p_receipt.result->'receipt' IS DISTINCT FROM jsonb_build_object('operationId',p_receipt.operation_key,'targetId',t.id,'operation',p_receipt.operation,'committedVersion',p_receipt.result_version,'outcome','COMMITTED','replayed',FALSE)
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF op='SCAN' THEN
  SELECT * INTO s FROM dispatch.linehaul_handover_scan WHERE id=record_id;
  IF s.id IS NULL OR ROW(s.trip_id,s.actor_id,s.session_id,s.security_version,s.site_id,s.operation_key,s.recorded_at,s.environment,s.side,s.kind,s.scan_value,s.seal_id)
   IS DISTINCT FROM ROW(t.id,p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.site_id,p_receipt.operation_key,p_receipt.created_at,p_receipt.environment,side,command->'scan'->>'kind',command->'scan'->>'value',t.seal_id)
   OR s.trip_version<>(command->>'expectedVersion')::BIGINT OR s.trip_version<>p_receipt.result_version OR s.assignment_id<>t.assignment_id
   OR(s.kind='PARCEL' AND(s.parcel_id<>substring(s.scan_value FROM 6)::UUID OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(source->'items') i WHERE(i->>'parcelId')::UUID=s.parcel_id AND(i->>'shipmentId')::UUID=s.shipment_id)))
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 ELSE
  SELECT * INTO c FROM dispatch.linehaul_handover_confirmation WHERE id=record_id;
  IF c.id IS NULL OR ROW(c.actor_id,c.session_id,c.security_version,c.operation_key,c.confirmed_at,c.side,c.site_id,c.environment)
   IS DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.operation_key,p_receipt.created_at,side,p_receipt.site_id,p_receipt.environment)
   OR c.trip_version<>(command->>'expectedVersion')::BIGINT THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  PERFORM dispatch.linehaul_verify_handover_confirmation(c.id,t.state='HANDOVER_CONFIRMED');
 END IF;
 IF p_receipt.operation='HANDOVER_OPS_CONFIRM' THEN
  SELECT * INTO movement FROM dispatch.custody_movement WHERE id=(p_receipt.facts->>'movementId')::UUID;
  SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
  PERFORM dispatch.station_require_coverage_window(p_receipt.facts->'coverage');
  IF t.state<>'HANDOVER_CONFIRMED' OR movement.id IS NULL OR movement.trip_id<>t.id OR movement.trip_version<>t.version
   OR p_receipt.result_version<>t.version OR t.version<>c.trip_version+1 OR movement.assignment_id<>a.id OR movement.driver_id<>a.driver_id
   OR movement.ops_confirmation_id<>c.id OR movement.occurred_at<>p_receipt.created_at OR movement.environment<>p_receipt.environment
   OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip_revision r WHERE r.id=t.revision_id AND r.trip_id=t.id AND r.version=t.version AND r.assignment_id=a.id AND r.actor_id=p_receipt.actor_id AND r.operation_key=p_receipt.operation_key AND r.recorded_at=p_receipt.created_at)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  PERFORM dispatch.linehaul_verify_handover_confirmation(movement.driver_confirmation_id,TRUE);
  expected:=jsonb_array_length(source->'items');
  IF(SELECT count(*) FROM dispatch.custody_movement_item i WHERE i.movement_id=movement.id)<>expected
   OR EXISTS(SELECT 1 FROM jsonb_array_elements(source->'items') x LEFT JOIN dispatch.custody_movement_item i ON i.movement_id=movement.id AND i.parcel_id=(x->>'parcelId')::UUID AND i.shipment_id=(x->>'shipmentId')::UUID
    LEFT JOIN dispatch.pilot_custody held ON held.parcel_id=i.parcel_id AND held.shipment_id=i.shipment_id
    WHERE i.parcel_id IS NULL OR held.current_movement_id<>movement.id OR held.custody_version<>i.current_version OR held.current_holder_kind<>'COURIER' OR held.current_courier_id<>a.driver_id)
   OR(SELECT count(*) FROM dispatch.linehaul_shipment_occurrence e WHERE e.movement_id=movement.id)<>(SELECT count(DISTINCT i.shipment_id) FROM dispatch.custody_movement_item i WHERE i.movement_id=movement.id)
   OR EXISTS(SELECT 1 FROM dispatch.linehaul_shipment_occurrence e WHERE e.movement_id=movement.id AND(e.trip_id<>t.id OR e.occurred_at<>movement.occurred_at OR e.environment<>movement.environment
    OR e.site_code<>(SELECT code FROM dispatch.carrier_site WHERE id=t.origin_site_id)
    OR e.parcel_ids IS DISTINCT FROM ARRAY(SELECT i.parcel_id FROM dispatch.custody_movement_item i WHERE i.movement_id=movement.id AND i.shipment_id=e.shipment_id ORDER BY i.parcel_id)))
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit audit WHERE audit.id=p_receipt.audit_id AND
  ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
  IS NOT DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.operation,p_receipt.target_id,p_receipt.result_version,p_receipt.input_digest,p_receipt.created_at))
 THEN RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.check_linehaul_handover_rows() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt dispatch.station_command_receipt;confirmation dispatch.linehaul_handover_confirmation;movement UUID;BEGIN
 IF TG_TABLE_NAME IN('linehaul_handover_scan','linehaul_handover_confirmation') THEN
  SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=NEW.actor_id AND site_id=NEW.site_id AND operation_key=NEW.operation_key AND xmin::TEXT=pg_current_xact_id()::TEXT;
 ELSE
  IF TG_TABLE_NAME='custody_movement' THEN movement:=NEW.id;ELSE movement:=NEW.movement_id;END IF;
  SELECT c.* INTO confirmation FROM dispatch.linehaul_handover_confirmation c JOIN dispatch.custody_movement m ON m.ops_confirmation_id=c.id WHERE m.id=movement;
  SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=confirmation.actor_id AND site_id=confirmation.site_id AND operation_key=confirmation.operation_key AND xmin::TEXT=pg_current_xact_id()::TEXT;
 END IF;
 IF receipt.operation_key IS NULL THEN
  RAISE EXCEPTION 'HANDOVER_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_complete_handover(receipt);RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER linehaul_scan_complete AFTER INSERT ON dispatch.linehaul_handover_scan DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_handover_rows();
CREATE CONSTRAINT TRIGGER linehaul_confirmation_complete AFTER INSERT ON dispatch.linehaul_handover_confirmation DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_handover_rows();
CREATE CONSTRAINT TRIGGER custody_movement_complete AFTER INSERT ON dispatch.custody_movement DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_handover_rows();
CREATE CONSTRAINT TRIGGER custody_movement_item_complete AFTER INSERT ON dispatch.custody_movement_item DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_handover_rows();
CREATE CONSTRAINT TRIGGER linehaul_occurrence_complete AFTER INSERT ON dispatch.linehaul_shipment_occurrence DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_handover_rows();

CREATE FUNCTION dispatch.linehaul_handover_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB) RETURNS JSONB LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT dispatch.linehaul_handover_read($1,$2,$3,$4,'OPS',$5,$6,$7) $$;
CREATE FUNCTION dispatch.courier_linehaul_handover_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB) RETURNS JSONB LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT dispatch.linehaul_handover_read($1,$2,$3,$4,'COURIER',NULL,$5,$6) $$;
CREATE FUNCTION dispatch.linehaul_handover_ops_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,TEXT,JSONB) RETURNS JSONB LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT dispatch.linehaul_handover_command($1,$2,$3,$4,'OPS',$5,$6,$7,$8,$9) $$;
CREATE FUNCTION dispatch.courier_linehaul_handover_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,TEXT,JSONB) RETURNS JSONB LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT dispatch.linehaul_handover_command($1,$2,$3,$4,'COURIER',NULL,$5,$6,$7,$8) $$;

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity'));END $$;
GRANT CREATE ON SCHEMA identity TO identity_staff_writer;
SET LOCAL ROLE identity_staff_writer;
CREATE FUNCTION identity.linehaul_source_environment_bound(p_environment TEXT) RETURNS BOOLEAN LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT coalesce(p_environment IN('LOCAL','TEST') AND identity.local_staff_environment_matches(p_environment),FALSE) $$;
REVOKE ALL ON FUNCTION identity.linehaul_source_environment_bound(TEXT) FROM PUBLIC,"${runtimeRole}";
DO $$ BEGIN EXECUTE format('GRANT EXECUTE ON FUNCTION identity.linehaul_source_environment_bound(TEXT) TO %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity'));END $$;
REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

-- M3-OPS07B-SOURCE-QUERY-20261204: explicitly accepted closed selector ABI.
CREATE FUNCTION dispatch.linehaul_occurrences_read(p_environment TEXT,p_mode TEXT,p_selector UUID,p_after BIGINT,p_limit INTEGER) RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE items JSONB;last_position BIGINT;more BOOLEAN;BEGIN
 IF NOT identity.linehaul_source_environment_bound(p_environment) THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='42501';END IF;
 IF p_mode IS NULL OR p_mode NOT IN('FEED','SHIPMENT','EVENT')
  OR p_after IS NULL OR p_after NOT BETWEEN 0 AND 9007199254740991 OR p_limit IS NULL OR p_limit NOT BETWEEN 1 AND 50
  OR (p_mode='FEED' AND p_selector IS NOT NULL)
  OR (p_mode IN('SHIPMENT','EVENT') AND (p_selector IS NULL OR p_selector='00000000-0000-0000-0000-000000000000'::UUID))
  OR (p_mode='EVENT' AND (p_after<>0 OR p_limit<>1)) THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 -- Separate closed branches retain indexed global/Shipment/primary-key plans.
 -- One statement snapshot includes the lookahead, never a second RC snapshot.
 WITH eligible AS (
  SELECT x.* FROM dispatch.linehaul_shipment_occurrence x WHERE p_mode='FEED' AND x.environment=p_environment AND x.position>p_after
   AND x.xmin::TEXT IS DISTINCT FROM pg_current_xact_id_if_assigned()::TEXT
  UNION ALL
  SELECT x.* FROM dispatch.linehaul_shipment_occurrence x WHERE p_mode='SHIPMENT' AND x.environment=p_environment AND x.shipment_id=p_selector AND x.position>p_after
   AND x.xmin::TEXT IS DISTINCT FROM pg_current_xact_id_if_assigned()::TEXT
  UNION ALL
  SELECT x.* FROM dispatch.linehaul_shipment_occurrence x WHERE p_mode='EVENT' AND x.environment=p_environment AND x.id=p_selector
   AND x.xmin::TEXT IS DISTINCT FROM pg_current_xact_id_if_assigned()::TEXT
 ), bounded AS MATERIALIZED(SELECT * FROM eligible ORDER BY position LIMIT p_limit+1),
 page AS(SELECT * FROM bounded ORDER BY position LIMIT p_limit)
 SELECT coalesce(jsonb_agg(jsonb_build_object('id',e.id,'position',e.position,'shipmentId',e.shipment_id,'parcelIds',e.parcel_ids,'type',e.event_type,'occurredAt',e.occurred_at,'siteCode',e.site_code,'tripId',e.trip_id,'movementId',e.movement_id) ORDER BY e.position),'[]'::JSONB),max(e.position),(SELECT count(*)>p_limit FROM bounded)
 INTO items,last_position,more FROM page e;
 RETURN jsonb_build_object('items',items,'nextPosition',CASE WHEN more THEN last_position END);
END $$;
DO $$ DECLARE f REGPROCEDURE;BEGIN
 FOR f IN SELECT p.oid::REGPROCEDURE FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
  WHERE n.nspname='dispatch' AND(p.proname LIKE 'linehaul_handover_%' OR p.proname LIKE 'courier_linehaul_handover_%'
   OR p.proname IN('linehaul_verify_handover_confirmation','linehaul_complete_handover','check_linehaul_handover_rows','linehaul_occurrences_read')) LOOP
  EXECUTE format('REVOKE ALL ON FUNCTION %s FROM PUBLIC,%I',f,'${runtimeRole}');
 END LOOP;
END $$;
GRANT EXECUTE ON FUNCTION dispatch.linehaul_handover_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB),
 dispatch.courier_linehaul_handover_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB),
 dispatch.linehaul_handover_ops_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,TEXT,JSONB),
 dispatch.courier_linehaul_handover_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,TEXT,JSONB),
 dispatch.linehaul_occurrences_read(TEXT,TEXT,UUID,BIGINT,INTEGER) TO "${runtimeRole}";


CREATE OR REPLACE FUNCTION dispatch.check_station_command_completion() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;r dispatch.station_manifest_revision;items JSONB;ref JSONB;BEGIN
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

CREATE OR REPLACE FUNCTION dispatch.check_linehaul_rows() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE target UUID;t dispatch.linehaul_trip;r dispatch.linehaul_trip_revision;receipt dispatch.station_command_receipt;BEGIN
 IF TG_TABLE_NAME='linehaul_trip' THEN target:=NEW.id;ELSE target:=NEW.trip_id;END IF;
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=target;
 SELECT * INTO r FROM dispatch.linehaul_trip_revision WHERE id=t.revision_id;
 SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=r.actor_id AND site_id=r.site_id AND operation_key=r.operation_key
  AND operation IN('TRIP_CREATE','TRIP_REASSIGN','HANDOVER_OPS_CONFIRM') AND target_id=t.id AND xmin::TEXT=pg_current_xact_id()::TEXT;
 IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'TRIP_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 IF receipt.operation='HANDOVER_OPS_CONFIRM' THEN PERFORM dispatch.linehaul_complete_handover(receipt);ELSE PERFORM dispatch.linehaul_complete_command(receipt);END IF;RETURN NULL;
END $$;
