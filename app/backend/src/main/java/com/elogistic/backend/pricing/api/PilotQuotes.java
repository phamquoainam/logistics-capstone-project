package com.elogistic.backend.pricing.api;
import java.time.Instant;
import java.util.*;
public interface PilotQuotes {
    interface Access extends PickupSelection.Access {UUID accountId();void requireCurrent();void meaningfulAction();}
    interface CodPolicy {
        long maximumVnd();
        BusinessQuotes.CodSelection issue(long amountVnd, Instant now);
    }
    record Parcel(long weightGrams,long lengthMm,long widthMm,long heightMm){
        public long steps(int stepGrams,int divisor) {
            long volume=Math.multiplyExact(Math.multiplyExact(lengthMm,widthMm),heightMm);
            return Math.max(Math.ceilDiv(weightGrams,stepGrams),Math.ceilDiv(volume,(long)divisor*stepGrams));
        }
    }
    record Route(String datasetVersion,String originCode,String destinationCode,String classification,String dropOffCode){}
    record Request(UUID draftId,long draftVersion,Route route,List<Parcel> parcels,boolean ordinaryGoodsConfirmed,
                 @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) PickupSelection.Choice pickup,
                 @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) RoadService serviceCode,
                 @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Long codAmountVnd) {
        public Request(UUID draftId,long draftVersion,Route route,List<Parcel> parcels,boolean ordinaryGoodsConfirmed,
                       PickupSelection.Choice pickup,RoadService serviceCode) {
            this(draftId,draftVersion,route,parcels,ordinaryGoodsConfirmed,pickup,serviceCode,null);
        }
        public Request(UUID draftId,long draftVersion,Route route,List<Parcel> parcels,boolean ordinaryGoodsConfirmed,PickupSelection.Choice pickup) {
            this(draftId,draftVersion,route,parcels,ordinaryGoodsConfirmed,pickup,null);
        }
        public Request(UUID draftId,long draftVersion,Route route,List<Parcel> parcels,boolean ordinaryGoodsConfirmed) {
            this(draftId,draftVersion,route,parcels,ordinaryGoodsConfirmed,null);
        }
        public Request {
            if (serviceCode == RoadService.ROAD_STANDARD) serviceCode = null; // Preserve original operation fingerprints.
            parcels=List.copyOf(parcels);
        }
    }
    record Rules(String version,long intraFirstVnd,long intraStepVnd,long interFirstVnd,long interStepVnd,int stepGrams,int volumetricDivisor,int maxParcels,int maxActualGrams,int maxDimensionMm,int maxGirthMm,int ttlSeconds,String taxTreatment,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) LocalRate local) {
        public Rules withoutLocal() {
            return new Rules(version,intraFirstVnd,intraStepVnd,interFirstVnd,interStepVnd,stepGrams,volumetricDivisor,
                maxParcels,maxActualGrams,maxDimensionMm,maxGirthMm,ttlSeconds,taxTreatment);
        }
        public Rules(String version,long first,long step,long interFirst,long interStep,int stepGrams,
                     int divisor,int maxParcels,int maxGrams,int maxDimension,int maxGirth,int ttl,String tax) {
            this(version,first,step,interFirst,interStep,stepGrams,divisor,maxParcels,maxGrams,maxDimension,maxGirth,ttl,tax,null);
        }
    }
    record LocalRate(long firstVnd,long stepVnd) {
        public LocalRate { if(firstVnd<=0 || stepVnd<=0) throw new IllegalArgumentException("INVALID_LOCAL_RATE"); }
    }
    record Line(int parcelNumber,long actualGrams,long chargeableGrams,long feeVnd){}
    record Quote(UUID id,UUID accountId,UUID draftId,long draftVersion,String tariffVersion,Route route,List<Parcel> parcels,List<Line> feeLines,long totalVnd,String taxTreatment,Instant createdAt,Instant expiresAt,UUID consumedBy,
                 @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY) PickupSelection pickupSelection,
                 @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY) BusinessQuotes.CodSelection codSelection) {
        public Quote(UUID id,UUID accountId,UUID draftId,long draftVersion,String tariffVersion,Route route,List<Parcel> parcels,List<Line> feeLines,long totalVnd,String taxTreatment,Instant createdAt,Instant expiresAt,UUID consumedBy,PickupSelection pickupSelection) {
            this(id,accountId,draftId,draftVersion,tariffVersion,route,parcels,feeLines,totalVnd,taxTreatment,createdAt,expiresAt,consumedBy,pickupSelection,null);
        }
        public Quote(UUID id,UUID accountId,UUID draftId,long draftVersion,String tariffVersion,Route route,List<Parcel> parcels,List<Line> feeLines,long totalVnd,String taxTreatment,Instant createdAt,Instant expiresAt,UUID consumedBy) {
            this(id,accountId,draftId,draftVersion,tariffVersion,route,parcels,feeLines,totalVnd,taxTreatment,createdAt,expiresAt,consumedBy,null);
        }
        public Quote{parcels=List.copyOf(parcels);feeLines=List.copyOf(feeLines);}@Override public String toString(){return "PilotQuote[redacted]";}}
    boolean enabled();
    Rules rules(Access access);
    default Map<RoadService,Rules> dropOffOffers(Access access) { return Map.of(); }
    Quote create(Access access,Request request,UUID key);
    Quote get(Access access,UUID id);
    boolean usable(Access access,Quote quote);
    UUID receipt(Access access,UUID key);
    Quote consume(Access access,UUID id,UUID draft,long version,UUID shipment);
}
