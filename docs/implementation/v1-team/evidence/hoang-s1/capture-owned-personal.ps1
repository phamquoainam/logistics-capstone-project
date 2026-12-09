param([Parameter(Mandatory=$true)][string]$RunDirectory,[ValidateRange(1,600)][int]$Seconds=300)
$ErrorActionPreference='Stop'
# Evidence observer only: SELECTs against one labelled disposable test run; never a grant or fixture write.
$directory=(Resolve-Path -LiteralPath $RunDirectory).Path
$runtime=Get-Content -LiteralPath (Join-Path $directory 'task-c-runtime.txt')
$run=($runtime|Where-Object {$_ -like 'taskRun=*'}) -replace '^taskRun=',''
$session=($runtime|Where-Object {$_ -like 'session=*'}) -replace '^session=',''
if($run -notmatch '^[a-f0-9-]{36}$' -or $session -notmatch '^[a-f0-9-]{36}$'){throw 'OWNED_RUN_REQUIRED'}
$uuid='^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$'
$sql=@'
SET default_transaction_read_only=on;
SET statement_timeout='2s';
SET lock_timeout='1s';
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SELECT json_build_object('capturedAt',clock_timestamp(),'database',current_database(),
 'shipmentId',s.id,'ownerType',s.owner_type,'ownerId',s.owner_id,'organizationId',s.organization_id,'facilityId',s.facility_id,
 'actorId',(SELECT account_id FROM dispatch.operational_site_assignment WHERE account_id=:'actor'::uuid AND site_id=:'site'::uuid AND permission='STATION_INTAKE' AND state='ACTIVE'),
 'siteId',(SELECT id FROM dispatch.carrier_site WHERE id=:'site'::uuid AND code='SIM-DROP-A1' AND type='STATION'),
 'parcelIds',(SELECT json_agg(id ORDER BY id) FROM orders.pilot_parcel WHERE shipment_id=s.id),
 'bookingCarrierState',s.carrier_state,'paymentState',(SELECT state FROM finance.pilot_shipping_obligation WHERE shipment_id=s.id),
 'obligationId',(SELECT id FROM finance.pilot_shipping_obligation WHERE shipment_id=s.id),
 'amountVnd',(SELECT amount_vnd FROM finance.pilot_shipping_obligation WHERE shipment_id=s.id),
 'acceptanceCount',(SELECT count(*) FROM dispatch.pilot_intake_acceptance WHERE shipment_id=s.id),
 'custodyCount',(SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=s.id),
 'trackingCount',(SELECT count(*) FROM orders.pilot_tracking_event WHERE shipment_id=s.id),
 'acceptanceId',(SELECT id FROM dispatch.pilot_intake_acceptance WHERE shipment_id=s.id),
 'eventId',(SELECT id FROM orders.pilot_tracking_event WHERE shipment_id=s.id),
 'receiptTargetId',(SELECT target_id FROM dispatch.pilot_intake_receipt WHERE shipment_id=s.id AND operation='ACCEPT' AND actor_id=:'actor'::uuid ORDER BY created_at LIMIT 1),
 'auditCount',(SELECT count(*) FROM dispatch.pilot_intake_audit WHERE shipment_id=s.id AND operation='ACCEPT'),
 'acceptance',(SELECT json_build_object('id',a.id,'actorId',a.actor_id,'siteId',a.site_id,'stationCode',a.station_code,'requestId',a.request_id,'occurredAt',a.occurred_at,'parcelCount',a.parcel_count,'policyVersion',a.policy_version) FROM dispatch.pilot_intake_acceptance a WHERE a.shipment_id=s.id),
 'scans',(SELECT json_agg(json_build_object('scanId',id,'parcelId',parcel_id,'actorId',actor_id,'siteId',site_id,'stationCode',station_code,'requestId',request_id,'scannedAt',scanned_at) ORDER BY parcel_id) FROM dispatch.pilot_intake_scan WHERE shipment_id=s.id),
 'custody',(SELECT json_agg(json_build_object('acceptanceId',acceptance_id,'parcelId',parcel_id,'scanId',scan_id,'actorId',actor_id,'stationCode',station_code,'occurredAt',occurred_at) ORDER BY parcel_id) FROM dispatch.pilot_custody WHERE shipment_id=s.id),
 'tracking',(SELECT json_agg(json_build_object('eventId',e.id,'sourceAcceptanceId',e.source_acceptance_id,'version',e.version,'eventType',e.event_type,'occurredAt',e.occurred_at,'parcelIds',(SELECT json_agg(parcel_id ORDER BY parcel_id) FROM orders.pilot_parcel_event WHERE event_id=e.id))) FROM orders.pilot_tracking_event e WHERE e.shipment_id=s.id),
 'receipts',(SELECT json_agg(json_build_object('operation',operation,'operationKey',operation_key,'targetId',target_id,'actorId',actor_id,'stationCode',station_code) ORDER BY operation,operation_key) FROM dispatch.pilot_intake_receipt WHERE shipment_id=s.id),
 'audits',(SELECT json_agg(json_build_object('auditId',id,'operation',operation,'requestId',request_id,'targetId',target_id,'actorId',actor_id) ORDER BY occurred_at,id) FROM dispatch.pilot_intake_audit WHERE shipment_id=s.id))
