-- V77 WIP: accepted bb5 SOURCE/TEST + OWNER-ACTUAL-REROUTE-PLANNED-FINAL-20261209.
-- Hoang reserved forward V77 after actual remote migration inventory.
-- Three private tables, seven nullable proof references and four generated legacy bindings.
-- No policy seed, accounts, memberships, private Runtime DML or target activation.
-- This unpublished increment does not yet implement/enable the two closed Runtime entrypoints.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER')
  OR EXISTS(SELECT 1 FROM pg_class c WHERE c.oid IN('dispatch.linehaul_trip'::regclass,
    'dispatch.pilot_custody'::regclass,'dispatch.station_command_receipt'::regclass)
    AND c.relowner<>(SELECT nspowner FROM pg_namespace WHERE nspname='dispatch'))
 THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

CREATE TABLE dispatch.linehaul_reroute_policy (
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 version BIGINT NOT NULL CHECK(version BETWEEN 1 AND 9007199254740991),
 profile TEXT NOT NULL CHECK(profile='NETWORK_REROUTE_LOCAL_V1'),
 max_continuation_links INTEGER NOT NULL CHECK(max_continuation_links=4),
 max_parcels INTEGER NOT NULL CHECK(max_parcels=200),
 expires_at TIMESTAMPTZ NOT NULL CHECK(isfinite(expires_at)),
 configured_at TIMESTAMPTZ NOT NULL CHECK(isfinite(configured_at)),operator NAME NOT NULL,
 PRIMARY KEY(environment,version)
);
CREATE TRIGGER linehaul_reroute_policy_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_reroute_policy
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();

