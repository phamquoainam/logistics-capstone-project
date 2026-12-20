package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.NativeDetail;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.ReservationBinding;
import com.elogistic.backend.orders.api.PendingCodBookings.Mode;
import com.elogistic.backend.orders.api.PendingCodBookings.Modes;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts.State;
import com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands;
import java.sql.Connection;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

/** TEST wiring and wire contract only. No device, real grants or committed Release in this fixture. */
class NonCodCollectionModeTestHostTests {
    private final UUID assignment = UUID.randomUUID(), shipment = UUID.randomUUID(), parcel = UUID.randomUUID();
    private final Reference ref = new Reference(assignment, 1);
    private final Binding anchor = new Binding(parcel, shipment);
    private final String path = "/api/v1/courier/delivery-assignments/" + assignment
            + "/shipments/" + shipment + "/collection-mode";
    private final String query = "?assignmentVersion=1&parcelId=" + parcel;
    private final MockEnvironment env = new MockEnvironment()
            .withProperty("shipping.pilot.environment", "TEST").withProperty("customer.rollout", "SANDBOX");
    private final CourierDeliveryCompletionCommands commands = mock(CourierDeliveryCompletionCommands.class);
    private final CourierAdmission.Context context = new CourierAdmission.Context(UUID.randomUUID(), UUID.randomUUID(),
            new CourierAdmission.Subject(UUID.randomUUID(), "Test", 1));
    private final Connection connection = mock(Connection.class);
    private boolean revoked;
    private final CourierAdmission courier = new CourierAdmission() {
        @Override public <T> T execute(String token, UUID id, Function<Context,T> work) {
            assertEquals("test", token);
            assertEquals(context.requestId(), id);
            var source = mock(DataSource.class);
            try { when(source.getConnection()).thenReturn(connection); }
            catch (java.sql.SQLException ex) { throw new AssertionError(ex); }
            return new TransactionTemplate(new JdbcTransactionManager(source)).execute(tx -> {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) {
                        if (revoked) throw new SecurityException("not disclosed");
                    }
                });
                return work.apply(context);
            });
        }
        @Override public void requireCurrent(Context issued) { assertSame(context, issued); }
        @Override public void meaningfulAction(Context issued) { fail("read only"); }
    };
    private final Modes nonCod = (actor, item, cod, released) -> {
        assertEquals(anchor, item);
        assertEquals(context.actor().accountId(), actor.accountId());
        released.run();
        return Mode.NON_COD;
    };

    private NonCodCollectionModeTestHost host(Modes modes) {
        return new NonCodCollectionModeTestHost(courier,
                () -> new StaffRequestContext.Request(context.requestId(), "test"), commands, modes, env);
    }
    private MockMvc mvc(Modes modes) {
        env.setActiveProfiles("customer", "postgres", "identity", "bc-non-cod-test");
        return standaloneSetup(host(modes)).build();
    }
    private void deny(MockMvc mvc, int status) throws Exception {
        var response = mvc.perform(get(path + query)).andReturn().getResponse();
        assertEquals(status, response.getStatus());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertEquals(1, JsonMapper.builder().build().readTree(response.getContentAsString()).size());
        assertFalse(response.getContentAsString().contains("not disclosed"));
    }

    @Test void defaultOffAndNoMixedCodConfiguration() {
        try (var ctx = new AnnotationConfigApplicationContext()) {
            ctx.getEnvironment().setActiveProfiles("customer", "postgres", "identity");
            ctx.register(NonCodCollectionModeTestHost.class);
            ctx.refresh();
            assertTrue(ctx.getBeansOfType(NonCodCollectionModeTestHost.class).isEmpty());
        }
        env.setActiveProfiles("customer", "postgres", "identity", "bc-non-cod-test", "prod");
        assertThrows(IllegalStateException.class, () -> host(nonCod));
        env.setActiveProfiles("customer", "postgres", "identity", "bc-non-cod-test");
        env.setProperty("shipping.pilot.environment", "LOCAL");
        assertThrows(IllegalStateException.class, () -> host(nonCod));
        env.setProperty("shipping.pilot.environment", "TEST");
        for (var flag : new String[]{"dispatch", "recovery", "collection"}) {
            String name = "shipping.pilot.cod-" + flag + "-enabled";
            env.setProperty(name, "true");
            assertThrows(IllegalStateException.class, () -> host(nonCod));
            env.setProperty(name, "false");
        }
    }

    @Test void onlyExactReleasedNonCodReturnsFiveFieldsAfterCommit() throws Exception {
        when(commands.detail(any(), eq(ref), eq(anchor)))
                .thenReturn(new NativeDetail(assignment, 1, parcel, shipment, 1, State.NONE, null, null));
        var mvc = mvc(nonCod);
        var response = mvc.perform(get(path + query)).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        var json = JsonMapper.builder().build();
        assertEquals(json.createObjectNode().put("assignmentId", assignment.toString())
                .put("assignmentVersion", 1).put("shipmentId", shipment.toString())
                .put("parcelId", parcel.toString()).put("mode","NON_COD"),
                json.readTree(response.getContentAsString()));
        verify(connection).commit();
        assertEquals(400, mvc.perform(get(path + query + "&parcelId=" + parcel)).andReturn().getResponse().getStatus());
        assertEquals(400, mvc.perform(get(path + query + "&x=1")).andReturn().getResponse().getStatus());
        assertEquals(400, mvc.perform(get(path + query).content("{}")).andReturn().getResponse().getStatus());
        assertEquals(404, mvc.perform(post(path.replace("collection-mode", "cod"))).andReturn().getResponse().getStatus());
        // Reopen after the current courier uploaded the POD but has not confirmed delivery yet.
        var pod = UUID.randomUUID();
        when(commands.detail(any(), eq(ref), eq(anchor)))
                .thenReturn(new NativeDetail(assignment, 1, parcel, shipment, 1, State.NONE, pod, null));
        when(commands.reservationBinding(any(), eq(assignment), eq(parcel), eq(pod)))
                .thenReturn(new ReservationBinding(ref, anchor, pod, 1));
        var reopened = mvc.perform(get(path + query)).andReturn().getResponse();
        assertEquals(200, reopened.getStatus());
        assertEquals("no-store", reopened.getHeader("Cache-Control"));
        assertEquals(json.readTree(response.getContentAsString()), json.readTree(reopened.getContentAsString()));
        verify(connection, times(2)).commit();
        verify(commands, times(2)).detail(any(), eq(ref), eq(anchor));
        verify(commands).reservationBinding(any(), eq(assignment), eq(parcel), eq(pod));
        verifyNoMoreInteractions(commands);
    }

    @Test void rejectsCodMissingReleaseWrongBindingAndLateRevocation() throws Exception {
        deny(mvc((a,b,c,r) -> { c.run(); return Mode.COD; }), 403);
        deny(mvc((a,b,c,r) -> Mode.NON_COD), 503);
        deny(mvc((a,b,c,r) -> { throw new IllegalStateException("not disclosed"); }), 503);
        verifyNoInteractions(commands);
        var mvc = mvc(nonCod);
        when(commands.detail(any(), eq(ref), eq(anchor))).thenReturn(
                new NativeDetail(UUID.randomUUID(), 1, parcel, shipment, 1, State.NONE, null, null),
                new NativeDetail(assignment, 2, parcel, shipment, 1, State.NONE, null, null),
                new NativeDetail(assignment, 1, UUID.randomUUID(), shipment, 1, State.NONE, null, null),
                new NativeDetail(assignment, 1, parcel, UUID.randomUUID(), 1, State.NONE, null, null),
                new NativeDetail(assignment, 1, parcel, shipment, 2, State.DELIVERED, null, null),
                new NativeDetail(assignment, 1, parcel, shipment, 1, State.NONE, null, null));
        for (int i=0; i<5; i++) deny(mvc, 412);
        var pod = UUID.randomUUID();
        when(commands.detail(any(), eq(ref), eq(anchor)))
                .thenReturn(new NativeDetail(assignment, 1, parcel, shipment, 1, State.NONE, pod, null));
        when(commands.reservationBinding(any(), eq(assignment), eq(parcel), eq(pod)))
                .thenReturn(null,
                        new ReservationBinding(new Reference(UUID.randomUUID(), 1), anchor, pod, 1),
                        new ReservationBinding(new Reference(assignment, 2), anchor, pod, 1),
                        new ReservationBinding(ref, new Binding(UUID.randomUUID(), shipment), pod, 1),
                        new ReservationBinding(ref, new Binding(parcel, UUID.randomUUID()), pod, 1),
                        new ReservationBinding(ref, anchor, UUID.randomUUID(), 1),
                        new ReservationBinding(ref, anchor, pod, 2),
                        new ReservationBinding(ref, anchor, pod, 1));
        for (int i=0; i<7; i++) deny(mvc, 412);
        revoked = true;
        deny(mvc, 403);
        verify(connection, never()).commit();
    }
}
