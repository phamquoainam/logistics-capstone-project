-- a71542d5: explicit isolated SOURCE/TEST location, never loaded by Main.
-- No seed, actor, membership or actual grant. Original receipts remain immutable.
DO $binding$
DECLARE writer name;
BEGIN
 SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
 IF '${persistentTestDatabase}' !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}' OR current_user IS DISTINCT FROM writer
    OR NOT EXISTS(SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin AND NOT rolsuper
      AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
    OR pg_has_role('${runtimeRole}',writer,'MEMBER')
    OR NOT EXISTS(SELECT FROM platform.flyway_schema_history WHERE version='102' AND success)
    OR EXISTS(SELECT FROM platform.flyway_schema_history WHERE success AND version::numeric>102)
 THEN RAISE EXCEPTION 'RETURN_HANDOVER_EXACT_TEST102_REQUIRED' USING ERRCODE='42501'; END IF;
END $binding$;


DO $frozen$ DECLARE definition text; BEGIN
 SELECT pg_get_constraintdef(oid) INTO STRICT definition FROM pg_constraint WHERE conrelid='dispatch.pilot_custody'::regclass AND conname='custody_current_holder_shape' AND convalidated;
 IF md5(definition)<>'7ac777b7bc77320abfbfebb512c94d64' THEN RAISE EXCEPTION 'RETURN_FROZEN_CONSTRAINT_REQUIRED' USING ERRCODE='23514'; END IF;
 SELECT pg_get_constraintdef(oid) INTO STRICT definition FROM pg_constraint WHERE conrelid='dispatch.custody_movement'::regclass AND conname='custody_movement_movement_kind_check' AND convalidated;
 IF md5(definition)<>'6382e9dbf306c47360047b7252ed61c8' THEN RAISE EXCEPTION 'RETURN_FROZEN_CONSTRAINT_REQUIRED' USING ERRCODE='23514'; END IF;
 SELECT pg_get_constraintdef(oid) INTO STRICT definition FROM pg_constraint WHERE conrelid='dispatch.custody_movement'::regclass AND conname='custody_movement_typed_cause' AND convalidated;
 IF md5(definition)<>'a85f8a740514b67a2947b96a900430d7' THEN RAISE EXCEPTION 'RETURN_FROZEN_CONSTRAINT_REQUIRED' USING ERRCODE='23514'; END IF;
 END $frozen$;

CREATE TABLE dispatch.return_recipient_confirmation (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 action_id uuid NOT NULL, action_revision bigint NOT NULL CHECK(action_revision=2),
 decision_ref uuid NOT NULL, shipment_id uuid NOT NULL,
 site_id uuid NOT NULL, site_version bigint NOT NULL CHECK(site_version>0),
 recipient_id uuid NOT NULL REFERENCES identity.user_account(id),
 session_id uuid NOT NULL REFERENCES identity.customer_auth_session(id),
 security_version bigint NOT NULL CHECK(security_version>0),
 organization_id uuid, facility_id uuid, membership_id uuid,
 mandate_event_id uuid REFERENCES merchant.return_recipient_mandate(event_id),
 parcel_ids uuid[] NOT NULL CHECK(cardinality(parcel_ids)>0 AND array_position(parcel_ids,NULL) IS NULL),
 parcel_set_digest bytea NOT NULL CHECK(octet_length(parcel_set_digest)=32),
 original_key uuid NOT NULL,
 content_digest bytea NOT NULL CHECK(octet_length(content_digest)=32),
 confirmed_at timestamptz NOT NULL DEFAULT clock_timestamp() CHECK(isfinite(confirmed_at)),
 UNIQUE(recipient_id,original_key), UNIQUE(action_id,action_revision),
 UNIQUE(id,action_id,action_revision,shipment_id,site_id,site_version),
 FOREIGN KEY(action_id,action_revision) REFERENCES orders.shipment_action_revision(action_id,revision),
 FOREIGN KEY(decision_ref,shipment_id) REFERENCES orders.shipment_action_revision(revision_id,shipment_id),
 FOREIGN KEY(site_id,site_version) REFERENCES dispatch.carrier_site_version(site_id,version),
 FOREIGN KEY(membership_id,organization_id) REFERENCES merchant.membership(id,organization_id),
 FOREIGN KEY(facility_id,organization_id) REFERENCES merchant.facility(id,organization_id),
 CHECK(num_nonnulls(organization_id,facility_id,membership_id,mandate_event_id) IN(0,4)),
 CHECK('00000000-0000-0000-0000-000000000000'::uuid NOT IN
       (id,action_id,decision_ref,shipment_id,site_id,recipient_id,session_id,original_key))
);

CREATE TABLE dispatch.return_handover_receipt (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 confirmation_id uuid NOT NULL UNIQUE,
 action_id uuid NOT NULL, action_revision bigint NOT NULL CHECK(action_revision=2),
 shipment_id uuid NOT NULL, site_id uuid NOT NULL, site_version bigint NOT NULL CHECK(site_version>0),
 clerk_id uuid NOT NULL REFERENCES identity.user_account(id),
 session_id uuid NOT NULL REFERENCES identity.auth_session(id),
 security_version bigint NOT NULL CHECK(security_version>0),
 parcel_set_digest bytea NOT NULL CHECK(octet_length(parcel_set_digest)=32),
 movement_id uuid NOT NULL UNIQUE REFERENCES dispatch.custody_movement(id) DEFERRABLE INITIALLY DEFERRED,
 original_key uuid NOT NULL,
 content_digest bytea NOT NULL CHECK(octet_length(content_digest)=32),
 confirmed_at timestamptz NOT NULL DEFAULT clock_timestamp() CHECK(isfinite(confirmed_at)),
 UNIQUE(clerk_id,original_key), UNIQUE(action_id,action_revision),
 UNIQUE(id,movement_id,shipment_id),
 FOREIGN KEY(confirmation_id,action_id,action_revision,shipment_id,site_id,site_version)
   REFERENCES dispatch.return_recipient_confirmation(id,action_id,action_revision,shipment_id,site_id,site_version),
 CHECK('00000000-0000-0000-0000-000000000000'::uuid NOT IN
       (id,confirmation_id,action_id,shipment_id,site_id,clerk_id,session_id,movement_id,original_key))
);

CREATE TABLE dispatch.return_handover_item (
 receipt_id uuid NOT NULL,
 shipment_id uuid NOT NULL, parcel_id uuid NOT NULL,
 previous_version bigint NOT NULL CHECK(previous_version>0),
 current_version bigint NOT NULL CHECK(current_version=previous_version+1 AND current_version<=9007199254740991),
 previous_movement_id uuid NOT NULL, movement_id uuid NOT NULL,
 PRIMARY KEY(receipt_id,parcel_id), UNIQUE(parcel_id),
 FOREIGN KEY(receipt_id,movement_id,shipment_id) REFERENCES dispatch.return_handover_receipt(id,movement_id,shipment_id),
 FOREIGN KEY(parcel_id,shipment_id) REFERENCES orders.pilot_parcel(id,shipment_id),
 FOREIGN KEY(previous_movement_id,parcel_id,previous_version)
   REFERENCES dispatch.custody_movement_item(movement_id,parcel_id,current_version),
 FOREIGN KEY(movement_id,parcel_id,current_version)
   REFERENCES dispatch.custody_movement_item(movement_id,parcel_id,current_version) DEFERRABLE INITIALLY DEFERRED,
 CHECK(previous_movement_id<>movement_id)
);

REVOKE ALL ON dispatch.return_recipient_confirmation,dispatch.return_handover_receipt,
 dispatch.return_handover_item FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER return_recipient_confirmation_immutable BEFORE UPDATE OR DELETE OR TRUNCATE
 ON dispatch.return_recipient_confirmation FOR EACH STATEMENT EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER return_handover_receipt_immutable BEFORE UPDATE OR DELETE OR TRUNCATE
 ON dispatch.return_handover_receipt FOR EACH STATEMENT EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER return_handover_item_immutable BEFORE UPDATE OR DELETE OR TRUNCATE
 ON dispatch.return_handover_item FOR EACH STATEMENT EXECUTE FUNCTION dispatch.guard_station_immutable();

ALTER TABLE dispatch.pilot_custody ADD COLUMN current_recipient_id uuid REFERENCES identity.user_account(id);
ALTER TABLE dispatch.custody_movement ADD COLUMN return_handover_receipt_id uuid UNIQUE
 REFERENCES dispatch.return_handover_receipt(id) DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE dispatch.custody_movement ALTER COLUMN driver_id DROP NOT NULL;
ALTER TABLE dispatch.custody_movement ADD CONSTRAINT custody_movement_driver_shape CHECK(
 (movement_kind='RETURN_TO_SENDER' AND driver_id IS NULL)
 OR (movement_kind<>'RETURN_TO_SENDER' AND driver_id IS NOT NULL));

-- Preserve the complete old branches; append only the typed Return branch.
DO $shape$
DECLARE original text;
BEGIN
 SELECT pg_get_constraintdef(oid) INTO STRICT original FROM pg_constraint
 WHERE conrelid='dispatch.pilot_custody'::regclass AND conname='custody_current_holder_shape' AND convalidated;
 IF position('RECIPIENT' IN original)>0 OR left(original,6)<>'CHECK '
 THEN RAISE EXCEPTION 'RETURN_HOLDER_BASELINE_REQUIRED' USING ERRCODE='23514'; END IF;
 ALTER TABLE dispatch.pilot_custody DROP CONSTRAINT custody_current_holder_shape;
 EXECUTE 'ALTER TABLE dispatch.pilot_custody ADD CONSTRAINT custody_current_holder_shape CHECK(('
  ||substring(original FROM 7)||') AND current_recipient_id IS NULL OR '
  ||'(current_holder_kind IS NOT DISTINCT FROM ''RECIPIENT'' AND current_recipient_id IS NOT NULL AND current_site_code IS NULL '
  ||'AND current_courier_id IS NULL AND custody_version BETWEEN 2 AND 9007199254740991 AND current_movement_id IS NOT NULL))';
 SELECT pg_get_constraintdef(oid) INTO STRICT original FROM pg_constraint
 WHERE conrelid='dispatch.custody_movement'::regclass AND conname='custody_movement_movement_kind_check' AND convalidated;
 IF position('RETURN_TO_SENDER' IN original)>0 OR left(original,6)<>'CHECK '
 THEN RAISE EXCEPTION 'RETURN_MOVEMENT_BASELINE_REQUIRED' USING ERRCODE='23514'; END IF;
 ALTER TABLE dispatch.custody_movement DROP CONSTRAINT custody_movement_movement_kind_check;
 EXECUTE 'ALTER TABLE dispatch.custody_movement ADD CONSTRAINT custody_movement_movement_kind_check CHECK('
  ||substring(original FROM 7)||' OR movement_kind=''RETURN_TO_SENDER'')';
 SELECT pg_get_constraintdef(oid) INTO STRICT original FROM pg_constraint
 WHERE conrelid='dispatch.custody_movement'::regclass AND conname='custody_movement_typed_cause' AND convalidated;
 IF position('return_handover_receipt_id' IN original)>0 OR left(original,6)<>'CHECK '
 THEN RAISE EXCEPTION 'RETURN_CAUSE_BASELINE_REQUIRED' USING ERRCODE='23514'; END IF;
 ALTER TABLE dispatch.custody_movement DROP CONSTRAINT custody_movement_typed_cause;
 EXECUTE 'ALTER TABLE dispatch.custody_movement ADD CONSTRAINT custody_movement_typed_cause CHECK(('
  ||substring(original FROM 7)||') AND return_handover_receipt_id IS NULL OR '
  ||'(movement_kind=''RETURN_TO_SENDER'' AND environment=''TEST'' AND return_handover_receipt_id IS NOT NULL '
  ||'AND origin_site_id IS NOT NULL AND driver_id IS NULL AND trip_id IS NULL AND trip_version IS NULL '
  ||'AND assignment_id IS NULL AND ops_confirmation_id IS NULL AND driver_confirmation_id IS NULL '
  ||'AND receiving_receipt_id IS NULL AND delivery_assignment_id IS NULL AND delivery_assignment_version IS NULL '
  ||'AND release_ops_confirmation_id IS NULL AND release_courier_confirmation_id IS NULL AND pickup_receipt_id IS NULL))';
END $shape$;


-- Define the one OPERATIONS code; no assignment or principal is inserted.
DO $catalog$ DECLARE definition text; restore_role name:=current_user; role_name name; BEGIN
 SELECT pg_get_userbyid(relowner) INTO STRICT role_name FROM pg_class WHERE oid='dispatch.operational_site_assignment'::regclass;
 SELECT pg_get_constraintdef(oid) INTO STRICT definition FROM pg_constraint WHERE conrelid='dispatch.operational_site_assignment'::regclass AND conname='operational_site_assignment_permission_check' AND convalidated;
 IF md5(definition)<>'1c4e95e5277a4b56355c46563ba966f1' THEN RAISE EXCEPTION 'RETURN_PERMISSION_BASELINE_REQUIRED' USING ERRCODE='23514'; END IF;
 EXECUTE format('SET LOCAL ROLE %I',role_name);
 ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;
 ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK (((permission)::text = ANY (ARRAY[('SITE_READ'::character varying)::text, ('STATION_INTAKE'::character varying)::text, ('STATION_INVENTORY_READ'::character varying)::text, ('STATION_SORT_WRITE'::character varying)::text, ('STATION_MANIFEST_READ'::character varying)::text, ('STATION_MANIFEST_WRITE'::character varying)::text, ('STATION_MANIFEST_SEAL'::character varying)::text, ('TRANSFER_READ'::character varying)::text, ('TRANSFER_PREPARE'::character varying)::text, ('LINEHAUL_TRIP_READ'::character varying)::text, ('TRANSFER_HANDOVER'::character varying)::text, ('LINEHAUL_HANDOVER'::character varying)::text, ('LINEHAUL_TRANSPORT'::character varying)::text, ('RECEIVING_READ'::character varying)::text, ('RECEIVING_CONFIRM'::character varying)::text, ('DELIVERY_ELIGIBILITY_READ'::character varying)::text, ('DELIVERY_ASSIGNMENT_READ'::character varying)::text, ('DELIVERY_ASSIGNMENT_WRITE'::character varying)::text, ('DELIVERY_RELEASE'::character varying)::text, ('DELIVERY_LOAD_CONFIRM'::character varying)::text, ('DELIVERY_CONFIRM'::character varying)::text, ('LINEHAUL_INCIDENT_REPORT'::character varying)::text, ('TRANSFER_INCIDENT_READ'::character varying)::text, ('TRANSFER_INCIDENT_HANDLE'::character varying)::text, ('TRANSFER_REROUTE'::character varying)::text, ('PICKUP_RECEIVING_READ'::character varying)::text, ('PICKUP_RECEIVING_CONFIRM'::character varying)::text, ('PICKUP_ASSIGNMENT_READ'::character varying)::text, ('PICKUP_ASSIGNMENT_WRITE'::character varying)::text, ('PICKUP_TASK_READ'::character varying)::text, ('PICKUP_CONFIRM'::character varying)::text, ('PICKUP_TEAM_READ'::character varying)::text, ('COD_COLLECTION_READ'::character varying)::text, ('COD_COLLECTION_CONFIRM'::character varying)::text, ('COD_REMITTANCE_READ'::character varying)::text, ('COD_REMITTANCE_SUBMIT'::character varying)::text, ('COD_CASHIER_READ'::character varying)::text, ('COD_CASHIER_COUNT'::character varying)::text, ('COD_CASHIER_CLOSE'::character varying)::text, 'COD_CASHIER_ASSIGN'::text, 'DELIVERY_FAILURE_CONFIRM'::text, 'DELIVERY_HANDBACK_CONFIRM'::text, 'STATION_HANDBACK_READ'::text, ('STATION_HANDBACK_CONFIRM'::character varying)::text, 'RETURN_HANDOVER_CONFIRM'::text])));
 EXECUTE format('SET LOCAL ROLE %I',restore_role);
 END $catalog$;

CREATE FUNCTION dispatch.return_handover_read(
 p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $read$
DECLARE
 command jsonb; selection jsonb; expected_command jsonb; key uuid; ref uuid; rev bigint; shipment uuid;
 site_version bigint; site_code text; parcels uuid[]; decided uuid[]; parcel uuid; stamp timestamptz;
 ops boolean; customer boolean; can_manage boolean:=false; eligible_recipient boolean:=false;
 a orders.shipment_action_revision; sh orders.pilot_shipment; site dispatch.carrier_site_version;
 confirmation dispatch.return_recipient_confirmation; receipt dispatch.return_handover_receipt;
 mandate merchant.return_recipient_mandate; held dispatch.pilot_custody; item dispatch.return_handover_item;
 movement dispatch.custody_movement; received dispatch.linehaul_receiving_receipt;
 trip dispatch.linehaul_trip; planned dispatch.station_command_receipt;
 route_trip uuid; source_rows jsonb:='[]'::jsonb; source_digest text; recipient uuid;
 digest bytea; permission_count integer; requester_ok boolean;
BEGIN
 IF current_setting('transaction_isolation')<>'read committed' OR p_environment IS DISTINCT FROM 'TEST'
  OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
   OR num_nulls(p_actor,p_session,p_auth,p_site,p_mode,p_input)<>0 OR p_auth<1
  OR p_mode NOT IN('CURRENT_RETURN','RECIPIENT_CONFIRMATION_RECEIPT','HANDOVER_RECEIPT')
  OR jsonb_typeof(p_input)<>'object'
 THEN RAISE EXCEPTION 'RETURN_ADMISSION_REQUIRED' USING ERRCODE='42501'; END IF;
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 stamp:=clock_timestamp();
 ops:=identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment);
 customer:=EXISTS(SELECT FROM identity.customer_auth_session s
  JOIN identity.user_account u ON u.id=s.account_id
  JOIN identity.customer_identifier c ON c.account_id=u.id AND c.status='ACTIVE'
  WHERE s.id=p_session AND u.id=p_actor AND u.status='ACTIVE' AND u.email_verified
   AND c.exact_email=u.email COLLATE "C" AND u.password_hash IS NOT NULL
   AND u.auth_version=p_auth AND s.auth_version=p_auth AND s.revoked_at IS NULL
   AND s.created_at<=stamp AND s.last_activity_at<=stamp
   AND s.absolute_expires_at>stamp AND s.idle_expires_at>stamp);
 IF ops THEN
  SELECT count(DISTINCT g.permission) INTO permission_count FROM dispatch.operational_site_assignment g
   WHERE g.account_id=p_actor AND g.site_id=p_site AND g.state='ACTIVE'
    AND g.permission IN('SITE_READ','RETURN_HANDOVER_CONFIRM') AND isfinite(g.effective_to)
    AND g.effective_from<=stamp AND g.effective_to>stamp;
  IF permission_count<>2 THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
 ELSIF customer IS NOT TRUE THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501'; END IF;
 IF (p_mode='RECIPIENT_CONFIRMATION_RECEIPT' AND NOT customer)
    OR (p_mode='HANDOVER_RECEIPT' AND NOT ops)
 THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;

 command:=CASE WHEN p_mode='CURRENT_RETURN' THEN p_input ELSE p_input->'command' END;
 IF jsonb_typeof(command) IS DISTINCT FROM 'object' OR jsonb_typeof(command->'parcelIds') IS DISTINCT FROM 'array'
  OR jsonb_array_length(command->'parcelIds')=0
 THEN RAISE EXCEPTION 'RETURN_SELECTION_REQUIRED' USING ERRCODE='22023'; END IF;
 ref:=(command->>'returnId')::uuid; rev:=(command->>'returnVersion')::bigint;
 shipment:=(command->>'shipmentId')::uuid; site_version:=(command->>'stationVersion')::bigint;
 SELECT array_agg(v::uuid ORDER BY v::uuid) INTO parcels FROM jsonb_array_elements_text(command->'parcelIds') v;
 IF num_nulls(ref,rev,shipment,site_version,parcels)<>0 OR rev<>2 OR site_version<1
  OR site_version>9007199254740991 OR array_position(parcels,NULL) IS NOT NULL
  OR '00000000-0000-0000-0000-000000000000'::uuid=ANY(parcels)
  OR cardinality(parcels)<>(SELECT count(DISTINCT x) FROM unnest(parcels) x)
 THEN RAISE EXCEPTION 'RETURN_SELECTION_REQUIRED' USING ERRCODE='22023'; END IF;
 selection:=jsonb_build_object('returnId',ref,'returnVersion',rev,'shipmentId',shipment,
  'stationVersion',site_version,'parcelIds',to_jsonb(parcels));
 IF p_mode='CURRENT_RETURN' THEN
  IF command<>selection THEN RAISE EXCEPTION 'RETURN_SELECTION_REQUIRED' USING ERRCODE='22023'; END IF;
 ELSE
  key:=(p_input->>'originalKey')::uuid;
  IF key IS NULL OR key='00000000-0000-0000-0000-000000000000'::uuid
   OR p_input<>jsonb_build_object('originalKey',key,'command',command)
   OR coalesce(command->>'sourceDigest','') !~ '^[a-f0-9]{64}$'
  THEN RAISE EXCEPTION 'RETURN_ORIGINAL_COMMAND_REQUIRED' USING ERRCODE='22023'; END IF;
  expected_command:=selection||jsonb_build_object('sourceDigest',command->>'sourceDigest','acknowledged',true);
  IF p_mode='HANDOVER_RECEIPT' THEN
   IF command->>'confirmationId' IS NULL THEN RAISE EXCEPTION 'RETURN_CONFIRMATION_REQUIRED' USING ERRCODE='22023'; END IF;
   expected_command:=expected_command||jsonb_build_object('confirmationId',(command->>'confirmationId')::uuid);
  END IF;
  IF command<>expected_command THEN RAISE EXCEPTION 'RETURN_ORIGINAL_COMMAND_REQUIRED' USING ERRCODE='22023'; END IF;
 END IF;

 PERFORM pg_advisory_xact_lock(730023,1);
 SELECT * INTO sh FROM orders.pilot_shipment s WHERE s.id=shipment;
 IF NOT FOUND OR sh.owner_type<>'BUSINESS' OR sh.organization_id IS NULL OR sh.facility_id IS NULL
 THEN RAISE EXCEPTION 'RETURN_SOURCE_UNAVAILABLE' USING ERRCODE='23514'; END IF;
 IF NOT EXISTS(SELECT FROM merchant.organization o
  JOIN merchant.facility f ON f.organization_id=o.id AND f.id=sh.facility_id AND f.state='ACTIVE'
  JOIN merchant.membership owner_member ON owner_member.id=o.initial_owner_membership_id
   AND owner_member.organization_id=o.id AND owner_member.state='ACTIVE'
  JOIN identity.user_account owner_account ON owner_account.id=owner_member.account_id
   AND owner_account.status='ACTIVE' AND owner_account.email_verified
  JOIN identity.customer_identifier owner_customer ON owner_customer.account_id=owner_account.id
   AND owner_customer.status='ACTIVE' AND owner_customer.exact_email=owner_account.email COLLATE "C"
  WHERE o.id=sh.organization_id AND o.state='ACTIVE' AND o.environment='TEST'
   AND merchant.application_origin_admitted(o.id))
 THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
 IF customer AND NOT EXISTS(SELECT FROM merchant.membership m
  JOIN merchant.organization o ON o.id=m.organization_id AND o.state='ACTIVE' AND o.environment='TEST'
  JOIN merchant.facility f ON f.organization_id=o.id AND f.id=sh.facility_id AND f.state='ACTIVE'
  WHERE m.account_id=p_actor AND m.organization_id=sh.organization_id AND m.state='ACTIVE')
 THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
 SELECT * INTO a FROM orders.shipment_action_revision x
  WHERE x.action_id=ref AND x.revision=rev AND x.shipment_id=shipment AND x.kind='RETURN' AND x.decision='APPROVED';
 IF NOT FOUND THEN RAISE EXCEPTION 'RETURN_SOURCE_UNAVAILABLE' USING ERRCODE='23514'; END IF;

 -- Original-key lookups authorize now but report an immutable historical outcome.
 -- They do not recreate custody or require a closed operation to become eligible again.
 IF p_mode<>'CURRENT_RETURN' THEN
  digest:=sha256(convert_to(jsonb_build_array(
   CASE WHEN customer THEN 'RECIPIENT_CONFIRM' ELSE 'STATION_HANDOVER_COMPLETE' END,
   p_actor,p_site,command)::text,'UTF8'));
  IF customer THEN
   IF EXISTS(SELECT FROM dispatch.return_handover_receipt x WHERE x.clerk_id=p_actor AND x.original_key=key)
   THEN RAISE EXCEPTION 'RETURN_COMMAND_BINDING_CONFLICT' USING ERRCODE='23505'; END IF;
   SELECT * INTO confirmation FROM dispatch.return_recipient_confirmation c WHERE c.recipient_id=p_actor AND c.original_key=key;
   IF NOT FOUND THEN RETURN NULL; END IF;
   IF (confirmation.action_id,confirmation.action_revision,confirmation.shipment_id,confirmation.site_id,
       confirmation.site_version,confirmation.parcel_ids,confirmation.content_digest)
      IS DISTINCT FROM (ref,rev,shipment,p_site,site_version,parcels,digest)
   THEN RAISE EXCEPTION 'RETURN_COMMAND_BINDING_CONFLICT' USING ERRCODE='23505'; END IF;
  ELSE
   IF EXISTS(SELECT FROM dispatch.return_recipient_confirmation x WHERE x.recipient_id=p_actor AND x.original_key=key)
   THEN RAISE EXCEPTION 'RETURN_COMMAND_BINDING_CONFLICT' USING ERRCODE='23505'; END IF;
   SELECT * INTO receipt FROM dispatch.return_handover_receipt r WHERE r.clerk_id=p_actor AND r.original_key=key;
   IF NOT FOUND THEN RETURN NULL; END IF;
   SELECT * INTO STRICT confirmation FROM dispatch.return_recipient_confirmation c WHERE c.id=receipt.confirmation_id;
   IF (receipt.action_id,receipt.action_revision,receipt.shipment_id,receipt.site_id,receipt.site_version,
       receipt.confirmation_id,confirmation.parcel_ids,receipt.content_digest)
      IS DISTINCT FROM (ref,rev,shipment,p_site,site_version,(command->>'confirmationId')::uuid,parcels,digest)
   THEN RAISE EXCEPTION 'RETURN_COMMAND_BINDING_CONFLICT' USING ERRCODE='23505'; END IF;
  END IF;
  SELECT * INTO receipt FROM dispatch.return_handover_receipt r WHERE r.confirmation_id=confirmation.id;
  RETURN selection||jsonb_build_object('stationId',p_site,'confirmationId',confirmation.id,
   'confirmedAt',confirmation.confirmed_at,'stage',CASE WHEN receipt.id IS NULL THEN 'RECIPIENT_CONFIRMED' ELSE 'RETURNED' END,
   'handoverReceiptId',receipt.id,'handedOverAt',receipt.confirmed_at);
 END IF;

 PERFORM pg_advisory_xact_lock(730022,1);
 PERFORM pg_advisory_xact_lock(730035,1);
 PERFORM pg_advisory_xact_lock_shared(730021,1);
 PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||ref::text,0));
 IF EXISTS(SELECT FROM orders.shipment_action_revision x WHERE x.revision_id=a.revision_id AND x.xmin=pg_current_xact_id()::xid)
  OR a.origin_kind IS DISTINCT FROM 'DROP_OFF' OR a.origin_ref IS DISTINCT FROM p_site
  OR a.origin_version IS DISTINCT FROM site_version OR sh.booking_state<>'CONFIRMED'
  OR a.source_ref IS DISTINCT FROM sh.organization_preparation_id
  OR a.source_version IS DISTINCT FROM sh.organization_preparation_version
  OR a.requester_id=a.actor_id
  OR EXISTS(SELECT FROM orders.shipment_action_revision x WHERE x.action_id=ref AND x.revision>rev)
  OR NOT EXISTS(SELECT FROM orders.organization_booking_receipt b JOIN pricing.pilot_quote q
    ON q.id=sh.quote_id AND q.consumed_by=sh.id
    JOIN dispatch.carrier_site s ON s.id=p_site AND s.code=q.drop_off_code
    JOIN dispatch.pilot_intake_acceptance i ON i.shipment_id=sh.id AND i.site_id=s.id
    JOIN dispatch.carrier_site_version v ON v.id=i.site_version_id AND v.site_id=i.site_id AND v.version=a.origin_version
    WHERE b.target_id=sh.id AND b.operation_key=a.current_booking_ref AND b.organization_id=sh.organization_id
      AND b.facility_id=sh.facility_id AND b.quote_id=q.id
      AND to_jsonb(q)->>'pickup_selection' IS NULL AND to_jsonb(q)->>'cod_selection' IS NULL)
 THEN RAISE EXCEPTION 'RETURN_SOURCE_UNAVAILABLE' USING ERRCODE='23514'; END IF;
 SELECT array_agg(i.parcel_id ORDER BY i.parcel_id) INTO decided FROM orders.shipment_action_item i WHERE i.revision_id=a.revision_id;
 IF parcels IS DISTINCT FROM decided THEN RAISE EXCEPTION 'RETURN_SET_MISMATCH' USING ERRCODE='23514'; END IF;
 -- The owning Orders reader supplies the approved cohort's coverage proof. V38
 -- remains its only dispute writer; lock in the same order and recheck it now.
 SELECT EXISTS(SELECT FROM merchant.membership m JOIN merchant.member_grant g
   ON g.membership_id=m.id AND g.organization_id=m.organization_id
   JOIN identity.user_account u ON u.id=m.account_id AND u.status='ACTIVE' AND u.email_verified
   JOIN identity.customer_identifier c ON c.account_id=u.id AND c.status='ACTIVE' AND c.exact_email=u.email COLLATE "C"
   WHERE m.account_id=a.requester_id AND m.organization_id=sh.organization_id AND m.state='ACTIVE'
    AND g.permission='shipment.actions.manage'
    AND (g.scope='ORGANIZATION' OR (g.scope='FACILITY' AND g.facility_id=sh.facility_id))) INTO requester_ok;
 IF NOT requester_ok OR EXISTS(SELECT FROM orders.organization_claim_intake c
  WHERE c.organization_id=sh.organization_id AND c.shipment_id=shipment)
 THEN RAISE EXCEPTION 'RETURN_CURRENT_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
 SELECT s.code INTO site_code FROM dispatch.carrier_site s WHERE s.id=p_site AND s.type='STATION';
 SELECT * INTO site FROM dispatch.carrier_site_version v WHERE v.site_id=p_site
  AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=p_site AND x.effective_from<=clock_timestamp());
 IF NOT FOUND OR site_code IS NULL OR site.version<>site_version OR site.environment<>'TEST' OR site.state<>'ACTIVE'
  OR (site.effective_to IS NOT NULL AND site.effective_to<=clock_timestamp())
  OR NOT ('SITE_READ'=ANY(site.capabilities))
 THEN RAISE EXCEPTION 'RETURN_POINT_UNAVAILABLE' USING ERRCODE='23514'; END IF;
 SELECT * INTO confirmation FROM dispatch.return_recipient_confirmation c WHERE c.action_id=ref AND c.action_revision=rev;
 recipient:=CASE WHEN confirmation.id IS NULL THEN p_actor ELSE confirmation.recipient_id END;
 SELECT g.* INTO mandate FROM merchant.return_recipient_mandate g JOIN merchant.membership m
  ON (m.id,m.organization_id,m.account_id,m.authority_version)=(g.membership_id,g.organization_id,g.account_id,g.authority_version)
  JOIN identity.user_account u ON u.id=m.account_id AND u.status='ACTIVE' AND u.email_verified
  JOIN identity.customer_identifier c ON c.account_id=u.id AND c.status='ACTIVE' AND c.exact_email=u.email COLLATE "C"
  WHERE g.account_id=recipient AND g.organization_id=sh.organization_id AND g.facility_id=sh.facility_id
   AND g.shipment_id=shipment AND g.action_id=ref AND g.action_revision=rev AND g.decision_ref=a.revision_id
   AND m.state='ACTIVE' AND g.issued_event IS NULL AND g.xmin<>pg_current_xact_id()::xid
   AND g.valid_from<=clock_timestamp() AND g.valid_until>clock_timestamp()
   AND NOT EXISTS(SELECT FROM merchant.return_recipient_mandate n WHERE n.issued_event=g.event_id
       OR (n.action_id=g.action_id AND n.action_revision=g.action_revision AND n.event_id<>g.event_id));
 eligible_recipient:=FOUND;
 SELECT EXISTS(SELECT FROM merchant.membership m JOIN merchant.member_grant g ON g.membership_id=m.id
   AND g.organization_id=m.organization_id WHERE m.account_id=p_actor AND m.organization_id=sh.organization_id
    AND m.state='ACTIVE' AND g.permission='shipment.actions.manage'
    AND (g.scope='ORGANIZATION' OR (g.scope='FACILITY' AND g.facility_id=sh.facility_id))) INTO can_manage;
 IF customer AND NOT can_manage AND (NOT eligible_recipient OR recipient<>p_actor)
 THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
 IF confirmation.id IS NOT NULL AND (NOT eligible_recipient OR mandate.event_id<>confirmation.mandate_event_id
  OR mandate.membership_id<>confirmation.membership_id OR NOT EXISTS(SELECT FROM identity.user_account u
     WHERE u.id=confirmation.recipient_id AND u.auth_version=confirmation.security_version AND u.status='ACTIVE'))
 THEN RAISE EXCEPTION 'RETURN_RECIPIENT_REVOKED' USING ERRCODE='42501'; END IF;

 SELECT * INTO receipt FROM dispatch.return_handover_receipt r WHERE r.confirmation_id=confirmation.id;
 FOREACH parcel IN ARRAY parcels LOOP
  PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||parcel::text,0));
  PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||parcel::text,0));
  SELECT * INTO held FROM dispatch.pilot_custody c WHERE c.parcel_id=parcel AND c.shipment_id=shipment FOR UPDATE;
  IF NOT FOUND THEN RAISE EXCEPTION 'RETURN_CUSTODY_REQUIRED' USING ERRCODE='23514'; END IF;
  IF receipt.id IS NULL THEN
   IF held.current_holder_kind IS DISTINCT FROM 'SITE' OR held.current_site_code IS DISTINCT FROM site_code OR held.current_courier_id IS NOT NULL
      OR held.current_recipient_id IS NOT NULL THEN RAISE EXCEPTION 'RETURN_CUSTODY_REQUIRED' USING ERRCODE='23514'; END IF;
   SELECT * INTO movement FROM dispatch.custody_movement m WHERE m.id=held.current_movement_id;
  ELSE
   SELECT * INTO item FROM dispatch.return_handover_item i WHERE i.receipt_id=receipt.id AND i.parcel_id=parcel AND i.shipment_id=shipment;
   IF NOT FOUND OR held.current_holder_kind IS DISTINCT FROM 'RECIPIENT' OR held.current_recipient_id IS DISTINCT FROM confirmation.recipient_id
    OR held.current_movement_id IS DISTINCT FROM receipt.movement_id OR held.custody_version IS DISTINCT FROM item.current_version
   THEN RAISE EXCEPTION 'RETURN_CUSTODY_REQUIRED' USING ERRCODE='23514'; END IF;
   SELECT * INTO movement FROM dispatch.custody_movement m WHERE m.id=item.previous_movement_id;
  END IF;
  IF movement.id IS NULL OR movement.movement_kind<>'DESTINATION_RECEIVING' OR movement.environment<>'TEST'
  THEN RAISE EXCEPTION 'RETURN_RECEIVING_REQUIRED' USING ERRCODE='23514'; END IF;
  SELECT * INTO received FROM dispatch.linehaul_receiving_receipt r WHERE r.id=movement.receiving_receipt_id
    AND r.site_id=p_site AND r.movement_id=movement.id AND parcel=ANY(r.accepted_parcel_ids);
  SELECT * INTO trip FROM dispatch.linehaul_trip t WHERE t.id=movement.trip_id AND t.state='RECEIVED'
    AND t.destination_site_id=p_site AND t.current_reroute_revision_id IS NULL;
  IF received.id IS NULL OR trip.id IS NULL OR received.trip_id IS DISTINCT FROM trip.id
   OR received.trip_version IS DISTINCT FROM movement.trip_version OR received.trip_version>trip.version
   OR received.assignment_id IS DISTINCT FROM trip.assignment_id OR received.environment IS DISTINCT FROM 'TEST'
   OR (route_trip IS NOT NULL AND route_trip<>trip.id)
  THEN RAISE EXCEPTION 'RETURN_RECEIVING_REQUIRED' USING ERRCODE='23514'; END IF;
  route_trip:=trip.id;
  SELECT * INTO planned FROM dispatch.station_command_receipt c WHERE c.target_id=trip.id
   AND c.operation='TRIP_CREATE' AND c.return_plan IS NOT NULL;
  IF NOT FOUND OR planned.return_plan->>'actionId' IS DISTINCT FROM ref::text OR planned.return_plan->'revision' IS DISTINCT FROM '2'::jsonb
   OR planned.return_plan->>'shipmentId' IS DISTINCT FROM shipment::text OR planned.actor_id IN(a.actor_id,a.requester_id)
   OR orders.require_current_return_leg(ref,rev,shipment,planned.actor_id,planned.return_plan->'expected',planned.facts#>'{source,route}') IS NOT TRUE
  THEN RAISE EXCEPTION 'RETURN_PLAN_REQUIRED' USING ERRCODE='23514'; END IF;
  source_rows:=source_rows||jsonb_build_array(jsonb_build_array(parcel,movement.id,
   CASE WHEN receipt.id IS NULL THEN held.custody_version ELSE item.previous_version END,trip.id,trip.version));
 END LOOP;
 source_digest:=encode(sha256(convert_to(jsonb_build_array(a.revision_id,p_site,site_version,parcels,source_rows)::text,'UTF8')),'hex');
 IF confirmation.id IS NOT NULL AND confirmation.content_digest IS DISTINCT FROM sha256(convert_to(jsonb_build_array(
  'RECIPIENT_CONFIRM',confirmation.recipient_id,p_site,selection||jsonb_build_object('sourceDigest',source_digest,'acknowledged',true))::text,'UTF8'))
 THEN RAISE EXCEPTION 'RETURN_CONFIRMATION_STALE' USING ERRCODE='23514'; END IF;
 RETURN selection||jsonb_build_object('stationId',p_site,'sourceDigest',source_digest,
  'confirmationId',confirmation.id,'handoverReceiptId',receipt.id,
  'stage',CASE WHEN receipt.id IS NOT NULL THEN 'RETURNED' WHEN confirmation.id IS NOT NULL THEN 'RECIPIENT_CONFIRMED' ELSE 'AVAILABLE' END,
  'canConfirmRecipient',customer AND eligible_recipient AND recipient=p_actor AND confirmation.id IS NULL,
  'canCompleteHandover',ops AND eligible_recipient AND confirmation.id IS NOT NULL AND receipt.id IS NULL);
END $read$;
REVOKE ALL ON FUNCTION dispatch.return_handover_read(uuid,uuid,bigint,text,uuid,text,jsonb) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.return_handover_read(uuid,uuid,bigint,text,uuid,text,jsonb) TO "${runtimeRole}";
DO $catalog$ DECLARE definition text; restore_role name:=current_user; role_name name; BEGIN
 SELECT pg_get_userbyid(relowner) INTO STRICT role_name FROM pg_class WHERE oid='dispatch.workforce_assignment_receipt'::regclass;
 SELECT pg_get_constraintdef(oid) INTO STRICT definition FROM pg_constraint WHERE conrelid='dispatch.workforce_assignment_receipt'::regclass AND conname='workforce_assignment_receipt_permission_check' AND convalidated;
 IF md5(definition)<>'b73f4072a7937231208d256ac20bf76f' THEN RAISE EXCEPTION 'RETURN_PERMISSION_BASELINE_REQUIRED' USING ERRCODE='23514'; END IF;
 EXECUTE format('SET LOCAL ROLE %I',role_name);
 ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;
 ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK ((permission = ANY (ARRAY['SITE_READ'::text, 'STATION_INTAKE'::text, 'STATION_INVENTORY_READ'::text, 'STATION_SORT_WRITE'::text, 'STATION_MANIFEST_READ'::text, 'STATION_MANIFEST_WRITE'::text, 'STATION_MANIFEST_SEAL'::text, 'TRANSFER_READ'::text, 'TRANSFER_PREPARE'::text, 'LINEHAUL_TRIP_READ'::text, 'TRANSFER_HANDOVER'::text, 'LINEHAUL_HANDOVER'::text, 'LINEHAUL_TRANSPORT'::text, 'RECEIVING_READ'::text, 'RECEIVING_CONFIRM'::text, 'DELIVERY_ELIGIBILITY_READ'::text, 'DELIVERY_ASSIGNMENT_READ'::text, 'DELIVERY_ASSIGNMENT_WRITE'::text, 'DELIVERY_RELEASE'::text, 'DELIVERY_LOAD_CONFIRM'::text, 'DELIVERY_CONFIRM'::text, 'LINEHAUL_INCIDENT_REPORT'::text, 'TRANSFER_INCIDENT_READ'::text, 'TRANSFER_INCIDENT_HANDLE'::text, 'TRANSFER_REROUTE'::text, 'PICKUP_RECEIVING_READ'::text, 'PICKUP_RECEIVING_CONFIRM'::text, 'PICKUP_ASSIGNMENT_READ'::text, 'PICKUP_ASSIGNMENT_WRITE'::text, 'PICKUP_TASK_READ'::text, 'PICKUP_CONFIRM'::text, 'PICKUP_TEAM_READ'::text, 'COD_COLLECTION_READ'::text, 'COD_COLLECTION_CONFIRM'::text, 'COD_REMITTANCE_READ'::text, 'COD_REMITTANCE_SUBMIT'::text, 'COD_CASHIER_READ'::text, 'COD_CASHIER_COUNT'::text, 'COD_CASHIER_CLOSE'::text, 'COD_CASHIER_ASSIGN'::text, 'DELIVERY_FAILURE_CONFIRM'::text, 'DELIVERY_HANDBACK_CONFIRM'::text, 'STATION_HANDBACK_READ'::text, 'STATION_HANDBACK_CONFIRM', 'RETURN_HANDOVER_CONFIRM'::text])));
 EXECUTE format('SET LOCAL ROLE %I',restore_role);
 END $catalog$;
DO $catalog$ DECLARE restore_role name:=current_user; role_name name; original text; amended text; metadata text; fn regprocedure:='dispatch.guard_operational_site_assignment()'::regprocedure; needle text:=$needle$'STATION_HANDBACK_CONFIRM')$needle$; BEGIN
 SELECT pg_get_userbyid(proowner),pg_get_functiondef(oid),jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text INTO STRICT role_name,original,metadata FROM pg_proc WHERE oid=fn AND md5(replace(prosrc,E'\r',''))='e813de7c37cfcc945bae8d7b281119c8' AND proconfig=ARRAY['search_path=pg_catalog'];
 IF (length(original)-length(replace(original,needle,'')))/length(needle)<>3 OR position('RETURN_HANDOVER_CONFIRM' IN original)>0 THEN RAISE EXCEPTION 'RETURN_PERMISSION_FUNCTION_REQUIRED' USING ERRCODE='23514'; END IF;
 amended:=replace(original,needle,$new$'STATION_HANDBACK_CONFIRM','RETURN_HANDOVER_CONFIRM')$new$);
 IF has_schema_privilege(role_name,'dispatch','CREATE') THEN RAISE EXCEPTION 'RETURN_SCHEMA_CREATE_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
 EXECUTE format('GRANT CREATE ON SCHEMA dispatch TO %I',role_name);
 EXECUTE format('SET LOCAL ROLE %I',role_name); EXECUTE amended;
 EXECUTE format('SET LOCAL ROLE %I',restore_role);
 EXECUTE format('REVOKE CREATE ON SCHEMA dispatch FROM %I',role_name);
 IF metadata IS DISTINCT FROM(SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text FROM pg_proc WHERE oid=fn) THEN RAISE EXCEPTION 'RETURN_PERMISSION_METADATA_CHANGED' USING ERRCODE='42501'; END IF;
 END $catalog$;
