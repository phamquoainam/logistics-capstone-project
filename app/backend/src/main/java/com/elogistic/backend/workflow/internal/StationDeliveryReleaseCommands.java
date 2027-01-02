package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.orders.api.*;
import java.util.*;
import java.util.function.Function;
import static com.elogistic.backend.dispatch.api.StationDeliveryRelease.Code.*;

/** Native pending writer -> physical/Orders -> terminal -> genuine assignment.
 * Public source callbacks close before custody changes. Owning private source
 * checks/locks remain through commit; the writer retains its expected NEW state. */
public final class StationDeliveryReleaseCommands {
    private final StationDeliveryRelease release;
    private final DeliveryAssignments assignments;
    private final DeliveryAssignmentLoadReads loads;
    private final DestinationPhysicalChecks routing;
    private final DestinationRestrictionChecks restrictions;
    private final TerminalDeliveryFacts terminal;
    private final CodDispatchChecks cod;
    private final Optional<FailedDeliveryCommands> failures;

    public StationDeliveryReleaseCommands(StationDeliveryRelease release,DeliveryAssignments assignments,
            StationParcelReads parcels,StationParcelRoutingReads routing,DeliveryRestrictionReads restrictions,
            DeliveryRestrictionReads.Policy policy,TerminalDeliveryFacts terminal) {
        this(release, assignments, parcels, routing, restrictions, policy, terminal, null);
    }

    StationDeliveryReleaseCommands(StationDeliveryRelease release,DeliveryAssignments assignments,
            StationParcelReads parcels,StationParcelRoutingReads routing,DeliveryRestrictionReads restrictions,
            DeliveryRestrictionReads.Policy policy,TerminalDeliveryFacts terminal, CodDispatchChecks cod) {
        this(release,assignments,parcels,routing,restrictions,policy,terminal,cod,Optional.empty());
    }

    /** Explicit TEST composition only; Orders independently verifies each non-COD source. */
    public StationDeliveryReleaseCommands(StationDeliveryRelease release,DeliveryAssignments assignments,
            StationParcelReads parcels,StationParcelRoutingReads routing,DeliveryRestrictionReads restrictions,
            DeliveryRestrictionReads.Policy policy,TerminalDeliveryFacts terminal,CodDispatchChecks cod,
            Optional<FailedDeliveryCommands> failures) {
        this.cod = cod;
        this.failures=Objects.requireNonNull(failures);
        this.release=Objects.requireNonNull(release);this.assignments=Objects.requireNonNull(assignments);
        this.loads=new DeliveryAssignmentLoadReads(assignments,Objects.requireNonNull(parcels));
        this.routing=new DestinationPhysicalChecks(routing);this.restrictions=new DestinationRestrictionChecks(restrictions,policy);
        this.terminal=Objects.requireNonNull(terminal);
    }
    private static StationDeliveryRelease.Failure fail(StationDeliveryRelease.Code code){return new StationDeliveryRelease.Failure(code);}
    public StationDeliveryRelease.Result ops(StationDeliveryRelease.OpsAccess access,UUID site,UUID key,StationDeliveryRelease.Command command) {
        Objects.requireNonNull(command);
        return release.opsCommand(access,site,key,command,pending->execute(pending,command,site,null,
            work->assignments.detail(access,site,command.reference().assignmentId(),work)));
    }
    public StationDeliveryRelease.Result courier(StationDeliveryRelease.CourierAccess access,UUID key,StationDeliveryRelease.Command command) {
        Objects.requireNonNull(command);
        return release.courierCommand(access,key,command,pending->execute(pending,command,null,access.accountId(),
            work->assignments.courierDetail(access,command.reference().assignmentId(),work)));
    }
    private Set<UUID> verifyRestrictions(StationParcelReads.Access access, List<StationParcelReads.Binding> bindings) {
        var completed = new HashSet<UUID>();
        for (var binding : bindings) {
            if (completed.contains(binding.shipmentId())) continue;
            if (cod != null) {
                var required = cod.requiredGroup(access, binding);
                if (required.isPresent()) {
                    var group = bindings.stream().filter(b -> binding.shipmentId().equals(b.shipmentId())).toList();
                    var expected = required.orElseThrow();
                    if (expected.size() != group.size() || !new HashSet<>(group).equals(new HashSet<>(expected)))
                        throw fail(STATE_CONFLICT);
                    cod.requireComplete(access, group);
                    completed.add(binding.shipmentId());
                    continue;
                }
            }
            restrictions.read(access, binding, result -> {
                if (!(result instanceof DestinationRestrictionChecks.Verified verified)) throw fail(RELEASE_UNAVAILABLE);
                if (!verified.blockers().isEmpty()) throw fail(STATE_CONFLICT);
                return null;
            });
        }
        return Set.copyOf(completed);
    }

