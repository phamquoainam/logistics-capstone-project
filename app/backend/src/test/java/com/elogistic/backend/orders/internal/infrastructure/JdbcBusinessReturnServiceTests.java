package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads.DropOff;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Route;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Selection;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.pricing.api.HistoricalTariffServices;
import com.elogistic.backend.pricing.api.HistoricalTariffServices.Service;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class JdbcBusinessReturnServiceTests {
    private final JdbcDataSource source = new JdbcDataSource();
    private final String version = "BOOKED-V1";

    JdbcBusinessReturnServiceTests() {
        source.setURL("jdbc:h2:mem:"+UUID.randomUUID());
    }

    @Test void outboundAreasAndServiceStayBoundToTheApprovedSelection() {
        var shipment = UUID.randomUUID();
        var items = java.util.List.of(new Binding(UUID.randomUUID(), shipment), new Binding(UUID.randomUUID(), shipment));
        var selection = new Selection(new Revision(UUID.randomUUID(), 2), shipment, items);
        var route = new Route(selection, new Revision(UUID.randomUUID(), 1), UUID.randomUUID(),
                new DropOff(new Revision(UUID.randomUUID(), 1)));
        var raw = """
                {"id":"%s","tariffVersion":"BOOKED-V1","route":{"originCode":"AREA-A","destinationCode":"AREA-B",
                "datasetVersion":"DATA-V3","classification":"INTER","dropOffCode":"ST-A"}}
                """.formatted(route.quoteId());
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(status -> {
            var resource = TransactionSynchronizationManager.getResource(source);
            var reader = new JdbcBusinessReturnService(source,"TEST",()->true,(proof, requested) -> {
                proof.requireCurrent(resource);
                assertEquals(version, requested);
                return new Service(requested, "BOOKED_SERVICE");
            });
            var issued = reader.project(resource, route, raw);
            assertEquals(new JdbcBusinessReturnService.BookedRoute(selection, "BOOKED_SERVICE",
                    "DATA-V3","AREA-A","AREA-B"), issued.booked());
            assertNotEquals(issued, reader.project(resource, route, raw.replace("DATA-V3", "DATA-V4")));
            assertNotEquals(issued, reader.project(resource, route, raw.replace("AREA-A", "AREA-C")));
            assertFalse(issued.booked().toString().contains("AREA-A"));
            for (String bad : new String[]{raw.replace("DATA-V3",""), raw.replace("originCode","source"),
                    raw.replace("\"AREA-B\"","null"), raw.replace(route.quoteId().toString(),UUID.randomUUID().toString())}) {
                assertThrows(IllegalStateException.class, () -> reader.project(resource, route, bad));
            }
            var stale = new Selection(new Revision(selection.authorization().id(), 3), shipment, items);
            var other = new Route(stale, route.preparation(), route.quoteId(), route.origin());
            assertThrows(IllegalStateException.class, () -> reader.project(resource, other, raw));
        });
    }

    @Test void originalVersionOnlyOnTheIssuedThreadAndResource() {
        var escaped = new AtomicReference<HistoricalTariffServices.Access>();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.executeWithoutResult(status -> {
            var resource = TransactionSynchronizationManager.getResource(source);
            var service = JdbcBusinessReturnService.resolve((proof, requested) -> {
                assertEquals(version, requested);
                proof.requireCurrent(resource);
                escaped.set(proof);
                assertThrows(IllegalStateException.class, () -> proof.requireCurrent(new Object()));
                CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class,
                        () -> proof.requireCurrent(resource))).join();
                return new Service(requested, "ORIGINAL_SERVICE");
            }, resource, source, version);
            assertEquals("ORIGINAL_SERVICE", service.serviceCode());
            assertThrows(IllegalStateException.class, () -> escaped.get().requireCurrent(resource));
        });
    }

    @Test void missingOrIncompatibleSourcesNeverSelectADefaultService() {
        assertThrows(IllegalStateException.class, () ->
                new JdbcBusinessReturnService(source, "LOCAL", () -> true, (a,v) -> fail()));
        assertThrows(IllegalStateException.class, () ->
                JdbcBusinessReturnService.resolve((a,v) -> fail(), new Object(), source, version));
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(status -> {
            var resource = TransactionSynchronizationManager.getResource(source);
            for (var bad : new Service[]{null, new Service("LATEST","ROAD"), new Service(version,null),
                    new Service(version,""), new Service(version,"bad service")}) {
                assertThrows(IllegalStateException.class, () ->
                        JdbcBusinessReturnService.resolve((a,v) -> bad, resource, source, version));
            }
            for (String invalid : new String[]{null, "", "  ", "A".repeat(65)}) {
                assertThrows(IllegalStateException.class, () ->
                        JdbcBusinessReturnService.resolve((a,v) -> fail(), resource, source, invalid));
            }
        });
    }
}
