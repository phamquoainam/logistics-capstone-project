package com.elogistic.backend.workflow.internal;
import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.orders.api.*;
import java.time.*;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.util.ReflectionTestUtils.getField;
@org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
@org.springframework.context.annotation.Import({CodDispatchConfiguration.class,com.elogistic.backend.orders.internal.DeliveryRestrictionConfiguration.class})
public class BusinessCodBrowserConfiguration {
    /** Isolated binding check only. No listener or issued operator. */
    public static void verifyStation(javax.sql.DataSource source, java.util.Map<String,Object> stage) {
        verifyStation(source,stage,false,null);
        verifyStation(source,stage,true,null);
    }
    public static void withRelease(javax.sql.DataSource source,java.util.Map<String,Object> stage,
            java.util.function.Consumer<StationDeliveryReleaseCommands> work) {
        verifyStation(source,stage,true,java.util.Objects.requireNonNull(work));
    }
    private static void verifyStation(javax.sql.DataSource source, java.util.Map<String,Object> stage, boolean complete,
            java.util.function.Consumer<StationDeliveryReleaseCommands> work) {
        var flags = new java.util.HashMap<>(stage);
        if (complete) {
            // Same prerequisites as the reviewed Station readers. No Network writer, server or grants.
            flags.put("identity.courier-native.enabled",true);
            flags.put("identity.courier-native.environment","TEST");
            flags.put("merchant.network-coverage-write.enabled",true);
        }
        flags.put("identity.admin-dashboard.environment","TEST");
        flags.put("identity.operations.environment","TEST");
        flags.put("identity.operations.enabled",true);
        for (var part : java.util.List.of("station-inventory","station-sorting","station-manifest",
                "linehaul-planning","linehaul-handover","linehaul-transport","linehaul-receiving",
                "destination-delivery-read")) flags.put("shipping.pilot."+part+"-enabled",true);
        java.util.Map.of("delivery-restrictions","M3-OPS09A-LOCAL-20261204",
                "current-delivery-facts","M4-CURRENT-DELIVERY-FACTS-20261206",
                "delivery-assignments","M4-DELIVERY-ASSIGNMENT-LOCAL-20261206",
                "station-delivery-release","M4-STATION-DELIVERY-RELEASE-LOCAL-20261206").forEach((name,ref)->{
            flags.put("shipping.pilot."+name+"-enabled",true);
            flags.put("shipping.pilot."+name+"-policy-reference",ref);
            flags.put("shipping.pilot."+name+"-policy-version","1");
        });
        try (var ctx = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            var env = new org.springframework.mock.env.MockEnvironment();
            env.setActiveProfiles("identity","postgres","customer");
            env.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("station",flags));
            ctx.setEnvironment(env);
            ctx.registerBean("identityHttpClock",Clock.class,Clock::systemUTC);
            // The fixture owns this pool through Web readback and grant revocation.
            ctx.getBeanFactory().registerSingleton("dataSource",source);
            ctx.register(com.elogistic.backend.dispatch.internal.DestinationDeliveryConfiguration.class,
                    com.elogistic.backend.dispatch.internal.DeliveryAssignmentConfiguration.class,
                    com.elogistic.backend.dispatch.internal.StationDeliveryReleaseConfiguration.class,
                    com.elogistic.backend.dispatch.internal.CurrentDeliveryConfiguration.class,
                    com.elogistic.backend.orders.internal.PilotBookingConfiguration.class,
                    com.elogistic.backend.orders.internal.TerminalDeliveryConfiguration.class,
                    com.elogistic.backend.orders.internal.StationParcelRoutingConfiguration.class,
                    com.elogistic.backend.pricing.internal.HistoricalTariffServicesConfiguration.class,
                    com.elogistic.backend.finance.internal.PilotFinanceConfiguration.class,
                    CodDispatchConfiguration.class,DestinationDeliveryEligibilityConfiguration.class,
                    DeliveryAssignmentWorkflowConfiguration.class,StationDeliveryReleaseWorkflowConfiguration.class);
            ctx.refresh();
            var physical = ctx.getBean(DestinationDeliveryFacts.class);
            assertSame(source,getField(physical,"source"));
            assertEquals(complete,getField(physical,"enabled"));
            var checks=ctx.getBean(CodDispatchChecks.class);
            for (String owner : java.util.List.of("orders","finance"))
                assertSame(source,getField(getField(checks,owner),"source"));
            assertSame(checks,getField(ctx.getBean(DestinationDeliveryEligibility.class),"cod"));
            assertSame(checks,getField(ctx.getBean(StationDeliveryReleaseCommands.class),"cod"));
            assertEquals(Optional.of(ctx.getBean(DeliveryAssignmentGroups.class)),
                    getField(ctx.getBean(DeliveryAssignmentCommands.class),"groups"));
            assertTrue(ctx.getBeansOfType(CourierCodOperations.class).isEmpty());
            assertTrue(ctx.getBeansOfType(CourierCodReceiptLookup.class).isEmpty());
            if(work!=null)work.accept(ctx.getBean(StationDeliveryReleaseCommands.class));
        }
    }
    // Each isolated JUnit case owns a fresh policy; a long suite is not one business cohort.
    // The standalone Native selector never calls this reset: its original finite window stays fixed.
    public static Instant START;
    public static Instant END;
    private static BusinessCodQuotePolicy.Policy active;
    static { startIndependentTestCase(); }
    public static synchronized void startIndependentTestCase() {
        startIndependentTestCase(null);
    }
    public static synchronized void startIndependentTestCase(Instant batchUntil) {
        START=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS).minusSeconds(60);
        END=batchUntil==null?START.plusSeconds(960):batchUntil;
        active=new BusinessCodQuotePolicy.Policy(BusinessCodQuotePolicy.Edition.BUSINESS_COD_CASH_V1,START,END);
    }
    public static synchronized java.util.function.Function<com.elogistic.backend.pricing.api.BusinessQuotes.CodSelection,Optional<DeliveryRestrictionReads.Policy>> policies(){
        // Existing hosts retain the policy they received, including its original expiry.
        var original=active;
        return BusinessCodQuotePolicy.restrictions("TEST",()->original,Clock.systemUTC());
    }
    public static DeliveryAssignmentCommands assignment(DeliveryAssignments assignments,DestinationDeliveryFacts physical,
            StationParcelRoutingReads routing,DeliveryRestrictionReads restrictions,DeliveryRestrictionReads.Policy policy,
            TerminalDeliveryFacts terminal,CodDispatchChecks cod){
        return new DeliveryAssignmentCommands(assignments,physical,routing,restrictions,policy,terminal,
                Optional.of(new DeliveryAssignmentGroups(cod::requiredGroup,cod::requireComplete)));
    }
    public static StationDeliveryReleaseCommands release(StationDeliveryRelease release,DeliveryAssignments assignments,
            StationParcelReads parcels,StationParcelRoutingReads routing,DeliveryRestrictionReads restrictions,
            DeliveryRestrictionReads.Policy policy,TerminalDeliveryFacts terminal,CodDispatchChecks cod){
        return new StationDeliveryReleaseCommands(release,assignments,parcels,routing,restrictions,policy,terminal,cod);
    }
}
