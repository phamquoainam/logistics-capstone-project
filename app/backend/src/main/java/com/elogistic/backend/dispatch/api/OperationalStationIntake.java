package com.elogistic.backend.dispatch.api;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.orders.api.PilotHandling;
import java.time.Instant;
import java.util.*;

/** Dedicated OPS admission into the existing Dispatch intake transaction. */
public interface OperationalStationIntake {
    record Measurement(int weightGrams,int lengthMm,int widthMm,int heightMm) {}
    default StationIntake.Acceptance acceptMeasured(OperationalStaffAdmission.Context context,UUID site,
            PilotHandling.CarrierCargo cargo,List<UUID> scans,long expected,String inspection,UUID key,
            Map<UUID,Measurement> measuredByScan) { throw new IllegalStateException("INTAKE_MEASUREMENT_UNAVAILABLE"); }
    record HeldParcel(UUID parcelId,UUID scanId,String stationCode) {}
    record ReceiptDetail(StationIntake.Receipt receipt,UUID actorId,Instant occurredAt,List<HeldParcel> parcels) {
        public ReceiptDetail { parcels=List.copyOf(parcels); }
    }
    /** Initial intake evidence owned by the current actor; never a generic custody timeline. */
    record OwnHistory(UUID shipmentId,String stationCode,ReceiptDetail acceptance) {}
    default OwnHistory ownHistory(OperationalStaffAdmission.Context context,UUID siteId,PilotHandling.CarrierCargo cargo){throw new IllegalStateException("CARRIER_INTAKE_HISTORY_UNAVAILABLE");}
    record OperationalSite(UUID id,String code,String name,String type,String state,long version,List<String> capabilities,Instant effectiveFrom,Instant effectiveTo) {
        public OperationalSite { capabilities=List.copyOf(capabilities); }
    }
    List<OperationalSite> sites(OperationalStaffAdmission.Context context);
    record SiteAccess(OperationalSite site, List<String> permissions, Instant permissionsUntil) {
        public SiteAccess { permissions = List.copyOf(permissions); }
    }
    List<SiteAccess> siteAccess(OperationalStaffAdmission.Context context);
    void require(OperationalStaffAdmission.Context context,UUID siteId);
    StationIntake.Scan scan(OperationalStaffAdmission.Context context,UUID siteId,PilotHandling.Cargo cargo,String barcode,UUID key);
    List<StationIntake.Scan> scans(OperationalStaffAdmission.Context context,UUID siteId,UUID shipment);
    StationIntake.Acceptance accept(OperationalStaffAdmission.Context context,UUID siteId,PilotHandling.Cargo cargo,List<UUID> scanIds,long expectedVersion,String inspection,UUID key);
    StationIntake.Receipt receipt(OperationalStaffAdmission.Context context,UUID siteId,UUID key);
    default StationIntake.Scan scan(OperationalStaffAdmission.Context context,UUID siteId,PilotHandling.CarrierCargo cargo,String barcode,UUID key){throw new IllegalStateException("CARRIER_INTAKE_UNAVAILABLE");}
    default StationIntake.Acceptance accept(OperationalStaffAdmission.Context context,UUID siteId,PilotHandling.CarrierCargo cargo,List<UUID> scanIds,long expectedVersion,String inspection,UUID key){throw new IllegalStateException("CARRIER_INTAKE_UNAVAILABLE");}
}
