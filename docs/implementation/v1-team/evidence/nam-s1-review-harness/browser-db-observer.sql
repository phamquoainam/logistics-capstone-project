BEGIN READ ONLY;
SELECT jsonb_build_object(
 'capturedAt',clock_timestamp(),
 'database',current_database(),
 'serverVersion',current_setting('server_version'),
 'migrationCount',(SELECT count(*) FROM platform.flyway_schema_history WHERE success),
 'migrationVersion',(SELECT version FROM platform.flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1),
 'quotes',coalesce((SELECT jsonb_agg(jsonb_build_object('quoteId',q.id,'ownerType',q.owner_type,'accountId',q.owner_id,'organizationId',q.organization_id,'facilityId',q.facility_id,'createdAt',q.created_at,'expiresAt',q.expires_at,'totalVnd',q.total_vnd,'tariffVersion',q.tariff_version,'dropOffCode',q.drop_off_code,'consumedBy',q.consumed_by)) FROM pricing.pilot_quote q),'[]'::jsonb),
 'shipments',coalesce((SELECT jsonb_agg(jsonb_build_object(
  'shipmentId',s.id,'ownerType',s.owner_type,'accountId',s.owner_id,
  'organizationId',s.organization_id,'facilityId',s.facility_id,
  'quoteId',s.quote_id,'createdAt',s.created_at,'totalVnd',s.total_vnd,
  'bookingState',s.booking_state,'carrierState',s.carrier_state,
  'quoteSnapshotHash',md5(s.quote_snapshot::text),'draftSnapshotHash',md5(s.draft_snapshot::text),
  'quote',(SELECT jsonb_build_object('quoteId',q.id,'createdAt',q.created_at,'expiresAt',q.expires_at,'consumedBy',q.consumed_by) FROM pricing.pilot_quote q WHERE q.id=s.quote_id),
  'parcels',(SELECT jsonb_agg(jsonb_build_object('parcelId',p.id,'parcelNumber',p.parcel_number) ORDER BY p.parcel_number) FROM orders.pilot_parcel p WHERE p.shipment_id=s.id),
  'bookingReceipts',(SELECT coalesce(jsonb_agg(jsonb_build_object('operationKey',r.operation_key,'shipmentId',r.shipment_id,'quoteId',r.quote_id,'createdAt',r.created_at)),'[]'::jsonb) FROM orders.pilot_booking_receipt r WHERE r.shipment_id=s.id),
  'organizationBookingReceipts',(SELECT coalesce(jsonb_agg(jsonb_build_object('operationKey',r.operation_key,'shipmentId',r.target_id,'quoteId',r.quote_id,'actorId',r.actor_account_id,'createdAt',r.recorded_at)),'[]'::jsonb) FROM orders.organization_booking_receipt r WHERE r.target_id=s.id),
  'obligation',(SELECT jsonb_build_object('obligationId',o.id,'shipmentId',o.shipment_id,'state',o.state,'amountVnd',o.amount_vnd,'quoteId',o.quote_id,'requestId',o.request_id) FROM finance.pilot_shipping_obligation o WHERE o.shipment_id=s.id),
  'scans',(SELECT coalesce(jsonb_agg(jsonb_build_object('scanId',i.id,'shipmentId',i.shipment_id,'parcelId',i.parcel_id,'actorId',i.actor_id,'stationCode',i.station_code,'requestId',i.request_id,'scannedAt',i.scanned_at)),'[]'::jsonb) FROM dispatch.pilot_intake_scan i WHERE i.shipment_id=s.id),
  'acceptance',(SELECT jsonb_build_object('acceptanceId',a.id,'shipmentId',a.shipment_id,'actorId',a.actor_id,'stationCode',a.station_code,'requestId',a.request_id,'occurredAt',a.occurred_at,'parcelCount',a.parcel_count,'ownerType',a.owner_type,'expectedVersion',a.expected_version) FROM dispatch.pilot_intake_acceptance a WHERE a.shipment_id=s.id),
  'custody',(SELECT coalesce(jsonb_agg(jsonb_build_object('parcelId',c.parcel_id,'scanId',c.scan_id,'acceptanceId',c.acceptance_id,'shipmentId',c.shipment_id,'stationCode',c.station_code,'actorId',c.actor_id,'occurredAt',c.occurred_at)),'[]'::jsonb) FROM dispatch.pilot_custody c WHERE c.shipment_id=s.id),
  'acceptReceipts',(SELECT coalesce(jsonb_agg(jsonb_build_object('operationKey',r.operation_key,'actorId',r.actor_id,'stationCode',r.station_code,'targetId',r.target_id,'shipmentId',r.shipment_id,'createdAt',r.created_at)),'[]'::jsonb) FROM dispatch.pilot_intake_receipt r JOIN dispatch.pilot_intake_acceptance a ON a.id=r.target_id AND a.shipment_id=r.shipment_id WHERE r.shipment_id=s.id AND r.operation='ACCEPT'),
  'acceptAudits',(SELECT coalesce(jsonb_agg(jsonb_build_object('auditId',r.id,'actorId',r.actor_id,'stationCode',r.station_code,'targetId',r.target_id,'shipmentId',r.shipment_id,'requestId',r.request_id,'occurredAt',r.occurred_at)),'[]'::jsonb) FROM dispatch.pilot_intake_audit r JOIN dispatch.pilot_intake_acceptance a ON a.id=r.target_id AND a.shipment_id=r.shipment_id WHERE r.shipment_id=s.id AND r.operation='ACCEPT'),
  'tracking',(SELECT coalesce(jsonb_agg(jsonb_build_object('eventId',e.id,'shipmentId',e.shipment_id,'sourceAcceptanceId',e.source_acceptance_id,'ownerType',e.owner_type,'accountId',e.owner_id,'organizationId',e.organization_id,'facilityId',e.facility_id,'eventType',e.event_type,'stationCode',e.station_code,'actorId',e.actor_id,'version',e.version,'occurredAt',e.occurred_at)),'[]'::jsonb) FROM orders.pilot_tracking_event e WHERE e.shipment_id=s.id),
  'parcelEvents',(SELECT coalesce(jsonb_agg(jsonb_build_object('eventId',e.event_id,'shipmentId',e.shipment_id,'parcelId',e.parcel_id,'eventType',e.event_type,'occurredAt',e.occurred_at)),'[]'::jsonb) FROM orders.pilot_parcel_event e JOIN orders.pilot_tracking_event t ON t.id=e.event_id AND t.shipment_id=e.shipment_id WHERE e.shipment_id=s.id)
 ) ORDER BY s.created_at) FROM orders.pilot_shipment s),'[]'::jsonb)
);
COMMIT;
