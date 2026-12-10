-- Preserve unfinished frozen Carrier Final after complete intermediate Receiving.
-- Replace only the existing guard; no new authority or business data.
DO $$ DECLARE owner_name NAME;BEGIN
 SELECT pg_get_userbyid(nspowner)INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
 OR pg_has_role('${runtimeRole}',owner_name,'MEMBER')THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner)FROM pg_namespace WHERE nspname='dispatch'));END $$;

-- Receipt history discharges only this frozen journey obligation, never current custody.
CREATE OR REPLACE FUNCTION dispatch.network_site_has_open_custody(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_code TEXT)
RETURNS BOOLEAN LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 IF NOT identity.network_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 LOCK TABLE dispatch.pilot_custody IN SHARE MODE;
 RETURN EXISTS(SELECT 1 FROM dispatch.pilot_custody WHERE current_holder_kind='SITE' AND current_site_code=p_code) OR EXISTS(SELECT 1 FROM dispatch.linehaul_trip t JOIN dispatch.carrier_site s ON s.id IN(t.origin_site_id,t.destination_site_id) WHERE s.code=p_code AND t.state IN('ASSIGNED','HANDOVER_CONFIRMED','IN_TRANSIT','ARRIVED','RECEIVING')) OR EXISTS(SELECT 1 FROM dispatch.pilot_custody held JOIN dispatch.custody_movement movement ON movement.id=held.current_movement_id JOIN dispatch.carrier_site site ON site.id=movement.origin_site_id WHERE site.code=p_code AND held.current_holder_kind='COURIER' AND movement.movement_kind='STATION_DELIVERY_RELEASE' AND held.current_courier_id=movement.driver_id) OR EXISTS(
 SELECT 1 FROM dispatch.linehaul_trip t
 JOIN dispatch.linehaul_reroute_revision r ON r.id=t.current_reroute_revision_id
 JOIN dispatch.linehaul_reroute_item i ON i.reroute_revision_id=r.id AND i.trip_id=t.id
 JOIN dispatch.carrier_site s ON s.code=p_code
 WHERE (s.id=r.destination_site_id OR EXISTS(
  SELECT 1 FROM jsonb_array_elements(i.continuation)leg
  WHERE s.id IN((leg->>'originSiteId')::UUID,(leg->>'destinationSiteId')::UUID)))
 AND EXISTS(SELECT 1 FROM unnest(i.parcel_ids)owned(parcel_id) WHERE NOT EXISTS(
  SELECT 1 FROM dispatch.linehaul_receiving_item accepted
  JOIN dispatch.linehaul_receiving_receipt receipt ON receipt.id=accepted.receipt_id AND receipt.trip_id=accepted.trip_id
  JOIN dispatch.custody_movement movement ON movement.id=accepted.movement_id AND movement.id=receipt.movement_id
  JOIN LATERAL jsonb_array_elements(r.source_facts#>'{before,cargo}')cargo
    ON (cargo->>'parcelId')::UUID=owned.parcel_id AND (cargo->>'shipmentId')::UUID=i.shipment_id
  WHERE accepted.parcel_id=owned.parcel_id AND accepted.shipment_id=i.shipment_id
   AND receipt.site_id=i.original_final_site_id
   AND movement.trip_id=receipt.trip_id AND movement.receiving_receipt_id=receipt.id
   AND movement.movement_kind='DESTINATION_RECEIVING'
   AND accepted.current_version>(cargo->>'custodyVersion')::BIGINT
   AND receipt.confirmed_at>=r.approved_at))
 );
END $$;
