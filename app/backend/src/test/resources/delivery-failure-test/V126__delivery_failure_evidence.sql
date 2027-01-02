-- Isolated TEST. Extend V93/V99 observations without rewriting any original receipt.
SET LOCAL ROLE identity_staff_writer;
DO $scope$
BEGIN
 IF identity.local_staff_environment_matches('TEST') IS NOT TRUE
    OR current_database() IS DISTINCT FROM '${persistentTestDatabase}'
    OR current_database() IS DISTINCT FROM '${unifiedCodTestDatabase}'
    OR current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR current_database()='argopost_admin_uat_d3ff333adcef'
    OR '${isolatedRestore}' IS DISTINCT FROM 'true'
 THEN RAISE EXCEPTION 'ISOLATED_FAILURE_TEST_REQUIRED' USING ERRCODE='42501'; END IF;
END $scope$;
RESET ROLE;

DO $$
DECLARE owner_name name; constraint_name name;
BEGIN
 SELECT pg_get_userbyid(relowner) INTO STRICT owner_name FROM pg_class
 WHERE oid='orders.failed_delivery_attempt'::regclass;
 IF NOT EXISTS(SELECT FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper
       AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
    OR pg_has_role('${runtimeRole}',owner_name,'MEMBER')
 THEN RAISE EXCEPTION 'ORDERS_FAILURE_AUTHORITY_INVALID'; END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
 -- Locate only the existing classification check, independently of generated constraint names.
 SELECT conname INTO STRICT constraint_name FROM pg_constraint
 WHERE conrelid='orders.failed_delivery_attempt'::regclass AND contype='c'
   AND pg_get_constraintdef(oid) LIKE '%reason%CASE%RECIPIENT_REFUSED%SITE_INACCESSIBLE%';
 EXECUTE format('ALTER TABLE orders.failed_delivery_attempt DROP CONSTRAINT %I',constraint_name);
END $$;

ALTER TABLE orders.failed_delivery_attempt
 ADD COLUMN observation_note text,
 ADD COLUMN proposed_at timestamptz,
 DROP CONSTRAINT failed_delivery_attempt_contact_outcome_check,
 DROP CONSTRAINT failed_delivery_attempt_site_verification_check,
 ADD CHECK(contact_outcome IN ('NO_ANSWER','CONNECTION_FAILED','REACHED_WITHOUT_CONFIRMATION',
   'RECIPIENT_CONFIRMED_ABSENCE','RECIPIENT_REQUESTED_RESCHEDULE','RECIPIENT_REFUSED',
   'RECIPIENT_REFUSED_COD','RECIPIENT_UNABLE_TO_PAY_COD')),
 ADD CHECK(site_verification IN ('NOT_VERIFIED','CLOSED_DOOR_ONLY','WRONG_ADDRESS','INACCESSIBLE',
   'VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT','ADDRESS_UNCLEAR','DAMAGED','OTHER')),
 ADD CHECK(contact_outcome NOT IN ('RECIPIENT_CONFIRMED_ABSENCE','RECIPIENT_REQUESTED_RESCHEDULE',
   'RECIPIENT_REFUSED','RECIPIENT_REFUSED_COD','RECIPIENT_UNABLE_TO_PAY_COD')
   OR site_verification NOT IN ('WRONG_ADDRESS','INACCESSIBLE','ADDRESS_UNCLEAR','DAMAGED','OTHER')),
 ADD CHECK(reason = CASE
   WHEN contact_outcome='RECIPIENT_REFUSED' THEN 'REFUSED'
   WHEN contact_outcome='RECIPIENT_REFUSED_COD' THEN 'COD_PAYMENT_REFUSED'
   WHEN contact_outcome='RECIPIENT_UNABLE_TO_PAY_COD' THEN 'COD_PAYMENT_UNAVAILABLE'
   WHEN contact_outcome='RECIPIENT_REQUESTED_RESCHEDULE' THEN 'RECIPIENT_RESCHEDULED'
   WHEN contact_outcome='RECIPIENT_CONFIRMED_ABSENCE' OR site_verification='VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT'
     THEN 'RECIPIENT_ABSENT'
   WHEN site_verification='WRONG_ADDRESS' THEN 'WRONG_ADDRESS'
   WHEN site_verification='INACCESSIBLE' THEN 'SITE_INACCESSIBLE'
   WHEN site_verification='ADDRESS_UNCLEAR' THEN 'INCOMPLETE_ADDRESS'
   WHEN site_verification='DAMAGED' THEN 'DAMAGED'
   WHEN site_verification='OTHER' THEN 'OTHER'
   ELSE 'UNREACHABLE' END),
 ADD CHECK(reason<>'OTHER' OR observation_note IS NOT NULL),
 ADD CHECK(observation_note IS NULL OR (length(observation_note) BETWEEN 1 AND 250
   AND observation_note ~ '[^[:space:]]' AND observation_note !~ '[[:cntrl:]@]')),
 ADD CONSTRAINT failure_proposal_window CHECK(proposed_at IS NULL OR (reason='RECIPIENT_RESCHEDULED' AND proposed_at>failed_at
   AND proposed_at<failed_at+interval '24 hours'));

-- Keep the V99 live and deferred trigger. Match the original Booking policy instead of
-- interpreting the presence of a COD selection as an ordinary non-COD restriction.
DO $guard$
DECLARE original text; revised text;
BEGIN
 IF (SELECT max(version::numeric) FROM platform.flyway_schema_history WHERE success) IS DISTINCT FROM 125
    OR (SELECT count(*) FROM pg_namespace WHERE nspname IN ('orders','dispatch','finance')
        AND nspowner=current_user::regrole)<>3
 THEN RAISE EXCEPTION 'FAILURE_BASELINE_REQUIRED'; END IF;
 original:=pg_get_functiondef('orders.guard_failed_delivery_metadata()'::regprocedure);
 revised:=replace(original,$a$f.policy_reference='M3-OPS09A-LOCAL-20261204'$a$,
   $b$f.policy_reference=(SELECT CASE WHEN NOT b.quote_snapshot ? 'codSelection'
            THEN 'M3-OPS09A-LOCAL-20261204'
            WHEN root.environment='TEST' AND f.revision=1 AND f.source_kind='BOOKING_BASELINE'
              AND b.quote_snapshot#>>'{codSelection,environment}'='TEST'
              AND b.quote_snapshot#>>'{codSelection,policyVersion}' IN ('BUSINESS_COD_CASH_V1','PERSONAL_COD_CASH_V1')
            THEN b.quote_snapshot#>>'{codSelection,policyVersion}' END
            FROM orders.pilot_shipment b WHERE b.id=root.shipment_id)$b$);
 IF original=revised THEN RAISE EXCEPTION 'FAILURE_POLICY_SOURCE_REQUIRED'; END IF;
 EXECUTE revised;
END $guard$;

-- Enforce the complete COD group even on direct SQL and transaction rollback.
-- Reuse the terminal lock order shared with V74. No new grants.
CREATE FUNCTION orders.check_failure_group() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $group$
DECLARE total integer; matched integer; cod jsonb;
BEGIN
 SELECT s.quote_snapshot->'codSelection' INTO STRICT cod FROM orders.pilot_shipment s WHERE s.id=NEW.shipment_id;
 IF cod IS NULL THEN
    IF TG_TABLE_NAME='failed_delivery_attempt' THEN
        IF NEW.reason IN ('COD_PAYMENT_REFUSED','COD_PAYMENT_UNAVAILABLE')
        THEN RAISE EXCEPTION 'COD_REQUIRED' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NEW;
 END IF;
 SELECT count(*) INTO total FROM orders.pilot_parcel WHERE shipment_id=NEW.shipment_id;
 IF total<1 OR NOT EXISTS(SELECT FROM finance.cod_obligation o
       WHERE o.shipment_id=NEW.shipment_id AND o.environment='TEST'
         AND o.amount_vnd=(cod->>'amountVnd')::bigint AND o.policy_version=cod->>'policyVersion'
         AND o.currency=cod->>'currency' AND NOT EXISTS (
           SELECT FROM finance.cod_collection c WHERE c.obligation_id=o.id))
    OR EXISTS(SELECT FROM orders.cod_delivery_attempt WHERE shipment_id=NEW.shipment_id)
 THEN RAISE EXCEPTION 'COD_FAILURE_NOT_OPEN' USING ERRCODE='23514'; END IF;
 IF TG_TABLE_NAME='failed_delivery_source' THEN
    SELECT count(*) INTO matched FROM orders.failed_delivery_source s WHERE s.shipment_id=NEW.shipment_id
      AND s.courier_id=NEW.courier_id AND s.environment='TEST' AND s.assignment_id=NEW.assignment_id
      AND s.assignment_version=NEW.assignment_version AND s.movement_id=NEW.movement_id
      AND s.release_operation_id=NEW.release_operation_id AND s.xmin=pg_current_xact_id()::xid;
 ELSIF TG_TABLE_NAME='failed_delivery_attempt' THEN
    SELECT count(*) INTO matched FROM orders.failed_delivery_attempt a WHERE a.shipment_id=NEW.shipment_id
      AND a.courier_id=NEW.courier_id AND a.assignment_id=NEW.assignment_id
      AND a.assignment_version=NEW.assignment_version AND a.attempt_number=NEW.attempt_number
      AND a.reason=NEW.reason AND a.contact_outcome=NEW.contact_outcome AND a.site_verification=NEW.site_verification
      AND a.proposed_at IS NOT DISTINCT FROM NEW.proposed_at
      AND a.observation_note IS NOT DISTINCT FROM NEW.observation_note AND a.xmin=pg_current_xact_id()::xid;
 ELSE
    SELECT count(DISTINCT i.parcel_id) INTO matched FROM orders.handback_request_item i
     WHERE i.request_id=NEW.id AND i.shipment_id=NEW.shipment_id AND i.courier_id=NEW.courier_id;
 END IF;
 IF matched<>total THEN RAISE EXCEPTION 'COD_FAILURE_GROUP_INCOMPLETE' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $group$;
REVOKE ALL ON FUNCTION orders.check_failure_group() FROM PUBLIC,"${runtimeRole}";
DO $$
DECLARE rel name;
BEGIN
 FOREACH rel IN ARRAY ARRAY['failed_delivery_source','failed_delivery_attempt','handback_request'] LOOP
    EXECUTE format('CREATE CONSTRAINT TRIGGER require_cod_group AFTER INSERT ON orders.%I
      DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION orders.check_failure_group()',rel);
 END LOOP;
END $$;

-- Restrict the V99 handback readers to the same consumed quote and uncollected
-- obligation. Keep their original role, grants, session, custody and site guards.
DO $amend$
DECLARE fn record; original text; revised text; changed integer:=0;
   terms text:=$terms$(
     (q.cod_selection IS NULL AND NOT (s.quote_snapshot ? 'codSelection')
       AND NOT EXISTS(SELECT FROM finance.cod_obligation o WHERE o.shipment_id=s.id))
      OR (q.cod_selection=s.quote_snapshot->'codSelection' AND EXISTS(
         SELECT FROM finance.cod_obligation o WHERE o.shipment_id=s.id AND o.quote_id=q.id
           AND o.environment='TEST' AND o.policy_version=q.cod_selection->>'policyVersion'
           AND o.amount_vnd=(q.cod_selection->>'amountVnd')::bigint
           AND NOT EXISTS (SELECT FROM finance.cod_collection c WHERE c.obligation_id=o.id)
           AND NOT EXISTS (SELECT FROM orders.cod_delivery_attempt a WHERE a.shipment_id=s.id)
           AND NOT EXISTS (SELECT FROM orders.pilot_parcel p WHERE p.shipment_id=s.id AND NOT EXISTS (
             SELECT FROM orders.failed_delivery_source src WHERE src.shipment_id=s.id AND src.parcel_id=p.id
               AND src.environment='TEST')))))$terms$;
BEGIN
 FOR fn IN SELECT oid,proname,proowner,proacl,prosecdef,proconfig FROM pg_proc
    WHERE pronamespace='dispatch'::regnamespace AND prokind='f'
      AND proname IN ('require_handback_state','handback_original_read','handback_before_station_queue_read',
                      'handback_before_courier_pending','handback_before_station_locator')
      AND prosrc LIKE '%q.cod_selection IS NULL%' LOOP
   IF fn.proowner<>current_user::regrole THEN RAISE EXCEPTION 'WRONG_HANDBACK_OWNER'; END IF;
   original:=pg_get_functiondef(fn.oid);
   IF fn.proname='require_handback_state' THEN
      revised:=replace(original,$a$AND q.cod_selection IS NULL AND NOT (s.quote_snapshot ? 'codSelection')$a$,
                         'AND '||terms);
      revised:=replace(revised,$a$OR EXISTS(SELECT FROM finance.cod_obligation f WHERE f.shipment_id=shipment)$a$,
         'OR NOT EXISTS (SELECT FROM orders.pilot_shipment s JOIN pricing.pilot_quote q ON q.id=s.quote_id
              AND q.owner_type=s.owner_type AND q.consumed_by=s.id AND q.consumed_at IS NOT NULL
              WHERE s.id=shipment AND '||terms||')');
      revised:=replace(revised,$a$restriction.policy_reference='M3-OPS09A-LOCAL-20261204'$a$,
           $b$restriction.policy_reference=coalesce((SELECT o.policy_version FROM finance.cod_obligation o
               WHERE o.shipment_id=i.shipment_id AND o.environment='TEST'),'M3-OPS09A-LOCAL-20261204')$b$);
   ELSE
      revised:=replace(original,'AND q.cod_selection IS NULL','AND '||terms);
      revised:=replace(revised,$a$ AND NOT (s.quote_snapshot ? 'codSelection')
          AND NOT EXISTS(SELECT FROM finance.cod_obligation o WHERE o.shipment_id=s.id)$a$,'');
      revised:=replace(revised,$a$ AND NOT (s.quote_snapshot ? 'codSelection')
              AND NOT EXISTS(SELECT FROM finance.cod_obligation o WHERE o.shipment_id=s.id)$a$,'');
      revised:=replace(revised,$a$s.id=candidate.shipment_id AND NOT (s.quote_snapshot ? 'codSelection')$a$,
                         's.id=candidate.shipment_id');
   END IF;
   IF fn.proname IN ('handback_original_read','handback_before_station_locator') THEN
      IF position('verifiedNonCod' IN revised)=0 THEN RAISE EXCEPTION 'HANDBACK_PROOF_ANCHOR_REQUIRED'; END IF;
      revised:=replace(revised,'verifiedNonCod','verifiedHandbackTerms');
   END IF;
   IF original=revised OR position('AND '||terms IN revised)=0 OR
         position($a$AND NOT (s.quote_snapshot ? 'codSelection')$a$ IN replace(revised,terms,''))<>0
   THEN RAISE EXCEPTION 'HANDBACK_ANCHOR_REQUIRED %',fn.proname; END IF;
   EXECUTE revised;
   IF NOT EXISTS(SELECT FROM pg_proc p WHERE p.oid=fn.oid AND p.proowner=fn.proowner
         AND p.prosecdef=fn.prosecdef AND p.proconfig IS NOT DISTINCT FROM fn.proconfig
         AND p.proacl IS NOT DISTINCT FROM fn.proacl) THEN RAISE EXCEPTION 'HANDBACK_ACL_CHANGED'; END IF;
   changed:=changed+1;
 END LOOP;
 -- V99 replaces require_handback_possession with a delegate to require_handback_state.
 IF changed<>5 OR NOT EXISTS (SELECT FROM pg_proc WHERE pronamespace='dispatch'::regnamespace
     AND proname='require_handback_state' AND position(terms IN prosrc)>0) THEN RAISE EXCEPTION 'HANDBACK_FUNCTION_SET_CHANGED %',changed; END IF;
END $amend$;
RESET ROLE;