DO $catalog$ DECLARE restore_role name:=current_user; role_name name; original text; amended text; metadata text; fn regprocedure:='identity.prepare_workforce_site_change(uuid,uuid,bigint,uuid,text,uuid,jsonb)'::regprocedure; needle text:=$needle$'STATION_HANDBACK_CONFIRM')$needle$; BEGIN
 SELECT pg_get_userbyid(proowner),pg_get_functiondef(oid),jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text INTO STRICT role_name,original,metadata FROM pg_proc WHERE oid=fn AND md5(replace(prosrc,E'\r',''))='9f209328db79857f36a402697869253c' AND proconfig=ARRAY['search_path=pg_catalog'];
 IF (length(original)-length(replace(original,needle,'')))/length(needle)<>4 OR position('RETURN_HANDOVER_CONFIRM' IN original)>0 THEN RAISE EXCEPTION 'RETURN_PERMISSION_FUNCTION_REQUIRED' USING ERRCODE='23514'; END IF;
 amended:=replace(original,needle,$new$'STATION_HANDBACK_CONFIRM','RETURN_HANDOVER_CONFIRM')$new$);
 IF has_schema_privilege(role_name,'identity','CREATE') THEN RAISE EXCEPTION 'RETURN_SCHEMA_CREATE_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
 EXECUTE format('GRANT CREATE ON SCHEMA identity TO %I',role_name);
 EXECUTE format('SET LOCAL ROLE %I',role_name); EXECUTE amended;
 EXECUTE format('SET LOCAL ROLE %I',restore_role);
 EXECUTE format('REVOKE CREATE ON SCHEMA identity FROM %I',role_name);
 IF metadata IS DISTINCT FROM(SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text FROM pg_proc WHERE oid=fn) THEN RAISE EXCEPTION 'RETURN_PERMISSION_METADATA_CHANGED' USING ERRCODE='42501'; END IF;
 END $catalog$;
