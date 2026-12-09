package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.identity.api.customer.CustomerRecipientEligibility;
import com.elogistic.backend.merchant.api.customer.ShipmentNoticeRecipients;
import com.elogistic.backend.notifications.api.ShipmentNotices;
import com.elogistic.backend.orders.api.ShipmentNoticeBindings;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Genuine retained-source -> owning scope -> Identity -> Merchant -> inbox
 * composition. No human context, synthetic authority, source mutation or issuer. */
public final class RetainedShipmentNotices {
    private final DataSource source;
    private final LinehaulOccurrences occurrences;
    private final ShipmentNoticeBindings shipments;
    private final ShipmentNoticeRecipients recipients;
    private final CustomerRecipientEligibility identity;
    private final ShipmentNotices notices;
    private final boolean lifecycle;
    public RetainedShipmentNotices(DataSource source,LinehaulOccurrences occurrences,ShipmentNoticeBindings shipments,
        ShipmentNoticeRecipients recipients,CustomerRecipientEligibility identity,ShipmentNotices notices) {
        this(source,occurrences,shipments,recipients,identity,notices,false);
    }
    public RetainedShipmentNotices(DataSource source,LinehaulOccurrences occurrences,ShipmentNoticeBindings shipments,
        ShipmentNoticeRecipients recipients,CustomerRecipientEligibility identity,ShipmentNotices notices,boolean lifecycle) {
        this.source=Objects.requireNonNull(source);this.occurrences=Objects.requireNonNull(occurrences);
        this.shipments=Objects.requireNonNull(shipments);this.recipients=Objects.requireNonNull(recipients);
        this.identity=Objects.requireNonNull(identity);this.notices=Objects.requireNonNull(notices);
        this.lifecycle=lifecycle;
    }
    boolean usesLifecycleSource(){return lifecycle;}
    private static boolean id(UUID value){return value!=null&&!value.equals(new UUID(0,0));}
    private static ShipmentNotices.Failure unavailable(){return new ShipmentNotices.Failure("NOTICE_SOURCE_UNAVAILABLE");}
    private record Physical(Object resource,Connection connection) {}
    private Physical physical(){
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!(resource instanceof ConnectionHolder holder)||!TransactionSynchronizationManager.isActualTransactionActive()
            ||!TransactionSynchronizationManager.isSynchronizationActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))throw unavailable();
        try{
            Connection connection=holder.getConnection();
            if(connection.getAutoCommit()||connection.isReadOnly()||connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw unavailable();
            return new Physical(resource,connection);
        }catch(SQLException failed){throw unavailable();}
    }
    private record Event(UUID id,long position,UUID shipmentId,List<UUID> parcelIds,
                         LinehaulOccurrences.LifecycleType type,java.time.Instant occurredAt,String siteCode,UUID tripId,UUID movementId,
                         LinehaulOccurrences.CauseKind causeKind,UUID causeId){}
    private Event find(UUID event){
        if(!id(event))throw unavailable();
        try{
            if(lifecycle){var found=occurrences.findLifecycle(event);if(found==null)throw unavailable();
                var e=found.filter(value->event.equals(value.id())).orElseThrow(RetainedShipmentNotices::unavailable);
                return new Event(e.id(),e.position(),e.shipmentId(),e.parcelIds(),e.type(),e.occurredAt(),e.siteCode(),e.tripId(),e.movementId(),e.causeKind(),e.causeId());}
            var found=occurrences.find(event);if(found==null)throw unavailable();
            var e=found.filter(value->event.equals(value.id())).orElseThrow(RetainedShipmentNotices::unavailable);
            return new Event(e.id(),e.position(),e.shipmentId(),e.parcelIds(),e.type()==LinehaulOccurrences.Type.HANDOVER_CONFIRMED?LinehaulOccurrences.LifecycleType.HANDOVER_CONFIRMED:null,
                e.occurredAt(),e.siteCode(),e.tripId(),e.movementId(),LinehaulOccurrences.CauseKind.OUTBOUND_HANDOVER,e.movementId());
        }
        catch(LinehaulOccurrences.Unavailable failed){throw unavailable();}
    }
    /** A live retained-source probe, never storage/flag-only inbox readiness. */
    public void requireSourcesAvailable(){
        Physical before=physical();
        try{
            int size;
            if(lifecycle){var page=occurrences.readLifecycle(0,1);if(page==null)throw unavailable();size=page.items().size();}
            else{var page=occurrences.read(0,1);if(page==null)throw unavailable();size=page.items().size();}
            Physical after=physical();
            if(size>1||before.resource()!=after.resource()||before.connection()!=after.connection())throw unavailable();
        }catch(LinehaulOccurrences.Unavailable failed){throw unavailable();}
    }
    private final class Frame {
        final Physical physical=physical();final Thread thread=Thread.currentThread();
        final Event event;final Set<UUID> parcels;final ShipmentNoticeBindings.Scope scope;
        boolean live=true;
        Frame(UUID eventId){
            event=find(eventId);
            if(event.type()==null||!id(event.shipmentId())||!id(event.tripId())||!id(event.movementId())||!id(event.causeId())
                ||event.position()<1||event.position()>9_007_199_254_740_991L||event.occurredAt()==null
                ||event.siteCode()==null||!event.siteCode().matches("[A-Z0-9][A-Z0-9_-]{0,63}")
                ||event.parcelIds().isEmpty()||event.parcelIds().size()>200||event.parcelIds().stream().anyMatch(p->!id(p))
                ||new HashSet<>(event.parcelIds()).size()!=event.parcelIds().size())throw unavailable();
            if(event.causeKind()!=switch(event.type()){
                case HANDOVER_CONFIRMED->LinehaulOccurrences.CauseKind.OUTBOUND_HANDOVER;
                case DEPARTED,ARRIVED->LinehaulOccurrences.CauseKind.TRANSPORT_EVENT;
                case RECEIVING_CONFIRMED->LinehaulOccurrences.CauseKind.RECEIVING_RECEIPT;
            })throw unavailable();
            parcels=Set.copyOf(event.parcelIds());scope=readScope();
            if(scope.ownerKind()==null||!event.shipmentId().equals(scope.shipmentId())
                ||scope.ownerKind()==ShipmentNoticeBindings.OwnerKind.PERSONAL&&(!id(scope.personalOwnerId())||scope.organizationId()!=null||scope.facilityId()!=null)
                ||scope.ownerKind()==ShipmentNoticeBindings.OwnerKind.BUSINESS&&(scope.personalOwnerId()!=null||!id(scope.organizationId())||scope.facilityId()!=null&&!id(scope.facilityId())))throw unavailable();
        }
        void retained(){
            Physical now=physical();
            if(!live||Thread.currentThread()!=thread||now.resource()!=physical.resource()||now.connection()!=physical.connection()
                ||!event.equals(find(event.id())))throw unavailable();
        }
        ShipmentNoticeBindings.Scope readScope(){
            retained();
            var scope=shipments.read((resource,shipment,exact)->{
                retained();if(resource!=physical.resource()||!event.shipmentId().equals(shipment)||!parcels.equals(exact))throw unavailable();
            },event.shipmentId(),parcels);
            retained();if(scope==null)throw unavailable();return scope;
        }
        void current(){retained();if(!scope.equals(readScope()))throw unavailable();}
        ShipmentNoticeRecipients.Access merchant(CustomerRecipientEligibility.View view){return new ShipmentNoticeRecipients.Access(){
            public void requireCurrent(Object resource,UUID org){
                Frame.this.current();if(resource!=physical.resource()||scope.ownerKind()!=ShipmentNoticeBindings.OwnerKind.BUSINESS||!scope.organizationId().equals(org))throw unavailable();
                if(view!=null)view.requireCurrent(resource);
            }
            public boolean eligibleAccount(UUID account){
                requireCurrent(physical.resource(),scope.organizationId());if(view==null)throw unavailable();return view.eligibleAccount(account);
            }
        };}
        Optional<UUID> recipient(){
            current();
            var recipient=scope.ownerKind()==ShipmentNoticeBindings.OwnerKind.PERSONAL?Optional.of(scope.personalOwnerId()):recipients.initialOwnerReference(merchant(null),scope.organizationId());
            current();if(recipient==null||recipient.stream().anyMatch(v->!id(v)))throw unavailable();return recipient;
        }
        ShipmentNotices.Type noticeType(){return switch(event.type()){
            case HANDOVER_CONFIRMED->ShipmentNotices.Type.HANDOVER;
            case RECEIVING_CONFIRMED->ShipmentNotices.Type.RECEIVING;
            case DEPARTED,ARRIVED->null;
        };}
        ShipmentNotices.Source notice(UUID recipient){
            if(noticeType()==null)throw new ShipmentNotices.Failure("NOTICE_NOT_FOUND");
            return new ShipmentNotices.Source(event.id(),ShipmentNotices.SourceKind.TRANSFER,event.shipmentId(),
            scope.ownerKind()==ShipmentNoticeBindings.OwnerKind.PERSONAL?ShipmentNotices.OwnerKind.PERSONAL:ShipmentNotices.OwnerKind.BUSINESS,
            scope.personalOwnerId(),scope.organizationId(),scope.facilityId(),recipient,noticeType());}
    }
    /** Caller must commit this one event's transaction before advancing its
     * source cursor. Restart replays retained facts; inbox dedup is durable. */
    public ShipmentNotices.Outcome process(UUID eventId){
        var frame=new Frame(eventId);
        try{
            // Transport progress remains Tracking-only under the approved inbox
            // catalog. No mislabeled handover or new notice type is persisted.
            if(frame.noticeType()==null){frame.current();return ShipmentNotices.Outcome.NO_WORK;}
            var recipient=frame.recipient();if(recipient.isEmpty())return ShipmentNotices.Outcome.NO_WORK;
            UUID account=recipient.get();
            var references=new CustomerRecipientEligibility.References(){
                // Identity rechecks the owning source/resource on every call. The
                // initial-Owner account reference is immutable under V23; its
                // discovery is not current membership or recipient admission.
                public void requireCurrent(Object resource){frame.current();if(resource!=frame.physical.resource())throw unavailable();}
                public void requireReferenced(UUID subject){requireCurrent(frame.physical.resource());if(!account.equals(subject))throw unavailable();}
            };
            var processed=identity.read(references,List.of(account),view->{
                var event=frame.notice(account);
                var admission=new ShipmentNotices.SourceAdmission(){
                    public void requireCurrent(){frame.current();view.requireCurrent(frame.physical.resource());}
                    public ShipmentNotices.Verification source(ShipmentNotices.Source requested){requireCurrent();return event.equals(requested)?ShipmentNotices.Verification.CURRENT:ShipmentNotices.Verification.INVALID;}
                    public ShipmentNotices.Verification recipient(ShipmentNotices.Source requested){
                        requireCurrent();boolean allowed=event.equals(requested)&&view.eligibleAccount(account)
                            &&(frame.scope.ownerKind()==ShipmentNoticeBindings.OwnerKind.PERSONAL||recipients.current(frame.merchant(view),frame.scope.organizationId(),account,frame.scope.facilityId()));
                        requireCurrent();return allowed?ShipmentNotices.Verification.CURRENT:ShipmentNotices.Verification.INVALID;
                    }
                };
                // Existing queued records can fail closed as BLOCKED. Do not
                // create a new row or choose another recipient after revocation.
                if(admission.recipient(event)==ShipmentNotices.Verification.CURRENT)notices.enqueue(admission,event);
                ShipmentNotices.Outcome outcome=notices.publish(admission,event);admission.requireCurrent();return outcome;
            });
            // Close the synchronous discovery proof after Identity's public
            // view expires. Current Identity and Merchant authorization above
            // still uses its real owning locks/checks; none is cached here.
            if(!frame.recipient().equals(recipient))throw unavailable();
            return processed;
        }catch(LinehaulOccurrences.Unavailable|ShipmentNoticeBindings.Unavailable|ShipmentNoticeRecipients.Unavailable|CustomerRecipientEligibility.Unavailable failed){throw unavailable();}
        finally{frame.live=false;}
    }
    /** Current admitted inbox reads separately own Customer/Merchant access.
     * A stored notice is not trusted source proof or a private-API credential. */
    public void requireSourceCurrent(ShipmentNotices.Source expected){
        var frame=new Frame(expected.eventId());
        try{
            var recipient=frame.recipient();
            if(recipient.isEmpty()||!frame.notice(recipient.get()).equals(expected))throw new ShipmentNotices.Failure("NOTICE_NOT_FOUND");
            frame.current();
        }finally{frame.live=false;}
    }
}
