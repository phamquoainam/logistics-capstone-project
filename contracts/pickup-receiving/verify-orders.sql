-- V90 integration check. Run as runtime only on an isolated, disposable TEST
-- database with unaccepted Personal and Business Drop-off Bookings. Never seed.
-- Every attempted write below is inside a subtransaction that must roll back.
BEGIN;
DO $$
DECLARE
    variant text;
    denied_by text;
    deferred_mode boolean;
BEGIN
    IF has_table_privilege('dispatch.pickup_receiving_receipt','SELECT,INSERT,UPDATE,DELETE,REFERENCES')
       OR has_any_column_privilege('dispatch.pickup_receiving_receipt','SELECT,INSERT,UPDATE,REFERENCES')
       OR has_table_privilege('orders.pilot_tracking_event','UPDATE,DELETE,TRUNCATE,REFERENCES')
       OR has_function_privilege('dispatch.pickup_tracking_bound()','EXECUTE')
       OR NOT has_table_privilege('orders.pilot_tracking_event','SELECT')
       OR NOT has_table_privilege('orders.pilot_tracking_event','INSERT')
    THEN RAISE EXCEPTION 'PICKUP_TRACKING_ACL_MISMATCH'; END IF;
    FOREACH variant IN ARRAY ARRAY['PERSONAL','BUSINESS'] LOOP
        FOREACH deferred_mode IN ARRAY ARRAY[false,true] LOOP
            BEGIN
                IF deferred_mode THEN SET CONSTRAINTS ALL DEFERRED; END IF;
                INSERT INTO orders.pilot_tracking_event
                    (id,shipment_id,owner_type,owner_id,organization_id,facility_id,source_acceptance_id,
                     event_type,station_code,actor_id,occurred_at,version,environment,provenance)
                SELECT gen_random_uuid(),s.id,s.owner_type,s.owner_id,s.organization_id,s.facility_id,NULL,
                       'CARRIER_ACCEPTED_AT_STATION','TEST',gen_random_uuid(),clock_timestamp(),1,'TEST','SIMULATION'
                  FROM orders.pilot_shipment s
                 WHERE s.owner_type=variant AND NOT (s.quote_snapshot ? 'pickupSelection')
                   AND NOT EXISTS(SELECT FROM orders.pilot_tracking_event e WHERE e.shipment_id=s.id)
                 ORDER BY s.id LIMIT 1;
                IF NOT FOUND THEN RAISE EXCEPTION 'ISOLATED_DROP_OFF_BOOKING_REQUIRED'; END IF;
                SET CONSTRAINTS ALL IMMEDIATE;
                RAISE EXCEPTION 'UNBOUND_EVENT_ACCEPTED';
            EXCEPTION WHEN foreign_key_violation THEN
                GET STACKED DIAGNOSTICS denied_by=CONSTRAINT_NAME;
                IF denied_by IS DISTINCT FROM 'pickup_tracking_receipt_fk' THEN RAISE; END IF;
            END;
        END LOOP;
    END LOOP;
END $$;
ROLLBACK;
