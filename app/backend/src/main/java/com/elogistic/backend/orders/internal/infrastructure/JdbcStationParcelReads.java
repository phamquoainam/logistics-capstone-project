package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Unwired preparation for the approved future caller; reads Orders tables only. */
public final class JdbcStationParcelReads implements StationParcelReads {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    public JdbcStationParcelReads(DataSource source, boolean enabled) {
        this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);this.enabled=enabled;
    }
    private Object current(Access access) {
        Object physical=TransactionSynchronizationManager.getResource(source);
        if(!enabled||access==null||!TransactionSynchronizationManager.isActualTransactionActive()
                ||!(physical instanceof ConnectionHolder))throw unavailable();
        access.requireCurrent(physical);return physical;
    }
    private static void valid(Binding binding) {
        if(binding==null||!id(binding.parcelId())||!id(binding.shipmentId()))throw invalid();
    }
    private static boolean id(UUID id){return id!=null&&!id.equals(new UUID(0,0));}
    private void assignmentPhysical(ConnectionHolder holder,java.sql.Connection connection,Thread thread) {
        if(!enabled||Thread.currentThread()!=thread
                ||!TransactionSynchronizationManager.isActualTransactionActive()
                ||!TransactionSynchronizationManager.isSynchronizationActive()
                ||TransactionSynchronizationManager.getResource(source)!=holder
                ||holder.getConnection()!=connection)throw unavailable();
        try {
            if(connection.getAutoCommit()
                    ||connection.getTransactionIsolation()!=java.sql.Connection.TRANSACTION_READ_COMMITTED)throw unavailable();
        } catch(java.sql.SQLException failure){throw unavailable();}
    }
    @Override public List<Label> deliveryAssignmentLabels(DeliveryAssignmentAccess access,List<Binding> bindings) {
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(access==null||!(resource instanceof ConnectionHolder holder))throw unavailable();
        var connection=holder.getConnection();var thread=Thread.currentThread();
        Runnable current=()->{
            assignmentPhysical(holder,connection,thread);access.requireCurrent(holder);
            assignmentPhysical(holder,connection,thread);
        };
        current.run();
        if(bindings==null||bindings.size()>100)throw invalid();
        var refs=new ArrayList<Binding>();var unique=new HashSet<UUID>();
        for(var binding:bindings){valid(binding);if(!unique.add(binding.parcelId()))throw invalid();refs.add(binding);}
        refs.forEach(access::requireAssigned);current.run();
        var rows=immutableLabelRows(refs);
        current.run();refs.forEach(access::requireAssigned);current.run();
        // The native issuer retains private checks through commit. Never retain
        // its public proof here after the owning callback has expired.
        return rows;
    }
    private Object recordedCurrent(RecordedAccess access) {
        Object physical=TransactionSynchronizationManager.getResource(source);
        if(!enabled||access==null||!TransactionSynchronizationManager.isActualTransactionActive()
                ||!(physical instanceof ConnectionHolder holder))throw unavailable();
        try {
            if(holder.getConnection().getAutoCommit()
                    ||holder.getConnection().getTransactionIsolation()!=java.sql.Connection.TRANSACTION_READ_COMMITTED)throw unavailable();
        } catch(java.sql.SQLException unavailable){throw unavailable();}
        access.requireCurrent(physical);return physical;
    }
    private Object originTransferCurrent(OriginTransferAccess access) {
        Object physical=TransactionSynchronizationManager.getResource(source);
        if(!enabled||access==null||!TransactionSynchronizationManager.isActualTransactionActive()
                ||!(physical instanceof ConnectionHolder holder))throw unavailable();
        try {
            if(holder.getConnection().getAutoCommit()
                    ||holder.getConnection().getTransactionIsolation()!=java.sql.Connection.TRANSACTION_READ_COMMITTED)throw unavailable();
        } catch(java.sql.SQLException unavailable){throw unavailable();}
        access.requireCurrent(physical);return physical;
    }
    private Object expectedTransferCurrent(ExpectedTransferAccess access) {
        Object physical=TransactionSynchronizationManager.getResource(source);
        if(!enabled||access==null||!TransactionSynchronizationManager.isActualTransactionActive()
                ||!(physical instanceof ConnectionHolder holder))throw unavailable();
        try {
            if(holder.getConnection().getAutoCommit()
                    ||holder.getConnection().getTransactionIsolation()!=java.sql.Connection.TRANSACTION_READ_COMMITTED)throw unavailable();
        } catch(java.sql.SQLException unavailable){throw unavailable();}
        access.requireCurrent(physical);return physical;
    }
    @Override public List<Label> expectedTransferLabels(ExpectedTransferAccess access,List<Binding> bindings) {
        Object physical=expectedTransferCurrent(access);
        if(bindings==null||bindings.size()>100)throw invalid();
        var refs=new ArrayList<Binding>();var unique=new HashSet<UUID>();
        for(var binding:bindings){valid(binding);if(!unique.add(binding.parcelId()))throw invalid();refs.add(binding);}
        for(var binding:refs)access.requireExpectedBinding(binding);
        if(refs.isEmpty()){if(expectedTransferCurrent(access)!=physical)throw unavailable();return List.of();}
        List<Object> args=new ArrayList<>();for(var ref:refs){args.add(ref.parcelId());args.add(ref.shipmentId());}
        String predicates=String.join(" OR ",Collections.nCopies(refs.size(),"(p.id=? AND p.shipment_id=?)"));
        var found=jdbc.query("SELECT p.id,p.shipment_id FROM orders.pilot_parcel p JOIN orders.pilot_shipment s ON s.id=p.shipment_id WHERE s.booking_state='CONFIRMED' AND ("+predicates+")",
            (r,n)->{UUID parcel=r.getObject(1,UUID.class);return new Label(parcel,r.getObject(2,UUID.class),PilotLabelRenderer.barcode(parcel));},args.toArray());
        var byId=new HashMap<UUID,Label>();for(var row:found)if(byId.put(row.parcelId(),row)!=null)throw unavailable();
        if(byId.size()!=refs.size())throw unavailable();
        var result=new ArrayList<Label>();
        for(var ref:refs){var row=byId.get(ref.parcelId());if(row==null||!row.shipmentId().equals(ref.shipmentId()))throw unavailable();access.requireExpectedBinding(ref);result.add(row);}
        if(expectedTransferCurrent(access)!=physical)throw unavailable();return List.copyOf(result);
    }
    @Override public List<Label> originTransferLabels(OriginTransferAccess access,List<Binding> bindings) {
        Object physical=originTransferCurrent(access);
        if(bindings==null||bindings.size()>100)throw invalid();
        var refs=new ArrayList<Binding>();var unique=new HashSet<UUID>();
        for(var binding:bindings){valid(binding);if(!unique.add(binding.parcelId()))throw invalid();refs.add(binding);}
        for(var binding:refs)access.requireCommittedBinding(binding);
        if(refs.isEmpty()){if(originTransferCurrent(access)!=physical)throw unavailable();return List.of();}
        List<Object> args=new ArrayList<>();for(var ref:refs){args.add(ref.parcelId());args.add(ref.shipmentId());}
        String predicates=String.join(" OR ",Collections.nCopies(refs.size(),"(p.id=? AND p.shipment_id=?)"));
        var found=jdbc.query("SELECT p.id,p.shipment_id FROM orders.pilot_parcel p JOIN orders.pilot_shipment s ON s.id=p.shipment_id WHERE s.booking_state='CONFIRMED' AND ("+predicates+")",
            (r,n)->{UUID parcel=r.getObject(1,UUID.class);return new Label(parcel,r.getObject(2,UUID.class),PilotLabelRenderer.barcode(parcel));},args.toArray());
        var byId=new HashMap<UUID,Label>();for(var row:found)if(byId.put(row.parcelId(),row)!=null)throw unavailable();
        if(byId.size()!=refs.size())throw unavailable();
        var result=new ArrayList<Label>();
        for(var ref:refs){var row=byId.get(ref.parcelId());if(row==null||!row.shipmentId().equals(ref.shipmentId()))throw unavailable();access.requireCommittedBinding(ref);result.add(row);}
        if(originTransferCurrent(access)!=physical)throw unavailable();return List.copyOf(result);
    }
    @Override public List<Label> recordedLabels(RecordedAccess access,List<Binding> bindings) {
        Object physical=recordedCurrent(access);
        if(bindings==null||bindings.size()>100)throw invalid();
        var refs=new ArrayList<Binding>();var unique=new HashSet<UUID>();
        for(var binding:bindings){valid(binding);if(!unique.add(binding.parcelId()))throw invalid();refs.add(binding);}
        for(var binding:refs)access.requireRecorded(binding);
        if(refs.isEmpty()){if(recordedCurrent(access)!=physical)throw unavailable();return List.of();}
        List<Object> args=new ArrayList<>();for(var ref:refs){args.add(ref.parcelId());args.add(ref.shipmentId());}
        String predicates=String.join(" OR ",Collections.nCopies(refs.size(),"(p.id=? AND p.shipment_id=?)"));
        var found=jdbc.query("SELECT p.id,p.shipment_id FROM orders.pilot_parcel p JOIN orders.pilot_shipment s ON s.id=p.shipment_id WHERE s.booking_state='CONFIRMED' AND ("+predicates+")",
            (r,n)->{UUID parcel=r.getObject(1,UUID.class);return new Label(parcel,r.getObject(2,UUID.class),PilotLabelRenderer.barcode(parcel));},args.toArray());
        var byId=new HashMap<UUID,Label>();for(var row:found)if(byId.put(row.parcelId(),row)!=null)throw unavailable();
        if(byId.size()!=refs.size())throw unavailable();
        var result=new ArrayList<Label>();
        for(var ref:refs){var row=byId.get(ref.parcelId());if(row==null||!row.shipmentId().equals(ref.shipmentId()))throw unavailable();access.requireRecorded(ref);result.add(row);}
        if(recordedCurrent(access)!=physical)throw unavailable();return List.copyOf(result);
    }
    @Override public List<Label> labels(Access access,List<Binding> bindings) {
        Object physical=current(access);
        if(bindings==null||bindings.size()>100)throw invalid();
        var refs=new ArrayList<Binding>();var unique=new HashSet<UUID>();
        for(var binding:bindings){valid(binding);if(!unique.add(binding.parcelId()))throw invalid();refs.add(binding);}
        for(var binding:refs)access.requireHeld(binding);
        if(refs.isEmpty()){access.requireCurrent(physical);return List.of();}
        var result=immutableLabelRows(refs);
        refs.forEach(access::requireHeld);access.requireCurrent(physical);return result;
    }
    /** Shared immutable Orders projection, called only inside an admitted reader. */
    private List<Label> immutableLabelRows(List<Binding> refs) {
        if(refs.isEmpty())return List.of();
        List<Object> args=new ArrayList<>();for(var ref:refs){args.add(ref.parcelId());args.add(ref.shipmentId());}
        String predicates=String.join(" OR ",Collections.nCopies(refs.size(),"(p.id=? AND p.shipment_id=?)"));
        var found=jdbc.query("SELECT p.id,p.shipment_id FROM orders.pilot_parcel p JOIN orders.pilot_shipment s ON s.id=p.shipment_id WHERE s.booking_state='CONFIRMED' AND ("+predicates+")",
            (r,n)->{UUID parcel=r.getObject(1,UUID.class);return new Label(parcel,r.getObject(2,UUID.class),PilotLabelRenderer.barcode(parcel));},args.toArray());
        var byId=new HashMap<UUID,Label>();for(var row:found)if(byId.put(row.parcelId(),row)!=null)throw unavailable();
        if(byId.size()!=refs.size())throw unavailable();
        var result=new ArrayList<Label>();
        for(var ref:refs){var row=byId.get(ref.parcelId());if(row==null||!row.shipmentId().equals(ref.shipmentId()))throw unavailable();result.add(row);}
        return List.copyOf(result);
    }
    @Override public List<Parcel> get(Access access,List<Binding> bindings) {
        Object physical=current(access);
        if(bindings==null||bindings.size()>100)throw invalid();
        var refs=new ArrayList<Binding>();var unique=new HashSet<UUID>();
        for(var binding:bindings){valid(binding);if(!unique.add(binding.parcelId()))throw invalid();refs.add(binding);}
        for(var binding:refs)access.requireHeld(binding);
        if(refs.isEmpty()){access.requireCurrent(physical);return List.of();}
        List<Object> args=new ArrayList<>();for(var ref:refs){args.add(ref.parcelId());args.add(ref.shipmentId());}
        String predicates=String.join(" OR ",Collections.nCopies(refs.size(),"(p.id=? AND p.shipment_id=?)"));
        var found=jdbc.query("SELECT p.id,p.shipment_id,s.booking_state,t.id,t.version,t.event_type,pe.event_id,pe.event_type,"
            +"CASE WHEN pe.occurred_at=t.occurred_at THEN 1 ELSE 0 END,"
            +"(SELECT count(*) FROM orders.pilot_tracking_event e WHERE e.shipment_id=s.id),"
            +"(SELECT count(*) FROM orders.pilot_parcel ap WHERE ap.shipment_id=s.id),"
            +"(SELECT count(*) FROM orders.pilot_parcel ap JOIN orders.pilot_parcel_event ae ON ae.parcel_id=ap.id AND ae.shipment_id=ap.shipment_id WHERE ap.shipment_id=s.id AND ae.event_id=t.id AND ae.event_type=t.event_type AND ae.occurred_at=t.occurred_at) "
            +"FROM orders.pilot_parcel p JOIN orders.pilot_shipment s ON s.id=p.shipment_id "
            +"LEFT JOIN orders.pilot_tracking_event t ON t.shipment_id=s.id "
            +"LEFT JOIN orders.pilot_parcel_event pe ON pe.parcel_id=p.id AND pe.shipment_id=p.shipment_id WHERE "+predicates,
            (r,n)->{
                UUID parcel=r.getObject(1,UUID.class),shipment=r.getObject(2,UUID.class),event=r.getObject(4,UUID.class);
                if(!"CONFIRMED".equals(r.getString(3))||event==null||r.getLong(5)!=1
                    ||!"CARRIER_ACCEPTED_AT_STATION".equals(r.getString(6))||!event.equals(r.getObject(7,UUID.class))
                    ||!r.getString(6).equals(r.getString(8))||r.getInt(9)!=1||r.getLong(10)!=1
                    ||r.getLong(11)<1||r.getLong(11)!=r.getLong(12))throw unavailable();
                return new Parcel(parcel,shipment,PilotLabelRenderer.barcode(parcel),"AT_STATION","AT_STATION",r.getLong(5));
            },args.toArray());
        var byId=new HashMap<UUID,Parcel>();for(var row:found)if(byId.put(row.parcelId(),row)!=null)throw unavailable();
        if(byId.size()!=refs.size())throw unavailable();
        var result=new ArrayList<Parcel>();
        for(var ref:refs){var row=byId.get(ref.parcelId());if(row==null||!row.shipmentId().equals(ref.shipmentId()))throw unavailable();access.requireHeld(ref);result.add(row);}
        access.requireCurrent(physical);return List.copyOf(result);
    }
    @Override public PickupOrigin pickupOrigin(Access access,Binding binding) {
        Object physical=current(access);
        valid(binding);access.requireHeld(binding);
        // V90 binds this exact event to the original receiving receipt by a composite FK.
        var rows=jdbc.query("""
            SELECT t.station_code,t.occurred_at,t.provenance FROM orders.pilot_tracking_event t
            JOIN orders.pilot_parcel_event pe ON pe.event_id=t.id AND pe.shipment_id=t.shipment_id
            WHERE t.shipment_id=? AND pe.parcel_id=? AND t.version=1
              AND t.pickup_receiving_event_id=t.id AND t.source_acceptance_id IS NULL
              AND t.event_type='CARRIER_ACCEPTED_AT_STATION'
              AND pe.event_type=t.event_type AND pe.occurred_at=t.occurred_at
              AND t.environment='TEST' AND t.provenance='SIMULATION'
            """,(r,n)->new PickupOrigin(r.getString(1),r.getTimestamp(2).toInstant(),r.getString(3)),binding.shipmentId(),binding.parcelId());
        if(rows.size()!=1 || rows.getFirst().stationCode()==null || !rows.getFirst().stationCode().matches("[A-Z0-9][A-Z0-9_-]{0,31}"))
            throw unavailable();
        access.requireCurrent(physical);access.requireHeld(binding);
        return rows.getFirst();
    }
    @Override public Optional<Binding> resolve(Access access,String barcode) {
        Object physical=current(access);
        // Decode only the existing canonical label; UUID is a locator, never site authority.
        UUID parcel=PilotLabelRenderer.parcelId(barcode);if(!id(parcel))throw invalid();
        var rows=jdbc.query("SELECT p.id,p.shipment_id FROM orders.pilot_parcel p JOIN orders.pilot_shipment s ON s.id=p.shipment_id WHERE p.id=? AND s.booking_state='CONFIRMED'",
            (r,n)->new Binding(r.getObject(1,UUID.class),r.getObject(2,UUID.class)),parcel);
        if(rows.size()>1)throw unavailable();
        if(!rows.isEmpty())access.requireHeld(rows.getFirst());
        access.requireCurrent(physical);return rows.stream().findFirst();
    }
    private static IllegalStateException unavailable(){return new IllegalStateException("STATION_PARCEL_SOURCE_UNAVAILABLE");}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("STATION_PARCEL_BINDING_INVALID");}
}
