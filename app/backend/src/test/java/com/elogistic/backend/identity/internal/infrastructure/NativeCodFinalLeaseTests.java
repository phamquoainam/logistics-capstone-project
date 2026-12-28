package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Grant;
import com.elogistic.backend.identity.api.IdentitySessionCommands;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NativeCodFinalLeaseTests {
    @Test void batchDelegationRequiresIndependentWebApprovalAndExactBindings(){
        var proposal="a".repeat(64);
        var actions="b".repeat(64);
        var source="c".repeat(40);
        var record="""
                {"mode":"OWNER_DELEGATED_WEB_UI","scope":"BL501_THREE","approved":true,
                 "proposalSha256":"%s","actionsSha256":"%s","source":"%s"}
                """.formatted(proposal,actions,source);
        NativeCodFinalAcceptance.requireBatchDelegation(null,"OWNER_DELEGATED",record,proposal,actions,source);
        for(var wrong:List.of("{}",record.replace("true","false"),record.replace("true","\"true\""),
                record.replace("BL501_THREE","E_FINAL_SINGLE"),record.replace("OWNER_DELEGATED_WEB_UI","PRESENT_FIN03_WEB"),
                record.replace(source,"d".repeat(40)),record.replace(proposal,actions),record.replace(actions,proposal)))
            assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.requireBatchDelegation(
                    null,"OWNER_DELEGATED",wrong,proposal,actions,source));
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.requireBatchDelegation(
                null,null,record,proposal,actions,source));
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.requireBatchDelegation(
                "PRESENT_E_FIN02_FIN03","OWNER_DELEGATED",record,proposal,actions,source));
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.requireOperators(
                null,"OWNER_DELEGATED","OWNER_DELEGATED_WEB_UI"));
    }

    @Test void batchCounterRequiresOriginalThreeAssignmentsRealDeviceAndRealDeadline(){
        var start=Instant.ofEpochMilli(java.lang.management.ManagementFactory.getRuntimeMXBean().getStartTime());
        var end=start.plusSeconds(900);
        assertEquals(end,NativeCodFinalAcceptance.batchDeadline(start));
        assertEquals(end,NativeCodFinalAcceptance.batchDeadline(end.minusNanos(1)));
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.batchDeadline(end));
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.batchDeadline(start.minusNanos(1)));
        var onePassEnd=start.plusSeconds(1500);
        assertEquals(onePassEnd,NativeCodFinalAcceptance.batchDeadline(end,true));
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.batchDeadline(onePassEnd,true));
        var handoff=onePassEnd.minusMillis(1);
        var financeEnd=NativeCodFinalAcceptance.financeEnd(handoff,start);
        assertEquals(handoff.plusSeconds(900),financeEnd);
        assertTrue(financeEnd.isBefore(start.plusSeconds(2700)));
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.financeEnd(onePassEnd,start));
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.financeEnd(start.minusNanos(1),start));
        NativeCodFinalAcceptance.requireCounterBatch(true,"BL501_THREE",false);
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.requireCounterBatch(false,"BL501_THREE",false));
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.requireCounterBatch(true,null,false));
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.requireCounterBatch(true,"E_FINAL_SINGLE",false));
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.requireCounterBatch(true,"BL501_THREE",true));
    }

    @Test void counterDisplayBindsTheOriginalStationAndOrganizationWithoutChangingOtherAssets()throws Exception{
        var site=UUID.randomUUID();var org=UUID.randomUUID();var name="Final \"TEST\"";
        var input="{\"site\":`UNBOUND_FINAL_STATION`,\"name\":`UNBOUND_STATION_NAME`,"
                +"\"organization\":`UNBOUND_FINANCE_ORGANIZATION`}";
        var mapper=tools.jackson.databind.json.JsonMapper.builder().build();
        var bound=mapper.readTree(NativeCounterWeb.bindDisplay(input,site,name,org));
        assertEquals(Set.of("site","name","organization"),bound.propertyNames());
        assertEquals(site.toString(),bound.required("site").asString());
        assertEquals(name,bound.required("name").asString());
        assertEquals(org.toString(),bound.required("organization").asString());
        var legacy="{\"site\":`UNBOUND_FINAL_STATION`,\"name\":`UNBOUND_STATION_NAME`}";
        assertEquals(site.toString(),mapper.readTree(
                NativeCounterWeb.bindDisplay(legacy,site,name,null)).required("site").asString());
        assertEquals("const unchanged=1;",NativeCounterWeb.bindDisplay("const unchanged=1;",site,name,org));
    }

    @Test void counterDisplayRejectsMissingForeignOrUnresolvedScopeBeforeServing()throws Exception{
        var site=UUID.randomUUID();var org=UUID.randomUUID();
        var both="`UNBOUND_FINAL_STATION` + `UNBOUND_FINANCE_ORGANIZATION`";
        assertThrows(IllegalStateException.class,()->NativeCounterWeb.bindDisplay(both,site,"Final",null));
        assertThrows(IllegalStateException.class,()->NativeCounterWeb.bindDisplay(both,new UUID(0,0),"Final",org));
        assertThrows(IllegalStateException.class,()->NativeCounterWeb.bindDisplay(both,site,"Final",site));
        assertThrows(IllegalStateException.class,()->NativeCounterWeb.bindDisplay(both,site,"Final\n",org));
        assertThrows(IllegalStateException.class,()->NativeCounterWeb.bindDisplay(
                both+" + `UNBOUND_OTHER_RESOURCE`",site,"Final",org));
    }

    @Test void reviewCoverageDoesNotSubstituteOrConflictWithTheOriginalCodPolicy(){
        var now=Instant.now().truncatedTo(ChronoUnit.MICROS);
        var settings=new HashMap<String,Object>(Map.of("shipping.pilot.environment","TEST",
            "customer.rollout","SANDBOX","shipping.pilot.cod-review-coverage-enabled",true));
        NativeCodCohortProof.configureDispatch(settings,now.minusSeconds(1),now.plusSeconds(60),now);
        assertEquals(true,settings.get("shipping.pilot.cod-review-coverage-enabled"));
        assertEquals("BUSINESS_COD_CASH_V1",settings.get("shipping.pilot.cod-policy-reference"));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.configureDispatch(
            settings,now.minusSeconds(1),now.plusSeconds(60),now));
        var unexpected=new HashMap<String,Object>(Map.of("shipping.pilot.environment","TEST",
            "customer.rollout","SANDBOX","shipping.pilot.cod-collection-enabled",true));
        assertThrows(IllegalStateException.class,()->NativeCodCohortProof.configureDispatch(
            unexpected,now.minusSeconds(1),now.plusSeconds(60),now));
    }

    @Test void reviewStoreUsesTheSameDataSourceAcrossExplicitHostLifetimes(){
        var source=org.mockito.Mockito.mock(javax.sql.DataSource.class);
        var coverage=new com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage(source,UUID.randomUUID());
        assertFalse(coverage.batchConfigured());
        assertTrue(new com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage(
                source,UUID.randomUUID(),3).batchConfigured());
        var single=new NetworkRegistryPostgresCases(null,ReleasedCompletionCohortConsumer.DEFAULT,null,
                ignored->fail("cannot transfer a single-order continuation"));
        assertThrows(IllegalStateException.class,()->single.businessCodBatchThroughIntake(
                (fixture,db,org,station,hub,issuer,orders)->fail("wrong host")));
        Object original;
        try(var booking=new org.springframework.context.support.GenericApplicationContext()){
            booking.getBeanFactory().registerSingleton("dataSource",source);
            booking.getBeanFactory().registerSingleton("freshCodReviewCoverage",coverage);
            coverage.install(booking);
            assertSame(coverage,booking.getBeanFactory().getBean(coverage.getClass()));
            assertThrows(com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable.class,()->coverage.install(booking));
            booking.refresh();
            original=booking.getBean("codReviewEvidence");
            assertThrows(com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable.class,()->coverage.install(booking));
        }
        try(var missing=new org.springframework.context.support.GenericApplicationContext();
            var foreign=new org.springframework.context.support.GenericApplicationContext();
            var duplicate=new org.springframework.context.support.GenericApplicationContext();
            var prototype=new org.springframework.context.support.GenericApplicationContext();
            var next=new org.springframework.context.support.GenericApplicationContext()){
            assertThrows(com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable.class,()->coverage.install(missing));
            foreign.getBeanFactory().registerSingleton("dataSource",org.mockito.Mockito.mock(javax.sql.DataSource.class));
            assertThrows(com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable.class,()->coverage.install(foreign));
            duplicate.getBeanFactory().registerSingleton("dataSource",source);
            duplicate.getBeanFactory().registerSingleton("anotherReviewStore",original);
            assertThrows(com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable.class,()->coverage.install(duplicate));
            prototype.getBeanFactory().registerSingleton("dataSource",source);
            var definition=new org.springframework.beans.factory.support.GenericBeanDefinition();
            definition.setBeanClass(original.getClass());
            definition.setScope("prototype");
            definition.setInstanceSupplier(()->original);
            prototype.registerBeanDefinition("anotherReviewStore",definition);
            assertThrows(com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable.class,()->coverage.install(prototype));
            next.getBeanFactory().registerSingleton("dataSource",source);
            coverage.install(next);
            next.refresh();
            assertSame(original,next.getBean("codReviewEvidence"));
            assertSame(coverage,next.getBean(coverage.getClass()));
        }
        org.mockito.Mockito.verifyNoInteractions(source);
    }
    @Test void noSecondFinanceAccountOrIncompleteSearch(){
        var existing=new com.elogistic.backend.identity.api.WorkforceQueries.StaffRecord(UUID.randomUUID(),
                "desk","masked",com.elogistic.backend.identity.api.WorkforceCommands.Purpose.FINANCE,"ACTIVE",1);
        NativeCounterDesk.noPriorCashier(new com.elogistic.backend.identity.api.WorkforceQueries.Page(List.of(),null));
        assertThrows(IllegalStateException.class,()->NativeCounterDesk.noPriorCashier(null));
        assertThrows(IllegalStateException.class,()->NativeCounterDesk.noPriorCashier(
                new com.elogistic.backend.identity.api.WorkforceQueries.Page(List.of(),"more")));
        assertThrows(IllegalStateException.class,()->NativeCounterDesk.noPriorCashier(
                new com.elogistic.backend.identity.api.WorkforceQueries.Page(List.of(existing),null)));
    }

    @Test void onlyExpectedSixCounterWritesAndNoNewFinancialTables(){
        var before=Map.of("commercial:finance.cod_collection","fixed");
        var after=new HashMap<>(before);
        for(var name:NativeCounterDesk.COUNTER_TABLES)after.put("commercial:finance."+name,"EMPTY");
        NativeCounterDesk.verifyDelta(before,after,false);
        var prepared=new HashMap<>(after);
        prepared.put("commercial:finance.cod_review_evidence","a".repeat(32));
        NativeCounterDesk.verifyDelta(prepared,prepared,false);
        var matched=new HashMap<>(prepared);
        for(var name:NativeCounterDesk.COUNTER_TABLES)
            if(!name.equals("cod_pending_holder_statement"))matched.put("commercial:finance."+name,"1".repeat(32));
        NativeCounterDesk.verifyDelta(prepared,matched,true);
        var partial=new HashMap<>(prepared);
        partial.remove("commercial:finance.cod_count_receipt");
        assertThrows(IllegalStateException.class,()->NativeCounterDesk.verifyDelta(partial,matched,true));
        var used=new HashMap<>(prepared);
        used.put("commercial:finance.cod_remittance_request","1".repeat(32));
        assertThrows(IllegalStateException.class,()->NativeCounterDesk.verifyDelta(used,matched,true));
        var changedCoverage=new HashMap<>(matched);
        changedCoverage.put("commercial:finance.cod_review_evidence","b".repeat(32));
        assertThrows(IllegalStateException.class,()->NativeCounterDesk.verifyDelta(prepared,changedCoverage,true));
        assertThrows(IllegalStateException.class,()->NativeCounterDesk.verifyDelta(before,after,true));
        after.replaceAll((k,v)->v.equals("EMPTY")&&!k.contains("pending_holder")?"1".repeat(32):v);
        NativeCounterDesk.verifyDelta(before,after,true);
        after.put("commercial:finance.cod_collection","other");
        assertThrows(IllegalStateException.class,()->NativeCounterDesk.verifyDelta(before,after,true));
        after.putAll(before);
        after.put("commercial:finance.cod_settlement","EMPTY");
        assertThrows(IllegalStateException.class,()->NativeCounterDesk.verifyDelta(before,after,true));
    }
    private final UUID ops=UUID.randomUUID(),driver=UUID.randomUUID(),site=UUID.randomUUID();
    private final Instant until=Instant.now().plusSeconds(300).truncatedTo(ChronoUnit.MICROS);

    static final class Probe implements NativeCodFinalLease.Authority {
        final List<Grant> granted=new ArrayList<>(),closed=new ArrayList<>();
        int failOn,failClose;
        boolean altered;
        public Grant grant(NativeCodFinalLease.Binding b,Instant end){
            if(failOn==1+granted.size()) throw new IllegalStateException("partial");
            var grant=new Grant(UUID.randomUUID(),b.account(),b.site(),b.permission(),"ACTIVE",
                    Instant.now().minusSeconds(1),altered?end.plusSeconds(5):end,1);
            granted.add(grant);
            return grant;
        }
        public Grant revoke(Grant grant){
            assertFalse(closed.contains(grant));
            closed.add(grant);
            if(closed.size()==failClose)throw new IllegalStateException("unknown");
            return new Grant(grant.id(),grant.accountId(),grant.siteId(),grant.permission(),"REVOKED",
                    grant.effectiveFrom(),grant.effectiveTo(),2);
        }
    }

    @Test void remittanceUsesOnlySixAtFinalAndCannotSubstituteCashierOrCourier(){
        var clerk=UUID.randomUUID();
        var plan=NativeCodRemittance.plan(ops,driver,clerk,site);
        assertEquals(List.of("COD_CASHIER_ASSIGN","COD_REMITTANCE_READ","COD_REMITTANCE_SUBMIT",
                "COD_CASHIER_READ","COD_CASHIER_COUNT","COD_CASHIER_CLOSE"),
                plan.stream().map(NativeCodFinalLease.Binding::permission).toList());
        assertEquals(List.of(ops,driver,driver,clerk,clerk,clerk),plan.stream().map(NativeCodFinalLease.Binding::account).toList());
        assertTrue(plan.stream().allMatch(b->site.equals(b.site())));
        for(var id:Arrays.asList(ops,driver,site,new UUID(0,0),null))
            assertThrows(IllegalStateException.class,()->NativeCodRemittance.plan(ops,driver,id,site));
        assertThrows(IllegalStateException.class,()->NativeCodRemittance.plan(ops,ops,clerk,site));
    }
    @Test void grantHandoffOnceAndOnlyAfterAllRevocations(){
        var p=new Probe();
        var lease=new NativeCodFinalLease(p);
        lease.open(ops,driver,site,until);
        assertThrows(IllegalStateException.class,lease::requireDeliveryHandoff);
        lease.close();
        var source=org.mockito.Mockito.mock(javax.sql.DataSource.class);
        var coverage=new com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage(
                source,UUID.randomUUID(),3);
        assertThrows(IllegalStateException.class,()->NativeCodRemittance.afterBatchCollection(
                source,lease,ops,driver,UUID.randomUUID(),site,coverage,Map.of(),until));
        var from=until.minusSeconds(600);
        var first=new NativeCodCohortProof.Original(UUID.randomUUID(),UUID.randomUUID(),100000L,from,until);
        var second=new NativeCodCohortProof.Original(UUID.randomUUID(),UUID.randomUUID(),120000L,from,until);
        var receipt=new NativeCodCohortProof.Receipt(UUID.randomUUID(),from.plusSeconds(310));
        var another=new NativeCodCohortProof.Receipt(UUID.randomUUID(),from.plusSeconds(311));
        var third=new NativeCodCohortProof.Original(UUID.randomUUID(),UUID.randomUUID(),150000L,from,until);
        var last=new NativeCodCohortProof.Receipt(UUID.randomUUID(),from.plusSeconds(312));
        for(var invalid:List.of(
                Map.of(first,receipt,second,another,third,receipt),
                Map.of(first,receipt,second,another,new NativeCodCohortProof.Original(
                        first.shipment(),third.obligation(),150000L,from,until),last),
                Map.of(first,receipt,second,another,new NativeCodCohortProof.Original(
                        third.shipment(),second.obligation(),150000L,from,until),last))) {
            assertThrows(IllegalStateException.class,()->NativeCodRemittance.afterBatchCollection(
                    source,lease,ops,driver,UUID.randomUUID(),site,coverage,invalid,until));
            assertThrows(IllegalStateException.class,()->NativeCodRemittance.batchAtCounter(
                    new org.springframework.jdbc.core.JdbcTemplate(source),ops,driver,UUID.randomUUID(),site,invalid,until));
        }
        org.mockito.Mockito.verifyNoInteractions(source);
        lease.requireDeliveryHandoff();
        assertThrows(IllegalStateException.class,lease::requireDeliveryHandoff);
        for(int i=1;i<=5;i++){
            var bad=new Probe();bad.failClose=i;
            var denied=new NativeCodFinalLease(bad);
            denied.open(ops,driver,site,until);
            assertThrows(IllegalStateException.class,denied::close);
            denied.close();
            assertThrows(IllegalStateException.class,denied::requireDeliveryHandoff);
            assertEquals(5,bad.closed.size());
        }
    }
    @Test void receivingSessionsCannotBeReusedAfterDeliveryGrants() {
        var p=new Probe();
        var lease=new NativeCodFinalLease(p);
        var old=UUID.randomUUID();
        var fresh=UUID.randomUUID();
        var opsGrant=access(fresh,ops,8);
        var courierGrant=access(UUID.randomUUID(),driver,11);
        assertThrows(IllegalStateException.class,()->lease.requireRotated(ops,old,7,opsGrant));
        try(lease) {
            lease.open(ops,driver,site,until);
            lease.requireRotated(ops,old,7,opsGrant);
            lease.requireRotated(driver,old,7,courierGrant);
            for(var wrong:List.of(access(old,ops,8),access(fresh,ops,7),access(fresh,ops,9),
                    access(fresh,driver,8),access(fresh,ops,8,Instant.EPOCH))) {
                assertThrows(IllegalStateException.class,()->lease.requireRotated(ops,old,7,wrong));
            }
            assertThrows(IllegalStateException.class,()->lease.requireRotated(driver,old,7,access(fresh,driver,10)));
            var foreign=UUID.randomUUID();
            assertThrows(IllegalStateException.class,()->lease.requireRotated(foreign,old,7,access(fresh,foreign,7)));
        }
        assertThrows(IllegalStateException.class,()->lease.requireRotated(driver,old,7,courierGrant));
        assertEquals(5,p.closed.size());
    }

    private IdentitySessionCommands.AccessGrant access(UUID id,UUID who,long version) {
        return access(id,who,version,until);
    }
    private IdentitySessionCommands.AccessGrant access(UUID id,UUID who,long version,Instant end) {
        return new IdentitySessionCommands.AccessGrant(id,who,version,Instant.now(),end);
    }

    @Test void longerBatchNeverExtendsTheFiveDeliveryGrants(){
        var p=new Probe();
        var start=Instant.now();
        try(var denied=new NativeCodFinalLease(p)){
            assertThrows(IllegalStateException.class,()->denied.open(ops,driver,site,start.plusSeconds(1500)));
        }
        assertTrue(p.granted.isEmpty());
        var lease=new NativeCodFinalLease(p);
        try(lease){lease.open(ops,driver,site,until);}
        assertEquals(until,lease.deliveryEnd());
        assertEquals(5,p.closed.size());
    }

    @Test void onlyFiveAtOriginalFinalAndExpiryEvenOnObserverFailure(){
        var p=new Probe();
        var lease=new NativeCodFinalLease(p);
        assertThrows(InterruptedException.class,()->{
            try(lease){
                lease.open(ops,driver,site,until.plusNanos(5));
                assertEquals(List.of("DELIVERY_RELEASE","DELIVERY_LOAD_CONFIRM","DELIVERY_CONFIRM",
                        "COD_COLLECTION_READ","COD_COLLECTION_CONFIRM"),p.granted.stream().map(Grant::permission).toList());
                assertEquals(List.of(ops,driver,driver,driver,driver),p.granted.stream().map(Grant::accountId).toList());
                assertTrue(p.granted.stream().allMatch(g->site.equals(g.siteId()) && until.equals(g.effectiveTo())));
                assertThrows(IllegalStateException.class,()->lease.open(ops,driver,site,until));
                throw new InterruptedException();
            }
        });
        assertEquals(p.granted.reversed(),p.closed);
        lease.close();
        assertThrows(IllegalStateException.class,()->lease.open(ops,driver,site,until));
    }
    @Test void partialProvisionClosesEveryConfirmedGrant(){
        var pair=new Probe();
        var release=new NativeCodFinalLease(pair);
        try(release){
            release.openReleaseOnly(ops,driver,site,until);
            assertEquals(List.of("DELIVERY_RELEASE","DELIVERY_LOAD_CONFIRM"),pair.granted.stream().map(Grant::permission).toList());
            assertEquals(List.of(ops,driver),pair.granted.stream().map(Grant::accountId).toList());
            assertTrue(pair.granted.stream().allMatch(g->site.equals(g.siteId()) && until.equals(g.effectiveTo())));
            assertThrows(IllegalStateException.class,()->release.open(ops,driver,site,until));
            release.requireRotated(driver,UUID.randomUUID(),9,access(UUID.randomUUID(),driver,10,until));
        }
        assertTrue(release.closedAndVerified());
        assertEquals(pair.granted.reversed(),pair.closed);
        assertThrows(IllegalStateException.class,release::requireDeliveryHandoff);
        var partial=new Probe();partial.failOn=2;
        assertThrows(IllegalStateException.class,()->{
            try(var early=new NativeCodFinalLease(partial)){early.openReleaseOnly(ops,driver,site,until);}
        });
        assertEquals(partial.granted,partial.closed);
        for(int i=1;i<=5;i++){
            var p=new Probe();p.failOn=i;
            assertThrows(IllegalStateException.class,()->{
                try(var lease=new NativeCodFinalLease(p)){lease.open(ops,driver,site,until);}
            });
            assertEquals(i-1,p.granted.size());
            assertEquals(p.granted.reversed(),p.closed);
        }
    }
    @Test void unknownRevokeStillClosesOthersWithoutResubmitting(){
        var p=new Probe();p.failClose=2;
        var failure=assertThrows(IllegalStateException.class,()->{
            try(var lease=new NativeCodFinalLease(p)){lease.open(ops,driver,site,until);}
        });
        assertEquals("E_REVOKE_VERIFICATION_REQUIRED",failure.getMessage());
        assertEquals(1,failure.getSuppressed().length);
        assertEquals(p.granted.reversed(),p.closed);
    }
    @Test void wrongDeadlineNeverEntersConsumer(){
        var p=new Probe();p.altered=true;
        assertThrows(IllegalStateException.class,()->{
            try(var lease=new NativeCodFinalLease(p)){lease.open(ops,driver,site,until);}
        });
        assertEquals(1,p.closed.size());
    }
    @Test void invalidActorSiteAndClockDeniedBeforeProvisioning(){
        var p=new Probe();
        for(var bad:List.of(Instant.now().minusSeconds(1),Instant.MAX,Instant.now().plusSeconds(1200)))
            assertThrows(IllegalStateException.class,()->new NativeCodFinalLease(p).open(ops,driver,site,bad));
        assertThrows(IllegalStateException.class,()->new NativeCodFinalLease(p).open(ops,ops,site,until));
        assertThrows(IllegalStateException.class,()->new NativeCodFinalLease(p).open(ops,driver,new UUID(0,0),until));
        assertTrue(p.granted.isEmpty());
    }
    @org.junit.jupiter.api.Test void finalEntryRejectsUnqualifiedOrSharedTargets(){
        NativeCodFinalAcceptance.preflight("E_FINAL_SINGLE","55421",55422,true);
        for(int reserved : new int[]{5743,19443,19082,24443,26443,27443,55422}) {
            assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.preflight("E_FINAL_SINGLE",""+reserved,55422,true));
            assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.preflight("E_FINAL_SINGLE","55422",reserved,true));
        }
        for(String av:List.of("","0","65536","mock")){
            assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.preflight("E_FINAL_SINGLE",av,55422,true));
        }
        for(int port:new int[]{0,65536}){
            assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.preflight("E_FINAL_SINGLE","55421",port,true));
        }
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.preflight("","55421",55422,true));
        assertThrows(IllegalStateException.class,()->NativeCodFinalAcceptance.preflight("E_FINAL_SINGLE","55421",55422,false));
    }
    @Test void delegatedAndroidStillRequiresTheSeparateManualWebOperator(){
        NativeCodFinalAcceptance.requireOperators("PRESENT_E_FIN02_FIN03",null,null);
        NativeCodFinalAcceptance.requireOperators(null,"OWNER_DELEGATED","PRESENT_FIN03_WEB");
        for(String[] input:new String[][]{
                {null,null,null},{null,"OWNER_DELEGATED",null},
                {null,"OWNER_DELEGATED","OWNER_DELEGATED"},{null,"OWNER_DELEGATED",""},
                {null,null,"PRESENT_FIN03_WEB"},{"PRESENT_E_FIN02_FIN03","OWNER_DELEGATED",null},
                {"PRESENT_E_FIN02_FIN03",null,"PRESENT_FIN03_WEB"},
                {null,"PRESENT","PRESENT_FIN03_WEB"},{"injected",null,null}})
            assertThrows(IllegalStateException.class,()->
                NativeCodFinalAcceptance.requireOperators(input[0],input[1],input[2]));
    }
}
