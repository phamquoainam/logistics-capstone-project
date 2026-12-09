-- Genuine physical Hub-origin link retains the original
-- whole booked-service dataset/area/drop-off binding, independently of Hub area.
-- Existing same-transaction Network writer receipt/session proof stays required.
-- One private invoker guard and atomic existing-trigger rebinding only.
-- No Runtime EXECUTE, table, column, role, membership or privilege delta.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

CREATE FUNCTION dispatch.guard_physical_carrier_site_link() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE previous dispatch.carrier_site_link; BEGIN
 IF current_user<>'dispatch_network_writer' OR TG_OP<>'INSERT' THEN RAISE EXCEPTION 'SITE_LINK_IMMUTABLE' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);
 SELECT * INTO previous FROM dispatch.carrier_site_link WHERE link_id=NEW.link_id ORDER BY version DESC LIMIT 1;
 IF NEW.version<>COALESCE(previous.version,0)+1 OR NEW.effective_from<transaction_timestamp()
 OR (previous.id IS NOT NULL AND (NEW.effective_from<=previous.effective_from OR ROW(NEW.from_site_id,NEW.to_site_id) IS DISTINCT FROM ROW(previous.from_site_id,previous.to_site_id)))
 OR NOT merchant.pilot_drop_off_bound(NEW.dataset_version,NEW.service_code,NEW.area_code,NEW.drop_off_code)
 OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id WHERE s.id=NEW.from_site_id AND (s.code=NEW.drop_off_code OR EXISTS(SELECT 1 FROM dispatch.network_command_receipt receipt
  WHERE receipt.fact_id=NEW.id AND receipt.target_id=NEW.link_id AND receipt.result_version=NEW.version AND receipt.operation IN('LINK_CREATE','LINK_VERSION')
   AND receipt.xmin::TEXT=pg_current_xact_id()::TEXT AND identity.network_actor_bound(receipt.actor_id,receipt.session_id,receipt.actor_auth_version,receipt.realm_id,receipt.environment))) AND (v.area_code=NEW.area_code OR(s.type='HUB' AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities))) AND v.state='ACTIVE' AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=NEW.effective_from))
 OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version v WHERE v.site_id=NEW.to_site_id AND v.state='ACTIVE' AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=v.site_id AND x.effective_from<=NEW.effective_from)) THEN RAISE EXCEPTION 'SITE_LINK_INVALID' USING ERRCODE='23514';END IF;
 RETURN NEW;
END $$;

REVOKE ALL ON FUNCTION dispatch.guard_physical_carrier_site_link() FROM PUBLIC,"${runtimeRole}";
-- The table owner installs its private invoker guard. Keep the old writer-owned
-- function unchanged; no temporary CREATE grant or ownership transfer is needed.
DO $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM pg_trigger WHERE tgrelid='dispatch.carrier_site_link'::regclass
  AND tgname='carrier_site_link' AND tgfoid='dispatch.guard_carrier_site_link()'::regprocedure
  AND NOT tgisinternal AND tgenabled='O' AND NOT tgdeferrable)
 THEN RAISE EXCEPTION 'PHYSICAL_LINK_GUARD_PREREQUISITE_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
DROP TRIGGER carrier_site_link ON dispatch.carrier_site_link;
CREATE TRIGGER carrier_site_link BEFORE INSERT OR UPDATE OR DELETE ON dispatch.carrier_site_link
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_physical_carrier_site_link();
