package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import java.util.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.dispatch.api.LinehaulPlanning.Code.TRANSFER_UNAVAILABLE;

/** One strict data projection shared by route-aware ports; values never issue authority. */
final class LinehaulRouteProjection {
    private static final long MAX=9007199254740991L;
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();
    private static LinehaulPlanning.Failure unavailable(){return new LinehaulPlanning.Failure(TRANSFER_UNAVAILABLE);}
    private static boolean id(UUID v){return v!=null&&!v.equals(new UUID(0,0));}
    private static boolean version(long v){return v>0&&v<=MAX;}
    static <T>T parse(String raw,Class<T> type){try{if(raw==null)throw unavailable();T value=JSON.readValue(raw,type);if(value==null)throw unavailable();return value;}catch(RuntimeException invalid){throw unavailable();}}
    static LinehaulPlanning.RoutedTrip detail(String raw,UUID requested){
        var value=parse(raw,LinehaulPlanning.RoutedTrip.class);var t=value.trip();
        if(!"LINEHAUL_TRIP_ROUTING_2".equals(value.schemaVersion())||t==null||!Objects.equals(t.id(),requested)
            ||t.seal()==null||t.seal().sealedAt()==null||t.seal().manifestVersion()!=t.manifestVersion()
            ||t.items().isEmpty()||t.items().size()>200||!"LOCAL_TEST".equals(t.provenance()))throw unavailable();
        var parcels=new HashSet<UUID>();var shipments=new HashSet<UUID>();
        for(var item:t.items()){
            // Owning Dispatch supplies only expected IDs; Orders alone supplies barcodes later.
            if(item==null||!id(item.parcelId())||!id(item.shipmentId())||!parcels.add(item.parcelId())||item.barcode()!=null)throw unavailable();
            shipments.add(item.shipmentId());
        }
        var summary=new LinehaulPlanning.Summary(t.id(),t.code(),t.version(),t.state(),t.manifestId(),t.manifestVersion(),t.route(),t.assignment(),t.createdAt(),t.updatedAt(),t.seal().id(),t.items().size());
        validate(summary,value.effectiveRoute());
        if(value.effectiveRoute().routeKind()==LinehaulEffectiveRoute.RouteKind.REROUTED&&value.effectiveRoute().continuations().size()!=shipments.size())throw unavailable();
        return value;
    }
    static LinehaulPlanning.RoutedPage page(String raw,UUID after,int limit){
        var value=parse(raw,LinehaulPlanning.RoutedPage.class);
        if(!"LINEHAUL_TRIP_PAGE_ROUTING_2".equals(value.schemaVersion())||value.items().size()>limit||value.total()<value.items().size()||value.total()>MAX)throw unavailable();
        UUID previous=after;
        for(var item:value.items()){
            if(item==null||item.trip()==null)throw unavailable();validate(item.trip(),item.effectiveRoute());
            if(previous!=null&&previous.toString().compareTo(item.trip().id().toString())>=0)throw unavailable();previous=item.trip().id();
        }
        // The count covers all visible trips, including those before a cursor.
        int size = value.items().size();
        if (value.nextAfter() != null) {
            if (size == 0 || size != limit || value.total() <= size || !value.nextAfter().equals(previous)) {
                throw unavailable();
            }
        } else if (after == null && value.total() != size) {
            throw unavailable();
        }
        return value;
    }
    private static void validate(LinehaulPlanning.Summary t,LinehaulEffectiveRoute e){
        if(t==null||!id(t.id())||!version(t.version())||t.code()==null||t.code().isBlank()||t.code().length()>80
            ||!Set.of("ASSIGNED","HANDOVER_CONFIRMED","IN_TRANSIT","ARRIVED","RECEIVING","RECEIVED").contains(Objects.toString(t.state(),""))
            ||!id(t.manifestId())||!version(t.manifestVersion())||!id(t.sealId())||t.itemCount()<1||t.itemCount()>200
            ||t.createdAt()==null||t.updatedAt()==null||t.assignment()==null||!id(t.assignment().id())||!version(t.assignment().version())||!id(t.assignment().driverId())
            ||t.route()==null||e==null||!"LINEHAUL_EFFECTIVE_ROUTE_2".equals(e.schemaVersion())||!t.id().equals(e.tripId())||t.version()!=e.tripVersion()
            ||!t.assignment().id().equals(e.assignmentId())||t.assignment().version()!=e.assignmentVersion()||!t.manifestId().equals(e.manifestId())
            ||t.manifestVersion()!=e.manifestVersion()||!t.sealId().equals(e.sealId())||!Objects.equals(t.route().destinationSiteId(),e.originalDestinationSiteId())
            ||e.effectiveLeg()==null||!Objects.equals(t.route().originSiteId(),e.effectiveLeg().originSiteId()))throw unavailable();
        route(t.route());route(e.effectiveLeg());
        if(e.routeKind()==LinehaulEffectiveRoute.RouteKind.ORIGINAL){
            if(e.routeVersion()!=0||e.routeRevisionId()!=null||e.continuationStatus()!=LinehaulEffectiveRoute.ContinuationStatus.NOT_CAPTURED
                ||!e.continuations().isEmpty()||!t.route().equals(e.effectiveLeg()))throw unavailable();
        }else{
            if(e.routeKind()!=LinehaulEffectiveRoute.RouteKind.REROUTED||!version(e.routeVersion())||!id(e.routeRevisionId())
                ||e.continuationStatus()!=LinehaulEffectiveRoute.ContinuationStatus.APPROVED||e.continuations().isEmpty()||e.continuations().size()>t.itemCount())throw unavailable();
            for(var continuation:e.continuations()){
                if(continuation==null||!id(continuation.finalSiteId())||continuation.hops().size()>4)throw unavailable();
                UUID current=e.effectiveLeg().destinationSiteId();long siteVersion=e.effectiveLeg().destinationSiteVersion();
                var seen=new HashSet<UUID>(List.of(e.effectiveLeg().originSiteId(),current));
                for(var hop:continuation.hops()){
                    route(hop);
                    if(!current.equals(hop.originSiteId())||siteVersion!=hop.originSiteVersion()||!seen.add(hop.destinationSiteId()))throw unavailable();
                    current=hop.destinationSiteId();siteVersion=hop.destinationSiteVersion();
                }
                if(!current.equals(continuation.finalSiteId()))throw unavailable();
            }
        }
    }
    private static void route(StationNetworkRoutes.Route r){
        if(r==null||!id(r.originSiteId())||!id(r.destinationSiteId())||r.originSiteId().equals(r.destinationSiteId())||!id(r.linkId())
            ||!version(r.originSiteVersion())||!version(r.destinationSiteVersion())||!version(r.linkVersion())||r.destinationCode()==null||r.destinationCode().isBlank()
            ||r.datasetVersion()==null||r.datasetVersion().isBlank()||r.serviceCode()==null||r.serviceCode().isBlank()
            ||r.originAreaCode()==null||r.originAreaCode().isBlank()||r.destinationAreaCode()==null||r.destinationAreaCode().isBlank()
            ||r.effectiveFrom()==null||r.effectiveTo()!=null&&!r.effectiveTo().isAfter(r.effectiveFrom()))throw unavailable();
    }
    private LinehaulRouteProjection(){}
}
