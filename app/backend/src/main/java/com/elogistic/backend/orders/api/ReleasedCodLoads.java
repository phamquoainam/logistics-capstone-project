package com.elogistic.backend.orders.api;

import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;

/** Internal lock and discovery only. The issuer checks possession of each member before
 * entering the callback. The recovery callback receives no parcel data and must independently verify
 * the original command, Station and current CONFIRM authority. No money, customer details or permission to confirm collection. */
public interface ReleasedCodLoads {
    <T> T withLoad(CourierDeliveryCompletions.Access admission, CourierDeliveryCompletions.Reference assignment,
                   UUID shipment, BiFunction<Object,List<StationParcelReads.Binding>,T> work,
                   java.util.function.Supplier<T> recoverOriginal);
}
