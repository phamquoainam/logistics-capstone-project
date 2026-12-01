-- Owner-approved M0 publisher persistence, LOCAL/TEST implementation, 2026-12-02.
-- IAM's genuine callback owns authority and the physical transaction. The narrow
-- writer enforces persistence invariants; audit arguments are never a new permit.
DO $$ DECLARE canonical NAME; BEGIN
 SELECT r.rolname INTO canonical FROM pg_namespace n JOIN pg_roles r ON r.oid=n.nspowner WHERE n.nspname='pricing' AND NOT r.rolcanlogin;
 IF canonical IS NULL THEN RAISE EXCEPTION 'TARIFF_CANONICAL_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',canonical);
END $$;
DO $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname='pricing_tariff_writer' AND NOT rolcanlogin AND NOT rolsuper
  AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
 OR pg_has_role('${runtimeRole}','pricing_tariff_writer','MEMBER') THEN
  RAISE EXCEPTION 'TARIFF_WRITER_PREREQUISITE_REQUIRED' USING ERRCODE='42501';END IF;
END $$;

-- Merchant owns canonical resources; Pricing receives a boolean, never foreign private SQL.
CREATE FUNCTION merchant.pricing_publication_covers_catalog(p_service TEXT,p_dataset TEXT,p_routes JSONB)
RETURNS BOOLEAN LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT coalesce(p_routes=jsonb_agg(jsonb_build_object(
  'scope',jsonb_build_object('serviceCode',r.service_code,'datasetVersion',r.dataset_version,'originCode',r.origin_code,'destinationCode',r.destination_code),
  'classification',r.classification) ORDER BY r.origin_code,r.destination_code),FALSE)
 FROM merchant.pilot_route r JOIN merchant.pilot_coverage_dataset d ON d.version=r.dataset_version
 WHERE r.service_code=p_service AND r.dataset_version=p_dataset AND d.provenance='SIMULATION'
 AND d.effective_from<=clock_timestamp() AND (d.effective_to IS NULL OR d.effective_to>clock_timestamp())
$$;
REVOKE ALL ON FUNCTION merchant.pricing_publication_covers_catalog(TEXT,TEXT,JSONB) FROM PUBLIC;
GRANT CREATE ON SCHEMA merchant TO merchant_coverage_reader;
ALTER FUNCTION merchant.pricing_publication_covers_catalog(TEXT,TEXT,JSONB) OWNER TO merchant_coverage_reader;
REVOKE CREATE ON SCHEMA merchant FROM merchant_coverage_reader;
SET ROLE merchant_coverage_reader;
GRANT EXECUTE ON FUNCTION merchant.pricing_publication_covers_catalog(TEXT,TEXT,JSONB) TO "${runtimeRole}",pricing_tariff_writer;
RESET ROLE;

-- RESET ROLE returns to the migration login, not its initial NOLOGIN schema owner.
DO $$ DECLARE canonical NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO STRICT canonical FROM pg_namespace WHERE nspname='pricing';
 EXECUTE format('SET LOCAL ROLE %I',canonical);
