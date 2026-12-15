package com.elogistic.backend.notifications.internal.infrastructure;

import com.elogistic.backend.notifications.api.ShipmentNotices;
import com.elogistic.backend.notifications.api.ShipmentNotices.*;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Uses the existing Notification domain and transaction infrastructure.
 * Deliberately not a Spring bean/worker: genuine retained-source replay and
 * owning current recipient admission must be integrated before activation. */
public final class JdbcShipmentNotices implements ShipmentNotices {
    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    public JdbcShipmentNotices(DataSource dataSource,Clock clock){
        this.dataSource=Objects.requireNonNull(dataSource);jdbc=new JdbcTemplate(dataSource);jdbc.setFetchSize(100);this.clock=Objects.requireNonNull(clock);
    }
    private void transaction(boolean write){
        if(!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.hasResource(dataSource)
            ||write&&TransactionSynchronizationManager.isCurrentTransactionReadOnly())throw new Failure("NOTICE_TRANSACTION_REQUIRED");
        Connection connection=DataSourceUtils.getConnection(dataSource);
        try{if(connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw new Failure("NOTICE_TRANSACTION_REQUIRED");}
        catch(SQLException unavailable){throw new Failure("NOTICE_UNAVAILABLE");}
        finally{DataSourceUtils.releaseConnection(connection,dataSource);}
    }
    private Instant now(){return clock.instant().truncatedTo(ChronoUnit.MICROS);}
    private record Row(UUID id,Source source,String state,int attempts,Instant retry,Instant created,Instant published,Instant read){
        Notice notice(){return new Notice(id,source.shipmentId(),source.type(),published,read);}
        @Override public String toString(){return "ShipmentNoticeRow[redacted]";}
    }
    private static Instant time(ResultSet r,String column)throws SQLException{Timestamp value=r.getTimestamp(column);return value==null?null:value.toInstant();}
    private static Row row(ResultSet r,int ignored)throws SQLException{
        return new Row(r.getObject("id",UUID.class),new Source(r.getObject("source_event_id",UUID.class),SourceKind.valueOf(r.getString("source_kind")),r.getObject("shipment_id",UUID.class),OwnerKind.valueOf(r.getString("owner_kind")),r.getObject("personal_owner_id",UUID.class),r.getObject("organization_id",UUID.class),r.getObject("facility_id",UUID.class),r.getObject("recipient_account_id",UUID.class),Type.valueOf(r.getString("notice_type"))),r.getString("state"),r.getInt("attempts"),time(r,"next_attempt_at"),time(r,"created_at"),time(r,"published_at"),time(r,"read_at"));
    }
    private void admitted(SourceAdmission admission){Objects.requireNonNull(admission).requireCurrent();transaction(true);}
    @Override public boolean alreadyPublished(SourceAdmission admission,Source event){
        admitted(admission);Objects.requireNonNull(event);
        // PUBLISHED is terminal. Concurrent inbox reads may set read_at only.
        // A miss (including a publication still in flight) takes the locked path.
        var rows=jdbc.query("""
            SELECT * FROM notification.shipment_notice
             WHERE source_event_id=? AND recipient_account_id=? AND notice_type=?
               AND channel='IN_APP' AND state='PUBLISHED'
            """,JdbcShipmentNotices::row,event.eventId(),event.recipientId(),event.type().name());
        boolean current=!rows.isEmpty() && admission.source(event)==Verification.CURRENT
            && admission.recipient(event)==Verification.CURRENT;
        if(current && (rows.size()!=1 || !rows.getFirst().source.equals(event)))throw new Failure("NOTICE_BINDING_CONFLICT");
        admission.requireCurrent();
        return current;
    }
    @Override public UUID enqueue(SourceAdmission admission,Source event){
        admitted(admission);Objects.requireNonNull(event);
        var source=admission.source(event);var recipient=admission.recipient(event);
        if(source==null||recipient==null||source==Verification.UNAVAILABLE||recipient==Verification.UNAVAILABLE)throw new Failure("NOTICE_SOURCE_UNAVAILABLE");
        if(source!=Verification.CURRENT||recipient!=Verification.CURRENT)throw new Failure("NOTICE_NOT_AUTHORIZED");
        Instant now=now();
        jdbc.update("""
            INSERT INTO notification.shipment_notice
             (id,source_event_id,source_kind,shipment_id,owner_kind,personal_owner_id,organization_id,facility_id,recipient_account_id,notice_type,channel,state,attempts,next_attempt_at,created_at)
             VALUES(?,?,?,?,?,?,?,?,?,?,'IN_APP','QUEUED',0,?,?)
             ON CONFLICT(source_event_id,recipient_account_id,notice_type,channel) DO NOTHING
            """,UUID.randomUUID(),event.eventId(),event.kind().name(),event.shipmentId(),event.ownerKind().name(),event.personalOwnerId(),event.organizationId(),event.facilityId(),event.recipientId(),event.type().name(),Timestamp.from(now),Timestamp.from(now));
        var rows=jdbc.query("SELECT * FROM notification.shipment_notice WHERE source_event_id=? AND recipient_account_id=? AND notice_type=? AND channel='IN_APP'",JdbcShipmentNotices::row,event.eventId(),event.recipientId(),event.type().name());
        if(rows.size()!=1||!rows.getFirst().source.equals(event))throw new Failure("NOTICE_BINDING_CONFLICT");
        admission.requireCurrent();return rows.getFirst().id;
    }
    @Override public Outcome publish(SourceAdmission admission,Source event){
        admitted(admission);Objects.requireNonNull(event);
        // Owning locks/current admission precede the notice row lock. No external
        // channel I/O: availability and publication commit in this transaction.
        var source=admission.source(event);var recipient=admission.recipient(event);
        if(source==null||recipient==null)throw new Failure("NOTICE_SOURCE_UNAVAILABLE");
        var rows=jdbc.query("SELECT * FROM notification.shipment_notice WHERE source_event_id=? AND recipient_account_id=? AND notice_type=? AND channel='IN_APP' FOR UPDATE SKIP LOCKED",JdbcShipmentNotices::row,event.eventId(),event.recipientId(),event.type().name());
        if(rows.isEmpty()){admission.requireCurrent();return Outcome.NO_WORK;}
        Row row=rows.getFirst();if(!row.source.equals(event))throw new Failure("NOTICE_BINDING_CONFLICT");
        if(!row.state.equals("QUEUED")||row.retry.isAfter(now())){admission.requireCurrent();return Outcome.NO_WORK;}
        int attempt=row.attempts+1;String state,failure=null;Instant retry=null,published=null;Outcome outcome;
        if(source==Verification.INVALID){state="FAILED";failure="SOURCE_INVALID";outcome=Outcome.FAILED;}
        else if(recipient==Verification.INVALID){state="BLOCKED";failure="RECIPIENT_NOT_AUTHORIZED";outcome=Outcome.BLOCKED;}
        else if(source==Verification.UNAVAILABLE||recipient==Verification.UNAVAILABLE){
            if(attempt>=5){state="FAILED";failure="RETRY_EXHAUSTED";outcome=Outcome.FAILED;}
            else{state="QUEUED";failure=source==Verification.UNAVAILABLE?"SOURCE_UNAVAILABLE":"RECIPIENT_UNAVAILABLE";retry=now().plusSeconds(Math.min(3600,30L<<attempt));outcome=Outcome.RETRY_WAIT;}
        }else{state="PUBLISHED";published=now();outcome=Outcome.PUBLISHED;}
        jdbc.update("UPDATE notification.shipment_notice SET state=?,attempts=?,next_attempt_at=?,failure_class=?,published_at=? WHERE id=?",state,attempt,retry==null?null:Timestamp.from(retry),failure,published==null?null:Timestamp.from(published),row.id);
        admission.requireCurrent();return outcome;
    }
    private record Query(String where,List<Object> args){}
    private Query query(InboxAccess access){
        Objects.requireNonNull(access).requireCurrent();transaction(false);
        var args=new ArrayList<Object>();args.add(Objects.requireNonNull(access.accountId()));args.add(Objects.requireNonNull(access.ownerKind()).name());
        String where="recipient_account_id=? AND owner_kind=? AND state='PUBLISHED'";
        if(access.ownerKind()==OwnerKind.PERSONAL){if(access.organizationId()!=null)throw new Failure("NOTICE_NOT_AUTHORIZED");where+=" AND organization_id IS NULL";}
        else{
            args.add(Objects.requireNonNull(access.organizationId()));where+=" AND organization_id=?";
            if(!access.organizationWide()){
                var sites=Objects.requireNonNull(access.readableFacilities());
                if(sites.isEmpty())throw new Failure("NOTICE_NOT_AUTHORIZED");
                where+=" AND facility_id IN ("+String.join(",",Collections.nCopies(sites.size(),"?"))+")";args.addAll(sites);
            }
        }
        return new Query(where,args);
    }
    @Override public Page list(InboxAccess access,int page){
        if(page<0||page>100000)throw new Failure("VALIDATION_FAILED");
        var q=query(access);var args=new ArrayList<>(q.args);args.add(Math.multiplyExact((long)page,20));
        var rows=jdbc.query("SELECT * FROM notification.shipment_notice WHERE "+q.where+" ORDER BY created_at DESC,id LIMIT 21 OFFSET ?",JdbcShipmentNotices::row,args.toArray());
        for(var row:rows)access.requireShipment(row.source);
        access.requireCurrent();return new Page(rows.stream().limit(20).map(Row::notice).toList(),page,20,rows.size()>20);
    }
    @Override public long unread(InboxAccess access){
        var q=query(access);
        // Verify each currently authorized Shipment, never count stale/foreign
        // rows or turn a source error into a successful zero unread badge.
        long count=0;
        try(var rows=jdbc.queryForStream("SELECT * FROM notification.shipment_notice WHERE "+q.where+" AND read_at IS NULL ORDER BY id",JdbcShipmentNotices::row,q.args.toArray())){
            var items=rows.iterator();while(items.hasNext()){access.requireShipment(items.next().source);count++;}
        }
        access.requireCurrent();return count;
    }
    @Override public Notice markRead(InboxAccess access,UUID noticeId){
        var q=query(access);transaction(true);Objects.requireNonNull(noticeId);
        var args=new ArrayList<>(q.args);args.add(noticeId);
        String select="SELECT * FROM notification.shipment_notice WHERE "+q.where+" AND id=?";
        var visible=jdbc.query(select,JdbcShipmentNotices::row,args.toArray());
        if(visible.size()!=1)throw new Failure("NOTICE_NOT_FOUND");
        // Acquire/recheck owning Shipment authorization before the notice lock;
        // never reverse the Identity/Merchant/Orders -> Notification lock order.
        var published=visible.getFirst();
        access.requireShipment(published.source);
        access.requireCurrent();
        // Published content and a committed read_at are immutable. Only a first
        // read can race another writer and needs the locked recheck below.
        if(published.read!=null)return published.notice();
        var rows=jdbc.query(select+" FOR UPDATE",JdbcShipmentNotices::row,args.toArray());
        if(rows.size()!=1||!rows.getFirst().source.equals(published.source))throw new Failure("NOTICE_NOT_FOUND");var row=rows.getFirst();
        Instant read=row.read;
        if(read==null){read=now();jdbc.update("UPDATE notification.shipment_notice SET read_at=? WHERE id=? AND read_at IS NULL",Timestamp.from(read),row.id);}
        access.requireCurrent();return new Notice(row.id,row.source.shipmentId(),row.source.type(),row.published,read);
    }
}
