package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.internal.infrastructure.IsolatedCounterIntake;
import com.elogistic.backend.finance.api.CounterFeeReceipts;
import com.elogistic.backend.finance.api.CounterFreightPayments;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.CounterBookingReads;
import com.elogistic.backend.orders.api.CounterBookings;
import com.elogistic.backend.orders.api.CounterStationInputs.Selection;
import com.elogistic.backend.orders.api.CounterStationLabels;
import com.elogistic.backend.pricing.api.CounterQuoteReads;
import com.elogistic.backend.workflow.internal.IsolatedCounterBookingIssuer;
import com.elogistic.backend.workflow.internal.IsolatedCounterFreightIssuer;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.StationSortingHttp.*;

/** One isolated TEST desk. The host supplies the synthetic, coverage-checked inputs and finite duties. */
@RestController
@Profile("test & identity & postgres & !prod & !production & !demo & !migration")
@ConditionalOnProperty(name="shipping.pilot.station-counter-enabled",havingValue="true")
@RequestMapping("/api/v1/ops/sites/{site}/counter/{transaction}")
public final class StationCounterHttp {
    public record Desk(Selection selected, UUID stationVersionId, IsolatedCounterBookingIssuer issuer,
                       IsolatedCounterFreightIssuer.Duty cashier, IsolatedCounterBookingIssuer.PrintDuty printer,
                       CounterBookingReads bookings, CounterQuoteReads quotes, CounterFeeReceipts receipts,
                       CounterFreightPayments payments, CounterStationLabels labels, IsolatedCounterIntake intake) {
        public Desk {
            if (!(selected.scope().counter() instanceof CounterBookingReads.Station)
                    || !selected.ordinaryGoods() || !selected.nonCod()) throw new IllegalArgumentException("COUNTER_STATION_REQUIRED");
        }
        @Override public String toString() { return "StationDesk[redacted]"; }
    }

    private final StaffRequestContext requests;
    private final OperationalStaffAdmission identity;
    private final Desk desk;
    private IsolatedCounterFreightIssuer original;
    private boolean withdrawn;

    public StationCounterHttp(@Qualifier("operationsRequests") StaffRequestContext requests,
                              OperationalStaffAdmission identity, Desk desk) {
        this.requests = requests;
        this.identity = identity;
        this.desk = desk;
    }

    // Preserve the issuer's one-attempt rule even across simultaneous submits or an uncertain commit.
    private synchronized IsolatedCounterFreightIssuer payment(CounterFreightPayments.Command command) {
        if (withdrawn) throw problem(403,"AUTHORITY_REQUIRED");
        if (original == null) original = desk.issuer().freight(desk.selected(), desk.cashier(), command);
        return original;
    }

    public synchronized void withdrawPayment() {
        withdrawn = true;
        if (original != null) original.withdraw();
    }

    @ExceptionHandler(CustomerProfileHttp.HttpProblem.class)
    public ResponseEntity<?> rejected(CustomerProfileHttp.HttpProblem failure) {
        return ResponseEntity.status(failure.status).header("Cache-Control","no-store")
                .body(Map.of("code",failure.code));
    }

