package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.finance.CorrectionAdmission;
import com.elogistic.backend.identity.api.finance.FinanceDutyAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.identity.internal.FinanceDutyBinding;
import com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition;
import com.elogistic.backend.identity.internal.web.ProductionStaffRequestAdmission.FinanceAction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.core.env.Environment;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Operator-provisioned TEST roster. Absent, ambiguous, expired and changed approvals fail closed. */
@org.springframework.stereotype.Component
@org.springframework.context.annotation.Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="shipping.pilot.unified-cod-enabled", havingValue="true")
final class UnifiedFinanceIssuer implements FinanceDutyAdmission, CorrectionAdmission {
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES, DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .build();
    private final Environment environment;
    private final FinanceDutyBinding binding;
    private final ProductionFinanceChargesGuard guard;
    private final ProductionStaffRequestAdmission requests;

    UnifiedFinanceIssuer(Environment environment, FinanceDutyBinding binding, ProductionFinanceChargesComposition.Services services) {
        this.environment=environment;
        this.binding=binding;
        this.guard=services.guard();
        if (!(services.requests() instanceof ProductionStaffRequestAdmission current) || guard==null) throw denied();
        this.requests=current;
    }

    enum Permission { COD_RECONCILIATION_READ, COD_RECONCILIATION_CLOSE, COD_CONTROL_RECORD, COD_DISCREPANCY_RESOLVE,
        COD_SETTLEMENT_READ, COD_SETTLEMENT_PREPARE, COD_SETTLEMENT_APPROVE, COD_PAYOUT_EXECUTE,
        FREIGHT_ADJUSTMENT_READ, FREIGHT_ADJUSTMENT_APPROVE }

    record Duty(UUID assignment, long version, UUID actor, Kind kind, UUID beneficiary, Action action,
                UUID key, UUID caseId, long caseRevision, UUID shipment, UUID freight,
                Instant from, Instant until, Set<Permission> permissions, boolean revoked) {
        Duty {
            permissions=Set.copyOf(permissions);
            if (!valid(assignment) || version<1 || !valid(actor) || kind==null || !valid(beneficiary)
                    || action==null || from==null || until==null || !from.isBefore(until)) throw denied();
            boolean document=action==Action.FREIGHT_APPROVE || action==Action.FREIGHT_RECEIPT;
            boolean control=switch(action) {
                case REVIEW_RECORD, REVIEW_RECEIPT, CONTROL_RECORD, CONTROL_RECEIPT, RESOLVE, RESOLUTION_RECEIPT -> true;
                default -> false;
            };
            boolean read=action==Action.READ || action==Action.SETTLEMENT;
            if ((read ? key!=null : !valid(key)) || (control ? !valid(caseId) || caseRevision<1 : caseId!=null || caseRevision!=0)
                    || (document ? !valid(freight) || !valid(shipment) : freight!=null || shipment!=null)) throw denied();
        }
        void check(Instant instant) {
            if (revoked || instant.isBefore(from) || !instant.isBefore(until)) throw denied();
            boolean allowed=switch(action) {
                case READ -> permissions.contains(Permission.COD_RECONCILIATION_READ);
                case CLOSE -> permissions.containsAll(Set.of(Permission.COD_RECONCILIATION_READ,Permission.COD_RECONCILIATION_CLOSE));
                case REVIEW_RECORD, REVIEW_RECEIPT, CONTROL_RECORD, CONTROL_RECEIPT ->
                        permissions.containsAll(Set.of(Permission.COD_RECONCILIATION_READ,Permission.COD_CONTROL_RECORD));
                case RESOLVE, RESOLUTION_RECEIPT ->
                        permissions.containsAll(Set.of(Permission.COD_RECONCILIATION_READ,Permission.COD_DISCREPANCY_RESOLVE));
                case FREIGHT_RECEIPT -> permissions.contains(Permission.FREIGHT_ADJUSTMENT_READ);
                case FREIGHT_APPROVE -> permissions.containsAll(Set.of(Permission.FREIGHT_ADJUSTMENT_READ,Permission.FREIGHT_ADJUSTMENT_APPROVE));
                case SETTLEMENT -> permissions.contains(Permission.COD_SETTLEMENT_READ);
                case SETTLEMENT_PREPARE -> permissions.containsAll(Set.of(Permission.COD_SETTLEMENT_READ,Permission.COD_SETTLEMENT_PREPARE));
                case SETTLEMENT_APPROVE -> permissions.containsAll(Set.of(Permission.COD_SETTLEMENT_READ,Permission.COD_SETTLEMENT_APPROVE));
                case SETTLEMENT_PAYOUT -> permissions.containsAll(Set.of(Permission.COD_SETTLEMENT_READ,Permission.COD_PAYOUT_EXECUTE));
            };
            if (!allowed) throw denied();
        }
        @Override public String toString() { return "FinanceDuty[redacted]"; }
    }