    private StationDeliveryRelease.Result execute(StationDeliveryRelease.Pending pending,StationDeliveryRelease.Command command,
            UUID site,UUID courier,Function<Function<DeliveryAssignments.View,StationDeliveryRelease.Result>,StationDeliveryRelease.Result> read) {
        var replay=pending.replay();if(replay.isPresent())return replay.get();
        pending.stabilize();var load=pending.load();
        if(!command.reference().equals(load.reference()))throw fail(PRECONDITION_STALE);
        if(site!=null&&!site.equals(load.siteId()) || courier!=null&&!courier.equals(load.courierId()))throw fail(RESOURCE_NOT_FOUND);
        var selected=load.items();var bindings=load.bindings();
        if(command.scan()!=null&&!bindings.contains(command.scan().binding()))throw fail(STATE_CONFLICT);
        for(var item:selected) {
            var physical=routing.readForRelease(pending,item.binding());
            if(!(physical instanceof DestinationPhysicalChecks.Verified verified))throw fail(RELEASE_UNAVAILABLE);
            if(!verified.blockers().isEmpty())throw fail(STATE_CONFLICT);
        }
        Object[] resource={null};boolean[] live={true};var thread=Thread.currentThread();
        var sourceAccess=new StationParcelReads.Access() {
            public void requireCurrent(Object actual) {
                if(!live[0]||Thread.currentThread()!=thread||actual==null||resource[0]!=null&&resource[0]!=actual)throw fail(AUTHORITY_REQUIRED);
                pending.requireCurrent(actual);resource[0]=actual;
            }
            public void requireHeld(StationParcelReads.Binding binding) {
                if(!live[0]||Thread.currentThread()!=thread||!bindings.contains(binding))throw fail(AUTHORITY_REQUIRED);
                pending.requireHeld(binding);
            }
        };
        try {
            var codShipments=verifyRestrictions(sourceAccess, bindings);
            for(int offset=0;offset<bindings.size();offset+=50) {
                var batch=bindings.subList(offset,Math.min(offset+50,bindings.size()));
                terminal.read(sourceAccess,batch,view->{
                    if(view==null||resource[0]==null)throw fail(RELEASE_UNAVAILABLE);
                    view.requireCurrent(resource[0]);
                    if(!(view.result() instanceof TerminalDeliveryFacts.Available available))throw fail(RELEASE_UNAVAILABLE);
                    available.snapshot().requireExactRequest(batch);
                    if(available.snapshot().items().stream().anyMatch(fact->fact.state()!=TerminalDeliveryFacts.State.NONE))throw fail(STATE_CONFLICT);
                    return null;
                });
            }
            if(resource[0]==null)throw fail(RELEASE_UNAVAILABLE);
            // No terminal/held callback survives this point. Private owning
            // source currentness remains mandatory independently through commit.
            return read.apply(view->{
                var full=view.assignment();
                if(full.state()!=DeliveryAssignments.State.ASSIGNED||!full.id().equals(load.reference().assignmentId())
                    ||full.version()!=load.reference().assignmentVersion()||!full.siteId().equals(load.siteId())
                    ||!full.courierId().equals(load.courierId())||!full.items().equals(selected))throw fail(PRECONDITION_STALE);
                var labels=loads.project(view);
                if(!labels.assignment().equals(full))throw fail(PRECONDITION_STALE);
                if(command.scan()!=null&&labels.labels().stream().noneMatch(label->label.parcelId().equals(command.scan().binding().parcelId())
                    &&label.shipmentId().equals(command.scan().binding().shipmentId())&&label.barcode().equals(command.scan().barcode())))throw fail(STATE_CONFLICT);
                var validation=new StationDeliveryRelease.Validation() {
                    public void requireCurrent(Object actual) {
                        if(!live[0]||Thread.currentThread()!=thread||actual!=resource[0])throw fail(AUTHORITY_REQUIRED);
                        pending.requireCurrent(actual);view.requireCurrent(actual);
                        if(!load.equals(pending.load())||!full.equals(view.assignment()))throw fail(PRECONDITION_STALE);
                    }
                    public void requireItem(DeliveryAssignments.Item item) {
                        requireCurrent(resource[0]);if(!selected.contains(item))throw fail(AUTHORITY_REQUIRED);
                        pending.requireHeld(item.binding());view.requireAssigned(item.binding());
                    }
                };
                validation.requireCurrent(resource[0]);selected.forEach(validation::requireItem);
                var result=pending.commit(validation);
                var candidates=!codShipments.isEmpty() && failures.filter(FailedDeliveryCommands::supportsCodFailures).isPresent()
                        ?selected:selected.stream().filter(item->!codShipments.contains(item.binding().shipmentId())).toList();
                if(failures.isPresent()&&!candidates.isEmpty()&&result.workspace().completed()!=null) {
                    if(result.receipt().replayed()||command.operation()!=StationDeliveryRelease.Operation.CONFIRM
                            ||!load.equals(result.workspace().load()))throw fail(STATE_CONFLICT);
                    var revision=new FailedDeliveryReads.Revision(load.reference().assignmentId(),load.reference().assignmentVersion());
                    var moved=candidates.stream().map(item->new FailedDeliveryReads.Release(item.binding(),revision,
                        load.courierId(),result.workspace().completed().movementId(),Math.incrementExact(item.custodyVersion()))).toList();
                    failures.get().initialize(new FailedDeliveryCommands.NewRelease() {
                        public void requireCurrent(Object actual) {
                            if(!live[0]||Thread.currentThread()!=thread||actual!=resource[0])throw fail(AUTHORITY_REQUIRED);
                            pending.requireCurrent(actual);
                        }
                        public UUID operationId(){return result.receipt().operationId();}
                        public List<FailedDeliveryReads.Release> items(){return moved;}
                    });
                }
                return result;
            });
        }finally{live[0]=false;}
    }
}
