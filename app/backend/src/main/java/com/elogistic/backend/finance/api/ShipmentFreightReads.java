package com.elogistic.backend.finance.api;

import java.util.UUID;

/** Customer tracking only. The caller must recheck personal ownership or scoped shipment.finance.read
 * for this shipment. Null means Finance cannot establish a current status. */
public interface ShipmentFreightReads {
    String status(Runnable requireCurrent, UUID shipment);
}
