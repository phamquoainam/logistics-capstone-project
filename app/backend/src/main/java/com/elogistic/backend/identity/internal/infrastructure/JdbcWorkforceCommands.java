package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.StaffAdministration;
import com.elogistic.backend.identity.api.WorkforceCommands;
import com.elogistic.backend.identity.internal.domain.ActionProof;
import com.elogistic.backend.identity.internal.domain.CustomerEmail;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.identity.api.StaffAdministration.Code.*;

/** Runtime uses its ordinary DataSource and narrow owner functions, never an offline operator role. */
public final class JdbcWorkforceCommands implements WorkforceCommands {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private record Reservation(UUID account,UUID proof,UUID message,UUID legacy,Instant created,Instant expires,long version,boolean replayed) {}
    private record DeliveryReservation(Reservation reservation,String destination) {}
    private record PreparedScope(Receipt receipt,UUID assignmentId,Purpose purpose) {}
    private final DataSource source;private final StaffAdministration administration;private final InvitationProtection protection;private final JdbcTemplate jdbc;
    private final java.util.function.BooleanSupplier financeEnabled;
    private final boolean pickupReceiving;
    private final boolean pickupCollection;
    private final boolean codCollection;
    private final Set<String> isolatedPermissions;
    private static final Set<String> COD_COURIER = Set.of("COD_COLLECTION_READ", "COD_COLLECTION_CONFIRM");
    private static final Set<String> PICKUP_DISPATCH = Set.of("PICKUP_ASSIGNMENT_READ", "PICKUP_ASSIGNMENT_WRITE");
    private static final Set<String> PICKUP_COURIER = Set.of("PICKUP_TASK_READ", "PICKUP_CONFIRM");
    private static final Set<String> LEGACY_SITE_PERMISSIONS = Set.of("SITE_READ","STATION_INTAKE","STATION_INVENTORY_READ","STATION_SORT_WRITE","STATION_MANIFEST_READ","STATION_MANIFEST_WRITE","STATION_MANIFEST_SEAL","TRANSFER_READ","TRANSFER_PREPARE","LINEHAUL_TRIP_READ","TRANSFER_HANDOVER","LINEHAUL_HANDOVER","LINEHAUL_TRANSPORT","RECEIVING_READ","RECEIVING_CONFIRM","DELIVERY_ELIGIBILITY_READ","DELIVERY_ASSIGNMENT_READ","DELIVERY_ASSIGNMENT_WRITE","DELIVERY_RELEASE","DELIVERY_LOAD_CONFIRM","DELIVERY_CONFIRM","LINEHAUL_INCIDENT_REPORT","TRANSFER_INCIDENT_READ","TRANSFER_INCIDENT_HANDLE","TRANSFER_REROUTE");
    private static final Set<String> PICKUP_PERMISSIONS = Set.of("PICKUP_RECEIVING_READ", "PICKUP_RECEIVING_CONFIRM");
    public JdbcWorkforceCommands(DataSource source,StaffAdministration administration,InvitationProtection protection){
        this(source,administration,protection,()->false);
    }
    public JdbcWorkforceCommands(DataSource source,StaffAdministration administration,InvitationProtection protection,java.util.function.BooleanSupplier financeEnabled){
        this(source, administration, protection, financeEnabled, false);
    }
    public JdbcWorkforceCommands(DataSource source, StaffAdministration administration, InvitationProtection protection,
                                 java.util.function.BooleanSupplier financeEnabled, boolean pickupReceiving) {
        this(source, administration, protection, financeEnabled, pickupReceiving, false);
    }
    public JdbcWorkforceCommands(DataSource source, StaffAdministration administration, InvitationProtection protection,
                                 java.util.function.BooleanSupplier financeEnabled, boolean pickupReceiving,
                                 boolean pickupCollection) {
        this(source, administration, protection, financeEnabled, pickupReceiving, pickupCollection, false);
    }
    public JdbcWorkforceCommands(DataSource source, StaffAdministration administration, InvitationProtection protection,
                                 java.util.function.BooleanSupplier financeEnabled, boolean pickupReceiving,
                                 boolean pickupCollection, boolean codCollection) {
        this(source, administration, protection, financeEnabled, pickupReceiving, pickupCollection, codCollection, Set.of());
    }

    /** BC-074 isolated composition only. Application wiring keeps the existing constructors. */
    public static JdbcWorkforceCommands forDeliveryFailure(DataSource source,
            StaffAdministration administration, InvitationProtection protection) {
        return new JdbcWorkforceCommands(source, administration, protection, () -> false, false, false, false, Set.of("DELIVERY_FAILURE_CONFIRM"));
    }

