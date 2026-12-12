package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.workflow.internal.*;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import static org.junit.jupiter.api.Assertions.*;

/** Genuine issued-native two-leg PG continuation; not shared-target/Mobile UAT. */
final class ManifestCurrentCustodyPostgresCases {
    static void mixed(AdminOnboardingPostgresFixture fixture,DataSource source,String staffName,String password,UUID driver,UUID hub,UUID destination,
        CurrentLegCommandPostgresCases.Scope scope,List<StationParcelReads.Label> labels,JdbcOperationalStaffAdmission ops,
        JdbcCourierAdmission courier,StationManifestWorkflow manifests,StationSorting.RouteReference route,StationParcelReads parcels)throws Exception{
        assertEquals(2,labels.size());
        var draft=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.commandLeg(c,hub,UUID.randomUUID(),"CREATE",new StationManifest.Command(null,0,route,List.of())));
        var before=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.eligibleLeg(c,hub,route,draft.manifest().id(),null,null,25));assertEquals(2,before.total());
        var moving=before.items().getFirst().reference();var held=labels.stream().filter(l->!l.parcelId().equals(moving.parcelId())).findFirst().orElseThrow();
        var selected=List.of(new StationManifest.Selection(moving.parcelId(),moving.decisionId(),moving.decisionVersion(),moving.handlingVersion()));
        var outgoing=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.commandLeg(c,hub,UUID.randomUUID(),"CREATE",new StationManifest.Command(null,0,route,selected)));
        var sealed=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.commandLeg(c,hub,UUID.randomUUID(),"SEAL",new StationManifest.Command(outgoing.manifest().id(),outgoing.manifest().version(),route,selected)));
        var beans=new StaticListableBeanFactory();beans.addBean("manifestWorkflow",manifests);
        var planning=new LinehaulPlanningWorkflow(ops,courier,new JdbcStationInventory(source,Clock.systemUTC(),true,"TEST"),new JdbcLinehaulPlanning(source,true,"TEST"),parcels,new JdbcOperationsCoverageReads(source,true,"TEST"),true,beans.getBeanProvider(StationManifestWorkflow.class));
        var trip=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->planning.command(c,hub,UUID.randomUUID(),"CREATE",new LinehaulPlanning.Command(null,0,sealed.manifest().id(),sealed.manifest().version(),sealed.manifest().seal().id(),driver)));
        var handover=new LinehaulHandoverWorkflow(ops,courier,new JdbcLinehaulHandover(source,true,"TEST"),parcels,planning);
        UUID id=trip.trip().id();long version=trip.trip().version();
        var seal=new LinehaulHandover.Scan(LinehaulHandover.ScanKind.SEAL,sealed.manifest().seal().id().toString());
        var label=labels.stream().filter(l->l.parcelId().equals(moving.parcelId())).findFirst().orElseThrow();
        for(var scan:List.of(seal,new LinehaulHandover.Scan(LinehaulHandover.ScanKind.PARCEL,label.barcode()))){
            ops.execute("scoped-issued-ops",UUID.randomUUID(),c->handover.command(c,hub,UUID.randomUUID(),LinehaulHandover.Operation.SCAN,new LinehaulHandover.Command(id,version,scan,null)));
            courier.execute("scoped-next-leg-courier",UUID.randomUUID(),c->handover.courierCommand(c,UUID.randomUUID(),LinehaulHandover.Operation.SCAN,new LinehaulHandover.Command(id,version,scan,null)));
        }
        courier.execute("scoped-next-leg-courier",UUID.randomUUID(),c->handover.courierCommand(c,UUID.randomUUID(),LinehaulHandover.Operation.CONFIRM,new LinehaulHandover.Command(id,version,null,new LinehaulHandover.Checklist(true,true))));
        var handed=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->handover.command(c,hub,UUID.randomUUID(),LinehaulHandover.Operation.CONFIRM,new LinehaulHandover.Command(id,version,null,null)));
        var receiving=new LinehaulReceivingWorkflow(ops,courier,new JdbcLinehaulTransport(source,true,"TEST"),new JdbcLinehaulReceiving(source,true,"TEST"),parcels);
        var departed=courier.execute("scoped-next-leg-courier",UUID.randomUUID(),c->receiving.transportCommand(c,UUID.randomUUID(),LinehaulTransport.Operation.DEPART,new LinehaulTransport.Command(id,handed.workspace().trip().version())));
        var arrived=courier.execute("scoped-next-leg-courier",UUID.randomUUID(),c->receiving.transportCommand(c,UUID.randomUUID(),LinehaulTransport.Operation.ARRIVE,new LinehaulTransport.Command(id,departed.workspace().trip().version())));
        long at=arrived.workspace().trip().version();
        for(var scan:List.of(new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,sealed.manifest().seal().id().toString()),new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.PARCEL,label.barcode())))
            ops.execute("scoped-issued-ops",UUID.randomUUID(),c->receiving.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.SCAN,new LinehaulReceiving.Command(id,at,scan,null,null)));
        var observed=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->receiving.receivingDetail(c,destination,id));
        var scans=observed.scans().stream().map(LinehaulReceiving.ObservedScan::id).sorted().toList();
        var received=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->receiving.receivingCommand(c,destination,UUID.randomUUID(),LinehaulReceiving.Operation.CONFIRM,new LinehaulReceiving.Command(id,at,null,scans,null)));
        assertEquals("RECEIVED",received.workspace().trip().state());assertEquals(List.of(moving.parcelId()),received.workspace().destinationHeldParcelIds());
        var snapshot=snapshot(fixture);
        assertTrue(ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.detail(c,hub,draft.manifest().id())).manifest().items().isEmpty());
        var exact=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.eligibleLeg(c,hub,route,draft.manifest().id(),held.barcode(),null,25));assertEquals(1,exact.total());assertEquals(held.parcelId(),exact.items().getFirst().reference().parcelId());
        // Causal regression: old unfiltered SQL returns the moved historical
        // sorting row, so the retained requireHeld guard rejects the whole page.
        var all=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.eligibleLeg(c,hub,route,draft.manifest().id(),null,null,25));
        assertEquals(1,all.total());assertEquals(exact.items(),all.items());assertNull(all.nextAfter());
        var one=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.eligibleLeg(c,hub,route,draft.manifest().id(),null,null,1));assertEquals(all.items(),one.items());assertEquals(1,one.total());assertNull(one.nextAfter());
        var end=ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.eligibleLeg(c,hub,route,draft.manifest().id(),null,held.parcelId(),1));assertTrue(end.items().isEmpty());assertEquals(1,end.total());assertNull(end.nextAfter());
        assertThrows(RuntimeException.class,()->ops.execute("scoped-issued-ops",UUID.randomUUID(),c->manifests.eligibleLeg(c,UUID.randomUUID(),route,null,null,null,25)));
        if(Boolean.getBoolean("test.manifest.held-web-main")){
            verifyBrowser(fixture,staffName,password,hub,draft.manifest(),held,label,scope.until());
        }
        assertEquals(snapshot,snapshot(fixture),"Read projection must not repair custody, historical sorting, allocation or receipts");
    }

    private static void verifyBrowser(AdminOnboardingPostgresFixture fixture,String staffName,String password,UUID hub,
            StationManifest.Snapshot draft,StationParcelReads.Label held,StationParcelReads.Label moved,Instant until)throws Exception{
        assertTrue(Boolean.getBoolean("test.pod.full-application"));
        var web=Path.of("../../app/frontend/web").toAbsolutePath().normalize();
        var hubCode=CourierNativeAuthOnlyFixture.read(fixture,"SELECT code FROM dispatch.carrier_site WHERE id='"+hub+"'::uuid");
        try(var prepared=CourierNativeHttpsPreparation.forRun();
            var smtp=new CustomerSmtpTestInbox(0,false,false,250,null,120000);
            var frontend=new CourierNativeOpsWebHost(prepared,web,until)){
            assertNotNull(prepared.jar);
            var properties=LinehaulRoutedReceivingMainBrowserPostgresCases.properties(fixture,web,prepared,frontend,smtp);
            try(var process=CourierCompletionFullBackendProcess.start(properties,prepared.directory,prepared.tls(),prepared.origin.toString())){
                prepared.ready(until);
                frontend.start(process::isAlive);
                S003CustomerBrowserRuntime.verifyExistingOpsPage(prepared,frontend.origin(),smtp,
                    S003CustomerBrowserRuntime.ExistingOpsPage.MANIFEST_CUSTODY,
                    Map.of("email",staffName,"password",password,"siteId",hub,"siteCode",hubCode,
                        "manifestId",draft.id(),"manifestCode",draft.code(),"heldBarcode",held.barcode(),
                        "heldParcelId",held.parcelId(),"movedBarcode",moved.barcode()));
                assertTrue(process.isAlive());
                prepared.requireCurrent();
            }finally{properties.clear();}
        }
    }
    private static Map<String,String> snapshot(AdminOnboardingPostgresFixture fixture)throws Exception{
        var values=new TreeMap<String,String>();
        try(var c=fixture.database().migrationConnection();var q=c.createStatement()){
            q.execute("SET ROLE "+fixture.database().owner());
            for(String table:List.of("pilot_custody","station_sort_current","station_sort_decision","station_parcel_allocation","station_manifest","station_manifest_revision","station_manifest_item","station_manifest_seal","station_command_receipt","station_command_audit","custody_movement"))
                try(var rows=q.executeQuery("SELECT coalesce(md5(jsonb_agg(to_jsonb(x) ORDER BY to_jsonb(x)::text)::text),'EMPTY') FROM dispatch."+table+" x")){assertTrue(rows.next());values.put(table,rows.getString(1));}
        }
        return values;
    }
}