END $$;
CREATE FUNCTION pricing.valid_tariff_draft_snapshot(p JSONB) RETURNS BOOLEAN
LANGUAGE plpgsql IMMUTABLE SET search_path=pg_catalog AS $$
DECLARE k TEXT;r JSONB;v JSONB;policy JSONB;rate JSONB;steps NUMERIC;
BEGIN
 IF (jsonb_typeof(p)='object' AND (SELECT count(*) FROM jsonb_object_keys(p))=8
  AND p ?& ARRAY['id','version','catalog','change','createdBy','createdAt','updatedAt','publishedVersion']
  AND jsonb_typeof(p->'catalog')='object' AND (SELECT count(*) FROM jsonb_object_keys(p->'catalog'))=2
  AND (p->'catalog') ?& ARRAY['routes','policy'] AND jsonb_typeof(p->'catalog'->'routes')='array'
  AND jsonb_array_length(p->'catalog'->'routes')>0 AND jsonb_typeof(p->'change')='object'
  AND (SELECT count(*) FROM jsonb_object_keys(p->'change'))=2 AND (p->'change') ?& ARRAY['rates','effectiveFrom']) IS NOT TRUE THEN RETURN FALSE;END IF;
 IF (jsonb_typeof(p->'version')='number' AND (p->>'version')~'^[1-9][0-9]{0,18}$' AND (p->>'version')::bigint>0) IS NOT TRUE THEN RETURN FALSE;END IF;
 FOREACH k IN ARRAY ARRAY['id','createdBy'] LOOP
  IF (jsonb_typeof(p->k)='string' AND (p->>k)~'^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$') IS NOT TRUE THEN RETURN FALSE;END IF;
 END LOOP;
 FOREACH k IN ARRAY ARRAY['createdAt','updatedAt'] LOOP
  IF (jsonb_typeof(p->k)='string' AND (p->>k)~'^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]{1,6})?Z$') IS NOT TRUE THEN RETURN FALSE;END IF;
 END LOOP;
 IF ((p->>'updatedAt')::timestamptz>=(p->>'createdAt')::timestamptz
  AND jsonb_typeof(p->'change'->'effectiveFrom')='string'
  AND (p->'change'->>'effectiveFrom')~'^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]{1,6})?Z$'
  AND (p->'publishedVersion'='null'::jsonb OR (jsonb_typeof(p->'publishedVersion')='string' AND (p->>'publishedVersion')~'^[A-Z0-9_-]{1,64}$'))) IS NOT TRUE THEN RETURN FALSE;END IF;
 PERFORM (p->'change'->>'effectiveFrom')::timestamptz;
 policy=p->'catalog'->'policy';rate=p->'change'->'rates';
 IF (jsonb_typeof(policy)='object' AND (SELECT count(*) FROM jsonb_object_keys(policy))=13
  AND policy ?& ARRAY['version','intraFirstVnd','intraStepVnd','interFirstVnd','interStepVnd','stepGrams','volumetricDivisor','maxParcels','maxActualGrams','maxDimensionMm','maxGirthMm','ttlSeconds','taxTreatment']
  AND jsonb_typeof(rate)='object' AND (SELECT count(*) FROM jsonb_object_keys(rate))=4
  AND rate ?& ARRAY['intraFirstVnd','intraStepVnd','interFirstVnd','interStepVnd']
  AND jsonb_typeof(policy->'version')='string' AND (policy->>'version')~'^[A-Za-z0-9_-]{1,64}$'
  AND policy->>'taxTreatment'='SIMULATION_NOT_TAX_INVOICE') IS NOT TRUE THEN RETURN FALSE;END IF;
 FOREACH k IN ARRAY ARRAY['intraFirstVnd','intraStepVnd','interFirstVnd','interStepVnd','stepGrams','volumetricDivisor','maxParcels','maxActualGrams','maxDimensionMm','maxGirthMm','ttlSeconds'] LOOP
  IF (jsonb_typeof(policy->k)='number' AND (policy->>k)~'^[1-9][0-9]{0,18}$' AND (policy->>k)::numeric<=9223372036854775807) IS NOT TRUE THEN RETURN FALSE;END IF;
 END LOOP;
 FOREACH k IN ARRAY ARRAY['intraFirstVnd','intraStepVnd','interFirstVnd','interStepVnd'] LOOP
  IF (jsonb_typeof(rate->k)='number' AND (rate->>k)~'^[1-9][0-9]{0,15}$' AND (rate->>k)::numeric<=9007199254740991) IS NOT TRUE THEN RETURN FALSE;END IF;
 END LOOP;
 steps=greatest(ceil((policy->>'maxActualGrams')::numeric/(policy->>'stepGrams')::numeric),ceil(power((policy->>'maxDimensionMm')::numeric,3)/((policy->>'volumetricDivisor')::numeric*(policy->>'stepGrams')::numeric)));
 IF greatest((rate->>'intraFirstVnd')::numeric+(steps-1)*(rate->>'intraStepVnd')::numeric,
  (rate->>'interFirstVnd')::numeric+(steps-1)*(rate->>'interStepVnd')::numeric)*(policy->>'maxParcels')::numeric>9007199254740991 THEN RETURN FALSE;END IF;
 FOR r IN SELECT value FROM jsonb_array_elements(p->'catalog'->'routes') LOOP
  IF (jsonb_typeof(r)='object' AND (SELECT count(*) FROM jsonb_object_keys(r))=2 AND r ?& ARRAY['scope','classification']
   AND jsonb_typeof(r->'classification')='string' AND r->>'classification' IN ('INTRA','INTER')) IS NOT TRUE THEN RETURN FALSE;END IF;
  v=r->'scope';IF (jsonb_typeof(v)='object' AND (SELECT count(*) FROM jsonb_object_keys(v))=4
   AND v ?& ARRAY['serviceCode','datasetVersion','originCode','destinationCode']) IS NOT TRUE THEN RETURN FALSE;END IF;
  FOREACH k IN ARRAY ARRAY['serviceCode','datasetVersion','originCode','destinationCode'] LOOP
   IF (jsonb_typeof(v->k)='string' AND (v->>k)~'^[A-Z0-9_-]{1,64}$') IS NOT TRUE THEN RETURN FALSE;END IF;
  END LOOP;
  IF v->>'originCode'=v->>'destinationCode' THEN RETURN FALSE;END IF;
 END LOOP;
 RETURN TRUE;
