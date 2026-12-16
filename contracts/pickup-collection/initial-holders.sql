-- CUR-05 LOCAL/TEST fragment. Assemble with L011 private-storage after V89, outside live Flyway.
-- V21 granted whole-table access. Keep reads of the 12 legacy columns and only Intake inputs for writes.
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT FROM pg_namespace n JOIN pg_roles r ON r.oid=n.nspowner
        JOIN pg_class c ON c.relnamespace=n.oid AND c.relowner=r.oid
        JOIN pg_proc p ON p.proowner=r.oid
        WHERE n.nspname='dispatch' AND r.rolname=current_user AND NOT r.rolcanlogin
          AND NOT (r.rolsuper OR r.rolcreaterole OR r.rolcreatedb OR r.rolreplication OR r.rolbypassrls)
          AND NOT pg_has_role('${runtimeRole}',r.oid,'MEMBER')
          AND c.oid='dispatch.pilot_custody'::regclass
          AND has_table_privilege('${runtimeRole}',c.oid,'SELECT')
          AND has_table_privilege('${runtimeRole}',c.oid,'INSERT')
          AND p.oid='dispatch.require_pickup_load()'::regprocedure
          AND p.proconfig=ARRAY['search_path=pg_catalog']
          AND NOT EXISTS (SELECT FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a
                          WHERE a.grantee<>p.proowner AND a.privilege_type='EXECUTE')
    ) THEN RAISE EXCEPTION 'PICKUP_PRIVATE_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
END $$;

REVOKE SELECT,INSERT ON dispatch.pilot_custody FROM "${runtimeRole}";
GRANT SELECT (acceptance_id,parcel_id,scan_id,shipment_id,station_code,actor_id,occurred_at,
              current_holder_kind,current_site_code,current_courier_id,custody_version,current_movement_id),
      INSERT (acceptance_id,parcel_id,scan_id,shipment_id,station_code,actor_id,occurred_at)
    ON dispatch.pilot_custody TO "${runtimeRole}";

-- Preserve V89's exact deferred check, including the private proof FK and v1 at commit.
-- The function is trigger-only. Its original owner, locked search_path, body and ACL are retained.
ALTER FUNCTION dispatch.require_pickup_load() SECURITY DEFINER;

CREATE FUNCTION dispatch.initialize_pickup_holders() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    expected bigint;
    written bigint;
    item uuid;
BEGIN
    IF TG_OP<>'INSERT' OR TG_RELID<>'dispatch.pickup_attempt_item'::regclass
       OR NEW.proof_id IS NULL OR NEW.proof_id<>NEW.action_id THEN
        RAISE EXCEPTION 'PICKUP_COLLECTION_REQUIRED' USING ERRCODE='23514';
    END IF;

    -- V89 has taken the request CHANGE lock. The immutable load has one item per Parcel.
    -- For a batched insert several AFTER callbacks may already see the complete set.
    IF EXISTS (SELECT FROM dispatch.pilot_custody WHERE pickup_proof_id=NEW.proof_id) THEN
        RETURN NULL;
    END IF;
    SELECT count(*) INTO expected FROM dispatch.pickup_assignment_item WHERE entry_id=NEW.assignment_id;
    IF expected=0 OR expected<>(SELECT count(*) FROM orders.pilot_parcel WHERE shipment_id=NEW.shipment_id) THEN
        RAISE EXCEPTION 'PICKUP_EXACT_LOAD_REQUIRED' USING ERRCODE='23514';
    END IF;
    IF (SELECT count(*) FROM dispatch.pickup_attempt_item WHERE proof_id=NEW.proof_id)<>expected THEN
        RETURN NULL; -- still incomplete. V89 rejects an incomplete transaction at commit.
    END IF;
    FOR item IN SELECT parcel_id FROM dispatch.pickup_assignment_item
                WHERE entry_id=NEW.assignment_id ORDER BY parcel_id
    LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment_revision/v1:'||item::text,0));
    END LOOP;

    -- Only a previously committed assignment and previously committed scans can become a proof.
    -- The V89/V90 current-holder guard independently checks each proof item and projects Courier v1.
    INSERT INTO dispatch.pilot_custody
        (parcel_id,shipment_id,station_code,actor_id,occurred_at,pickup_proof_id,pickup_scan_id)
    SELECT i.parcel_id,i.shipment_id,s.code,a.courier_id,a.recorded_at,a.action_id,i.scan_id
      FROM dispatch.pickup_attempt a
      JOIN dispatch.pickup_assignment d ON d.assignment_id=a.assignment_id AND d.assignment_version=a.assignment_version
      JOIN dispatch.carrier_site s ON s.id=d.station_id AND s.type='STATION'
      JOIN dispatch.pickup_attempt_item i ON i.proof_id=a.action_id AND i.action_id=a.action_id
      JOIN dispatch.pickup_attempt scan ON scan.action_id=i.scan_id AND scan.kind='SCAN'
      JOIN dispatch.pickup_attempt_item src ON src.action_id=scan.action_id AND src.proof_id IS NULL
             AND src.parcel_id=i.parcel_id AND src.label_sha256=i.label_sha256
     WHERE a.action_id=NEW.proof_id AND a.kind='COLLECT' AND a.received AND d.kind='ASSIGN'
       AND a.xmin=pg_current_xact_id()::xid AND i.xmin=pg_current_xact_id()::xid
       AND d.xmin<>pg_current_xact_id()::xid AND scan.xmin<>pg_current_xact_id()::xid
       AND src.xmin<>pg_current_xact_id()::xid AND scan.recorded_at<=a.recorded_at
       AND (scan.assignment_id,scan.assignment_version,scan.attempt_id,scan.attempt_version,scan.courier_id,scan.shipment_id)
          =(a.assignment_id,a.assignment_version,a.attempt_id,a.attempt_version,a.courier_id,a.shipment_id)
     ORDER BY i.parcel_id;
    GET DIAGNOSTICS written=ROW_COUNT;
    IF written<>expected THEN
        RAISE EXCEPTION 'PICKUP_COMMITTED_SCANS_REQUIRED' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.initialize_pickup_holders() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER pickup_initialize_holders AFTER INSERT ON dispatch.pickup_attempt_item
    FOR EACH ROW WHEN (NEW.proof_id IS NOT NULL) EXECUTE FUNCTION dispatch.initialize_pickup_holders();

DO $$
BEGIN
    IF has_table_privilege('${runtimeRole}','dispatch.pilot_custody','SELECT,INSERT,UPDATE,DELETE,TRUNCATE,TRIGGER,REFERENCES')
       OR has_column_privilege('${runtimeRole}','dispatch.pilot_custody','pickup_proof_id','SELECT,INSERT,UPDATE,REFERENCES')
       OR has_column_privilege('${runtimeRole}','dispatch.pilot_custody','pickup_scan_id','SELECT,INSERT,UPDATE,REFERENCES')
       OR has_function_privilege('${runtimeRole}','dispatch.initialize_pickup_holders()','EXECUTE')
       OR has_function_privilege('${runtimeRole}','dispatch.require_pickup_load()','EXECUTE') THEN
        RAISE EXCEPTION 'PICKUP_PRIVATE_ACL_REQUIRED' USING ERRCODE='42501';
    END IF;
END $$;
