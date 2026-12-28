-- BL501-CLOCK-THREE. Separate, explicit Flyway location for a disposable three-order DB.
-- Leave the V98.9 singleton location, production schemas and clock ACLs unchanged.
DO $scope$ BEGIN
 IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR identity.local_staff_environment_matches('TEST') IS NOT TRUE
    OR EXISTS(SELECT FROM finance.e_test_business_clock)
 THEN RAISE EXCEPTION 'E_CLOCK_EMPTY_TEST_REQUIRED'; END IF;
END $scope$;

CREATE OR REPLACE FUNCTION finance.guard_e_test_business_clock() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $clock$
DECLARE prior finance.e_test_business_clock%ROWTYPE; proven boolean;
BEGIN
 IF TG_OP<>'INSERT' OR current_user<>pg_get_userbyid((SELECT relowner FROM pg_class
    WHERE oid='finance.e_test_business_clock'::regclass))
 THEN RAISE EXCEPTION 'E_CLOCK_OWNER_ONLY'; END IF;
 IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR identity.local_staff_environment_matches('TEST') IS NOT TRUE
    OR current_setting('transaction_isolation')<>'read committed'
 THEN RAISE EXCEPTION 'E_CLOCK_SCOPE'; END IF;
 PERFORM pg_advisory_xact_lock(hashtextextended('finance.reconciliation/v1/org/'||NEW.organization_id,0));
 LOCK TABLE finance.cod_obligation IN SHARE MODE;
 -- V91 obligations are immutable. Require every committed original, not just the anchor.
 SELECT count(*)=3 AND count(DISTINCT o.shipment_id)=3
    AND bool_or(o.id=NEW.obligation_id AND o.shipment_id=NEW.shipment_id)
    AND bool_and(o.environment='TEST' AND o.currency='VND' AND o.amount_vnd=345678
        AND o.xmin<>pg_current_xact_id()::xid AND EXISTS(
          SELECT FROM finance.cod_review_evidence h WHERE h.obligation_id=o.id
            AND h.shipment_id=o.shipment_id AND h.organization_id=o.organization_id
            AND h.kind='COVERAGE' AND h.xmin<>pg_current_xact_id()::xid))
 INTO proven FROM finance.cod_obligation o WHERE o.organization_id=NEW.organization_id;
 IF proven IS NOT TRUE THEN RAISE EXCEPTION 'E_CLOCK_BINDING'; END IF;
 SELECT * INTO prior FROM finance.e_test_business_clock
    WHERE organization_id=NEW.organization_id ORDER BY revision DESC LIMIT 1;
 NEW.real_anchor:=clock_timestamp();
 IF NEW.revision=1 AND prior.organization_id IS NULL THEN
    IF NEW.business_date<>(NEW.real_anchor AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
       OR NEW.real_end>NEW.real_anchor+interval '1500 seconds' THEN RAISE EXCEPTION 'E_CLOCK_DAY'; END IF;
    NEW.business_anchor:=NEW.real_anchor;
    RETURN NEW;
 END IF;
 IF NEW.revision<>2 OR prior.revision IS DISTINCT FROM 1 OR
    (NEW.shipment_id,NEW.obligation_id,NEW.business_date,NEW.real_end) IS DISTINCT FROM
    (prior.shipment_id,prior.obligation_id,prior.business_date,prior.real_end)
 THEN RAISE EXCEPTION 'E_CLOCK_SINGLE_ADVANCE'; END IF;
 LOCK TABLE dispatch.operational_site_assignment IN SHARE MODE;
 SELECT count(*)=6 AND count(DISTINCT p.pod_id)=6 AND count(DISTINCT p.parcel_id)=6
    AND count(DISTINCT o.id)=3 AND count(DISTINCT c.id)=3
    AND count(DISTINCT r.id)=1 AND count(DISTINCT t.id)=1 AND count(DISTINCT z.shift_id)=1
 INTO proven
 FROM finance.cod_obligation o
 JOIN finance.cod_collection c ON c.obligation_id=o.id AND c.environment=o.environment
 JOIN finance.cod_collection_item p ON p.collection_id=c.id
 JOIN finance.cod_remittance_item i ON i.collection_id=c.id AND i.previous_request_id IS NULL
 JOIN finance.cod_remittance_request r ON r.id=i.request_id AND r.courier_id=c.courier_id
 JOIN finance.cod_count_receipt t ON t.request_id=r.id AND t.cashier_id<>c.courier_id
 JOIN finance.cod_count_item k ON k.request_id=r.id AND k.collection_id=c.id
 JOIN finance.cod_shift_close_item x ON x.request_id=r.id AND x.collection_id=c.id
    AND x.count_receipt_id=t.id AND x.shift_id=r.shift_id AND x.holder='CASHIER'
 JOIN finance.cod_cashier_shift_revision z ON z.shift_id=x.shift_id AND z.revision=x.close_version
 JOIN finance.cod_cashier_shift_revision a ON a.shift_id=z.shift_id AND a.revision=1
 WHERE o.organization_id=NEW.organization_id AND c.received_vnd=o.amount_vnd
   AND c.cash_confirmed AND c.method='SIMULATED_CASH'
   AND (SELECT count(*) FROM finance.cod_collection_item WHERE collection_id=c.id)=2
   AND r.environment='TEST' AND t.environment='TEST' AND z.environment='TEST'
   AND a.station_id=z.station_id AND a.cashier_id=z.cashier_id AND z.cashier_id=t.cashier_id
   AND a.actor_id NOT IN (c.courier_id,t.cashier_id)
   AND c.collected_at<=r.recorded_at AND r.recorded_at<=t.recorded_at AND t.recorded_at<=z.recorded_at
   AND (c.collected_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date=NEW.business_date
   AND (z.recorded_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date=NEW.business_date
   AND z.closed AND z.xmin<>pg_current_xact_id()::xid AND z.recorded_at<=NEW.real_anchor
   AND r.item_count=3 AND z.item_count=3 AND z.pending_count=0 AND z.discrepancy_count=0
   AND z.due_vnd=1037034 AND z.declared_vnd=z.due_vnd AND z.counted_vnd=z.due_vnd AND z.accepted_vnd=z.due_vnd
   AND i.declared_vnd=o.amount_vnd AND i.due_vnd=o.amount_vnd
   AND k.counted_vnd=o.amount_vnd AND k.accepted_vnd=o.amount_vnd
   AND k.outstanding_vnd=0 AND k.excess_vnd=0 AND k.discrepancy_id IS NULL
   AND (SELECT count(DISTINCT g.permission)=11 AND bool_and(g.state='REVOKED'
        AND g.xmin<>pg_current_xact_id()::xid AND g.effective_to<=NEW.real_end
        AND g.account_id=CASE WHEN g.permission IN ('DELIVERY_RELEASE','COD_CASHIER_ASSIGN') THEN a.actor_id
             WHEN g.permission IN ('COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE') THEN t.cashier_id
             ELSE c.courier_id END)
        FROM dispatch.operational_site_assignment g WHERE g.site_id=z.station_id AND g.permission IN
        ('DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','COD_COLLECTION_READ','COD_COLLECTION_CONFIRM',
         'COD_CASHIER_ASSIGN','COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT','COD_CASHIER_CLOSE'));
 IF proven IS NOT TRUE OR EXISTS(SELECT FROM finance.cod_reconciliation_period WHERE organization_id=NEW.organization_id)
 THEN RAISE EXCEPTION 'E_CLOCK_FIN03_AND_CLEANUP_REQUIRED'; END IF;
 NEW.real_anchor:=clock_timestamp();
 NEW.business_anchor:=greatest(NEW.real_anchor,
    ((NEW.business_date+1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')+interval '1 microsecond');
 RETURN NEW;
END $clock$;

CREATE OR REPLACE FUNCTION finance.e_test_business_now(org uuid) RETURNS timestamptz
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $clock$
DECLARE basis finance.e_test_business_clock%ROWTYPE; actual timestamptz;
BEGIN
 IF org IS NULL OR org='00000000-0000-0000-0000-000000000000'
    OR current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
    OR identity.local_staff_environment_matches('TEST') IS NOT TRUE THEN RAISE EXCEPTION 'E_CLOCK_SCOPE'; END IF;
 PERFORM pg_advisory_xact_lock_shared(hashtextextended('finance.reconciliation/v1/org/'||org,0));
 SELECT * INTO basis FROM finance.e_test_business_clock WHERE organization_id=org ORDER BY revision DESC LIMIT 1;
 IF NOT FOUND THEN RETURN clock_timestamp(); END IF;
 IF (SELECT count(*) FROM finance.cod_obligation WHERE organization_id=org)<>3 THEN RAISE EXCEPTION 'E_CLOCK_BINDING'; END IF;
 actual:=clock_timestamp();
 IF actual>=basis.real_end OR actual<basis.real_anchor THEN RAISE EXCEPTION 'E_CLOCK_EXPIRED'; END IF;
 RETURN actual+(basis.business_anchor-basis.real_anchor);
END $clock$;
COMMENT ON FUNCTION finance.e_test_business_now(uuid) IS 'BL501-CLOCK-THREE';