EXCEPTION WHEN OTHERS THEN RETURN FALSE;
END $$;
REVOKE ALL ON FUNCTION pricing.valid_tariff_draft_snapshot(JSONB) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION pricing.valid_tariff_draft_snapshot(JSONB) TO "${runtimeRole}",pricing_tariff_writer;

CREATE UNIQUE INDEX pilot_tariff_effective_instant ON pricing.pilot_tariff_version(service_code,effective_from);
CREATE TABLE pricing.tariff_draft (
 id UUID PRIMARY KEY,version BIGINT NOT NULL CHECK(version>0),service_code TEXT NOT NULL,dataset_version TEXT NOT NULL,
 snapshot JSONB NOT NULL CHECK(pricing.valid_tariff_draft_snapshot(snapshot)),created_by UUID NOT NULL REFERENCES identity.user_account(id),
 created_at TIMESTAMPTZ NOT NULL,updated_at TIMESTAMPTZ NOT NULL CHECK(updated_at>=created_at),published_version VARCHAR(64) REFERENCES pricing.pilot_tariff_version(version),
 CHECK((snapshot->>'id'=id::text AND (snapshot->>'version')::bigint=version AND snapshot->>'createdBy'=created_by::text
  AND (snapshot->>'createdAt')::timestamptz=created_at AND (snapshot->>'updatedAt')::timestamptz=updated_at) IS TRUE),
 CHECK((snapshot->>'publishedVersion') IS NOT DISTINCT FROM published_version),
 CHECK((snapshot->'catalog'->'routes'->0->'scope'->>'serviceCode'=service_code AND snapshot->'catalog'->'routes'->0->'scope'->>'datasetVersion'=dataset_version) IS TRUE)
);
CREATE TABLE pricing.tariff_draft_revision (
 id UUID NOT NULL REFERENCES pricing.tariff_draft(id) DEFERRABLE INITIALLY DEFERRED,version BIGINT NOT NULL CHECK(version>0),
 snapshot JSONB NOT NULL CHECK(pricing.valid_tariff_draft_snapshot(snapshot)),PRIMARY KEY(id,version),
 CHECK((snapshot->>'id'=id::text AND (snapshot->>'version')::bigint=version) IS TRUE)
);
ALTER TABLE pricing.tariff_draft ADD CONSTRAINT tariff_current_revision FOREIGN KEY(id,version) REFERENCES pricing.tariff_draft_revision(id,version) DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE pricing.tariff_publication (
 version VARCHAR(64) PRIMARY KEY REFERENCES pricing.pilot_tariff_version(version),draft_id UUID NOT NULL UNIQUE,draft_version BIGINT NOT NULL,
 actor_id UUID NOT NULL REFERENCES identity.user_account(id),created_at TIMESTAMPTZ NOT NULL,
 FOREIGN KEY(draft_id,draft_version) REFERENCES pricing.tariff_draft_revision(id,version) DEFERRABLE INITIALLY DEFERRED
);
CREATE TABLE pricing.tariff_command_receipt (
 actor_id UUID NOT NULL REFERENCES identity.user_account(id),operation_key UUID NOT NULL,operation TEXT NOT NULL CHECK(operation IN ('CREATE','UPDATE','PUBLISH')),
 draft_id UUID NOT NULL,draft_version BIGINT NOT NULL,receipt JSONB NOT NULL,created_at TIMESTAMPTZ NOT NULL,
 PRIMARY KEY(actor_id,operation_key),FOREIGN KEY(draft_id,draft_version) REFERENCES pricing.tariff_draft_revision(id,version) DEFERRABLE INITIALLY DEFERRED
);
CREATE TABLE pricing.tariff_audit (
 id UUID PRIMARY KEY,actor_id UUID NOT NULL REFERENCES identity.user_account(id),session_id UUID NOT NULL REFERENCES identity.auth_session(id),request_id UUID NOT NULL,
 permission_version VARCHAR(64) NOT NULL CHECK(permission_version~'^[a-f0-9]{64}$'),operation TEXT NOT NULL CHECK(operation IN ('CREATE','UPDATE','PUBLISH','PREVIEW','READ')),
 operation_key UUID,draft_id UUID REFERENCES pricing.tariff_draft(id),created_at TIMESTAMPTZ NOT NULL,
 CHECK((operation IN ('PREVIEW','READ'))=(operation_key IS NULL)),UNIQUE(actor_id,operation_key),
 FOREIGN KEY(actor_id,operation_key) REFERENCES pricing.tariff_command_receipt(actor_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);
ALTER TABLE pricing.tariff_command_receipt ADD CONSTRAINT tariff_receipt_audit FOREIGN KEY(actor_id,operation_key) REFERENCES pricing.tariff_audit(actor_id,operation_key) DEFERRABLE INITIALLY DEFERRED;
CREATE INDEX tariff_draft_page ON pricing.tariff_draft(service_code,dataset_version,updated_at DESC,id DESC);
CREATE FUNCTION pricing.guard_tariff_draft_transition() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF TG_OP='DELETE' OR OLD.published_version IS NOT NULL OR NEW.version<>OLD.version+1
 OR (to_jsonb(NEW)-'version'-'snapshot'-'updated_at'-'published_version') IS DISTINCT FROM (to_jsonb(OLD)-'version'-'snapshot'-'updated_at'-'published_version')
 OR NEW.snapshot->'catalog' IS DISTINCT FROM OLD.snapshot->'catalog' THEN RAISE EXCEPTION 'TARIFF_DRAFT_TRANSITION_REJECTED' USING ERRCODE='23514';END IF;RETURN NEW;
END $$;
CREATE TRIGGER tariff_draft_transition BEFORE UPDATE OR DELETE ON pricing.tariff_draft FOR EACH ROW EXECUTE FUNCTION pricing.guard_tariff_draft_transition();
CREATE TRIGGER immutable_tariff_revision BEFORE UPDATE OR DELETE ON pricing.tariff_draft_revision FOR EACH ROW EXECUTE FUNCTION pricing.reject_pilot_tariff_rewrite();
CREATE TRIGGER immutable_tariff_publication BEFORE UPDATE OR DELETE ON pricing.tariff_publication FOR EACH ROW EXECUTE FUNCTION pricing.reject_pilot_tariff_rewrite();
CREATE TRIGGER immutable_tariff_receipt BEFORE UPDATE OR DELETE ON pricing.tariff_command_receipt FOR EACH ROW EXECUTE FUNCTION pricing.reject_pilot_tariff_rewrite();
CREATE TRIGGER immutable_tariff_audit BEFORE UPDATE OR DELETE ON pricing.tariff_audit FOR EACH ROW EXECUTE FUNCTION pricing.reject_pilot_tariff_rewrite();
REVOKE ALL ON FUNCTION pricing.guard_tariff_draft_transition() FROM PUBLIC;

GRANT USAGE ON SCHEMA pricing,merchant TO pricing_tariff_writer;
GRANT SELECT,INSERT ON pricing.pilot_tariff_version,pricing.tariff_draft,pricing.tariff_draft_revision,pricing.tariff_publication,pricing.tariff_command_receipt,pricing.tariff_audit TO pricing_tariff_writer;
GRANT UPDATE(version,snapshot,updated_at,published_version) ON pricing.tariff_draft TO pricing_tariff_writer;
CREATE FUNCTION pricing.commit_tariff_mutation(p_before JSONB,p_after JSONB,p_publication JSONB,p_receipt JSONB,p_actor UUID,p_session UUID,p_request UUID,p_permission TEXT)
RETURNS VOID LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE stored JSONB;policy JSONB;expected_rules JSONB;op TEXT;k UUID;target UUID;rev BIGINT;service TEXT;dataset TEXT;effective TIMESTAMPTZ;published TEXT;r pricing.pilot_tariff_version%ROWTYPE;
BEGIN
 IF (session_user='${runtimeRole}' AND pricing.valid_tariff_draft_snapshot(p_after) AND p_actor IS NOT NULL AND p_session IS NOT NULL AND p_request IS NOT NULL AND p_permission~'^[a-f0-9]{64}$'
  AND jsonb_typeof(p_receipt)='object' AND (SELECT count(*) FROM jsonb_object_keys(p_receipt))=5
  AND p_receipt ?& ARRAY['actor','key','binding','result','recordedAt'] AND jsonb_typeof(p_receipt->'actor')='string' AND p_receipt->>'actor'=p_actor::text AND p_receipt->'result'=p_after
  AND jsonb_typeof(p_receipt->'key')='string' AND (p_receipt->>'key')~'^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$'
  AND jsonb_typeof(p_receipt->'recordedAt')='string' AND (p_receipt->>'recordedAt')~'^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]{1,6})?Z$'
  AND (p_receipt->>'recordedAt')::timestamptz>=(p_after->>'updatedAt')::timestamptz AND (p_receipt->>'recordedAt')::timestamptz<=clock_timestamp()
  AND (p_after->>'updatedAt')::timestamptz<=clock_timestamp()
  AND jsonb_typeof(p_receipt->'binding')='object' AND (SELECT count(*) FROM jsonb_object_keys(p_receipt->'binding'))=4
  AND (p_receipt->'binding') ?& ARRAY['operation','target','expectedVersion','change']) IS NOT TRUE THEN RAISE EXCEPTION 'TARIFF_MUTATION_INVALID' USING ERRCODE='23514';END IF;
 target=(p_after->>'id')::uuid;rev=(p_after->>'version')::bigint;k=(p_receipt->>'key')::uuid;op=p_receipt->'binding'->>'operation';
 service=p_after->'catalog'->'routes'->0->'scope'->>'serviceCode';dataset=p_after->'catalog'->'routes'->0->'scope'->>'datasetVersion';effective=(p_after->'change'->>'effectiveFrom')::timestamptz;
 IF (k IS NOT NULL AND op IN ('CREATE','UPDATE','PUBLISH') AND merchant.pricing_publication_covers_catalog(service,dataset,p_after->'catalog'->'routes') AND effective>=clock_timestamp()) IS NOT TRUE THEN RAISE EXCEPTION 'TARIFF_MUTATION_INVALID' USING ERRCODE='23514';END IF;
 PERFORM pg_advisory_xact_lock(hashtextextended('tariff-publication:'||service,730051));
 IF EXISTS(SELECT 1 FROM pricing.tariff_command_receipt WHERE actor_id=p_actor AND operation_key=k) THEN RAISE EXCEPTION 'TARIFF_RECEIPT_CONFLICT' USING ERRCODE='23505';END IF;
 SELECT snapshot INTO stored FROM pricing.tariff_draft WHERE id=target FOR UPDATE;
 IF op='CREATE' THEN
  IF (stored IS NULL AND p_before IS NULL AND rev=1 AND p_after->>'createdBy'=p_actor::text
   AND (p_receipt->'binding'->>'expectedVersion')::bigint=0 AND p_receipt->'binding'->'target'='null'::jsonb) IS NOT TRUE THEN RAISE EXCEPTION 'TARIFF_VERSION_CONFLICT' USING ERRCODE='40001';END IF;
 ELSE
  IF (stored IS NOT NULL AND p_before=stored AND stored->'publishedVersion'='null'::jsonb AND rev=(stored->>'version')::bigint+1
   AND p_receipt->'binding'->>'target'=target::text AND (p_receipt->'binding'->>'expectedVersion')::bigint=(stored->>'version')::bigint) IS NOT TRUE THEN RAISE EXCEPTION 'TARIFF_VERSION_CONFLICT' USING ERRCODE='40001';END IF;
 END IF;
 IF op IN ('CREATE','UPDATE') THEN
  IF (p_receipt->'binding'->'change'=p_after->'change' AND p_after->'publishedVersion'='null'::jsonb AND p_publication IS NULL) IS NOT TRUE THEN RAISE EXCEPTION 'TARIFF_BINDING_CONFLICT' USING ERRCODE='23514';END IF;
 ELSE
  IF (p_receipt->'binding'->'change'='null'::jsonb AND p_before->'change'=p_after->'change') IS NOT TRUE THEN RAISE EXCEPTION 'TARIFF_BINDING_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
 SELECT * INTO STRICT r FROM pricing.pilot_tariff_version WHERE version=p_after->'catalog'->'policy'->>'version';
 policy=jsonb_build_object('version',r.version,'intraFirstVnd',r.intra_first_vnd,'intraStepVnd',r.intra_step_vnd,'interFirstVnd',r.inter_first_vnd,'interStepVnd',r.inter_step_vnd,
  'stepGrams',r.step_grams,'volumetricDivisor',r.volumetric_divisor,'maxParcels',r.max_parcels,'maxActualGrams',r.max_actual_grams,'maxDimensionMm',r.max_dimension_mm,'maxGirthMm',r.max_girth_mm,'ttlSeconds',r.quote_ttl_seconds,'taxTreatment',r.tax_treatment);
 IF p_after->'catalog'->'policy' IS DISTINCT FROM policy THEN RAISE EXCEPTION 'TARIFF_POLICY_REQUIRED' USING ERRCODE='23514';END IF;
 IF op='PUBLISH' THEN
  published=p_after->>'publishedVersion';expected_rules=(policy-'version'-'intraFirstVnd'-'intraStepVnd'-'interFirstVnd'-'interStepVnd')||(p_after->'change'->'rates')||jsonb_build_object('version',published);
  IF (published IS NOT NULL AND jsonb_typeof(p_publication)='object' AND (SELECT count(*) FROM jsonb_object_keys(p_publication))=5
   AND p_publication ?& ARRAY['version','draft','rules','publishedBy','publishedAt'] AND p_publication->>'version'=published AND p_publication->'draft'=p_after
   AND p_publication->'rules'=expected_rules AND p_publication->>'publishedBy'=p_actor::text AND (p_publication->>'publishedAt')::timestamptz<=effective) IS NOT TRUE THEN RAISE EXCEPTION 'TARIFF_PUBLICATION_INVALID' USING ERRCODE='23514';END IF;
  INSERT INTO pricing.pilot_tariff_version VALUES(published,service,'SCOPED-PRICING:'||target::text,effective,NULL,
   (expected_rules->>'intraFirstVnd')::bigint,(expected_rules->>'intraStepVnd')::bigint,(expected_rules->>'interFirstVnd')::bigint,(expected_rules->>'interStepVnd')::bigint,
   r.step_grams,r.volumetric_divisor,r.max_parcels,r.max_actual_grams,r.max_dimension_mm,r.max_girth_mm,r.quote_ttl_seconds,r.tax_treatment);
 END IF;
 IF op='CREATE' THEN INSERT INTO pricing.tariff_draft VALUES(target,rev,service,dataset,p_after,p_actor,(p_after->>'createdAt')::timestamptz,(p_after->>'updatedAt')::timestamptz,NULL);
 ELSE UPDATE pricing.tariff_draft SET version=rev,snapshot=p_after,updated_at=(p_after->>'updatedAt')::timestamptz,published_version=published WHERE id=target;END IF;
 INSERT INTO pricing.tariff_draft_revision VALUES(target,rev,p_after);
 IF op='PUBLISH' THEN INSERT INTO pricing.tariff_publication VALUES(published,target,rev,p_actor,(p_publication->>'publishedAt')::timestamptz);END IF;
 INSERT INTO pricing.tariff_command_receipt VALUES(p_actor,k,op,target,rev,p_receipt,clock_timestamp());
 INSERT INTO pricing.tariff_audit VALUES(gen_random_uuid(),p_actor,p_session,p_request,p_permission,op,k,target,clock_timestamp());
END $$;
CREATE FUNCTION pricing.audit_tariff_read(p_actor UUID,p_session UUID,p_request UUID,p_permission TEXT,p_draft UUID,p_preview BOOLEAN)
RETURNS VOID LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 IF (session_user='${runtimeRole}' AND p_actor IS NOT NULL AND p_session IS NOT NULL AND p_request IS NOT NULL AND p_permission~'^[a-f0-9]{64}$' AND p_preview IS NOT NULL) IS NOT TRUE THEN RAISE EXCEPTION 'TARIFF_READ_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
 INSERT INTO pricing.tariff_audit VALUES(gen_random_uuid(),p_actor,p_session,p_request,p_permission,CASE WHEN p_preview THEN 'PREVIEW' ELSE 'READ' END,NULL,p_draft,clock_timestamp());
END $$;
REVOKE ALL ON pricing.tariff_draft,pricing.tariff_draft_revision,pricing.tariff_publication,pricing.tariff_command_receipt,pricing.tariff_audit FROM PUBLIC;
GRANT SELECT ON pricing.tariff_draft,pricing.tariff_draft_revision,pricing.tariff_publication,pricing.tariff_command_receipt,pricing.tariff_audit TO "${runtimeRole}";
REVOKE ALL ON FUNCTION pricing.commit_tariff_mutation(JSONB,JSONB,JSONB,JSONB,UUID,UUID,UUID,TEXT),pricing.audit_tariff_read(UUID,UUID,UUID,TEXT,UUID,BOOLEAN) FROM PUBLIC;
GRANT CREATE ON SCHEMA pricing TO pricing_tariff_writer;
ALTER FUNCTION pricing.commit_tariff_mutation(JSONB,JSONB,JSONB,JSONB,UUID,UUID,UUID,TEXT) OWNER TO pricing_tariff_writer;
ALTER FUNCTION pricing.audit_tariff_read(UUID,UUID,UUID,TEXT,UUID,BOOLEAN) OWNER TO pricing_tariff_writer;
REVOKE CREATE ON SCHEMA pricing FROM pricing_tariff_writer;
SET ROLE pricing_tariff_writer;
GRANT EXECUTE ON FUNCTION pricing.commit_tariff_mutation(JSONB,JSONB,JSONB,JSONB,UUID,UUID,UUID,TEXT),pricing.audit_tariff_read(UUID,UUID,UUID,TEXT,UUID,BOOLEAN) TO "${runtimeRole}";
RESET ROLE;
DO $$ DECLARE canonical NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO STRICT canonical FROM pg_namespace WHERE nspname='pricing';
 EXECUTE format('SET LOCAL ROLE %I',canonical);
END $$;
