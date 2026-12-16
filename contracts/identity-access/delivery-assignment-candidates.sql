-- Owner Hoang approval 2026-12-06: source/test only, exactly one runtime EXECUTE.
-- Coordinated forward fragment, deliberately outside Flyway. Triet integrates
-- once after compatible V72. No shared target migration or activation authorized.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
   AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'DISPATCH_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;

CREATE FUNCTION dispatch.delivery_assignment_candidates(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_after UUID,p_limit INTEGER)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE stamp TIMESTAMPTZ; row RECORD; found_count INTEGER:=0; result JSONB:='[]'::JSONB; last_id UUID; cursor_id UUID;
BEGIN
 IF p_environment IS NULL OR p_environment NOT IN('LOCAL','TEST') OR p_site IS NULL
  OR p_site='00000000-0000-0000-0000-000000000000' OR p_limit IS NULL OR p_limit NOT BETWEEN 1 AND 50
  OR p_after='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 -- Native Identity prefix first; freeze credential/principal population to commit.
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT coalesce(identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment),FALSE)
  THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock_shared(730021,1);stamp:=clock_timestamp();
 IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site site JOIN dispatch.carrier_site_version v ON v.site_id=site.id
   WHERE site.id=p_site AND v.environment=p_environment AND v.state='ACTIVE'
    AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
    AND v.effective_from<=stamp AND(v.effective_to IS NULL OR v.effective_to>stamp)
    AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=site.id AND x.effective_from<=stamp))
  OR (SELECT count(DISTINCT permission) FROM dispatch.operational_site_assignment a
      WHERE a.account_id=p_actor AND a.site_id=p_site AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ')
       AND a.state='ACTIVE' AND a.effective_from<=stamp AND a.effective_to>stamp)<>2
  THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 FOR row IN
  WITH scoped AS(
   SELECT a.account_id FROM dispatch.operational_site_assignment a
   WHERE a.site_id=p_site AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ') AND a.state='ACTIVE'
    AND a.effective_from<=stamp AND a.effective_to>stamp AND(p_after IS NULL OR a.account_id>p_after)
   GROUP BY a.account_id HAVING count(DISTINCT a.permission)=2
  ), eligible AS MATERIALIZED(
   SELECT s.account_id,identity.linehaul_driver_snapshot(s.account_id,p_environment) AS truth FROM scoped s
  ) SELECT account_id,truth FROM eligible WHERE truth IS NOT NULL ORDER BY account_id LIMIT p_limit+1
 LOOP
  found_count:=found_count+1;
  IF found_count>p_limit THEN cursor_id:=last_id;EXIT;END IF;
  last_id:=row.account_id;
  result:=result||jsonb_build_array(jsonb_build_object('accountId',row.account_id,'displayName',row.truth->>'displayName'));
 END LOOP;
 RETURN jsonb_build_object('items',result,'nextAfter',cursor_id);
END $$;
REVOKE ALL ON FUNCTION dispatch.delivery_assignment_candidates(UUID,UUID,BIGINT,TEXT,UUID,UUID,INTEGER) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.delivery_assignment_candidates(UUID,UUID,BIGINT,TEXT,UUID,UUID,INTEGER) TO "${runtimeRole}";