-- An explicitly past expiry is an append-only shutdown, not a new profile.
-- It prevents new approvals and never erases/reverts approved history.
CREATE FUNCTION dispatch.configure_local_reroute_policy(p_environment TEXT,p_expected BIGINT,p_profile TEXT,p_expires TIMESTAMPTZ)
RETURNS JSONB LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE previous dispatch.linehaul_reroute_policy;stamp TIMESTAMPTZ:=clock_timestamp();BEGIN
 IF current_user<>(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch')
  OR coalesce(current_setting('argopost.operator_environment',TRUE),'') NOT IN('LOCAL','TEST')
  OR p_environment IS DISTINCT FROM current_setting('argopost.operator_environment',TRUE)
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_expected IS NULL OR p_expected<0 OR p_expected>=9007199254740991
  OR p_profile IS DISTINCT FROM 'NETWORK_REROUTE_LOCAL_V1' OR p_expires IS NULL OR NOT isfinite(p_expires)
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM pg_advisory_xact_lock(730021,77);
 SELECT * INTO previous FROM dispatch.linehaul_reroute_policy WHERE environment=p_environment ORDER BY version DESC LIMIT 1;
 IF coalesce(previous.version,0)<>p_expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 INSERT INTO dispatch.linehaul_reroute_policy VALUES(p_environment,p_expected+1,p_profile,4,200,p_expires,stamp,current_user);
 RETURN jsonb_build_object('environment',p_environment,'version',p_expected+1,'profile',p_profile,
  'maxContinuationLinks',4,'maxParcels',200,'expiresAt',p_expires);
END $$;
CREATE FUNCTION dispatch.linehaul_reroute_current_policy(p_environment TEXT) RETURNS dispatch.linehaul_reroute_policy
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE p dispatch.linehaul_reroute_policy;BEGIN
 PERFORM pg_advisory_xact_lock(730021,77);
 SELECT * INTO p FROM dispatch.linehaul_reroute_policy WHERE environment=p_environment ORDER BY version DESC LIMIT 1;
 IF p.version IS NULL OR p.expires_at<=clock_timestamp() THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 RETURN p;
END $$;

CREATE TABLE dispatch.linehaul_reroute_revision (
 id UUID PRIMARY KEY CHECK(id<>'00000000-0000-0000-0000-000000000000'),
 trip_id UUID NOT NULL REFERENCES dispatch.linehaul_trip(id),
 trip_version BIGINT NOT NULL CHECK(trip_version BETWEEN 2 AND 9007199254740991),
 route_version BIGINT NOT NULL CHECK(route_version BETWEEN 1 AND 9007199254740991),
 previous_revision_id UUID,basis_report_id UUID NOT NULL REFERENCES dispatch.linehaul_incident_report(id),
 assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL CHECK(assignment_version BETWEEN 1 AND 9007199254740991),
 manifest_id UUID NOT NULL REFERENCES dispatch.station_manifest(id),manifest_version BIGINT NOT NULL CHECK(manifest_version BETWEEN 1 AND 9007199254740991),
 seal_id UUID NOT NULL REFERENCES dispatch.station_manifest_seal(id),
 origin_site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 previous_destination_site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 destination_site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 effective_leg JSONB NOT NULL CHECK(jsonb_typeof(effective_leg)='object'),
 original_route JSONB NOT NULL CHECK(jsonb_typeof(original_route)='object'),
 environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 policy_version BIGINT NOT NULL,policy_snapshot JSONB NOT NULL CHECK(jsonb_typeof(policy_snapshot)='object'),
 source_facts JSONB NOT NULL CHECK(jsonb_typeof(source_facts)='object'),
 reason TEXT NOT NULL CHECK(dispatch.linehaul_incident_reason_valid(reason)),
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version>0),
 request_id UUID NOT NULL,operation_key UUID NOT NULL CHECK(operation_key<>'00000000-0000-0000-0000-000000000000'),
 audit_id UUID NOT NULL UNIQUE,approved_at TIMESTAMPTZ NOT NULL CHECK(isfinite(approved_at)),
 UNIQUE(id,trip_id),UNIQUE(id,trip_id,destination_site_id),UNIQUE(trip_id,route_version),UNIQUE(trip_id,trip_version),
 UNIQUE(actor_id,origin_site_id,operation_key),
 CHECK(origin_site_id<>destination_site_id AND previous_destination_site_id<>destination_site_id),
 CHECK((route_version=1 AND previous_revision_id IS NULL) OR(route_version>1 AND previous_revision_id IS NOT NULL)),
 FOREIGN KEY(previous_revision_id,trip_id) REFERENCES dispatch.linehaul_reroute_revision(id,trip_id),
 FOREIGN KEY(trip_id,trip_version) REFERENCES dispatch.linehaul_trip_revision(trip_id,version) DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(assignment_id,trip_id,assignment_version) REFERENCES dispatch.linehaul_trip_assignment(id,trip_id,version),
 FOREIGN KEY(environment,policy_version) REFERENCES dispatch.linehaul_reroute_policy(environment,version),
 FOREIGN KEY(actor_id,origin_site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(audit_id) REFERENCES dispatch.station_command_audit(id) DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX linehaul_reroute_trip_history ON dispatch.linehaul_reroute_revision(trip_id,route_version DESC);

CREATE FUNCTION dispatch.linehaul_reroute_uuid_set(p_ids UUID[]) RETURNS BOOLEAN LANGUAGE sql IMMUTABLE SET search_path=pg_catalog AS $$
 SELECT coalesce(array_ndims(p_ids)=1 AND array_lower(p_ids,1)=1 AND cardinality(p_ids) BETWEEN 1 AND 200
  AND array_position(p_ids,NULL) IS NULL AND array_position(p_ids,'00000000-0000-0000-0000-000000000000'::UUID) IS NULL
  AND cardinality(p_ids)=(SELECT count(DISTINCT id) FROM unnest(p_ids) x(id)),FALSE)
$$;
CREATE TABLE dispatch.linehaul_reroute_item (
 reroute_revision_id UUID NOT NULL,trip_id UUID NOT NULL,shipment_id UUID NOT NULL,
 parcel_ids UUID[] NOT NULL CHECK(dispatch.linehaul_reroute_uuid_set(parcel_ids)),
 original_final_site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 original_final_site_version BIGINT NOT NULL CHECK(original_final_site_version BETWEEN 1 AND 9007199254740991),
 original_continuation JSONB NOT NULL CHECK(CASE WHEN jsonb_typeof(original_continuation)='array' THEN jsonb_array_length(original_continuation)<=4 ELSE FALSE END),
 continuation JSONB NOT NULL CHECK(CASE WHEN jsonb_typeof(continuation)='array' THEN jsonb_array_length(continuation)<=4 ELSE FALSE END),
 source_facts JSONB NOT NULL CHECK(jsonb_typeof(source_facts)='object'),
 event_id UUID NOT NULL UNIQUE CHECK(event_id<>'00000000-0000-0000-0000-000000000000'),
 position BIGINT NOT NULL UNIQUE CHECK(position BETWEEN 1 AND 9007199254740991),
 PRIMARY KEY(reroute_revision_id,shipment_id),
 FOREIGN KEY(reroute_revision_id,trip_id) REFERENCES dispatch.linehaul_reroute_revision(id,trip_id)
);
CREATE INDEX linehaul_reroute_shipment_feed ON dispatch.linehaul_reroute_item(shipment_id,position);
CREATE TRIGGER linehaul_reroute_revision_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_reroute_revision
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER linehaul_reroute_item_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_reroute_item
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
REVOKE ALL ON dispatch.linehaul_reroute_policy,dispatch.linehaul_reroute_revision,dispatch.linehaul_reroute_item FROM PUBLIC,"${runtimeRole}";

-- Exactly seven nullable references. Old facts stay NULL and retain their original meaning.
ALTER TABLE dispatch.linehaul_trip ADD COLUMN current_reroute_revision_id UUID;
ALTER TABLE dispatch.linehaul_trip_revision ADD COLUMN reroute_revision_id UUID;
ALTER TABLE dispatch.linehaul_transport_event ADD COLUMN reroute_revision_id UUID;
ALTER TABLE dispatch.linehaul_receiving_scan ADD COLUMN reroute_revision_id UUID;
ALTER TABLE dispatch.linehaul_receiving_receipt ADD COLUMN reroute_revision_id UUID;
ALTER TABLE dispatch.linehaul_receiving_discrepancy ADD COLUMN reroute_revision_id UUID;
ALTER TABLE dispatch.linehaul_incident_report ADD COLUMN reroute_revision_id UUID;
ALTER TABLE dispatch.linehaul_trip ADD CONSTRAINT linehaul_current_reroute_proof
 FOREIGN KEY(current_reroute_revision_id,id) REFERENCES dispatch.linehaul_reroute_revision(id,trip_id) DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE dispatch.linehaul_trip_revision ADD CONSTRAINT linehaul_revision_reroute_proof
 FOREIGN KEY(reroute_revision_id,trip_id) REFERENCES dispatch.linehaul_reroute_revision(id,trip_id) DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE dispatch.linehaul_incident_report ADD CONSTRAINT linehaul_incident_reroute_proof
 FOREIGN KEY(reroute_revision_id,trip_id) REFERENCES dispatch.linehaul_reroute_revision(id,trip_id);

-- Preserve the old destination FK on the guarded original branch and add the
-- separate approved branch. Neither a NULL ref nor a historical wrong proof may bypass binding.
DO $$ DECLARE binding RECORD;trip_attribute SMALLINT;destination_attribute SMALLINT;matches INTEGER;old_fk NAME;BEGIN
 FOR binding IN SELECT * FROM(VALUES
  ('linehaul_transport_event','destination_site_id'),('linehaul_receiving_scan','site_id'),
  ('linehaul_receiving_receipt','site_id'),('linehaul_receiving_discrepancy','site_id'))x(table_name,destination_column)
 LOOP
  SELECT attnum INTO trip_attribute FROM pg_attribute WHERE attrelid=('dispatch.'||binding.table_name)::regclass AND attname='trip_id';
  SELECT attnum INTO destination_attribute FROM pg_attribute WHERE attrelid=('dispatch.'||binding.table_name)::regclass AND attname=binding.destination_column;
  SELECT count(*),min(conname::TEXT) INTO matches,old_fk FROM pg_constraint
   WHERE conrelid=('dispatch.'||binding.table_name)::regclass AND confrelid='dispatch.linehaul_trip'::regclass
    AND contype='f' AND conkey=ARRAY[trip_attribute,destination_attribute]::SMALLINT[];
  IF matches<>1 THEN RAISE EXCEPTION 'LINEHAUL_ORIGINAL_DESTINATION_FK_REQUIRED';END IF;
  EXECUTE format('ALTER TABLE dispatch.%I ADD COLUMN legacy_destination_site_id UUID GENERATED ALWAYS AS(CASE WHEN reroute_revision_id IS NULL THEN %I ELSE NULL END) STORED',binding.table_name,binding.destination_column);
  EXECUTE format('ALTER TABLE dispatch.%I DROP CONSTRAINT %I',binding.table_name,old_fk);
  EXECUTE format('ALTER TABLE dispatch.%I ADD CONSTRAINT %I FOREIGN KEY(trip_id,legacy_destination_site_id) REFERENCES dispatch.linehaul_trip(id,destination_site_id)',binding.table_name,binding.table_name||'_original_destination');
  EXECUTE format('ALTER TABLE dispatch.%I ADD CONSTRAINT %I FOREIGN KEY(reroute_revision_id,trip_id,%I) REFERENCES dispatch.linehaul_reroute_revision(id,trip_id,destination_site_id)',binding.table_name,binding.table_name||'_approved_destination',binding.destination_column);
 END LOOP;
END $$;

CREATE FUNCTION dispatch.linehaul_reroute_at_version(p_trip UUID,p_version BIGINT) RETURNS UUID
LANGUAGE sql STABLE SET search_path=pg_catalog AS $$
 SELECT id FROM dispatch.linehaul_reroute_revision WHERE trip_id=p_trip AND trip_version<=p_version ORDER BY trip_version DESC LIMIT 1
$$;
CREATE FUNCTION dispatch.guard_linehaul_reroute_reference() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE trip UUID;version BIGINT;supplied UUID;expected UUID;destination UUID;original_destination UUID;arrival dispatch.linehaul_transport_event;BEGIN
 IF TG_TABLE_NAME='linehaul_trip' THEN trip:=NEW.id;version:=NEW.version;supplied:=NEW.current_reroute_revision_id;
 ELSIF TG_TABLE_NAME='linehaul_trip_revision' THEN trip:=NEW.trip_id;version:=NEW.version;supplied:=NEW.reroute_revision_id;
 ELSE trip:=NEW.trip_id;supplied:=NEW.reroute_revision_id;
  IF TG_TABLE_NAME IN('linehaul_receiving_scan','linehaul_receiving_receipt','linehaul_receiving_discrepancy') THEN
   SELECT * INTO arrival FROM dispatch.linehaul_transport_event WHERE id=NEW.arrival_id AND trip_id=trip AND kind='ARRIVE';
   IF arrival.id IS NULL THEN RAISE EXCEPTION 'REROUTE_PROOF_REQUIRED' USING ERRCODE='23514';END IF;
   IF TG_TABLE_NAME='linehaul_receiving_discrepancy' THEN version:=arrival.trip_version;ELSE version:=NEW.trip_version;END IF;
   IF supplied IS DISTINCT FROM arrival.reroute_revision_id OR NEW.site_id<>arrival.destination_site_id
   THEN RAISE EXCEPTION 'REROUTE_PROOF_REQUIRED' USING ERRCODE='23514';END IF;
  ELSE version:=NEW.trip_version;END IF;
 END IF;
 expected:=dispatch.linehaul_reroute_at_version(trip,version);
 IF supplied IS DISTINCT FROM expected THEN RAISE EXCEPTION 'REROUTE_PROOF_REQUIRED' USING ERRCODE='23514';END IF;
 IF TG_TABLE_NAME IN('linehaul_transport_event','linehaul_incident_report','linehaul_receiving_scan','linehaul_receiving_receipt','linehaul_receiving_discrepancy') THEN
  SELECT destination_site_id INTO original_destination FROM dispatch.linehaul_trip WHERE id=trip;
  SELECT destination_site_id INTO destination FROM dispatch.linehaul_reroute_revision WHERE id=expected AND trip_id=trip;
  destination:=coalesce(destination,original_destination);
  IF destination IS NULL THEN RAISE EXCEPTION 'REROUTE_PROOF_REQUIRED' USING ERRCODE='23514';END IF;
  IF TG_TABLE_NAME IN('linehaul_transport_event','linehaul_incident_report') THEN
   IF NEW.destination_site_id<>destination THEN RAISE EXCEPTION 'REROUTE_PROOF_REQUIRED' USING ERRCODE='23514';END IF;
  ELSIF NEW.site_id<>destination THEN RAISE EXCEPTION 'REROUTE_PROOF_REQUIRED' USING ERRCODE='23514';END IF;
 END IF;
 RETURN NEW;
END $$;
DO $$ DECLARE relation TEXT;BEGIN
 FOREACH relation IN ARRAY ARRAY['linehaul_trip','linehaul_trip_revision','linehaul_transport_event',
  'linehaul_receiving_scan','linehaul_receiving_receipt','linehaul_receiving_discrepancy','linehaul_incident_report'] LOOP
  EXECUTE format('CREATE TRIGGER %I BEFORE INSERT OR UPDATE ON dispatch.%I FOR EACH ROW EXECUTE FUNCTION dispatch.guard_linehaul_reroute_reference()',relation||'_reroute_reference',relation);
 END LOOP;
END $$;

REVOKE ALL ON FUNCTION dispatch.configure_local_reroute_policy(TEXT,BIGINT,TEXT,TIMESTAMPTZ),
 dispatch.linehaul_reroute_current_policy(TEXT),dispatch.linehaul_reroute_uuid_set(UUID[]),
 dispatch.linehaul_reroute_at_version(UUID,BIGINT),dispatch.guard_linehaul_reroute_reference() FROM PUBLIC,"${runtimeRole}";

-- WIP: the genuine scoped context/approval, deferred completion/currentness,
-- explicit physical projections/commands and retained routing modes follow here.
-- Do not publish/apply this partial migration to any named/shared target.