DO $catalog$ DECLARE restore_role name:=current_user; role_name name; original text; amended text; metadata text; fn regprocedure:='dispatch.grant_workforce_site(uuid,uuid,uuid,uuid,uuid,uuid,text,timestamp with time zone,timestamp with time zone)'::regprocedure; needle text:=$needle$'STATION_HANDBACK_CONFIRM')$needle$; BEGIN
 SELECT pg_get_userbyid(proowner),pg_get_functiondef(oid),jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text INTO STRICT role_name,original,metadata FROM pg_proc WHERE oid=fn AND md5(replace(prosrc,E'\r',''))='87ee196a35c86681b05a6df21d2408c7' AND proconfig=ARRAY['search_path=pg_catalog'];
 IF (length(original)-length(replace(original,needle,'')))/length(needle)<>2 OR position('RETURN_HANDOVER_CONFIRM' IN original)>0 THEN RAISE EXCEPTION 'RETURN_PERMISSION_FUNCTION_REQUIRED' USING ERRCODE='23514'; END IF;
 amended:=replace(original,needle,$new$'STATION_HANDBACK_CONFIRM','RETURN_HANDOVER_CONFIRM')$new$);
 IF has_schema_privilege(role_name,'dispatch','CREATE') THEN RAISE EXCEPTION 'RETURN_SCHEMA_CREATE_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
 EXECUTE format('GRANT CREATE ON SCHEMA dispatch TO %I',role_name);
 EXECUTE format('SET LOCAL ROLE %I',role_name); EXECUTE amended;
 EXECUTE format('SET LOCAL ROLE %I',restore_role);
 EXECUTE format('REVOKE CREATE ON SCHEMA dispatch FROM %I',role_name);
 IF metadata IS DISTINCT FROM(SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text FROM pg_proc WHERE oid=fn) THEN RAISE EXCEPTION 'RETURN_PERMISSION_METADATA_CHANGED' USING ERRCODE='42501'; END IF;
 END $catalog$;


