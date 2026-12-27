package com.elogistic.backend.pricing.api;

import java.time.Instant;
import java.util.*;

/** BSC-06: explicit Merchant ownership, never an organization UUID disguised as an account. */
public interface BusinessQuotes {
    interface Access extends PickupSelection.Access {
        UUID actorAccountId(); UUID requestId(); UUID organizationId();
        void requirePermission(String permission,UUID facilityId);
        void requireCurrent(); void meaningfulAction();
    }
    /** Resolved inside the authorized workflow. No HTTP input can supply a policy or a snapshot. */
    interface CodPolicy {
        CodSelection issue(Access access, Quote priced, long amountVnd, Instant now);
        void requireBookable(Access access, Quote stored, Instant now);
        void requireReadable(Access access, Quote stored);
    }

    record CodSelection(long amountVnd, String currency, String policyVersion, String environment,
                        Instant validFrom, Instant validUntil) {
        public CodSelection {
            if (amountVnd <= 0 || !"VND".equals(currency) || policyVersion == null || policyVersion.isBlank()
                    || !("TEST".equals(environment) || "LOCAL".equals(environment))
                    || validFrom == null || validUntil == null || !validFrom.isBefore(validUntil)
                    || validFrom.getNano() % 1000 != 0 || validUntil.getNano() % 1000 != 0)
                throw new IllegalArgumentException("COD_SELECTION_INVALID");
        }
        @Override public String toString() { return "CodSelection[redacted]"; }
    }

    record Contract(UUID id,UUID organizationId,long version,String tariffVersion,String state,Instant effectiveFrom,Instant effectiveTo){}
    record Request(UUID preparationId,long preparationVersion,UUID facilityId,PilotQuotes.Route route,List<PilotQuotes.Parcel> parcels,boolean ordinaryGoodsConfirmed,
                   @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                   Long codAmountVnd,
                   @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                   PickupSelection.Choice pickup,
                   @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                   RoadService serviceCode) {
        public Request(UUID preparationId,long preparationVersion,UUID facilityId,PilotQuotes.Route route,
                       List<PilotQuotes.Parcel> parcels,boolean ordinaryGoodsConfirmed,Long codAmountVnd,PickupSelection.Choice pickup) {
            this(preparationId,preparationVersion,facilityId,route,parcels,ordinaryGoodsConfirmed,codAmountVnd,pickup,null);
        }
        public Request(UUID preparationId,long preparationVersion,UUID facilityId,PilotQuotes.Route route,
                       List<PilotQuotes.Parcel> parcels,boolean ordinaryGoodsConfirmed) {
            this(preparationId,preparationVersion,facilityId,route,parcels,ordinaryGoodsConfirmed,null,null);
        }
        public Request(UUID preparationId,long preparationVersion,UUID facilityId,PilotQuotes.Route route,
                       List<PilotQuotes.Parcel> parcels,boolean ordinaryGoodsConfirmed, Long codAmountVnd) {
            this(preparationId,preparationVersion,facilityId,route,parcels,ordinaryGoodsConfirmed,codAmountVnd,null);
        }
        public Request(UUID preparationId,long preparationVersion,UUID facilityId,PilotQuotes.Route route,
                       List<PilotQuotes.Parcel> parcels,boolean ordinaryGoodsConfirmed, PickupSelection.Choice pickup) {
            this(preparationId,preparationVersion,facilityId,route,parcels,ordinaryGoodsConfirmed,null,pickup);
        }
        public Request {
            if (serviceCode == RoadService.ROAD_STANDARD) serviceCode = null;
            if (serviceCode != null && (pickup != null || codAmountVnd != null)) throw new IllegalArgumentException("NON_COD_DROP_OFF_ONLY");
            if (pickup != null && codAmountVnd != null) throw new IllegalArgumentException("COD_DROP_OFF_REQUIRED");
            parcels=List.copyOf(parcels);
        }
        @Override public String toString() { return "BusinessQuoteRequest[redacted]"; }
    }
    record Quote(UUID id,UUID organizationId,UUID facilityId,UUID creatorAccountId,UUID preparationId,long preparationVersion,
                 UUID contractId,long contractVersion,String tariffVersion,PilotQuotes.Route route,List<PilotQuotes.Parcel> parcels,
                 List<PilotQuotes.Line> feeLines,long totalVnd,String taxTreatment,Instant createdAt,Instant expiresAt,UUID consumedBy,
                 @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY)
                 CodSelection codSelection,
                 @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY)
                 PickupSelection pickupSelection) {
        public Quote(UUID id,UUID organizationId,UUID facilityId,UUID creatorAccountId,UUID preparationId,long preparationVersion,
                     UUID contractId,long contractVersion,String tariffVersion,PilotQuotes.Route route,List<PilotQuotes.Parcel> parcels,
                     List<PilotQuotes.Line> feeLines,long totalVnd,String taxTreatment,Instant createdAt,Instant expiresAt,UUID consumedBy) {
            this(id,organizationId,facilityId,creatorAccountId,preparationId,preparationVersion,contractId,contractVersion,
                    tariffVersion,route,parcels,feeLines,totalVnd,taxTreatment,createdAt,expiresAt,consumedBy,null,null);
        }
        public Quote(UUID id,UUID organizationId,UUID facilityId,UUID creatorAccountId,UUID preparationId,long preparationVersion,
                     UUID contractId,long contractVersion,String tariffVersion,PilotQuotes.Route route,List<PilotQuotes.Parcel> parcels,
                     List<PilotQuotes.Line> feeLines,long totalVnd,String taxTreatment,Instant createdAt,Instant expiresAt,UUID consumedBy, CodSelection cod) {
            this(id,organizationId,facilityId,creatorAccountId,preparationId,preparationVersion,contractId,contractVersion,
                    tariffVersion,route,parcels,feeLines,totalVnd,taxTreatment,createdAt,expiresAt,consumedBy,cod,null);
        }
        public Quote(UUID id,UUID organizationId,UUID facilityId,UUID creatorAccountId,UUID preparationId,long preparationVersion,
                     UUID contractId,long contractVersion,String tariffVersion,PilotQuotes.Route route,List<PilotQuotes.Parcel> parcels,
                     List<PilotQuotes.Line> feeLines,long totalVnd,String taxTreatment,Instant createdAt,Instant expiresAt,UUID consumedBy, PickupSelection pickup) {
            this(id,organizationId,facilityId,creatorAccountId,preparationId,preparationVersion,contractId,contractVersion,
                    tariffVersion,route,parcels,feeLines,totalVnd,taxTreatment,createdAt,expiresAt,consumedBy,null,pickup);
        }
        public Quote{
            if (codSelection != null && (pickupSelection != null || route == null ||
                    route.dropOffCode() == null || route.dropOffCode().isBlank()))
                throw new IllegalArgumentException("COD_DROP_OFF_REQUIRED");
            parcels=List.copyOf(parcels);feeLines=List.copyOf(feeLines);}
        @Override public String toString(){return "BusinessQuote[redacted]";}
    }
    Optional<Contract> contract(Access access);
    PilotQuotes.Rules rules(Access access);
    default Map<RoadService,PilotQuotes.Rules> dropOffOffers(Access access) { return Map.of(); }
    Quote create(Access access,Request request,UUID key);
    Quote get(Access access,UUID id);
    boolean usable(Access access,Quote quote);
    UUID receipt(Access access,UUID key);
    Quote consume(Access access,UUID id,UUID preparation,long version,UUID shipment);
}
