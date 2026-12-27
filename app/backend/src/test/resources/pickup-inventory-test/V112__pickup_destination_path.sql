-- BL-405. Pickup adds a genuine movement before line-haul starts. Preserve V106
-- initial Pickup and handback checks, including complete physical path verification.
DO $pickup$
DECLARE
 fn regprocedure:='dispatch.destination_delivery_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure;
 definition text; frozen jsonb; change record;
BEGIN
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR '${isolatedRestore}' IS DISTINCT FROM 'true'
    OR current_user::regrole::oid IS DISTINCT FROM (SELECT nspowner FROM pg_namespace WHERE nspname='dispatch')
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
    OR (SELECT max(version::numeric) FROM platform.flyway_schema_history WHERE success) IS DISTINCT FROM 111
 THEN RAISE EXCEPTION 'ISOLATED_PICKUP_DESTINATION_REQUIRED' USING ERRCODE='42501'; END IF;
 SELECT replace(pg_get_functiondef(oid),E'\r',''),jsonb_build_array(proowner,prosecdef,proconfig,proacl)
 INTO STRICT definition,frozen FROM pg_proc WHERE oid=fn AND proowner=current_user::regrole
   AND prosecdef AND prorettype='jsonb'::regtype AND proconfig=ARRAY['search_path=pg_catalog']
   AND has_function_privilege('${runtimeRole}',oid,'EXECUTE');

 FOR change IN SELECT * FROM (VALUES
   ('c.custody_version=2 AND c.pickup_proof_id IS NOT NULL',
    'c.custody_version>=2 AND c.custody_version%2=0 AND c.pickup_proof_id IS NOT NULL'),
   ($a$m.id=c.current_movement_id AND m.movement_kind='PICKUP_STATION_RECEIVING'$a$,
    $a$(c.custody_version>2 OR m.id=c.current_movement_id) AND m.movement_kind='PICKUP_STATION_RECEIVING'$a$),
   ('pr.station_code=site.code AND c.station_code=site.code',
    'pr.station_code=c.station_code AND (c.custody_version>2 OR c.station_code=site.code)'),
   ('ELSIF c.custody_version%2<>1 THEN',
    'ELSIF c.custody_version%2<>1 OR c.pickup_proof_id IS NOT NULL THEN'),
   -- V106 has already matched the one v1->v2 receipt and set expected_version=3.
   -- Bind that movement, then require a real inbound receipt at the end of every leg.
   ('FOR chain IN SELECT i.*', $path$IF local_receipt IS NOT NULL AND c.custody_version>2 THEN
    revision:=sha256(revision||sha256(convert_to(jsonb_build_array('PICKUP_STATION_RECEIVING',local_receipt)::TEXT,'UTF8')));
    local_receipt:=NULL;
   END IF;
   FOR chain IN SELECT i.*$path$),
   ('IF expected_version%2=0 THEN',
    'IF expected_version%2=(CASE WHEN c.pickup_proof_id IS NULL THEN 0 ELSE 1 END) THEN'),
   -- V72 can only assign with a non-null Delivery receiving proof. Preserve the
   -- genuine receipt in Operations, never export it as Pickup release authority.
   ('CASE WHEN local_receipt IS NULL THEN receiving END',
    'CASE WHEN local_receipt IS NULL AND c.pickup_proof_id IS NULL THEN receiving END')
 ) AS changes(anchor,replacement) LOOP
   IF cardinality(string_to_array(definition,change.anchor))<>2
   THEN RAISE EXCEPTION 'PICKUP_DESTINATION_BASELINE_MISMATCH %',change.anchor; END IF;
   definition:=replace(definition,change.anchor,change.replacement);
 END LOOP;
 EXECUTE definition;
 IF frozen IS DISTINCT FROM (SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl) FROM pg_proc WHERE oid=fn)
 THEN RAISE EXCEPTION 'PICKUP_DESTINATION_AUTHORITY_CHANGED' USING ERRCODE='42501'; END IF;
END $pickup$;
