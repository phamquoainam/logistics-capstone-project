-- Owner-approved OPS09.b source/test LOCAL/TEST, 2026-12-06.
-- Assembly fragment OUTSIDE Flyway. Complete V73 writer/guards must be composed
-- before any shared-target migration. This file grants NO Runtime table access.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'DISPATCH_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;

CREATE TABLE dispatch.delivery_release_scan (
 id UUID PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'::UUID),
 assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL CHECK(assignment_version BETWEEN 1 AND 9007199254740991),
 site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 actor_id UUID NOT NULL REFERENCES identity.user_account(id),
 session_id UUID NOT NULL CHECK(session_id<>'00000000-0000-0000-0000-000000000000'::UUID),
 security_version BIGINT NOT NULL CHECK(security_version BETWEEN 1 AND 9007199254740991),
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 side TEXT NOT NULL CHECK(side IN('OPS','COURIER')),
 parcel_id UUID NOT NULL,shipment_id UUID NOT NULL,
 custody_version BIGINT NOT NULL CHECK(custody_version BETWEEN 1 AND 9007199254740991),
 scan_value TEXT NOT NULL,operation_key UUID NOT NULL,observed_at TIMESTAMPTZ NOT NULL,
 UNIQUE(actor_id,site_id,operation_key),
 UNIQUE(assignment_id,assignment_version,actor_id,session_id,side,parcel_id),
 FOREIGN KEY(assignment_id,assignment_version) REFERENCES dispatch.delivery_assignment(id,version),
 FOREIGN KEY(assignment_id,assignment_version,parcel_id)
  REFERENCES dispatch.delivery_assignment_item(assignment_id,assignment_version,parcel_id),
 FOREIGN KEY(parcel_id,shipment_id) REFERENCES dispatch.pilot_custody(parcel_id,shipment_id),
 FOREIGN KEY(actor_id,site_id,operation_key)
  REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 CHECK(scan_value='AP-P-'||replace(parcel_id::TEXT,'-',''))
);
CREATE INDEX delivery_release_scan_current_side
 ON dispatch.delivery_release_scan(assignment_id,assignment_version,side,actor_id,session_id,observed_at,id);

CREATE TABLE dispatch.delivery_release_confirmation (
 id UUID PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'::UUID),
 assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL CHECK(assignment_version BETWEEN 1 AND 9007199254740991),
 site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 actor_id UUID NOT NULL REFERENCES identity.user_account(id),
 session_id UUID NOT NULL CHECK(session_id<>'00000000-0000-0000-0000-000000000000'::UUID),
 security_version BIGINT NOT NULL CHECK(security_version BETWEEN 1 AND 9007199254740991),
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 side TEXT NOT NULL CHECK(side IN('OPS','COURIER')),
 scan_ids UUID[] NOT NULL,load_checked BOOLEAN NOT NULL CHECK(load_checked),
 operation_key UUID NOT NULL,confirmed_at TIMESTAMPTZ NOT NULL,
 UNIQUE(actor_id,site_id,operation_key),
 UNIQUE(assignment_id,assignment_version,actor_id,session_id,side),
 FOREIGN KEY(assignment_id,assignment_version) REFERENCES dispatch.delivery_assignment(id,version),
 FOREIGN KEY(actor_id,site_id,operation_key)
  REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 CHECK(cardinality(scan_ids)>0 AND array_position(scan_ids,NULL) IS NULL)
);
CREATE INDEX delivery_release_confirmation_current_side
 ON dispatch.delivery_release_confirmation(assignment_id,assignment_version,side,confirmed_at,id);

CREATE TRIGGER delivery_release_scan_immutable BEFORE UPDATE OR DELETE ON dispatch.delivery_release_scan
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER delivery_release_confirmation_immutable BEFORE UPDATE OR DELETE ON dispatch.delivery_release_confirmation
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
REVOKE ALL ON dispatch.delivery_release_scan,dispatch.delivery_release_confirmation FROM PUBLIC,"${runtimeRole}";