FROM orders.pilot_shipment s WHERE s.id=:'shipment'::uuid AND s.owner_type='PERSONAL';
COMMIT;
'@
$deadline=[DateTime]::UtcNow.AddSeconds($Seconds)
while([DateTime]::UtcNow -lt $deadline){
 $browser=Get-ChildItem -LiteralPath $directory -Directory -Filter 'operations-browser-*'|Select-Object -First 1
 if(!$browser){Start-Sleep -Milliseconds 250;continue}
 $tracePath=Join-Path $browser.FullName 'personal-operations-trace.json'
 if(!(Test-Path -LiteralPath $tracePath)){Start-Sleep -Milliseconds 250;continue}
 try{$trace=Get-Content -LiteralPath $tracePath -Raw|ConvertFrom-Json}catch{continue}
 if($trace.shipmentId -notmatch $uuid -or $trace.actorId -notmatch $uuid -or $trace.siteId -notmatch $uuid){throw 'EXACT_BROWSER_BINDING_REQUIRED'}
 $ids=@(& docker ps --filter "label=com.elogistic.task-c.run=$run" --filter "label=org.testcontainers.sessionId=$session" --format '{{.ID}}')
 foreach($id in $ids){
  if($id -notmatch '^[a-f0-9]{12,64}$'){continue}
  $inspection=(& docker inspect $id|ConvertFrom-Json)[0]
  if($inspection.Config.Image -ne 'postgres:18.6-bookworm@sha256:afc7e2d441324c0388fa80c3d24f733b4194a4eb7f47dd8ee2b08eb1a24a647c'){continue}
  if($inspection.Config.Labels.'com.elogistic.task-c.run' -ne $run -or $inspection.Config.Labels.'org.testcontainers.sessionId' -ne $session){throw 'FOREIGN_RESOURCE'}
  $databases=@(& docker exec $id psql -X -A -t -U task_c_bootstrap -d postgres -c "SELECT datname FROM pg_database WHERE datname ~ '^task_c_[a-f0-9]{32}$'" 2>$null)
  foreach($database in $databases){
   if($database -notmatch '^task_c_[a-f0-9]{32}$'){continue}
   $value=($sql|& docker exec -i $id psql -X -A -t -q -v ON_ERROR_STOP=1 -v "shipment=$($trace.shipmentId)" -v "actor=$($trace.actorId)" -v "site=$($trace.siteId)" -U task_c_bootstrap -d $database 2>$null) -join ''
   if($LASTEXITCODE -ne 0 -or !$value){continue}
   try{$snapshot=$value|ConvertFrom-Json}catch{continue}
   if($snapshot.shipmentId -ne $trace.shipmentId -or $snapshot.actorId -ne $trace.actorId -or $snapshot.siteId -ne $trace.siteId){throw 'SOURCE_BINDING_MISMATCH'}
   $phase=if($snapshot.acceptanceCount -eq 0){'before'}else{'after'}
   $target=Join-Path $browser.FullName "personal-pg18-$phase.json"
   if(!(Test-Path -LiteralPath $target)){
    [IO.File]::WriteAllText($target,$value,[Text.UTF8Encoding]::new($false))
    Write-Output "CAPTURED_PERSONAL_$($phase.ToUpperInvariant())=$($trace.shipmentId)"
   }
   if($phase -eq 'after'){exit 0}
  }
 }
 if(!$ids.Count){break}
 Start-Sleep -Milliseconds 250
}
throw 'MATCHED_PERSONAL_BEFORE_AFTER_EVIDENCE_NOT_CAPTURED'
