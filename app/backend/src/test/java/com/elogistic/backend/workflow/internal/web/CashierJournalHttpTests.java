package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.finance.api.CashierClosings;
import com.elogistic.backend.finance.api.CashierRemittanceReads;
import com.elogistic.backend.finance.api.CashierRemittanceReads.*;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.RemittanceHolders;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import com.elogistic.backend.workflow.internal.CashierClosingWorkflow;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class CashierJournalHttpTests {
    private final UUID station = UUID.randomUUID(), actor = UUID.randomUUID(), courier = UUID.randomUUID(),
            pending = UUID.randomUUID(), counted = UUID.randomUUID(), receipt = UUID.randomUUID();
    private final String path = "/api/v1/finance-operations/sites/" + station + "/remittances/journal";
    private final Instant now = Instant.parse("2026-12-17T04:00:00.123456Z");
    private final Desk desk = new Desk(station, new Reference(UUID.randomUUID(), 2),
            new Reference(UUID.randomUUID(), 1), now.minusSeconds(60), now.plusSeconds(60));
    private final Totals totals = new Totals(2,1,1,50000,50000,20000,29000,29000,1000,0);
    private final Request first = new Request(pending, now, courier, 1, 20000, 20000, Optional.empty());
    private final Request last = new Request(counted, now.minusSeconds(1), courier, 1, 30000, 30000,
            Optional.of(new Count(receipt, now, 29000, 29000, 1000, 0, 1)));
    private final Object holder = new Object();
    private boolean revoked, late;
    private RemittanceStations.Action expected = RemittanceStations.Action.CASHIER_HISTORY;
    private final CashierClosings closing = mock(CashierClosings.class);
    private final String origin = "https://test.invalid";
    private final String input = """
            {"desk":null,"filter":"ALL","courier":null,"after":null,"limit":1}""";
    private final MockEnvironment env = new MockEnvironment().withProperty("shipping.pilot.environment", "TEST")
            .withProperty("customer.rollout", "SANDBOX").withProperty("identity.finance-charges.enabled", "true")
            .withProperty("identity.finance-charges.environment", "TEST").withProperty("customer.security.origin", origin);
    private final StaffRequestContext requests = () -> new StaffRequestContext.Request(UUID.randomUUID(), "private");
    private final CashierRemittanceReads reads = mock(CashierRemittanceReads.class);
    private final CashierAdmission sessions = new CashierAdmission() {
        public <T> T execute(String token, UUID id, Function<Session,T> work) {
            assertEquals("private", token);
            var value = work.apply(new Session() {
                public UUID accountId() { return actor; }
                public UUID requestId() { return id; }
                public UUID sessionId() { return UUID.randomUUID(); }
                public long securityVersion() { return 3; }
                public void requireCurrent(Object resource) { assertSame(holder, resource); }
            });
            if (late) throw new SecurityException(input);
            return value;
        }
    };
    private final RemittanceStations stations = new RemittanceStations() {
        public <T> T withStation(Actor who, UUID site, Action action, Function<Proof,T> work) {
            assertTrue(who.cashier());
            assertEquals(expected, action);
            who.requireCurrent(holder);
            if (!station.equals(site)) throw new SecurityException();
            return work.apply((resource, operation, account, target, permission) -> {
                assertSame(holder, resource);
                assertEquals(action, operation);
                assertEquals(actor, account);
                assertEquals(station, target);
                if (action == Action.CLOSE) assertTrue(Set.of("COD_CASHIER_READ","COD_CASHIER_CLOSE").contains(permission));
                else assertEquals("COD_CASHIER_READ", permission);
                if (revoked) throw new SecurityException();
            });
        }
    };
    private final RemittanceWorkflow workflow = new RemittanceWorkflow(mock(CourierAdmission.class), sessions, stations);

    private final CashierClosingWorkflow closings = new CashierClosingWorkflow() {
        public <T> T review(String token, UUID request, UUID stationId, RemittanceWorkflow.Work<T> work) {
            return workflow.cashier(token, request, stationId, RemittanceAccess.Action.CLOSE, work);
        }
        public <T> T confirm(String token, UUID request, UUID stationId, UUID key, RemittanceWorkflow.Work<T> work) {
            assertNotNull(key);
            return workflow.cashier(token, request, stationId, RemittanceAccess.Action.CLOSE, work);
        }
        public <T> T receipt(String token, UUID request, UUID stationId, UUID key, RemittanceWorkflow.Work<T> work) {
            assertNotNull(key);
            return workflow.cashier(token, request, stationId, RemittanceAccess.Action.CASHIER_HISTORY, work);
        }
    };

    CashierJournalHttpTests() {
        when(reads.current(any(), eq(actor), eq(station))).thenAnswer(call -> {
            RemittanceAccess.Action.CASHIER_HISTORY.requireScope(holder, call.getArgument(0), actor, station);
            return desk;
        });
        when(reads.list(any(), eq(actor), eq(desk), eq(Optional.empty()), eq(Filter.ALL), eq(Optional.empty()), eq(1)))
                .thenReturn(new Page(desk, totals, List.of(first), Optional.of(pending)));
    }

    private MockHttpServletRequestBuilder call(String url, String body) {
        return post(url).secure(true).header("Origin", origin).header("X-CSRF-Token", "proof")
                .header("Authorization", "Bearer private").contentType("application/json").content(body);
    }

    private JsonNode read(MockHttpServletRequestBuilder call, int status) throws Exception {
        var mvc = standaloneSetup(new CashierJournalHttp(requests, workflow, reads, env),
                new CashierClosingHttp(requests, closings, closing, env)).build();
        var response = mvc.perform(call).andReturn().getResponse();
        assertEquals(status, response.getStatus());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        var body = response.getContentAsString();
        for (var secret : List.of("private", actor.toString(), station.toString(), "proof"))
            assertFalse(body.contains(secret));
        var json = JsonMapper.builder().build().readTree(body);
        if (status != 200) assertEquals(Set.of("code"), json.propertyNames());
        return json;
    }

    @Test void readsOwnOpenDeskAndPreservesTotalsAcrossPages() throws Exception {
        var page = read(call(path,input), 200);
        assertEquals(Set.of("desk","requests","totals","nextAfter"), page.propertyNames());
        assertEquals(Set.of("shift","assignment","start","end"), page.get("desk").propertyNames());
        var row = page.get("requests").get(0);
        assertEquals(Set.of("requestId","courierId","recordedAt","collections","dueVnd","declaredVnd","count"), row.propertyNames());
        assertTrue(row.get("count").isNull());
        assertEquals(pending.toString(), page.get("nextAfter").asString());
        when(reads.list(any(), eq(actor), eq(desk), eq(Optional.empty()), eq(Filter.ALL), eq(Optional.of(pending)), eq(1)))
                .thenReturn(new Page(desk, totals, List.of(last), Optional.empty()));
        var next = read(call(path, input.replaceFirst("null", page.get("desk").toString())
                .replace("\"after\":null", "\"after\":\"" + pending + "\"")), 200);
        assertEquals(page.get("totals"), next.get("totals"));
        assertTrue(next.get("nextAfter").isNull());
        var result = next.get("requests").get(0).get("count");
        assertEquals(Set.of("receiptId","recordedAt","countedVnd","acceptedVnd","outstandingVnd","excessVnd",
                "discrepancies"), result.propertyNames());
        assertEquals(receipt.toString(), result.get("receiptId").asString());
        assertEquals(1000, result.get("outstandingVnd").intValue());
    }

    @Test void stationPermissionAndLateRevocationPreventDisclosure() throws Exception {
        read(call(path.replace(station.toString(), UUID.randomUUID().toString()),input),403);
        verifyNoInteractions(reads);
        revoked = true;
        read(call(path,input),403);
        revoked = false;
        late = true;
        read(call(path,input),403);
    }

    @Test void rejectsUntrustedParametersAndTransportBeforeFinance() throws Exception {
        for (var bad : List.of(input.replace(":1}",":26}"),input.replace(":1}",":0}"),
                input.replace("ALL","ANY"), input.replace("\"after\":null","\"after\":\""+pending+"\""),
                input.replace("{","{\"cashier\":null,"),input.replace("{","{\"filter\":\"ALL\","),
                input.replace("null","{}"))) read(call(path,bad),400);
        read(call(path+"?key=x",input),400);
        read(call(path,input).header("Idempotency-Key","x"),400);
        read(call(path,input).secure(false),403);
        read(call(path,input).header("Origin","https://other.invalid"),403);
        read(call(path,input).header("X-CSRF-Token","proof"),403);
        read(post(path).secure(true).contentType("application/json").content(input),403);
        verifyNoInteractions(reads);
    }

    @Test void rejectsChangedAssignmentForeignRowsAndUnsafeTotals() throws Exception {
        var binding = read(call(path,input),200).get("desk").toString();
        read(call(path,input.replaceFirst("null",binding.replace(desk.assignment().id().toString(),
                UUID.randomUUID().toString()))),503);
        var filtered = input.replace("ALL","DISCREPANCY").replace("\"courier\":null","\"courier\":\""+courier+"\"");
        when(reads.list(any(),eq(actor),eq(desk),eq(Optional.of(courier)),eq(Filter.DISCREPANCY),eq(Optional.empty()),eq(1)))
                .thenReturn(new Page(desk, totals, List.of(last), Optional.empty()))
                .thenReturn(new Page(desk, totals, List.of(first), Optional.empty()))
                .thenReturn(new Page(desk, new Totals(2,1,1,Long.MAX_VALUE,0,0,0,0,0,0),List.of(),Optional.empty()));
        read(call(path,filtered),200);
        read(call(path,filtered),503);
        read(call(path,filtered),503);
    }

    @Test void reviewAndCloseMatchDeskAndLookupCannotWrite() throws Exception {
        var binding = read(call(path,input),200).get("desk");
        var body = "{\"desk\":" + binding + "}";
        var seal = "a".repeat(64);
        var key = UUID.randomUUID();
        var closed = new Desk(station, new Reference(desk.shift().id(), 3), desk.assignment(), desk.start(), desk.end());
        var command = "{\"desk\":" + binding + ",\"confirmed\":true,\"fingerprint\":\"" + seal + "\"}";
        var countedAll = new Totals(1,0,1,30000,30000,0,29000,29000,1000,0);
        when(closing.review(any(),eq(actor),eq(desk))).thenAnswer(c -> {
            RemittanceAccess.Action.CLOSE.requireScope(holder, c.getArgument(0), actor, station);
            return new CashierClosings.Review(desk, countedAll, seal);
        });
        when(closing.confirm(any(),eq(actor),eq(desk),eq(key),eq(seal))).thenReturn(closed);
        when(closing.receipt(any(),eq(actor),eq(desk),eq(key),eq(seal))).thenReturn(closed);
        String url = path.replace("journal","closing/");
        expected = RemittanceStations.Action.CLOSE;
        var review = read(call(url+"review",body),200);
        assertEquals(Set.of("desk","totals","fingerprint"),review.propertyNames());
        assertEquals(1000,review.get("totals").get("shortageVnd").intValue());
        assertEquals(seal,review.get("fingerprint").asString());
        var result = read(call(url+"confirm",command).header("Idempotency-Key",key),200);
        assertEquals(binding.propertyNames(),result.propertyNames());
        assertEquals(3,result.get("shift").get("version").intValue());
        expected = RemittanceStations.Action.CASHIER_HISTORY;
        assertEquals(result, read(call(url+"receipt",command).header("Idempotency-Key",key),200));
        verify(closing).confirm(any(),eq(actor),eq(desk),eq(key),eq(seal));
        verify(closing).receipt(any(),eq(actor),eq(desk),eq(key),eq(seal));
        when(closing.receipt(any(),eq(actor),eq(desk),eq(key),eq(seal))).thenReturn(desk);
        read(call(url+"receipt",command).header("Idempotency-Key",key),503);
    }

    @Test void denyAmbiguousClosePendingFundsAndLateRevocation() throws Exception {
        var binding = read(call(path,input),200).get("desk");
        var body = "{\"desk\":" + binding + "}";
        var seal = "b".repeat(64);
        var command = "{\"desk\":" + binding + ",\"confirmed\":true,\"fingerprint\":\"" + seal + "\"}";
        String url = path.replace("journal","closing/");
        var key = UUID.randomUUID();
        read(call(url+"review",body).header("Idempotency-Key",key),400);
        read(call(url+"review",body).queryParam("station","extra"),400);
        read(call(url+"review",body).secure(false),403);
        for (String value : List.of(command.replace("true","false"), command.replace(seal,"bad"),
                command.replace("\"confirmed\"", "\"amount\":1,\"confirmed\""),
                command.replace(desk.start().toString(), "yesterday")))
            read(call(url+"confirm",value).header("Idempotency-Key",key),400);
        verifyNoInteractions(closing);
        expected = RemittanceStations.Action.CLOSE;
        when(closing.review(any(),eq(actor),eq(desk))).thenAnswer(c -> {
            RemittanceAccess.Action.CLOSE.requireScope(holder, c.getArgument(0), actor, station);
            return new CashierClosings.Review(desk, totals, seal);
        });
        read(call(url+"review",body),503);
        revoked = true;
        read(call(url+"review",body),403);
        revoked = false;
        late = true;
        when(closing.review(any(),eq(actor),eq(desk))).thenReturn(new CashierClosings.Review(desk,
                new Totals(1,0,0,1,1,0,1,1,0,0), seal));
        read(call(url+"review",body),403);
    }

    @Test void journalRequiresSeparateTestOptIn() {
        for (String profile : List.of("test","production","prod","migration","demo")) {
            try (var context = new AnnotationConfigApplicationContext()) {
                context.getEnvironment().setActiveProfiles("identity","postgres","customer","test",profile);
                if (!profile.equals("test")) context.getEnvironment().getPropertySources().addFirst(
                        new org.springframework.core.env.MapPropertySource("test", Map.of("shipping.pilot.cashier-journal-enabled","true",
                                "shipping.pilot.cashier-closing-enabled","true")));
                context.register(CashierJournalHttp.class, CashierClosingHttp.class);
                context.refresh();
                assertTrue(context.getBeansOfType(CashierJournalHttp.class).isEmpty());
                assertTrue(context.getBeansOfType(CashierClosingHttp.class).isEmpty());
            }
        }
        env.setProperty("identity.finance-charges.environment","LOCAL");
        assertThrows(IllegalStateException.class, () -> new CashierJournalHttp(requests, workflow, reads, env));
    }
    @Test void cashierHolderUsesCloseAuthorityForBothStatementAndReceipt() throws Exception {
        expected = RemittanceStations.Action.CLOSE;
        env.withProperty("identity.courier-native.enabled","true")
                .withProperty("identity.courier-native.environment","TEST");
        var url=path.replace("/journal","/holder");
        var key=UUID.randomUUID();
        var payload="""
                {"shiftId":"%s","shiftVersion":2,"shiftAssignmentId":"%s","shiftAssignmentVersion":1,
                 "requestId":"%s","collectionId":"%s","holder":"CASHIER"}"""
                .formatted(desk.shift().id(), desk.assignment().id(), pending, UUID.randomUUID());
        var web=mock(RemittanceHolders.class);
        var result=new RemittanceHolders.Receipt(receipt,RemittanceHolders.Holder.CASHIER,now);
        when(web.declare(any(),any(),eq(actor),eq(station),eq(key),any())).thenReturn(result);
        when(web.receipt(any(),any(),eq(actor),eq(station),eq(key),any())).thenReturn(result);
        var calls = new ArrayList<RemittanceWorkflow.HolderOperation>();
        var readOnly = mock(CashierAdmission.class);
        var journalOnly = new RemittanceWorkflow(mock(CourierAdmission.class), readOnly, stations);
        var mvc=standaloneSetup(new RemittanceHolderHttp(mock(StaffRequestContext.class),requests,journalOnly,
                (operation,site,original) -> {
                    if (!station.equals(site) || !key.equals(original)) throw new SecurityException();
                    calls.add(operation);
                    return sessions;
                },
                mock(RemittanceHolders.class),web,(action,user,site,access)->{
                    assertEquals(RemittanceAccess.Action.CLOSE,action);
                    action.requireScope(holder,access,user,site);
                    return (r,s,c,k)->{};
                },env)).build();
        for (String suffix:List.of("","/receipt")) {
            var response=mvc.perform(call(url+suffix,payload).header("Idempotency-Key",key)).andReturn().getResponse();
            assertEquals(200,response.getStatus());
            assertEquals("no-store",response.getHeader("Cache-Control"));
            var data=JsonMapper.builder().build().readTree(response.getContentAsString());
            assertEquals(Set.of("receiptId","holder","recordedAt"),data.propertyNames());
            assertEquals("CASHIER",data.get("holder").asString());
        }
        assertEquals(List.of(RemittanceWorkflow.HolderOperation.DECLARE, RemittanceWorkflow.HolderOperation.RECEIPT), calls);
        verifyNoInteractions(readOnly);
        assertEquals(403,mvc.perform(call(url,payload).header("Idempotency-Key",UUID.randomUUID()))
                .andReturn().getResponse().getStatus());
        assertEquals(403,mvc.perform(call(url.replace(station.toString(),UUID.randomUUID().toString()),payload)
                .header("Idempotency-Key",key)).andReturn().getResponse().getStatus());
        verify(web).declare(any(),any(),eq(actor),eq(station),eq(key),any());
        verify(web).receipt(any(),any(),eq(actor),eq(station),eq(key),any());
        assertEquals(403,mvc.perform(call(url,payload).secure(false).header("Idempotency-Key",key))
                .andReturn().getResponse().getStatus());
        assertEquals(403,mvc.perform(call(url,payload).header("X-CSRF-Token","duplicate").header("Idempotency-Key",key))
                .andReturn().getResponse().getStatus());
        revoked=true;
        assertEquals(403,mvc.perform(call(url+"/receipt",payload).header("Idempotency-Key",key))
                .andReturn().getResponse().getStatus());
        verifyNoMoreInteractions(web);
    }
}
