-- BC-077 isolated test location only, after Orders V93 and Dispatch V94.
-- Historical evidence is private. The application cannot write these rows directly.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR to_regclass('orders.handback_request_item') IS NULL
       OR to_regclass('dispatch.delivery_reattempt_link') IS NULL
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- A confirmation binds one immutable V93 designation. It does not move anything.
CREATE TABLE dispatch.handback_courier_confirmation (
    id uuid PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'),
    request_id uuid NOT NULL UNIQUE,
    request_revision bigint NOT NULL CHECK(request_revision=1),
    shipment_id uuid NOT NULL,
    courier_id uuid NOT NULL REFERENCES identity.user_account(id),
    site_id uuid NOT NULL,
    site_version bigint NOT NULL,
    item_count integer NOT NULL CHECK(item_count>0),
    environment text NOT NULL CHECK(environment='TEST'),
    operation_key uuid NOT NULL,
    confirmed_at timestamptz NOT NULL CHECK(isfinite(confirmed_at)),
    UNIQUE(courier_id,site_id,operation_key),
    UNIQUE(id,request_id,shipment_id,courier_id,site_id,site_version),
    FOREIGN KEY(request_id,shipment_id,courier_id)
        REFERENCES orders.handback_request(id,shipment_id,courier_id),
    FOREIGN KEY(site_id,site_version) REFERENCES dispatch.carrier_site_version(site_id,version),
    FOREIGN KEY(courier_id,site_id,operation_key)
        REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);

-- A scan belongs to the receiving clerk. Never persist a raw label or contact data.
CREATE TABLE dispatch.station_handback_scan (
    id uuid PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'),
    confirmation_id uuid NOT NULL,
    request_id uuid NOT NULL,
    shipment_id uuid NOT NULL,
    parcel_id uuid NOT NULL,
    courier_id uuid NOT NULL,
    site_id uuid NOT NULL,
    site_version bigint NOT NULL,
    clerk_id uuid NOT NULL REFERENCES identity.user_account(id) CHECK(clerk_id<>courier_id),
    operation_key uuid NOT NULL,
    label_sha256 text NOT NULL CHECK(label_sha256 ~ '^[0-9a-f]{64}$'),
    scanned_at timestamptz NOT NULL CHECK(isfinite(scanned_at)),
    UNIQUE(clerk_id,site_id,operation_key),
    UNIQUE(confirmation_id,clerk_id,parcel_id),
    UNIQUE(id,confirmation_id,clerk_id,request_id,parcel_id),
    FOREIGN KEY(confirmation_id,request_id,shipment_id,courier_id,site_id,site_version)
        REFERENCES dispatch.handback_courier_confirmation(id,request_id,shipment_id,courier_id,site_id,site_version),
    FOREIGN KEY(request_id,parcel_id) REFERENCES orders.handback_request_item(request_id,parcel_id),
    FOREIGN KEY(clerk_id,site_id,operation_key)
        REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE dispatch.station_handback_receipt (
    id uuid PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'),
    confirmation_id uuid NOT NULL UNIQUE,
    request_id uuid NOT NULL UNIQUE,
    shipment_id uuid NOT NULL,
    courier_id uuid NOT NULL,
    site_id uuid NOT NULL,
    site_version bigint NOT NULL,
    clerk_id uuid NOT NULL REFERENCES identity.user_account(id) CHECK(clerk_id<>courier_id),
    operation_key uuid NOT NULL,
    movement_id uuid NOT NULL UNIQUE REFERENCES dispatch.custody_movement(id) DEFERRABLE INITIALLY DEFERRED,
    confirmed_at timestamptz NOT NULL CHECK(isfinite(confirmed_at)),
    UNIQUE(clerk_id,site_id,operation_key),
    UNIQUE(id,confirmation_id,clerk_id,request_id,movement_id),
    FOREIGN KEY(confirmation_id,request_id,shipment_id,courier_id,site_id,site_version)
        REFERENCES dispatch.handback_courier_confirmation(id,request_id,shipment_id,courier_id,site_id,site_version),
    FOREIGN KEY(clerk_id,site_id,operation_key)
        REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE dispatch.station_handback_item (
    receipt_id uuid NOT NULL,
    confirmation_id uuid NOT NULL,
    request_id uuid NOT NULL,
    clerk_id uuid NOT NULL,
    parcel_id uuid NOT NULL,
    scan_id uuid NOT NULL UNIQUE,
    movement_id uuid NOT NULL,
    previous_version bigint NOT NULL CHECK(previous_version>=2),
    current_version bigint NOT NULL CHECK(current_version=previous_version+1),
    PRIMARY KEY(receipt_id,parcel_id),
    UNIQUE(request_id,parcel_id),
    FOREIGN KEY(receipt_id,confirmation_id,clerk_id,request_id,movement_id)
        REFERENCES dispatch.station_handback_receipt(id,confirmation_id,clerk_id,request_id,movement_id),
    FOREIGN KEY(scan_id,confirmation_id,clerk_id,request_id,parcel_id)
        REFERENCES dispatch.station_handback_scan(id,confirmation_id,clerk_id,request_id,parcel_id),
    FOREIGN KEY(request_id,parcel_id) REFERENCES orders.handback_request_item(request_id,parcel_id),
    FOREIGN KEY(movement_id,parcel_id,current_version)
        REFERENCES dispatch.custody_movement_item(movement_id,parcel_id,current_version)
);

REVOKE ALL ON dispatch.handback_courier_confirmation,dispatch.station_handback_scan,
    dispatch.station_handback_receipt,dispatch.station_handback_item FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER handback_courier_immutable BEFORE UPDATE OR DELETE ON dispatch.handback_courier_confirmation
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER station_handback_scan_immutable BEFORE UPDATE OR DELETE ON dispatch.station_handback_scan
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER station_handback_receipt_immutable BEFORE UPDATE OR DELETE ON dispatch.station_handback_receipt
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER station_handback_item_immutable BEFORE UPDATE OR DELETE ON dispatch.station_handback_item
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
RESET ROLE;
