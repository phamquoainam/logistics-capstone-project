-- Runtime-only verification on an isolated database after assembling the fragment.
-- This file makes no business writes. Both unauthorized INSERTs are planned, never executed.
DO $$
DECLARE
    col record;
    readable integer := 0;
    writable integer := 0;
    blocked integer := 0;
    name text;
BEGIN
    FOR col IN SELECT attname,attnum FROM pg_attribute
                WHERE attrelid='dispatch.pilot_custody'::regclass AND attnum>0 AND NOT attisdropped
    LOOP
        IF has_column_privilege('dispatch.pilot_custody',col.attnum,'SELECT') THEN
            readable := readable+1;
        END IF;
        IF has_column_privilege('dispatch.pilot_custody',col.attnum,'INSERT') THEN
            IF col.attname NOT IN ('acceptance_id','parcel_id','scan_id','shipment_id','station_code','actor_id','occurred_at') THEN
                RAISE EXCEPTION 'UNEXPECTED_CUSTODY_INSERT';
            END IF;
            writable := writable+1;
        END IF;
    END LOOP;
    FOREACH name IN ARRAY ARRAY['pickup_proof_id','pickup_scan_id'] LOOP
        BEGIN
            EXECUTE format('SELECT %I FROM dispatch.pilot_custody LIMIT 0',name);
        EXCEPTION WHEN insufficient_privilege THEN blocked := blocked+1;
        END;
        BEGIN
            EXECUTE format('EXPLAIN INSERT INTO dispatch.pilot_custody(%I) VALUES(NULL)',name);
        EXCEPTION WHEN insufficient_privilege THEN blocked := blocked+1;
        END;
    END LOOP;
    IF readable<>12 OR writable<>7 OR blocked<>4
       OR has_table_privilege('dispatch.pilot_custody','SELECT,INSERT,UPDATE,DELETE,TRUNCATE,TRIGGER,REFERENCES')
       OR has_any_column_privilege('dispatch.pilot_custody','UPDATE,REFERENCES')
       OR (SELECT count(*) FROM pg_proc p JOIN pg_roles r ON r.oid=p.proowner
            WHERE p.oid IN ('dispatch.initialize_pickup_holders()'::regprocedure,
                            'dispatch.require_pickup_load()'::regprocedure)
              AND p.prosecdef AND NOT r.rolcanlogin AND p.proconfig=ARRAY['search_path=pg_catalog']
              AND NOT has_function_privilege(p.oid,'EXECUTE'))<>2
       OR NOT EXISTS (SELECT FROM pg_trigger WHERE tgrelid='dispatch.pickup_attempt_item'::regclass
           AND tgfoid='dispatch.initialize_pickup_holders()'::regprocedure AND tgenabled='O')
       OR NOT EXISTS (SELECT FROM pg_trigger WHERE tgrelid='dispatch.pickup_attempt'::regclass
           AND tgfoid='dispatch.require_pickup_load()'::regprocedure AND tgenabled='O'
           AND tgdeferrable AND tginitdeferred) THEN
        RAISE EXCEPTION 'PICKUP_ACL_OR_TRIGGER_MISMATCH';
    END IF;
END $$;