CREATE FUNCTION dispatch.return_handover_command(
 p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_key uuid,p_operation text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $command$
DECLARE
 lookup_mode text; original jsonb; current_proof jsonb; selected jsonb;
 confirmation dispatch.return_recipient_confirmation; receipt dispatch.return_handover_receipt;
 approved orders.shipment_action_revision; shipment orders.pilot_shipment;
 held dispatch.pilot_custody; mandate merchant.return_recipient_mandate;
 parcel uuid; parcels uuid[]; movement uuid; stamp timestamptz; digest bytea; set_digest bytea;
BEGIN
 IF p_operation IS NULL OR p_operation NOT IN('RECIPIENT_CONFIRM','STATION_HANDOVER_COMPLETE')
  OR p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000'::uuid
 THEN RAISE EXCEPTION 'RETURN_COMMAND_REQUIRED' USING ERRCODE='22023'; END IF;
 lookup_mode:=CASE p_operation WHEN 'RECIPIENT_CONFIRM' THEN 'RECIPIENT_CONFIRMATION_RECEIPT' ELSE 'HANDOVER_RECEIPT' END;
 PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.return_handover/v1:'||p_actor::text||':'||p_key::text,0));
 original:=dispatch.return_handover_read(p_actor,p_session,p_auth,p_environment,p_site,lookup_mode,
  jsonb_build_object('originalKey',p_key,'command',p_input));
 IF original IS NOT NULL THEN RETURN original; END IF;
 selected:=p_input-'sourceDigest'-'acknowledged'-'confirmationId';
 current_proof:=dispatch.return_handover_read(p_actor,p_session,p_auth,p_environment,p_site,'CURRENT_RETURN',selected);
 IF p_input->>'sourceDigest' IS DISTINCT FROM current_proof->>'sourceDigest'
 THEN RAISE EXCEPTION 'RETURN_SOURCE_CHANGED' USING ERRCODE='23514'; END IF;
 SELECT array_agg(v::uuid ORDER BY v::uuid) INTO parcels FROM jsonb_array_elements_text(selected->'parcelIds') v;
 SELECT * INTO STRICT approved FROM orders.shipment_action_revision a
  WHERE a.action_id=(selected->>'returnId')::uuid AND a.revision=2;
 SELECT * INTO STRICT shipment FROM orders.pilot_shipment s WHERE s.id=approved.shipment_id;
 digest:=sha256(convert_to(jsonb_build_array(p_operation,p_actor,p_site,p_input)::text,'UTF8'));
 set_digest:=sha256(convert_to(to_jsonb(parcels)::text,'UTF8'));
 stamp:=clock_timestamp();
 IF p_operation='RECIPIENT_CONFIRM' THEN
  IF current_proof->'canConfirmRecipient' IS DISTINCT FROM 'true'::jsonb
  THEN RAISE EXCEPTION 'RETURN_RECIPIENT_REQUIRED' USING ERRCODE='42501'; END IF;
  SELECT * INTO STRICT mandate FROM merchant.return_recipient_mandate m
   WHERE m.action_id=approved.action_id AND m.action_revision=2 AND m.account_id=p_actor
    AND m.decision_ref=approved.revision_id AND m.shipment_id=shipment.id AND m.issued_event IS NULL
    AND m.valid_from<=stamp AND m.valid_until>stamp
    AND NOT EXISTS(SELECT FROM merchant.return_recipient_mandate r WHERE r.issued_event=m.event_id);
  INSERT INTO dispatch.return_recipient_confirmation(action_id,action_revision,decision_ref,shipment_id,
   site_id,site_version,recipient_id,session_id,security_version,organization_id,facility_id,membership_id,
   mandate_event_id,parcel_ids,parcel_set_digest,original_key,content_digest,confirmed_at)
  VALUES(approved.action_id,2,approved.revision_id,shipment.id,p_site,(selected->>'stationVersion')::bigint,
   p_actor,p_session,p_auth,shipment.organization_id,shipment.facility_id,mandate.membership_id,mandate.event_id,
   parcels,set_digest,p_key,digest,stamp) RETURNING * INTO confirmation;
 ELSE
  IF current_proof->'canCompleteHandover' IS DISTINCT FROM 'true'::jsonb
   OR p_input->>'confirmationId' IS DISTINCT FROM current_proof->>'confirmationId'
  THEN RAISE EXCEPTION 'RETURN_CONFIRMATION_REQUIRED' USING ERRCODE='23514'; END IF;
  SELECT * INTO confirmation FROM dispatch.return_recipient_confirmation c
   WHERE c.id=(p_input->>'confirmationId')::uuid AND c.xmin<>pg_current_xact_id()::xid;
  IF NOT FOUND OR p_actor IN(confirmation.recipient_id,approved.actor_id)
  THEN RAISE EXCEPTION 'RETURN_TWO_PARTY_REQUIRED' USING ERRCODE='42501'; END IF;
  movement:=gen_random_uuid();
  INSERT INTO dispatch.return_handover_receipt(confirmation_id,action_id,action_revision,shipment_id,
   site_id,site_version,clerk_id,session_id,security_version,parcel_set_digest,movement_id,original_key,content_digest,confirmed_at)
  VALUES(confirmation.id,approved.action_id,2,shipment.id,p_site,(selected->>'stationVersion')::bigint,
   p_actor,p_session,p_auth,set_digest,movement,p_key,digest,stamp) RETURNING * INTO receipt;
  INSERT INTO dispatch.custody_movement(id,origin_site_id,environment,occurred_at,movement_kind,return_handover_receipt_id)
   VALUES(movement,p_site,'TEST',stamp,'RETURN_TO_SENDER',receipt.id);
  FOREACH parcel IN ARRAY parcels LOOP
   SELECT * INTO STRICT held FROM dispatch.pilot_custody c WHERE c.parcel_id=parcel AND c.shipment_id=shipment.id FOR UPDATE;
   INSERT INTO dispatch.custody_movement_item(movement_id,parcel_id,shipment_id,previous_version,current_version)
    VALUES(movement,parcel,shipment.id,held.custody_version,held.custody_version+1);
   INSERT INTO dispatch.return_handover_item(receipt_id,shipment_id,parcel_id,previous_version,current_version,previous_movement_id,movement_id)
    VALUES(receipt.id,shipment.id,parcel,held.custody_version,held.custody_version+1,held.current_movement_id,movement);
   UPDATE dispatch.pilot_custody c SET current_holder_kind='RECIPIENT',current_recipient_id=confirmation.recipient_id,
    current_site_code=NULL,current_courier_id=NULL,custody_version=held.custody_version+1,current_movement_id=movement
    WHERE c.parcel_id=parcel AND c.shipment_id=shipment.id AND c.custody_version=held.custody_version
     AND c.current_movement_id=held.current_movement_id;
   IF NOT FOUND THEN RAISE EXCEPTION 'RETURN_CUSTODY_CHANGED' USING ERRCODE='23514'; END IF;
  END LOOP;
 END IF;
 RETURN dispatch.return_handover_read(p_actor,p_session,p_auth,p_environment,p_site,lookup_mode,
  jsonb_build_object('originalKey',p_key,'command',p_input));
END $command$;
REVOKE ALL ON FUNCTION dispatch.return_handover_command(uuid,uuid,bigint,text,uuid,uuid,text,jsonb) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.return_handover_command(uuid,uuid,bigint,text,uuid,uuid,text,jsonb) TO "${runtimeRole}";

-- Keep every existing custody branch byte-for-byte and add only the typed terminal Return.
DO $holder$
DECLARE original text; metadata text; branch text; fn regprocedure:='dispatch.guard_linehaul_current_holder()'::regprocedure;
BEGIN
 SELECT pg_get_functiondef(oid),jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text INTO STRICT original,metadata
  FROM pg_proc WHERE oid=fn AND proowner=current_user::regrole AND prosecdef
   AND proconfig=ARRAY['search_path=pg_catalog'] AND md5(replace(prosrc,E'\r',''))='b52f062a857e7ed7314c4480fad90771';
 IF position('RETURN_TO_SENDER' IN original)>0 OR cardinality(string_to_array(original,E'BEGIN\n'))<>2
 THEN RAISE EXCEPTION 'RETURN_HOLDER_BASELINE_REQUIRED' USING ERRCODE='23514'; END IF;
 branch:=$branch$
 IF TG_OP='INSERT' AND NEW.current_recipient_id IS NOT NULL
 THEN RAISE EXCEPTION 'RETURN_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
 IF TG_OP='UPDATE' AND OLD.current_holder_kind='RECIPIENT'
 THEN RAISE EXCEPTION 'RETURN_TERMINAL_HOLDER_IMMUTABLE' USING ERRCODE='23514'; END IF;
 IF TG_OP='UPDATE' AND NEW.current_holder_kind='RECIPIENT' THEN
  IF (NEW.acceptance_id,NEW.parcel_id,NEW.scan_id,NEW.shipment_id,NEW.station_code,NEW.actor_id,NEW.occurred_at,
      NEW.pickup_proof_id,NEW.pickup_scan_id)
   IS DISTINCT FROM (OLD.acceptance_id,OLD.parcel_id,OLD.scan_id,OLD.shipment_id,OLD.station_code,OLD.actor_id,OLD.occurred_at,
      OLD.pickup_proof_id,OLD.pickup_scan_id)
   OR OLD.current_holder_kind IS DISTINCT FROM 'SITE' OR OLD.current_recipient_id IS NOT NULL
   OR NEW.current_site_code IS NOT NULL OR NEW.current_courier_id IS NOT NULL OR NEW.current_recipient_id IS NULL
   OR NEW.custody_version IS DISTINCT FROM OLD.custody_version+1
   OR NOT EXISTS(SELECT FROM dispatch.return_handover_receipt r
    JOIN dispatch.return_recipient_confirmation c ON c.id=r.confirmation_id AND c.recipient_id=NEW.current_recipient_id
    JOIN dispatch.carrier_site s ON s.id=r.site_id AND s.code=OLD.current_site_code
    JOIN dispatch.return_handover_item i ON i.receipt_id=r.id AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id
    JOIN dispatch.custody_movement m ON m.id=r.movement_id AND m.return_handover_receipt_id=r.id
     AND m.movement_kind='RETURN_TO_SENDER' AND m.origin_site_id=r.site_id AND m.occurred_at=r.confirmed_at
    JOIN dispatch.custody_movement_item b ON b.movement_id=m.id AND b.parcel_id=i.parcel_id AND b.shipment_id=i.shipment_id
    WHERE r.movement_id=NEW.current_movement_id AND i.movement_id=r.movement_id
     AND i.previous_movement_id=OLD.current_movement_id AND i.previous_version=OLD.custody_version
     AND i.current_version=NEW.custody_version AND b.previous_version=i.previous_version AND b.current_version=i.current_version
     AND c.xmin<>pg_current_xact_id()::xid AND r.xmin=pg_current_xact_id()::xid
     AND m.xmin=pg_current_xact_id()::xid AND i.xmin=pg_current_xact_id()::xid AND b.xmin=pg_current_xact_id()::xid)
  THEN RAISE EXCEPTION 'RETURN_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
  RETURN NEW;
 END IF;
$branch$;
 EXECUTE replace(original,E'BEGIN\n',E'BEGIN\n'||branch);
 IF metadata IS DISTINCT FROM(SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text FROM pg_proc WHERE oid=fn)
 THEN RAISE EXCEPTION 'RETURN_HOLDER_METADATA_CHANGED' USING ERRCODE='42501'; END IF;
END $holder$;
DO $movement$
DECLARE original text; metadata text; anchor text; branch text;
 fn regprocedure:='dispatch.check_linehaul_handover_rows()'::regprocedure;
BEGIN
 SELECT pg_get_functiondef(oid),jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text INTO STRICT original,metadata
  FROM pg_proc WHERE oid=fn AND proowner=current_user::regrole AND prosecdef
   AND proconfig=ARRAY['search_path=pg_catalog'] AND md5(replace(prosrc,E'\r',''))='d8be5c93044f94dfe21b8f1f2201237c';
 anchor:=$anchor$  IF EXISTS(SELECT FROM dispatch.custody_movement m WHERE m.id=movement AND m.movement_kind='STATION_HANDBACK') THEN$anchor$;
 IF cardinality(string_to_array(original,anchor))<>2 OR position('RETURN_TO_SENDER' IN original)>0
 THEN RAISE EXCEPTION 'RETURN_MOVEMENT_BASELINE_REQUIRED' USING ERRCODE='23514'; END IF;
 branch:=$branch$  IF EXISTS(SELECT FROM dispatch.custody_movement m WHERE m.id=movement AND m.movement_kind='RETURN_TO_SENDER') THEN
   IF NOT EXISTS(SELECT FROM dispatch.return_handover_receipt r
    JOIN dispatch.custody_movement m ON m.id=r.movement_id AND m.return_handover_receipt_id=r.id
      AND m.occurred_at=r.confirmed_at AND m.environment='TEST'
    WHERE r.movement_id=movement AND r.xmin=pg_current_xact_id()::xid AND m.xmin=pg_current_xact_id()::xid)
   THEN RAISE EXCEPTION 'RETURN_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
   RETURN NULL;
  END IF;
$branch$;
 EXECUTE replace(original,anchor,branch||anchor);
 IF metadata IS DISTINCT FROM(SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text FROM pg_proc WHERE oid=fn)
 THEN RAISE EXCEPTION 'RETURN_MOVEMENT_METADATA_CHANGED' USING ERRCODE='42501'; END IF;
END $movement$;


-- PG18 runs deferred AFTER triggers as the role that queued them. Retain INVOKER
-- and deny Runtime/PUBLIC EXECUTE; only the two closed wrappers queue these rows.
CREATE FUNCTION dispatch.check_return_handover_completion() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $complete$
DECLARE
 confirmation dispatch.return_recipient_confirmation; receipt dispatch.return_handover_receipt;
 approved orders.shipment_action_revision; selected jsonb; proof jsonb; digest bytea; expected_digest bytea;
 tx xid:=pg_current_xact_id()::xid;
BEGIN
 IF TG_OP<>'INSERT' OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
 THEN RAISE EXCEPTION 'RETURN_APPEND_ONLY_REQUIRED' USING ERRCODE='23514'; END IF;
 IF TG_TABLE_NAME='return_recipient_confirmation' THEN
  SELECT * INTO STRICT confirmation FROM dispatch.return_recipient_confirmation c WHERE c.id=NEW.id AND c.xmin=tx;
 ELSIF TG_TABLE_NAME='return_handover_receipt' THEN
  SELECT * INTO STRICT receipt FROM dispatch.return_handover_receipt r WHERE r.id=NEW.id AND r.xmin=tx;
  SELECT * INTO STRICT confirmation FROM dispatch.return_recipient_confirmation c WHERE c.id=receipt.confirmation_id AND c.xmin<>tx;
 ELSIF TG_TABLE_NAME='return_handover_item' THEN
  SELECT * INTO STRICT receipt FROM dispatch.return_handover_receipt r WHERE r.id=NEW.receipt_id AND r.xmin=tx;
  SELECT * INTO STRICT confirmation FROM dispatch.return_recipient_confirmation c WHERE c.id=receipt.confirmation_id AND c.xmin<>tx;
 ELSE RAISE EXCEPTION 'RETURN_TRIGGER_REQUIRED' USING ERRCODE='23514'; END IF;
 SELECT * INTO STRICT approved FROM orders.shipment_action_revision a
  WHERE a.action_id=confirmation.action_id AND a.revision=confirmation.action_revision;
 selected:=jsonb_build_object('returnId',confirmation.action_id,'returnVersion',confirmation.action_revision,
  'shipmentId',confirmation.shipment_id,'stationVersion',confirmation.site_version,'parcelIds',to_jsonb(confirmation.parcel_ids));
 IF receipt.id IS NULL THEN
  proof:=dispatch.return_handover_read(confirmation.recipient_id,confirmation.session_id,confirmation.security_version,
   'TEST',confirmation.site_id,'CURRENT_RETURN',selected);
 ELSE
  proof:=dispatch.return_handover_read(receipt.clerk_id,receipt.session_id,receipt.security_version,
   'TEST',receipt.site_id,'CURRENT_RETURN',selected);
 END IF;
 expected_digest:=sha256(convert_to(to_jsonb(confirmation.parcel_ids)::text,'UTF8'));
 digest:=sha256(convert_to(jsonb_build_array('RECIPIENT_CONFIRM',confirmation.recipient_id,confirmation.site_id,
  selected||jsonb_build_object('sourceDigest',proof->>'sourceDigest','acknowledged',true))::text,'UTF8'));
 IF proof->>'confirmationId' IS DISTINCT FROM confirmation.id::text
  OR confirmation.decision_ref IS DISTINCT FROM approved.revision_id
  OR confirmation.parcel_set_digest IS DISTINCT FROM expected_digest OR confirmation.content_digest IS DISTINCT FROM digest
  OR confirmation.confirmed_at<transaction_timestamp() AND confirmation.xmin=tx
  OR confirmation.confirmed_at>clock_timestamp()
  OR NOT EXISTS(SELECT FROM merchant.return_recipient_mandate m
    WHERE m.event_id=confirmation.mandate_event_id AND m.membership_id=confirmation.membership_id
     AND m.account_id=confirmation.recipient_id AND m.organization_id=confirmation.organization_id
     AND m.facility_id=confirmation.facility_id AND m.decision_ref=confirmation.decision_ref
     AND m.action_id=confirmation.action_id AND m.action_revision=confirmation.action_revision
     AND m.shipment_id=confirmation.shipment_id AND m.issued_event IS NULL)
 THEN RAISE EXCEPTION 'RETURN_CONFIRMATION_BINDING_REQUIRED' USING ERRCODE='23514'; END IF;
 IF receipt.id IS NULL THEN
  IF proof->>'stage' IS DISTINCT FROM 'RECIPIENT_CONFIRMED'
  THEN RAISE EXCEPTION 'RETURN_CONFIRMATION_BINDING_REQUIRED' USING ERRCODE='23514'; END IF;
  RETURN NULL;
 END IF;
 digest:=sha256(convert_to(jsonb_build_array('STATION_HANDOVER_COMPLETE',receipt.clerk_id,receipt.site_id,
  selected||jsonb_build_object('sourceDigest',proof->>'sourceDigest','acknowledged',true,'confirmationId',confirmation.id))::text,'UTF8'));
 IF proof->>'stage' IS DISTINCT FROM 'RETURNED' OR proof->>'handoverReceiptId' IS DISTINCT FROM receipt.id::text
  OR receipt.parcel_set_digest IS DISTINCT FROM expected_digest OR receipt.content_digest IS DISTINCT FROM digest
  OR receipt.clerk_id IN(confirmation.recipient_id,approved.actor_id)
  OR receipt.confirmed_at<confirmation.confirmed_at OR receipt.confirmed_at<transaction_timestamp()
  OR receipt.confirmed_at>clock_timestamp()
  OR (SELECT array_agg(i.parcel_id ORDER BY i.parcel_id) FROM dispatch.return_handover_item i WHERE i.receipt_id=receipt.id)
       IS DISTINCT FROM confirmation.parcel_ids
  OR NOT EXISTS(SELECT FROM dispatch.custody_movement m
    WHERE m.id=receipt.movement_id AND m.return_handover_receipt_id=receipt.id AND m.movement_kind='RETURN_TO_SENDER'
     AND m.origin_site_id=receipt.site_id AND m.environment='TEST' AND m.occurred_at=receipt.confirmed_at AND m.xmin=tx)
  OR (SELECT array_agg(i.parcel_id ORDER BY i.parcel_id) FROM dispatch.custody_movement_item i WHERE i.movement_id=receipt.movement_id)
       IS DISTINCT FROM confirmation.parcel_ids
  OR EXISTS(SELECT FROM dispatch.return_handover_item i
    LEFT JOIN dispatch.custody_movement_item b ON b.movement_id=i.movement_id AND b.parcel_id=i.parcel_id
    LEFT JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=i.shipment_id
    WHERE i.receipt_id=receipt.id AND (i.xmin<>tx OR b.xmin IS DISTINCT FROM tx OR c.xmin IS DISTINCT FROM tx
      OR b.shipment_id IS DISTINCT FROM receipt.shipment_id OR i.shipment_id IS DISTINCT FROM receipt.shipment_id
      OR b.previous_version IS DISTINCT FROM i.previous_version OR b.current_version IS DISTINCT FROM i.current_version
      OR c.custody_version IS DISTINCT FROM i.current_version OR c.current_movement_id IS DISTINCT FROM receipt.movement_id
      OR c.current_holder_kind IS DISTINCT FROM 'RECIPIENT' OR c.current_recipient_id IS DISTINCT FROM confirmation.recipient_id))
 THEN RAISE EXCEPTION 'RETURN_COMPLETENESS_REQUIRED' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $complete$;
REVOKE ALL ON FUNCTION dispatch.check_return_handover_completion() FROM PUBLIC,"${runtimeRole}";
CREATE CONSTRAINT TRIGGER return_recipient_confirmation_complete AFTER INSERT ON dispatch.return_recipient_confirmation
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_return_handover_completion();
CREATE CONSTRAINT TRIGGER return_handover_receipt_complete AFTER INSERT ON dispatch.return_handover_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_return_handover_completion();
CREATE CONSTRAINT TRIGGER return_handover_item_complete AFTER INSERT ON dispatch.return_handover_item
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_return_handover_completion();


-- Keep the existing Orders predicate/ABI and add its current identity, Merchant
-- and V38 writer locks. The owning workflow must still establish cohort coverage.
DO $current_source$
DECLARE original text; amended text; metadata text;
 fn regprocedure:='orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)'::regprocedure;
 anchor text:=$anchor$    PERFORM pg_advisory_xact_lock(hashtextextended('orders.shipment_action/v1:'||p_action::text,0));$anchor$;
BEGIN
 SELECT pg_get_functiondef(oid),jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text INTO STRICT original,metadata
  FROM pg_proc WHERE oid=fn AND proowner=current_user::regrole AND NOT prosecdef
   AND proconfig=ARRAY['search_path=pg_catalog'] AND md5(replace(prosrc,E'\r',''))='bf27a035f7c68b0d690ac3cba3d7d6da';
 IF cardinality(string_to_array(original,anchor))<>2
 THEN RAISE EXCEPTION 'RETURN_CURRENT_SOURCE_BASELINE_REQUIRED' USING ERRCODE='23514'; END IF;
 amended:=replace(original,anchor,$locks$    PERFORM pg_advisory_xact_lock(5279420865908921433);
    PERFORM pg_advisory_xact_lock(730023,1);
    PERFORM pg_advisory_xact_lock(730022,1);
    PERFORM pg_advisory_xact_lock(730035,1);
$locks$||anchor);
 anchor:=$anchor$    IF NOT FOUND THEN RETURN FALSE; END IF;$anchor$;
 IF cardinality(string_to_array(amended,anchor))<>3
 THEN RAISE EXCEPTION 'RETURN_CURRENT_SOURCE_BASELINE_REQUIRED' USING ERRCODE='23514'; END IF;
 -- The first match follows the immutable approval. Keep the parent lookup unchanged.
 amended:=overlay(amended placing anchor||$scope$
    IF EXISTS(SELECT FROM orders.organization_claim_intake c JOIN orders.pilot_shipment s ON s.id=c.shipment_id
        WHERE c.shipment_id=p_shipment AND c.organization_id=s.organization_id)
       OR NOT EXISTS(SELECT FROM orders.pilot_shipment s
        JOIN merchant.organization o ON o.id=s.organization_id AND o.state='ACTIVE' AND o.environment='TEST'
        JOIN merchant.facility f ON f.organization_id=o.id AND f.id=s.facility_id AND f.state='ACTIVE'
        JOIN merchant.membership initial_owner ON initial_owner.id=o.initial_owner_membership_id
         AND initial_owner.organization_id=o.id AND initial_owner.state='ACTIVE'
        JOIN identity.user_account owner_account ON owner_account.id=initial_owner.account_id
         AND owner_account.status='ACTIVE' AND owner_account.email_verified
        JOIN identity.customer_identifier owner_customer ON owner_customer.account_id=owner_account.id
         AND owner_customer.status='ACTIVE' AND owner_customer.exact_email=owner_account.email COLLATE "C"
        JOIN merchant.membership requester ON requester.organization_id=o.id AND requester.account_id=a.requester_id AND requester.state='ACTIVE'
        JOIN merchant.member_grant g ON g.membership_id=requester.id AND g.organization_id=o.id
         AND g.permission='shipment.actions.manage'
         AND (g.scope='ORGANIZATION' OR (g.scope='FACILITY' AND g.facility_id=s.facility_id))
        JOIN identity.user_account requester_account ON requester_account.id=requester.account_id
         AND requester_account.status='ACTIVE' AND requester_account.email_verified
        JOIN identity.customer_identifier requester_customer ON requester_customer.account_id=requester_account.id
         AND requester_customer.status='ACTIVE' AND requester_customer.exact_email=requester_account.email COLLATE "C"
        WHERE s.id=p_shipment AND merchant.application_origin_admitted(o.id))
    THEN RETURN FALSE; END IF;
$scope$ from position(anchor IN amended) for length(anchor));
 EXECUTE amended;
 IF metadata IS DISTINCT FROM(SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text FROM pg_proc WHERE oid=fn)
 THEN RAISE EXCEPTION 'RETURN_CURRENT_SOURCE_METADATA_CHANGED' USING ERRCODE='42501'; END IF;
END $current_source$;

-- Follow each canonical handback to its outbound movement and genuine receiving
-- successor. A departed Trip can never reuse the old SITE projection as authority.
CREATE OR REPLACE FUNCTION dispatch.return_handover_pair_matches(t dispatch.linehaul_trip,plan jsonb,driver uuid)
RETURNS boolean LANGUAGE sql SECURITY INVOKER SET search_path=pg_catalog
BEGIN ATOMIC
 SELECT count(DISTINCT i.parcel_id)=2
 FROM jsonb_array_elements(plan->'expected') e
 JOIN dispatch.station_handback_receipt h ON h.id=(e->>'receiptId')::uuid
  AND h.site_id=t.origin_site_id AND h.shipment_id=(plan->>'shipmentId')::uuid
 JOIN dispatch.station_handback_item i ON i.receipt_id=h.id AND i.parcel_id=(e->>'parcelId')::uuid
  AND i.request_id=(e->>'designationId')::uuid
 JOIN dispatch.custody_movement_item previous ON previous.movement_id=h.movement_id AND previous.parcel_id=i.parcel_id
  AND previous.shipment_id=h.shipment_id AND previous.current_version=i.current_version AND previous.previous_version=i.previous_version
 JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=h.shipment_id
 JOIN dispatch.carrier_site origin ON origin.id=h.site_id
 LEFT JOIN dispatch.custody_movement outbound ON outbound.trip_id=t.id AND outbound.movement_kind='OUTBOUND_HANDOVER'
  AND outbound.trip_version=2 AND outbound.assignment_id=t.assignment_id AND outbound.driver_id=driver AND outbound.environment='TEST'
 LEFT JOIN dispatch.custody_movement_item outbound_item ON outbound_item.movement_id=outbound.id AND outbound_item.parcel_id=i.parcel_id
  AND outbound_item.shipment_id=h.shipment_id AND outbound_item.previous_version=i.current_version AND outbound_item.current_version=i.current_version+1
 WHERE (t.state='ASSIGNED' AND c.current_holder_kind='SITE' AND c.current_site_code=origin.code
   AND c.current_courier_id IS NULL AND c.current_recipient_id IS NULL AND c.current_movement_id=h.movement_id AND c.custody_version=i.current_version)
 OR (t.state IN('HANDOVER_CONFIRMED','IN_TRANSIT','ARRIVED','RECEIVING') AND outbound_item.parcel_id IS NOT NULL
   AND c.current_holder_kind='COURIER' AND c.current_courier_id=driver AND c.current_site_code IS NULL
   AND c.current_recipient_id IS NULL AND c.current_movement_id=outbound.id AND c.custody_version=outbound_item.current_version)
 OR (t.state IN('RECEIVING','RECEIVED') AND outbound_item.parcel_id IS NOT NULL AND c.current_holder_kind='SITE'
   AND c.current_courier_id IS NULL AND c.current_recipient_id IS NULL AND c.custody_version=i.current_version+2 AND EXISTS(
    SELECT FROM dispatch.linehaul_receiving_receipt r
    JOIN dispatch.linehaul_receiving_item ri ON ri.receipt_id=r.id AND ri.parcel_id=i.parcel_id AND ri.shipment_id=h.shipment_id
    JOIN dispatch.custody_movement received ON received.id=r.movement_id AND received.receiving_receipt_id=r.id
     AND received.movement_kind='DESTINATION_RECEIVING' AND received.trip_id=t.id AND received.assignment_id=t.assignment_id
     AND received.driver_id=driver AND received.environment='TEST' AND received.trip_version=r.trip_version
    JOIN dispatch.custody_movement_item received_item ON received_item.movement_id=received.id AND received_item.parcel_id=i.parcel_id
     AND received_item.shipment_id=h.shipment_id AND received_item.previous_version=outbound_item.current_version
     AND received_item.current_version=c.custody_version
    JOIN dispatch.linehaul_transport_event arrival ON arrival.id=r.arrival_id AND arrival.trip_id=t.id
     AND arrival.kind='ARRIVE' AND arrival.handover_id=outbound.id
    JOIN dispatch.carrier_site destination ON destination.id=r.site_id AND destination.code=c.current_site_code
    WHERE r.trip_id=t.id AND r.site_id=t.destination_site_id AND r.assignment_id=t.assignment_id
     AND r.environment='TEST' AND r.trip_version<=t.version AND c.current_movement_id=r.movement_id
     AND ri.previous_version=received_item.previous_version AND ri.current_version=received_item.current_version));
END;
REVOKE ALL ON FUNCTION dispatch.return_handover_pair_matches(dispatch.linehaul_trip,jsonb,uuid) FROM PUBLIC,"${runtimeRole}";

DO $lifecycle$
DECLARE original text; amended text; metadata text; anchor text;
 fn regprocedure:='dispatch.require_return_handover(dispatch.linehaul_trip,text)'::regprocedure;
BEGIN
 SELECT pg_get_functiondef(oid),jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text INTO STRICT original,metadata
  FROM pg_proc WHERE oid=fn AND proowner=current_user::regrole AND NOT prosecdef AND proconfig=ARRAY['search_path=pg_catalog'];
 anchor:=$anchor$       OR NOT ((t.state='ASSIGNED' AND t.version=1) OR (t.state='HANDOVER_CONFIRMED' AND t.version=2))$anchor$;
 IF cardinality(string_to_array(original,anchor))<>2
 THEN RAISE EXCEPTION 'RETURN_LIFECYCLE_BASELINE_REQUIRED' USING ERRCODE='23514'; END IF;
 amended:=replace(original,anchor,$states$       OR NOT ((t.state='ASSIGNED' AND t.version=1) OR (t.state='HANDOVER_CONFIRMED' AND t.version=2)
            OR (t.state='IN_TRANSIT' AND t.version=3) OR (t.state='ARRIVED' AND t.version=4)
            OR (t.state IN('RECEIVING','RECEIVED') AND t.version>=5))$states$);
 anchor:=$anchor$    -- V95.23 is a planning proof. Neither the immutable request nor a clear
    -- delivery restriction proves current dispute and requester authority.
    -- Until Orders supplies that contract, never issue a T14 handover.
    RAISE EXCEPTION 'RETURN_HANDOVER_SOURCE_UNAVAILABLE' USING ERRCODE='42501';$anchor$;
 IF cardinality(string_to_array(amended,anchor))<>2
 THEN RAISE EXCEPTION 'RETURN_LIFECYCLE_BASELINE_REQUIRED' USING ERRCODE='23514'; END IF;
 amended:=replace(amended,anchor,$verify$    -- Existing routed transport validates assignment, handover, DEPART/ARRIVE,
    -- receiving and revision lineage. The Orders predicate above keeps current
    -- restrictions, requester access and V38 checks under the same writer locks.
    IF t.state<>'ASSIGNED' THEN
        PERFORM dispatch.linehaul_transport_source_versioned(t.id,p_env,true);
    END IF;$verify$);
 EXECUTE amended;
 IF metadata IS DISTINCT FROM(SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text FROM pg_proc WHERE oid=fn)
 THEN RAISE EXCEPTION 'RETURN_LIFECYCLE_METADATA_CHANGED' USING ERRCODE='42501'; END IF;
END $lifecycle$;

-- These existing resolvers also run from the deferred canonical receipt checks.
-- This retains source currentness at commit for DEPART, ARRIVE and Receiving.
DO $bind_lifecycle$
DECLARE fn regprocedure; original text; amended text; metadata text;
BEGIN
 FOREACH fn IN ARRAY ARRAY[
  'dispatch.linehaul_transport_trip_versioned(uuid,uuid,bigint,text,uuid,boolean)'::regprocedure,
  'dispatch.linehaul_receiving_trip_versioned(uuid,uuid,text,boolean)'::regprocedure]
 LOOP
  SELECT pg_get_functiondef(oid),jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text INTO STRICT original,metadata
   FROM pg_proc WHERE oid=fn AND proowner=current_user::regrole AND NOT prosecdef AND proconfig=ARRAY['search_path=pg_catalog']
    AND NOT has_function_privilege('${runtimeRole}',oid,'EXECUTE');
  IF cardinality(string_to_array(original,'RETURN t;'))<>2 OR position('require_return_handover' IN original)>0
  THEN RAISE EXCEPTION 'RETURN_LIFECYCLE_BINDING_REQUIRED' USING ERRCODE='23514'; END IF;
  amended:=replace(original,'RETURN t;','PERFORM dispatch.require_return_handover(t,p_environment); RETURN t;');
  EXECUTE amended;
  IF metadata IS DISTINCT FROM(SELECT jsonb_build_array(proowner,prosecdef,proconfig,proacl)::text FROM pg_proc WHERE oid=fn)
  THEN RAISE EXCEPTION 'RETURN_LIFECYCLE_METADATA_CHANGED' USING ERRCODE='42501'; END IF;
 END LOOP;
END $bind_lifecycle$;
