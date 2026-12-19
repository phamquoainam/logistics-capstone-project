-- L011 / Orders. Assemble once at the end of V90, after Dispatch and CUR-05.
-- No receipt reads by runtime. Only the already visible event UUID can appear here.
ALTER TABLE orders.pilot_tracking_event
    ALTER COLUMN source_acceptance_id DROP NOT NULL,
    ADD COLUMN pickup_receiving_event_id uuid GENERATED ALWAYS AS
        (CASE WHEN source_acceptance_id IS NULL THEN id END) STORED,
    ADD CONSTRAINT pickup_tracking_event_key UNIQUE (pickup_receiving_event_id, shipment_id),
    ADD CONSTRAINT pickup_tracking_receipt_fk
        FOREIGN KEY (pickup_receiving_event_id, shipment_id, station_code, actor_id, environment, occurred_at)
        REFERENCES dispatch.pickup_receiving_receipt
            (tracking_event_id, shipment_id, station_code, actor_id, environment, occurred_at);

-- Dispatch inserts its receipt first. Only this direction needs to wait for Orders.
ALTER TABLE dispatch.pickup_receiving_receipt
    ADD CONSTRAINT pickup_receipt_tracking_fk
        FOREIGN KEY (tracking_event_id, shipment_id)
        REFERENCES orders.pilot_tracking_event (pickup_receiving_event_id, shipment_id)
        DEFERRABLE INITIALLY DEFERRED;

-- Retain the existing V21 deferred trigger, V48 Drop-off FK and function ACL.
CREATE OR REPLACE FUNCTION orders.require_complete_pilot_tracking() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog AS $$
DECLARE
    shipment orders.pilot_shipment;
BEGIN
    SELECT * INTO shipment FROM orders.pilot_shipment WHERE id=NEW.shipment_id;
    IF shipment.id IS NULL OR shipment.owner_type IS DISTINCT FROM NEW.owner_type
       OR shipment.owner_id IS DISTINCT FROM NEW.owner_id
       OR shipment.organization_id IS DISTINCT FROM NEW.organization_id
       OR shipment.facility_id IS DISTINCT FROM NEW.facility_id
       OR NOT (shipment.created_at <= NEW.occurred_at)
       OR (SELECT count(*) FROM orders.pilot_parcel_event WHERE event_id=NEW.id)
            <> (SELECT count(*) FROM orders.pilot_parcel WHERE shipment_id=NEW.shipment_id)
       OR EXISTS (SELECT FROM orders.pilot_parcel_event p
                  WHERE p.event_id=NEW.id AND p.occurred_at<>NEW.occurred_at)
    THEN RAISE EXCEPTION 'ALL_PILOT_PARCEL_EVENTS_REQUIRED' USING ERRCODE='23514'; END IF;

    IF NEW.source_acceptance_id IS NOT NULL THEN
        IF shipment.quote_snapshot ? 'pickupSelection' OR NOT EXISTS (
            SELECT FROM dispatch.pilot_intake_acceptance a
            WHERE a.id=NEW.source_acceptance_id AND a.shipment_id=NEW.shipment_id
              AND a.owner_type=NEW.owner_type AND a.station_code=NEW.station_code
              AND a.actor_id=NEW.actor_id AND a.occurred_at=NEW.occurred_at)
        THEN RAISE EXCEPTION 'ALL_PILOT_PARCEL_EVENTS_REQUIRED' USING ERRCODE='23514'; END IF;
    ELSE
        -- The V88 immutable Quote and original request establish the method.
        -- Dispatch owns the accepted proof, effective revision and actual Station.
        IF NEW.pickup_receiving_event_id IS DISTINCT FROM NEW.id
           OR shipment.booking_state IS DISTINCT FROM 'CONFIRMED'
           OR shipment.quote_snapshot->'pickupSelection'->>'environment' IS DISTINCT FROM NEW.environment
           OR NOT EXISTS (SELECT FROM orders.pilot_parcel WHERE shipment_id=NEW.shipment_id)
           OR NOT EXISTS (
               SELECT FROM orders.pickup_request_revision r
               JOIN pricing.pilot_quote q ON q.id=r.quote_id AND q.consumed_by=r.shipment_id
               WHERE r.shipment_id=NEW.shipment_id AND r.quote_id=shipment.quote_id
                 AND r.revision=1 AND r.operation='BOOK' AND r.recorded_at<=NEW.occurred_at
                 AND q.drop_off_code IS NULL AND q.pickup_selection=shipment.quote_snapshot->'pickupSelection'
                 AND NOT EXISTS (SELECT FROM orders.pickup_request_revision c
                                 WHERE c.request_id=r.request_id AND c.operation='CANCEL'))
        THEN RAISE EXCEPTION 'PICKUP_RECEIVING_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NULL;
END $$;