    /** BC-077 only, independent of failure reporting and collection. */
    public static JdbcWorkforceCommands forHandback(DataSource source,
            StaffAdministration administration, InvitationProtection protection) {
        return new JdbcWorkforceCommands(source, administration, protection, () -> false, false, false, false,
                Set.of("DELIVERY_HANDBACK_CONFIRM", "STATION_HANDBACK_READ", "STATION_HANDBACK_CONFIRM"));
    }

    /** Isolated catalog; persistent TEST uses the separately guarded runtime factory. */
    public static JdbcWorkforceCommands forReturnHandover(DataSource source,
            StaffAdministration administration, InvitationProtection protection) {
        return new JdbcWorkforceCommands(source, administration, protection, () -> false, false, false, false,
                Set.of("RETURN_HANDOVER_CONFIRM"));
    }

    private static final Set<String> CASHIER = Set.of("COD_CASHIER_READ", "COD_CASHIER_COUNT", "COD_CASHIER_CLOSE");
    private static final Set<String> REMITTANCE = Set.of("COD_REMITTANCE_READ", "COD_REMITTANCE_SUBMIT");

    /** FIN03-WORKFORCE-ISOLATED-1. No Finance invitations or collection implied. */
    public static JdbcWorkforceCommands forRemittance(DataSource source,
            StaffAdministration administration, InvitationProtection protection) {
        return remittance(source, administration, protection, false);
    }

    /** TEST only. Assignment is issued to Operations, never Finance or Courier. */
    public static JdbcWorkforceCommands forCashierShift(DataSource source,
            StaffAdministration administration, InvitationProtection protection) {
        return remittance(source, administration, protection, true);
    }

    /** Explicit persistent TEST composition. Each command retains current admission and owning SQL guards. */
    public static JdbcWorkforceCommands forCashierRuntime(DataSource source,
            StaffAdministration administration, InvitationProtection protection,
            java.util.function.BooleanSupplier financeEnabled, boolean pickupReceiving,
            boolean pickupCollection, boolean codCollection) {
        return forCashierRuntime(source,administration,protection,financeEnabled,
                pickupReceiving,pickupCollection,codCollection,false);
    }

    public static JdbcWorkforceCommands forCashierRuntime(DataSource source,
            StaffAdministration administration, InvitationProtection protection,
            java.util.function.BooleanSupplier financeEnabled, boolean pickupReceiving,
            boolean pickupCollection, boolean codCollection, boolean exceptions) {
        return forCashierRuntime(source,administration,protection,financeEnabled,
                pickupReceiving,pickupCollection,codCollection,exceptions,false);
    }

    public static JdbcWorkforceCommands forCashierRuntime(DataSource source,
            StaffAdministration administration, InvitationProtection protection,
            java.util.function.BooleanSupplier financeEnabled, boolean pickupReceiving,
            boolean pickupCollection, boolean codCollection, boolean exceptions, boolean returnHandover) {
        var permissions = new java.util.HashSet<>(CASHIER);
        permissions.add("COD_CASHIER_ASSIGN");
        permissions.addAll(REMITTANCE);
        if(exceptions)permissions.addAll(Set.of("DELIVERY_FAILURE_CONFIRM","DELIVERY_HANDBACK_CONFIRM",
                "STATION_HANDBACK_READ","STATION_HANDBACK_CONFIRM"));
        if(returnHandover && !exceptions)throw new IllegalArgumentException("WORKFORCE_RETURN_TEST_ONLY");
        if(returnHandover)permissions.add("RETURN_HANDOVER_CONFIRM");
        return new JdbcWorkforceCommands(source, administration, protection, financeEnabled,
                pickupReceiving, pickupCollection, codCollection, permissions);
    }

    private static JdbcWorkforceCommands remittance(DataSource source, StaffAdministration administration,
            InvitationProtection protection, boolean shift) {
        var permissions = new java.util.HashSet<>(CASHIER);
        if (shift) permissions.add("COD_CASHIER_ASSIGN");
        permissions.addAll(REMITTANCE);
        return new JdbcWorkforceCommands(source, administration, protection, () -> false,
                false, false, false, permissions);
    }