    @PostMapping("/{action:revision|quote|booking|payment|labels|scans|acceptance|receipt}")
    public ResponseEntity<?> execute(@PathVariable String site, @PathVariable String transaction,
                                     @PathVariable String action, HttpServletRequest request) throws IOException {
        var selected = desk.selected();
        var scope = selected.scope();
        if (!uuid(site).equals(scope.counter().station().id()) || !uuid(transaction).equals(scope.transaction().id()))
            throw problem(403,"AUTHORITY_REQUIRED");
        boolean recover = action.equals("receipt");
        if (recover) {
            action = single(request,"X-Counter-Operation");
            if (!Set.of("revision","quote","booking","payment","scans","acceptance").contains(action)) throw invalid();
        } else if (request.getHeader("X-Counter-Operation") != null) throw invalid();
        if (version(request) != scope.transaction().version() - (action.equals("revision") ? 1 : 0))
            throw problem(409,"COUNTER_VERSION_CHANGED");
        var auth = requests.current();
        var token = auth.encodedAccess();
        var requestId = auth.requestId();
        var issuer = desk.issuer();
        UUID key = action.equals("labels") ? null : uuid(single(request,"Idempotency-Key"));
        try {
            return switch (action) {
                case "revision" -> {
                    var input = body(request,Set.of("checkedInPerson","consent"),256);
                    if (!confirmed(input.get("checkedInPerson")) || !confirmed(input.get("consent"))) throw invalid();
                    long result = issuer.revise(token,requestId,selected,desk.stationVersionId(),true,true,key,recover);
                    yield ResponseEntity.ok().eTag("\"i"+result+"\"").body(Map.of("version",result));
                }
                case "quote" -> {
                    body(request,Set.of(),64);
                    var quote = issuer.quote(token,requestId,selected,key,recover);
                    yield ResponseEntity.ok(Map.of("quote",quote.id(),"amountVnd",quote.totalVnd(),
                            "parcels",quote.lines().size(),"expiresAt",quote.expiresAt()));
                }
                case "booking" -> {
                    var input = body(request,Set.of("quote"),256);
                    var command = new CounterBookings.Command(selected,uuid(text(input.get("quote"))),key);
                    var booked = issuer.book(token,requestId,command,recover);
                    yield ResponseEntity.ok(Map.of("shipment",booked.shipment(),"amountVnd",booked.amountVnd()));
                }
                case "payment" -> {
                    var input = body(request,Set.of("quote","bookingKey","receivedVnd"),512);
                    var booking = new CounterBookings.Command(selected,uuid(text(input.get("quote"))),
                            uuid(text(input.get("bookingKey"))));
                    var booked = issuer.book(token,requestId,booking,true);
                    if (number(input.get("receivedVnd")) != booked.amountVnd()) throw invalid();
                    var command = new CounterFreightPayments.Command(booked.obligation(),key,booked.amountVnd());
                    var cash = identity.execute(token,requestId,ctx -> {
                        if (!ctx.actor().accountId().equals(scope.operator())) throw problem(403,"AUTHORITY_REQUIRED");
                        var collector = payment(command);
                        return recover ? collector.recover(ctx,command,desk.bookings(),desk.quotes(),desk.receipts())
                                : collector.collect(ctx,command,desk.bookings(),desk.quotes(),desk.receipts(),desk.payments());
                    });
                    yield ResponseEntity.ok(Map.of("receipt",cash.receiptId(),"receivedVnd",cash.receivedVnd()));
                }
                case "labels" -> {
                    var input = body(request,Set.of("paymentKey"),256);
                    var pdf = issuer.labels(token,requestId,selected,uuid(text(input.get("paymentKey"))),desk.printer(),
                            desk.bookings(),desk.quotes(),desk.receipts(),desk.labels());
                    yield ResponseEntity.ok().header("Cache-Control","private, no-store")
                            .header("Content-Disposition","attachment; filename=\"argopost-counter.pdf\"")
                            .contentType(org.springframework.http.MediaType.APPLICATION_PDF).body(pdf);
                }
                case "scans" -> {
                    var input = body(request,Set.of("paymentKey","barcode"),512);
                    var scan = receiving(input).scan(token,requestId,text(input.get("barcode")),key,recover);
                    yield ResponseEntity.ok(Map.of("scan",scan.id()));
                }
                case "acceptance" -> {
                    var input = body(request,Set.of("paymentKey","scans","inspection"),1024);
                    var ids = input.get("scans");
                    if (!ids.isArray() || ids.size()<1 || ids.size()>5 || !"MATCHED".equals(text(input.get("inspection"))))
                        throw invalid();
                    List<UUID> scans = new ArrayList<>();
                    for (var id : ids) scans.add(uuid(text(id)));
                    if (Set.copyOf(scans).size()!=scans.size()) throw invalid();
                    var intake = receiving(input);
                    var receipt = recover ? intake.recover(token,requestId,scans,key).targetId()
                            : intake.accept(token,requestId,scans,"MATCHED",key).id();
                    yield ResponseEntity.ok(Map.of("receipt",receipt,"parcels",scans.size()));
                }
                default -> throw invalid();
            };
        } catch (CustomerProfileHttp.HttpProblem | IdentityCommandFailure failure) {
            throw failure;
        } catch (SecurityException denied) {
            throw problem(403,"AUTHORITY_REQUIRED");
        } catch (RuntimeException unavailable) {
            // Never return private SQL, label, shipment input or exception detail to the browser.
            throw problem(409,"COUNTER_NOT_CONFIRMED");
        }
    }

    private IsolatedCounterBookingIssuer.Receiving receiving(JsonNode input) {
        return desk.issuer().new Receiving(desk.selected(),uuid(text(input.get("paymentKey"))),
                desk.bookings(),desk.quotes(),desk.receipts(),desk.intake());
    }

    private static boolean confirmed(JsonNode input) { return input.isBoolean() && input.asBoolean(); }
    private static CustomerProfileHttp.HttpProblem invalid() { return problem(400,"VALIDATION_FAILED"); }
}
