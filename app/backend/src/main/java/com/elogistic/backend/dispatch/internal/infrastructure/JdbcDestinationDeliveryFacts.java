package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.dispatch.api.DestinationDeliveryFacts.Code.*;

/** The one approved native read function owns scope/physical history. No private
 * table access, source initialization, business mutation or foreign owner SQL. */
public final class JdbcDestinationDeliveryFacts implements DestinationDeliveryFacts {
    private static final long MAX=9007199254740991L;
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private final DataSource source;private final JdbcTemplate jdbc;private final boolean enabled;private final String environment;
    private final boolean pickupRelease;
    private record Physical(Object holder,Connection connection) {}
    private record Actor(UUID account,UUID session,long security,UUID request) {}
    private record Query(UUID parcelId,UUID after,int limit) {}
    private record Detail(UUID parcelId) {}
    public JdbcDestinationDeliveryFacts(DataSource source,boolean enabled,String environment){
        this(source,enabled,environment,false);
    }
    public JdbcDestinationDeliveryFacts(DataSource source,boolean enabled,String environment,boolean pickupRelease){
        this.pickupRelease = pickupRelease && "TEST".equals(environment);
        this.source=Objects.requireNonNull(source);this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
        this.environment=environment;this.enabled=enabled&&Set.of("LOCAL","TEST").contains(Objects.toString(environment,""));
    }
    private static Failure fail(Code code){return new Failure(code);}
    private static boolean id(UUID value){return value!=null&&!value.equals(new UUID(0,0));}
    private static boolean version(long value){return value>0&&value<=MAX;}
    private static boolean text(String value){return value!=null&&!value.isBlank()&&value.length()<=160&&value.chars().noneMatch(Character::isISOControl);}
    private Physical physical(){
        if(!enabled)throw fail(ELIGIBILITY_UNAVAILABLE);
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!(resource instanceof ConnectionHolder holder)||!TransactionSynchronizationManager.isActualTransactionActive()
            ||!TransactionSynchronizationManager.isSynchronizationActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            ||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))throw fail(ELIGIBILITY_UNAVAILABLE);
        try{
            var connection=holder.getConnection();
            if(connection.getAutoCommit()||connection.isReadOnly()||connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw fail(ELIGIBILITY_UNAVAILABLE);
            return new Physical(resource,connection);
        }catch(SQLException error){throw fail(ELIGIBILITY_UNAVAILABLE);}
    }
    private void same(Physical expected){var now=physical();if(now.holder()!=expected.holder()||now.connection()!=expected.connection())throw fail(AUTHORITY_REQUIRED);}
    private Actor admit(Access access,Physical resource){
        if(access==null)throw fail(AUTHORITY_REQUIRED);access.requireCurrent(resource.holder());
        var actor=new Actor(access.accountId(),access.sessionId(),access.securityVersion(),access.requestId());
        if(!id(actor.account())||!id(actor.session())||!id(actor.request())||!version(actor.security()))throw fail(AUTHORITY_REQUIRED);
        return actor;
    }
    private String owner(Actor actor,UUID site,String mode,Object input){
        try{return jdbc.queryForObject("SELECT CAST(dispatch.destination_delivery_read(?,?,?,?,?,?,?::jsonb) AS TEXT)",String.class,
            actor.account(),actor.session(),actor.security(),environment,site,mode,JSON.writeValueAsString(input));}
        catch(DataAccessException error){
            var translated=JdbcLinehaulPlanning.translate(error);
            throw fail(switch(translated.code()){
                case VALIDATION_FAILED->VALIDATION_FAILED;case SESSION_INVALID->SESSION_INVALID;
                case AUTHORITY_REQUIRED->AUTHORITY_REQUIRED;case RESOURCE_NOT_FOUND->RESOURCE_NOT_FOUND;
                default->ELIGIBILITY_UNAVAILABLE;
            });
        }
    }
    private String read(Access access,Actor actor,Physical resource,UUID site,String mode,Object input){
        same(resource);access.requireCurrent(resource.holder());String raw=owner(actor,site,mode,input);
        same(resource);access.requireCurrent(resource.holder());return raw;
    }
    private static Page parse(String raw){try{return Objects.requireNonNull(JSON.readValue(Objects.requireNonNull(raw),Page.class));}catch(RuntimeException error){throw fail(ELIGIBILITY_UNAVAILABLE);}}
    private void validate(Page page,UUID site,UUID exact,UUID after,int limit,boolean detail){
        if(!SCHEMA.equals(page.schemaVersion())||page.site()==null||!site.equals(page.site().id())||!text(page.site().code())
            ||!Set.of("STATION","HUB").contains(Objects.toString(page.site().type(),""))||!text(page.site().areaCode())||!version(page.site().version())
            ||page.total()>MAX||!page.matchesWindow(exact,after,limit)
            ||page.nextAfter()!=null&&!id(page.nextAfter())||detail&&(page.items().size()!=1||page.total()!=1||page.nextAfter()!=null))throw fail(ELIGIBILITY_UNAVAILABLE);
        var seen=new HashSet<UUID>();UUID previous=after;
        for(var item:page.items()){
            if(item==null||!id(item.parcelId())||!id(item.shipmentId())||!seen.add(item.parcelId())
                ||exact!=null&&!exact.equals(item.parcelId())||previous!=null&&item.parcelId().toString().compareTo(previous.toString())<=0
                ||!version(item.custodyVersion())
                ||item.physicalRevision()==null||!item.physicalRevision().matches("[0-9a-f]{64}"))throw fail(ELIGIBILITY_UNAVAILABLE);
            previous=item.parcelId();var r=item.receiving();
            if(item.nonDeliveryReceipt()){
                if(!"TEST".equals(environment)||!"STATION".equals(page.site().type()))throw fail(ELIGIBILITY_UNAVAILABLE);
            }
            else if(item.pickupArrival()){
                if(!"TEST".equals(environment))throw fail(ELIGIBILITY_UNAVAILABLE);
            }
            else if (!(pickupRelease && item.receivedPickup()) &&
                    (item.custodyVersion()%2!=1 || item.completedLegs()!=(item.custodyVersion()-1)/2))
                throw fail(ELIGIBILITY_UNAVAILABLE);
            else if(item.custodyVersion()==1){if(item.currentMovementId()!=null||r!=null)throw fail(ELIGIBILITY_UNAVAILABLE);}
            else{
                if(!id(item.currentMovementId())||r==null||!id(r.receiptId())||!item.currentMovementId().equals(r.movementId())
                    ||!id(r.tripId())||!version(r.tripVersion())||!id(r.arrivalId())||r.confirmedAt()==null||r.route()==null)throw fail(ELIGIBILITY_UNAVAILABLE);
                var route=r.route();
                if(!id(route.originSiteId())||!site.equals(route.destinationSiteId())||route.originSiteId().equals(site)
                    ||!version(route.originSiteVersion())||!version(route.destinationSiteVersion())||!id(route.linkId())||!version(route.linkVersion())
                    ||!page.site().code().equals(route.destinationCode())||!text(route.datasetVersion())||!text(route.serviceCode())
                    ||!text(route.originAreaCode())||!text(route.destinationAreaCode())||route.effectiveFrom()==null
                    ||route.effectiveTo()!=null&&!route.effectiveTo().isAfter(route.effectiveFrom()))throw fail(ELIGIBILITY_UNAVAILABLE);
            }
            var cases=new HashSet<UUID>();
            for(var discrepancy:item.discrepancies())if(discrepancy==null||!id(discrepancy.id())||!cases.add(discrepancy.id())
                ||discrepancy.kind()==null||discrepancy.recordedAt()==null)throw fail(ELIGIBILITY_UNAVAILABLE);
        }
        if(page.nextAfter()!=null&&!page.nextAfter().equals(previous))throw fail(ELIGIBILITY_UNAVAILABLE);
    }
    private <T>T project(Access access,UUID site,UUID exact,UUID after,int limit,boolean detail,Function<View,T> projection){
        var resource=physical();var actor=admit(access,resource);
        if(!id(site)||exact!=null&&!id(exact)||after!=null&&(!id(after)||exact!=null)||limit<1||limit>50||projection==null||detail&&exact==null)throw fail(VALIDATION_FAILED);
        String mode=detail?"DETAIL":"LIST";Object input=detail?new Detail(exact):new Query(exact,after,limit);
        String raw=read(access,actor,resource,site,mode,input);Page page=parse(raw);validate(page,site,exact,after,limit,detail);
        var thread=Thread.currentThread();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){
                if(readOnly||Thread.currentThread()!=thread)throw fail(AUTHORITY_REQUIRED);
                same(resource);
                // The issued public Access ends with its admission callback.
                // Revalidate captured native identity/scope and physical facts
                // through the approved owner function, within the same transaction.
                // Identity separately rechecks its retained private admission state.
                if(!Objects.equals(raw,owner(actor,site,mode,input)))throw fail(AUTHORITY_REQUIRED);
                same(resource);
            }
        });
        boolean[] live={true};
        var view=new View(){
            public void requireCurrent(Object actual){
                if(!live[0]||Thread.currentThread()!=thread||actual!=resource.holder())throw fail(AUTHORITY_REQUIRED);
                if(!Objects.equals(raw,read(access,actor,resource,site,mode,input)))throw fail(AUTHORITY_REQUIRED);
            }
            public Page page(){requireCurrent(resource.holder());return page;}
            public void requireHeld(UUID parcel,UUID shipment){
                requireCurrent(resource.holder());if(!id(parcel)||!id(shipment)||page.items().stream().noneMatch(i->parcel.equals(i.parcelId())&&shipment.equals(i.shipmentId())))throw fail(RESOURCE_NOT_FOUND);
            }
        };
        try{T result=projection.apply(view);view.requireCurrent(resource.holder());return result;}finally{live[0]=false;}
    }
    @Override public <T>T list(Access access,UUID site,UUID exact,UUID after,int limit,Function<View,T> projection){return project(access,site,exact,after,limit,false,projection);}
    @Override public <T>T detail(Access access,UUID site,UUID parcel,Function<View,T> projection){return project(access,site,parcel,null,1,true,projection);}
}