    record Roster(String database,UUID realm,Map<UUID,UUID> people,List<Duty> duties) {
        Roster {
            people=Map.copyOf(people);
            duties=List.copyOf(duties);
            if (!valid(realm) || database==null || !database.matches("argopost_admin_uat_[a-f0-9]{12}")
                    || people.entrySet().stream().anyMatch(e->!valid(e.getKey()) || !valid(e.getValue()))) throw denied();
        }
        Duty select(UUID actor,Target target,boolean personal) {
            var candidates=duties.stream().filter(d->d.actor().equals(actor) && d.action()==target.action()
                    && (d.freight()==null ? d.beneficiary().equals(target.scope()) && personal==(d.kind()==Kind.PERSONAL)
                                           : d.freight().equals(target.scope()))
                    && Objects.equals(d.key(),target.key()) && Objects.equals(d.caseId(),target.caseId())
                    && d.caseRevision()==target.caseRevision()).toList();
            if (!people.containsKey(actor) || candidates.size()!=1) throw denied();
            return candidates.getFirst();
        }
        void distinct(UUID actor,Collection<UUID> participants) {
            if (participants.isEmpty() || !people.containsKey(actor)) throw denied();
            for (var other:participants)
                if (!people.containsKey(other) || people.get(actor).equals(people.get(other))) throw denied();
        }
        @Override public String toString() { return "FinanceRoster[redacted]"; }
    }

    private static SecurityException denied() { return new SecurityException("FINANCE_DUTY_REQUIRED"); }
    private static boolean valid(UUID id) { return id!=null && !id.equals(new UUID(0,0)); }

    private Roster read() {
        try {
            var file=Path.of(environment.getRequiredProperty("finance.unified.assignment-file"));
            if (!file.isAbsolute() || Files.size(file)>1_048_576) throw denied();
            return Objects.requireNonNull(JSON.readValue(Files.readAllBytes(file),Roster.class));
        } catch (RuntimeException | java.io.IOException invalid) { throw denied(); }
    }

    private void retain(Object resource,Roster roster,Duty duty) {
        binding.retain(resource,roster.database(),roster.realm(),duty.actor(),now->{
            if (!"true".equals(environment.getProperty("shipping.pilot.unified-cod-enabled"))
                    || !"TEST".equals(environment.getProperty("shipping.pilot.environment"))
                    || !"SANDBOX".equals(environment.getProperty("customer.rollout"))
                    || !roster.equals(read())) throw denied();
            duty.check(now);
        });
    }

    @Override public CashierAdmission cashier(StaffRequestContext.Request request, UUID station,
                                               CashierAdmission.Operation operation, UUID key) {
        var action=FinanceAction.valueOf("CORRECTION_"+operation.name());
        return new CashierAdmission() {
            public <T> T execute(String encoded, UUID id, Function<Session,T> work) {
                if (!request.requestId().equals(id) || !request.encodedAccess().equals(encoded)) throw denied();
                return guard.beneficiaryFinance(request,station,action,key,work);
            }
        };
    }

    @Override public void retainDistinct(Object resource, UUID actor, boolean courier, List<UUID> participants) {
        var roster=read();
        roster.distinct(actor,participants);
        java.util.function.Consumer<Instant> check=instant->{
            if (!"true".equals(environment.getProperty("finance.reconciliation.corrections.enabled"))
                    || !"true".equals(environment.getProperty("shipping.pilot.unified-cod-enabled"))
                    || !"TEST".equals(environment.getProperty("shipping.pilot.environment"))
                    || !"SANDBOX".equals(environment.getProperty("customer.rollout"))
                    || !roster.equals(read())) throw denied();
        };
        if (courier) binding.retainCourier(resource,roster.database(),roster.realm(),actor,check);
        else binding.retain(resource,roster.database(),roster.realm(),actor,check);
    }

    @Override public <T> T execute(StaffRequestContext.Request request,Target target,Function<Proof,T> work) {
        var action=FinanceAction.valueOf(target.action().name());
        Function<CashierAdmission.Session,T> issue=session->{
            var holder=binding.resource();
            session.requireCurrent(holder);
            var roster=read();
            var duty=roster.select(session.accountId(),target,requests.personalBeneficiary());
            retain(holder,roster,duty);
            var grant=new Grant(duty.actor(),duty.assignment(),duty.version(),duty.kind(),duty.beneficiary(),duty.shipment());
            class Issued implements Proof {
                boolean live=true;
                public Object resource() { requireCurrent(holder); return holder; }
                public Grant requireCurrent(Object current) {
                    if (!live || current!=holder || !roster.equals(read())) throw denied();
                    session.requireCurrent(holder);
                    duty.check(Instant.now());
                    return grant;
                }
                public void requireDistinct(Object current,Collection<UUID> participants) {
                    requireCurrent(current);
                    roster.distinct(duty.actor(),participants);
                }
            }
            var issued=new Issued();
            try { return work.apply(issued); }
            finally { issued.live=false; }
        };
        if (action==FinanceAction.FREIGHT_APPROVE || action==FinanceAction.FREIGHT_RECEIPT)
            return guard.freightFinance(request,target.scope(),action,target.key(),issue);
        if (action==FinanceAction.READ && requests.matchesFinance(target.scope(),FinanceAction.PREVIEW,null))
            action=FinanceAction.PREVIEW;
        return guard.beneficiaryFinance(request,target.scope(),action,target.key(),issue);
    }

    @Override public Kind requirePayoutPlan(Object resource,UUID beneficiary,UUID reviewer,Collection<UUID> participants,
                                            UUID payer,UUID assignment,long version) {
        var roster=read();
        var planned=roster.duties().stream().filter(d->d.action()==Action.SETTLEMENT_PAYOUT
                && d.actor().equals(payer) && d.assignment().equals(assignment)
                && d.beneficiary().equals(beneficiary) && d.version()==version).toList();
        if (planned.size()!=1 || !participants.contains(payer)) throw denied();
        roster.distinct(reviewer,participants);
        retain(resource,roster,planned.getFirst());
        return planned.getFirst().kind();
    }
}
