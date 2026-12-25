package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.ReturnHandovers;
import java.sql.Connection;
import java.time.Instant;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Isolated TEST adapter; its default-off binding performs no activation or target migration.
 * V103 owns atomic receipt/custody writes. No direct private-table access or blind retry. */
public final class JdbcReturnHandovers implements ReturnHandovers {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier enabled;
    private final JsonMapper json=JsonMapper.builder().build();

    public JdbcReturnHandovers(DataSource source,String environment,BooleanSupplier enabled) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source=Objects.requireNonNull(source);this.enabled=Objects.requireNonNull(enabled);
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
    }
    @Override public Current current(Access access,Selection selected) {
        return execute(access,selected,true,(subject,check)-> {
            var row=read(subject,selected,"CURRENT_RETURN",selection(selected));
            requireBindings(selected,row);
            var result=new Current(selected,row.path("sourceDigest").asString(),uuid(row,"confirmationId"),
                    uuid(row,"handoverReceiptId"),stage(row),row.path("canConfirmRecipient").asBoolean(),
                    row.path("canCompleteHandover").asBoolean());
            if (!result.sourceDigest().matches("[a-f0-9]{64}")
                    || result.canConfirmRecipient() && result.canCompleteHandover()
                    || result.canConfirmRecipient() && result.stage()!=Stage.AVAILABLE
                    || result.canCompleteHandover() && result.stage()!=Stage.RECIPIENT_CONFIRMED) throw unavailable();
            check.run();return new Observed<>(result,()->same(row,read(subject,selected,"CURRENT_RETURN",selection(selected))));
        });
    }
    @Override public Receipt confirmRecipient(Access access,Command command) {
        if (command.confirmation()!=null) throw new IllegalArgumentException("RETURN_RECIPIENT_COMMAND_REQUIRED");
        return command(access,command,"RECIPIENT_CONFIRM");
    }
    @Override public Receipt completeHandover(Access access,Command command) {
        if (command.confirmation()==null) throw new IllegalArgumentException("RETURN_COMMITTED_CONFIRMATION_REQUIRED");
        return command(access,command,"STATION_HANDOVER_COMPLETE");
    }
    private Receipt command(Access access,Command command,String operation) {
        return execute(access,command.selected(),true,(subject,check)-> {
            var input=input(command);
            // The closed DB command looks up the original key first and never resubmits a prior movement.
            var value=jdbc.queryForObject("SELECT dispatch.return_handover_command(?,?,?,'TEST',?,?,?,?::jsonb)",
                    String.class,subject.account(),subject.session(),subject.securityVersion(),command.selected().station(),
                    command.originalKey(),operation,json.writeValueAsString(input));
            var row=tree(value);
            var lookup=Map.of("originalKey",command.originalKey(),"command",input);
            var mode="RECIPIENT_CONFIRM".equals(operation)?"RECIPIENT_CONFIRMATION_RECEIPT":"HANDOVER_RECEIPT";
            check.run();return new Observed<>(receipt(command.selected(),row),
                    ()->same(row,read(subject,command.selected(),mode,lookup)));
        });
    }
    @Override public Optional<Receipt> recipientReceipt(Access access,Command command) {
        if (command.confirmation()!=null) throw new IllegalArgumentException("RETURN_RECIPIENT_COMMAND_REQUIRED");
        return lookup(access,command,"RECIPIENT_CONFIRMATION_RECEIPT");
    }
    @Override public Optional<Receipt> handoverReceipt(Access access,Command command) {
        if (command.confirmation()==null) throw new IllegalArgumentException("RETURN_COMMITTED_CONFIRMATION_REQUIRED");
        return lookup(access,command,"HANDOVER_RECEIPT");
    }
    private Optional<Receipt> lookup(Access access,Command command,String mode) {
        return execute(access,command.selected(),false,(subject,check)-> {
            var input=Map.of("originalKey",command.originalKey(),"command",input(command));
            var row=read(subject,command.selected(),mode,input);
            check.run();return new Observed<>(row==null?Optional.empty():Optional.of(receipt(command.selected(),row)),
                    ()->{
                        var recorded=read(subject,command.selected(),mode,input);
                        // A miss is unresolved, not immutable absence: the same transaction may
                        // record this original command next. SQL still checks authority/binding.
                        if(row!=null)same(row,recorded);
                    });
        });
    }
    private record Observed<T>(T value,Runnable requireUnchanged) {}
    private <T> T execute(Access access,Selection selected,boolean live,BiFunction<Subject,Runnable,Observed<T>> work) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)) throw unavailable();
        try {
            var connection=holder.getConnection();var thread=Thread.currentThread();
            Runnable bound=()-> {
                if (!enabled.getAsBoolean() || Thread.currentThread()!=thread || holder.isRollbackOnly()
                        || TransactionSynchronizationManager.getResource(source)!=holder
                        || !TransactionSynchronizationManager.isActualTransactionActive()
                        || !TransactionSynchronizationManager.isSynchronizationActive()
                        || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw unavailable();
                try {
                    if (connection!=holder.getConnection() || connection.getAutoCommit() || connection.isReadOnly()
                            || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED) throw unavailable();
                } catch(java.sql.SQLException failure) { throw unavailable(); }
            };
            bound.run();var subject=Objects.requireNonNull(access.requireCurrent(holder,selected));
            Runnable current=()-> {
                bound.run();
                if (!subject.equals(access.requireCurrent(holder,selected))) throw unavailable();
                if (live) access.requireCurrentReturn(holder,selected);
                bound.run();
            };
            current.run();
            var observed=work.apply(subject,current);current.run();
            // Admission callbacks may already be closed here. Keep only server SQL and
            // the privately bound transaction/IDs; Orders retains its own source checks.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if(readOnly) throw unavailable();bound.run();observed.requireUnchanged().run();bound.run();
                }
            });
            return observed.value();
        } catch(RuntimeException|Error failure) { holder.setRollbackOnly();throw failure; }
    }
    private JsonNode read(Subject subject,Selection selected,String mode,Object input) {
        return tree(jdbc.queryForObject("SELECT dispatch.return_handover_read(?,?,?,'TEST',?,?,?::jsonb)",String.class,
                subject.account(),subject.session(),subject.securityVersion(),selected.station(),mode,json.writeValueAsString(input)));
    }
    private Map<String,Object> selection(Selection value) {
        return Map.of("returnId",value.action(),"returnVersion",value.actionVersion(),"shipmentId",value.shipment(),
                "stationVersion",value.stationVersion(),"parcelIds",value.parcels());
    }
    private Map<String,Object> input(Command value) {
        var input=new LinkedHashMap<>(selection(value.selected()));
        input.put("sourceDigest",value.sourceDigest());input.put("acknowledged",value.acknowledged());
        if(value.confirmation()!=null) input.put("confirmationId",value.confirmation());return input;
    }
    private JsonNode tree(String value) { return value==null?null:json.readTree(value); }
    private static UUID uuid(JsonNode row,String name) { return row.path(name).isNull()?null:UUID.fromString(row.path(name).asString()); }
    private static Instant instant(JsonNode row,String name) { return row.path(name).isNull()?null:Instant.parse(row.path(name).asString()); }
    private static Stage stage(JsonNode row) { return Stage.valueOf(row.path("stage").asString()); }
    private static void same(JsonNode expected,JsonNode current) {
        if(!Objects.equals(expected,current)) throw unavailable();
    }
    private static Receipt receipt(Selection selected,JsonNode row) {
        requireBindings(selected,row);
        var receipt=new Receipt(selected,uuid(row,"confirmationId"),instant(row,"confirmedAt"),
                uuid(row,"handoverReceiptId"),instant(row,"handedOverAt"),stage(row));
        if(receipt.confirmation()==null || receipt.confirmedAt()==null || receipt.stage()==Stage.AVAILABLE
                || (receipt.stage()==Stage.RETURNED)!=(receipt.receipt()!=null && receipt.handedOverAt()!=null)) throw unavailable();
        return receipt;
    }
    private static void requireBindings(Selection selected,JsonNode row) {
        if(row==null || !row.path("returnId").asString().equals(selected.action().toString())
                || row.path("returnVersion").asLong()!=selected.actionVersion()
                || !row.path("shipmentId").asString().equals(selected.shipment().toString())
                || !row.path("stationId").asString().equals(selected.station().toString())
                || row.path("stationVersion").asLong()!=selected.stationVersion()
                || !row.path("parcelIds").isArray() || row.path("parcelIds").size()!=selected.parcels().size()) throw unavailable();
        var parcels=new ArrayList<UUID>();
        for(var parcel:row.path("parcelIds")) parcels.add(UUID.fromString(parcel.asString()));
        if(!parcels.equals(selected.parcels())) throw unavailable();
    }
    private static IllegalStateException unavailable() { return new IllegalStateException("RETURN_HANDOVER_UNAVAILABLE"); }
}
