-- Personal Drop-off, approved two-parcel TEST only. Orders revalidates the pinned dispute file through commit.
DO $migration$
DECLARE f regprocedure; original text; body text; metadata jsonb;
BEGIN
 IF current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR '${isolatedRestore}' IS DISTINCT FROM 'true'
    OR current_user::regrole::oid IS DISTINCT FROM (SELECT nspowner FROM pg_namespace WHERE nspname='dispatch')
    OR pg_has_role('${runtimeRole}',current_user,'MEMBER')
    OR NOT EXISTS(SELECT FROM platform.flyway_schema_history WHERE version='106' AND success)
 THEN RAISE EXCEPTION 'ISOLATED_T14_REQUIRED' USING ERRCODE='42501'; END IF;
 FOREACH f IN ARRAY ARRAY[
 'orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)'::regprocedure,
 'orders.require_current_return_leg(uuid,bigint,uuid,uuid,jsonb,jsonb)'::regprocedure,
 'dispatch.return_handover_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure,
 'dispatch.return_handover_command(uuid,uuid,bigint,text,uuid,uuid,text,jsonb)'::regprocedure,
 'dispatch.check_return_handover_completion()'::regprocedure]
 LOOP
  SELECT replace(pg_get_functiondef(oid),chr(13),''),jsonb_build_array(proowner,proacl,proconfig,prosecdef)
    INTO STRICT original,metadata FROM pg_proc WHERE oid=f AND proowner=current_user::regrole;
  body:=original;
  CASE (SELECT proname FROM pg_proc WHERE oid=f)
  WHEN 'require_current_return_routing' THEN
   body:=replace(body,'IF EXISTS(SELECT FROM orders.organization_claim_intake c JOIN orders.pilot_shipment',
    $s$IF EXISTS(SELECT FROM orders.pilot_shipment s WHERE s.id=p_shipment AND s.owner_type='PERSONAL') THEN
      IF NOT EXISTS(SELECT FROM orders.pilot_shipment s
        JOIN identity.user_account u ON u.id=s.owner_id AND u.status='ACTIVE' AND u.email_verified
        JOIN identity.customer_identifier c ON c.account_id=u.id AND c.status='ACTIVE' AND c.exact_email=u.email COLLATE "C"
        JOIN orders.pilot_booking_receipt b ON b.shipment_id=s.id AND b.owner_id=s.owner_id AND b.quote_id=s.quote_id
          AND b.operation_key=a.current_booking_ref AND b.draft_id=s.draft_id AND b.draft_version=s.draft_version
        WHERE s.id=p_shipment AND s.owner_id=a.requester_id AND s.draft_id=a.source_ref AND s.draft_version=a.source_version
          AND s.organization_id IS NULL AND s.facility_id IS NULL)
      THEN RETURN FALSE; END IF;
    ELSIF EXISTS(SELECT FROM orders.organization_claim_intake c JOIN orders.pilot_shipment$s$);
  WHEN 'require_current_return_leg' THEN
   body:=replace(body,$s$AND s.owner_type='BUSINESS'
          AND s.booking_state='CONFIRMED' AND s.organization_preparation_id=a.source_ref
          AND s.organization_preparation_version=a.source_version
        JOIN orders.organization_booking_receipt b$s$,
    $s$AND s.booking_state='CONFIRMED'
        LEFT JOIN orders.pilot_booking_receipt pb ON s.owner_type='PERSONAL' AND pb.shipment_id=s.id
          AND pb.operation_key=a.current_booking_ref AND pb.owner_id=s.owner_id AND pb.quote_id=s.quote_id
          AND pb.draft_id=s.draft_id AND pb.draft_version=s.draft_version
        LEFT JOIN orders.organization_booking_receipt b$s$);
   body:=replace(body,$s$AND q.organization_id=s.organization_id
          AND q.owner_type='BUSINESS'$s$,
    $s$AND q.owner_type=s.owner_type
          AND ((s.owner_type='BUSINESS' AND b.target_id=s.id AND q.organization_id=s.organization_id
            AND s.organization_preparation_id=a.source_ref AND s.organization_preparation_version=a.source_version)
            OR (s.owner_type='PERSONAL' AND pb.shipment_id=s.id AND s.owner_id=a.requester_id
             AND s.draft_id=a.source_ref AND s.draft_version=a.source_version
             AND q.owner_id=s.owner_id AND q.draft_id=s.draft_id AND q.draft_version=s.draft_version))$s$);
   body:=replace(body,'a.xmin,s.xmin,b.xmin,q.xmin','a.xmin,s.xmin,coalesce(b.xmin,pb.xmin),q.xmin');
   body:=replace(body,$s$AND s.quote_snapshot @> jsonb_build_object('id',s.quote_id,'consumedBy',s.id,$s$,
     $s$AND s.quote_snapshot @> CASE WHEN s.owner_type='PERSONAL' THEN jsonb_build_object(
              'id',s.quote_id,'consumedBy',s.id,'accountId',s.owner_id,'draftId',s.draft_id,
              'draftVersion',s.draft_version,'tariffVersion',q.tariff_version)
            ELSE jsonb_build_object('id',s.quote_id,'consumedBy',s.id,$s$);
   body:=replace(body,$s$'tariffVersion',q.tariff_version)
          AND s.quote_snapshot->'route'$s$, $s$'tariffVersion',q.tariff_version) END
          AND s.quote_snapshot->'route'$s$);
  WHEN 'return_handover_read' THEN
   body:=replace(body,$s$IF NOT FOUND OR sh.owner_type<>'BUSINESS'$s$,
    $s$IF FOUND AND sh.owner_type='PERSONAL' THEN
  IF sh.organization_id IS NOT NULL OR sh.facility_id IS NOT NULL OR (customer AND p_actor IS DISTINCT FROM sh.owner_id)
    OR NOT EXISTS(SELECT FROM identity.user_account u JOIN identity.customer_identifier c
     ON c.account_id=u.id AND c.status='ACTIVE' AND c.exact_email=u.email COLLATE "C"
     WHERE u.id=sh.owner_id AND u.status='ACTIVE' AND u.email_verified)
  THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
 ELSE
 IF NOT FOUND OR sh.owner_type<>'BUSINESS'$s$);
   body:=replace(body,' SELECT * INTO a FROM orders.shipment_action_revision x',' END IF;
 SELECT * INTO a FROM orders.shipment_action_revision x');
   body:=replace(body,'OR a.source_ref IS DISTINCT FROM sh.organization_preparation_id',
    $s$OR a.requester_id=a.actor_id
  OR EXISTS(SELECT FROM orders.shipment_action_revision x WHERE x.action_id=ref AND x.revision>rev)
  OR (sh.owner_type='PERSONAL' AND NOT EXISTS(
    SELECT FROM orders.pilot_booking_receipt b JOIN pricing.pilot_quote q ON q.id=b.quote_id
     AND q.consumed_by=sh.id AND q.owner_id=sh.owner_id AND q.owner_type='PERSONAL'
    JOIN dispatch.carrier_site s ON s.id=p_site AND s.code=q.drop_off_code
    JOIN dispatch.pilot_intake_acceptance i ON i.shipment_id=sh.id AND i.site_id=s.id
    JOIN dispatch.carrier_site_version v ON v.id=i.site_version_id AND v.site_id=i.site_id AND v.version=a.origin_version
    WHERE b.shipment_id=sh.id AND b.operation_key=a.current_booking_ref AND b.owner_id=sh.owner_id
      AND a.requester_id=sh.owner_id AND b.draft_id=a.source_ref AND b.draft_version=a.source_version
      AND b.draft_id=sh.draft_id AND b.draft_version=sh.draft_version AND b.quote_id=sh.quote_id
      AND to_jsonb(q)->>'pickup_selection' IS NULL AND to_jsonb(q)->>'cod_selection' IS NULL))
  OR (sh.owner_type='BUSINESS' AND (a.source_ref IS DISTINCT FROM sh.organization_preparation_id$s$);
   body:=replace(body,$s$AND b.facility_id=sh.facility_id AND b.quote_id=q.id
      AND to_jsonb(q)->>'pickup_selection' IS NULL AND to_jsonb(q)->>'cod_selection' IS NULL)$s$,
    $s$AND b.facility_id=sh.facility_id AND b.quote_id=q.id
      AND to_jsonb(q)->>'pickup_selection' IS NULL AND to_jsonb(q)->>'cod_selection' IS NULL)))$s$);
   body:=replace(body,' -- The owning Orders reader supplies',$s$ IF sh.owner_type='BUSINESS' THEN
 -- The owning Orders reader supplies$s$);
   body:=replace(body,' SELECT s.code INTO site_code',' END IF;
 SELECT s.code INTO site_code');
   body:=replace(body,' SELECT g.* INTO mandate',$s$ IF sh.owner_type='PERSONAL' THEN
  eligible_recipient:=recipient=sh.owner_id;
  can_manage:=p_actor=sh.owner_id;
  IF confirmation.id IS NOT NULL AND (confirmation.recipient_id IS DISTINCT FROM sh.owner_id
    OR num_nonnulls(confirmation.organization_id,confirmation.facility_id,confirmation.membership_id,confirmation.mandate_event_id)<>0)
  THEN RAISE EXCEPTION 'RETURN_RECIPIENT_REVOKED' USING ERRCODE='42501'; END IF;
 ELSE
 SELECT g.* INTO mandate$s$);
   body:=replace(body,' IF customer AND NOT can_manage',' END IF;
 IF customer AND NOT can_manage');
  WHEN 'return_handover_command' THEN
   body:=replace(body,'  SELECT * INTO STRICT mandate',$s$  IF shipment.owner_type='BUSINESS' THEN
  SELECT * INTO STRICT mandate$s$);
   body:=replace(body,'  INSERT INTO dispatch.return_recipient_confirmation',$s$  ELSIF shipment.owner_type IS DISTINCT FROM 'PERSONAL' OR shipment.owner_id IS DISTINCT FROM p_actor THEN
   RAISE EXCEPTION 'RETURN_RECIPIENT_REQUIRED' USING ERRCODE='42501';
  END IF;
  INSERT INTO dispatch.return_recipient_confirmation$s$);
  WHEN 'check_return_handover_completion' THEN
   body:=replace(body,'  OR NOT EXISTS(SELECT FROM merchant.return_recipient_mandate m',
    $s$  OR (NOT EXISTS(SELECT FROM orders.pilot_shipment s WHERE s.id=confirmation.shipment_id
     AND s.owner_type='PERSONAL' AND s.owner_id=confirmation.recipient_id AND s.owner_id=approved.requester_id
     AND num_nonnulls(confirmation.organization_id,confirmation.facility_id,confirmation.membership_id,confirmation.mandate_event_id)=0)
    AND NOT EXISTS(SELECT FROM merchant.return_recipient_mandate m$s$);
   body:=replace(body,'m.shipment_id=confirmation.shipment_id AND m.issued_event IS NULL)',
                      'm.shipment_id=confirmation.shipment_id AND m.issued_event IS NULL))');
  END CASE;
  IF original=body THEN RAISE EXCEPTION 'T14_BASELINE_MISMATCH'; END IF;
  EXECUTE body;
  IF metadata IS DISTINCT FROM (SELECT jsonb_build_array(proowner,proacl,proconfig,prosecdef) FROM pg_proc WHERE oid=f)
  THEN RAISE EXCEPTION 'T14_AUTHORITY_CHANGED'; END IF;
 END LOOP;
END $migration$;