    private JdbcWorkforceCommands(DataSource source, StaffAdministration administration, InvitationProtection protection,
            java.util.function.BooleanSupplier financeEnabled, boolean pickupReceiving, boolean pickupCollection,
            boolean codCollection, Set<String> isolatedPermissions) {
        this.isolatedPermissions = Set.copyOf(isolatedPermissions);
        this.codCollection = codCollection;
        this.pickupCollection = pickupCollection;
        this.pickupReceiving = pickupReceiving;
        this.source=Objects.requireNonNull(source);this.administration=Objects.requireNonNull(administration);this.protection=Objects.requireNonNull(protection);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);
        this.financeEnabled=Objects.requireNonNull(financeEnabled);
    }
    public Receipt invite(UUID request,UUID key,Invitation command){
        return administration.execute(request,null,context->invite(context,key,command));
    }
    public Receipt invite(StaffAdministration.Context context,UUID key,Invitation command){
        try{
            // Admission deliberately precedes input validation, duplicate lookup and receipt replay.
            current(context);validate(key,command);
            if(command.purpose()==Purpose.FINANCE&&!financeEnabled.getAsBoolean())throw new StaffAdministration.Failure(SERVICE_UNAVAILABLE);
            var rows=jdbc.query("SELECT * FROM identity.reserve_workforce_invitation(?,?,?,?,?,?,?,?,?,?,?)",(r,n)->new Reservation(r.getObject("account_id",UUID.class),r.getObject("proof_id",UUID.class),r.getObject("message_id",UUID.class),r.getObject("legacy_request_id",UUID.class),r.getTimestamp("created_at").toInstant(),r.getTimestamp("expires_at").toInstant(),r.getLong("version"),r.getBoolean("replayed")),context.actorId(),context.sessionId(),context.securityVersion(),context.realmId(),context.environment(),key,command.displayName(),command.email(),command.purpose().name(),command.reason(),context.requestId());
            if(rows.size()!=1)throw new StaffAdministration.Failure(SERVICE_UNAVAILABLE);var reservation=rows.getFirst();
            if(!reservation.replayed())seal(context,key,reservation,command.email());
            current(context);return new Receipt(key,reservation.account(),"INVITE",reservation.version(),"COMMITTED",reservation.replayed());
        }catch(DataAccessException failure){throw translate(failure);}
    }
    private void seal(StaffAdministration.Context actor,UUID key,Reservation r,String email){
        var proof=new ActionProof(r.proof(),r.account(),ActionProof.Purpose.STAFF_INV,r.created(),r.expires(),ActionProof.State.AVAILABLE,null);
        var binding=protection.staffContext(r.message(),proof,email);
        try(var sealed=protection.issue(binding)){
            byte[] verifier=sealed.verifier(),nonce=sealed.nonce(),cipher=sealed.ciphertext();
            try{jdbc.queryForObject("SELECT identity.seal_workforce_invitation(?,?,?,?,?,?,?,?,?,?,?,?)",Object.class,actor.actorId(),actor.sessionId(),actor.securityVersion(),actor.realmId(),actor.environment(),key,r.legacy(),binding.verifierKeyId(),binding.encryptionKeyId(),verifier,nonce,cipher);}
            finally{Arrays.fill(verifier,(byte)0);Arrays.fill(nonce,(byte)0);Arrays.fill(cipher,(byte)0);}
        }
    }
    public Receipt state(UUID request,UUID key,StateChange command){return administration.execute(request,command==null?null:command.accountId(),context->state(context,key,command));}
    public Receipt state(StaffAdministration.Context c,UUID key,StateChange command){
        current(c);if(key==null||key.equals(new UUID(0,0))||command==null||command.accountId()==null||command.expectedVersion()<1||!Set.of("ACTIVE","DISABLED").contains(Objects.toString(command.state(),""))||!text(command.reason(),500))throw new StaffAdministration.Failure(VALIDATION_FAILED);
        try{String result=jdbc.queryForObject("SELECT identity.change_workforce_state(?,?,?,?,?,?,?,?,?,?)::text",String.class,c.actorId(),c.sessionId(),c.securityVersion(),c.realmId(),c.environment(),key,command.accountId(),command.expectedVersion(),command.state(),command.reason());current(c);return JSON.readValue(result,Receipt.class);}
        catch(DataAccessException failure){throw translate(failure);}
    }
    public Receipt disposition(UUID request,UUID key,InvitationDisposition command){return administration.execute(request,command==null?null:command.accountId(),context->disposition(context,key,command));}
    public Receipt disposition(StaffAdministration.Context c,UUID key,InvitationDisposition command){
        current(c);if(key==null||key.equals(new UUID(0,0))||command==null||command.accountId()==null||command.expectedVersion()<1||!Set.of("RESEND","CANCEL").contains(Objects.toString(command.action(),""))||!text(command.reason(),500))throw new StaffAdministration.Failure(VALIDATION_FAILED);
        try{
            var rows=jdbc.query("SELECT * FROM identity.reserve_workforce_disposition(?,?,?,?,?,?,?,?,?,?,?)",(r,n)->new DeliveryReservation(new Reservation(r.getObject("account_id",UUID.class),r.getObject("proof_id",UUID.class),r.getObject("message_id",UUID.class),r.getObject("legacy_request_id",UUID.class),r.getTimestamp("created_at").toInstant(),r.getTimestamp("expires_at")==null?null:r.getTimestamp("expires_at").toInstant(),r.getLong("version"),r.getBoolean("replayed")),r.getString("destination")),c.actorId(),c.sessionId(),c.securityVersion(),c.realmId(),c.environment(),key,command.accountId(),command.expectedVersion(),command.action(),command.reason(),c.requestId());
            if(rows.size()!=1)throw new StaffAdministration.Failure(SERVICE_UNAVAILABLE);var r=rows.getFirst().reservation();
            if(command.action().equals("RESEND")&&!r.replayed())seal(c,key,r,rows.getFirst().destination());current(c);
            return new Receipt(key,r.account(),command.action(),r.version(),"COMMITTED",r.replayed());
        }catch(DataAccessException failure){throw translate(failure);}
    }
    private static final Set<String> HANDBACK_OPERATIONS =
            Set.of("STATION_HANDBACK_READ", "STATION_HANDBACK_CONFIRM");

    @Override public List<String> grantablePermissions(StaffAdministration.Context context, Purpose purpose) {
        current(context);
        if (purpose != Purpose.OPERATIONS && purpose != Purpose.COURIER) return List.of();
        var candidates = new TreeSet<>(LEGACY_SITE_PERMISSIONS);
        candidates.addAll(PICKUP_PERMISSIONS);
        candidates.addAll(PICKUP_DISPATCH);
        candidates.addAll(PICKUP_COURIER);
        candidates.addAll(COD_COURIER);
        candidates.addAll(isolatedPermissions);
        return candidates.stream().filter(code -> sitePermission(context, code))
                .filter(code -> switch (code) {
                    case "SITE_READ", "DELIVERY_ASSIGNMENT_READ" -> true;
                    case "LINEHAUL_TRIP_READ", "LINEHAUL_HANDOVER", "LINEHAUL_TRANSPORT",
                         "LINEHAUL_INCIDENT_REPORT", "DELIVERY_LOAD_CONFIRM", "DELIVERY_CONFIRM",
                         "DELIVERY_FAILURE_CONFIRM", "DELIVERY_HANDBACK_CONFIRM" -> purpose == Purpose.COURIER;
                    default -> (PICKUP_COURIER.contains(code) || COD_COURIER.contains(code)
                            || REMITTANCE.contains(code)) == (purpose == Purpose.COURIER) && !CASHIER.contains(code);
                }).toList();
    }

    private boolean sitePermission(StaffAdministration.Context context, String permission) {
        if (permission == null) return false;
        if (LEGACY_SITE_PERMISSIONS.contains(permission)) return true;
        if (isolatedPermissions.contains(permission))
            return "TEST".equals(context.environment()) ||
                    ("DELIVERY_FAILURE_CONFIRM".equals(permission) && "LOCAL".equals(context.environment()));
        if (!(codCollection && COD_COURIER.contains(permission))
                && !(pickupReceiving && PICKUP_PERMISSIONS.contains(permission))
                && !(pickupCollection && (PICKUP_DISPATCH.contains(permission) || PICKUP_COURIER.contains(permission))))
            return false;
        String environment = context.environment();
        return "LOCAL".equals(environment) || "TEST".equals(environment);
    }

    public ScopePlan prepareScope(StaffAdministration.Context c,UUID key,ScopeMutation input){
        current(c);boolean grant=input!=null&&"GRANT_SITE".equals(input.operation());
        if(key==null||key.equals(new UUID(0,0))||input==null||input.accountId()==null||input.expectedVersion()<1||!text(input.reason(),500)
            ||!Set.of("GRANT_SITE","REVOKE_SITE").contains(Objects.toString(input.operation(),""))
            ||grant&&(input.siteId()==null||input.grantId()!=null||!sitePermission(c, input.permission())||input.effectiveFrom()==null||input.effectiveTo()==null||!input.effectiveTo().isAfter(input.effectiveFrom()))
            ||!grant&&(input.grantId()==null||input.siteId()!=null||input.permission()!=null||input.effectiveFrom()!=null||input.effectiveTo()!=null))throw new StaffAdministration.Failure(VALIDATION_FAILED);
        if (grant && (COD_COURIER.contains(input.permission()) || isolatedPermissions.contains(input.permission()))
                && (java.time.Instant.MIN.equals(input.effectiveFrom()) || java.time.Instant.MAX.equals(input.effectiveTo())))
            throw new StaffAdministration.Failure(VALIDATION_FAILED);
        try{
            String result=jdbc.queryForObject("SELECT identity.prepare_workforce_site_change(?,?,?,?,?,?,?::jsonb)::text",String.class,c.actorId(),c.sessionId(),c.securityVersion(),c.realmId(),c.environment(),key,JSON.writeValueAsString(input));
            PreparedScope plan=JSON.readValue(result,PreparedScope.class);current(c);
            // The owner resolves the target profile, including on original-key replay.
            if (grant && (CASHIER.contains(input.permission()) != (plan.purpose() == Purpose.FINANCE)
                    || REMITTANCE.contains(input.permission()) && plan.purpose() != Purpose.COURIER))
                throw new StaffAdministration.Failure(INVALID_ACCOUNT_STATE);
            if (grant && ((PICKUP_PERMISSIONS.contains(input.permission()) || PICKUP_DISPATCH.contains(input.permission())
                    || HANDBACK_OPERATIONS.contains(input.permission())
                    || "RETURN_HANDOVER_CONFIRM".equals(input.permission())
                    || "COD_CASHIER_ASSIGN".equals(input.permission()))
                    && plan.purpose() != Purpose.OPERATIONS
                    || (PICKUP_COURIER.contains(input.permission()) || COD_COURIER.contains(input.permission())
                        || "DELIVERY_FAILURE_CONFIRM".equals(input.permission())
                        || "DELIVERY_HANDBACK_CONFIRM".equals(input.permission()))
                    && plan.purpose() != Purpose.COURIER))
                throw new StaffAdministration.Failure(INVALID_ACCOUNT_STATE);
            return new ScopePlan(){
                public Receipt receipt(){current(c);return plan.receipt();}public UUID assignmentId(){current(c);return plan.assignmentId();}public Purpose purpose(){current(c);return plan.purpose();}
                public void requireCurrent(Object resource){administration.requireCurrent(c,resource);}
            };
        }catch(DataAccessException failure){throw translate(failure);}
    }
    private void current(StaffAdministration.Context context){administration.requireCurrent(context,TransactionSynchronizationManager.getResource(source));}
    private static void validate(UUID key,Invitation c){
        if(key==null||key.equals(new UUID(0,0))||c==null||c.purpose()==null||!text(c.displayName(),120)||!text(c.reason(),500))throw new StaffAdministration.Failure(VALIDATION_FAILED);
        try{new CustomerEmail(c.email());}catch(RuntimeException invalid){throw new StaffAdministration.Failure(VALIDATION_FAILED);}
    }
    private static boolean text(String s,int max){return s!=null&&!s.isBlank()&&s.equals(s.strip())&&s.length()<=max&&s.codePoints().noneMatch(Character::isISOControl);}
    private static StaffAdministration.Failure translate(DataAccessException failure){
        String message=Objects.toString(failure.getMostSpecificCause().getMessage(),"");
        var code=message.contains("IDEMPOTENCY_CONFLICT")?IDEMPOTENCY_CONFLICT:message.contains("IDENTITY_CONFLICT")?IDENTITY_CONFLICT:message.contains("AUTHORITY_REQUIRED")?AUTHORITY_REQUIRED:message.contains("VALIDATION_FAILED")?VALIDATION_FAILED:message.contains("RESOURCE_NOT_FOUND")?RESOURCE_NOT_FOUND:message.contains("PRECONDITION_STALE")?PRECONDITION_STALE:message.contains("INVALID_ACCOUNT_STATE")?INVALID_ACCOUNT_STATE:message.contains("RATE_LIMITED")?RATE_LIMITED:SERVICE_UNAVAILABLE;
        return new StaffAdministration.Failure(code);
    }
}
