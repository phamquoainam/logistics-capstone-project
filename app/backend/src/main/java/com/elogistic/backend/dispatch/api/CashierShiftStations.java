package com.elogistic.backend.dispatch.api;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

/** Site grants only. Manager and cashier must be identified by an independent Identity admission. */
public interface CashierShiftStations {
    interface Directory extends CashierShiftStations {
        <T> T withManager(LinehaulHandover.OpsAccess manager, UUID station,
                          java.util.function.BiFunction<Object, Consumer<Object>, T> work);
        <T> T candidates(LinehaulHandover.OpsAccess manager, UUID station,
                         java.util.function.BiFunction<Object, java.util.function.Predicate<UUID>, T> work);
    }

    <T> T assign(LinehaulHandover.OpsAccess manager, UUID station, UUID cashier,
                 Function<Consumer<Object>, T> work);
    <T> T open(RemittanceStations.Actor cashier, UUID station, Function<Consumer<Object>, T> work);
}
