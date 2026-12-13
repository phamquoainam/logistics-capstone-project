package com.elogistic.backend.dispatch.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import com.elogistic.backend.dispatch.api.LinehaulIncidentReports.*;

/** Explicit handling-v2 projections. Data never conveys authority or changes physical facts. */
public interface LinehaulIncidentHandling {
    enum Profile { CUR06_LOCAL_V1, CUR06_COMPONENT_V1 }
    enum State { NEW, ACKNOWLEDGED, ESCALATED, RESOLVED }
    enum Action { ACKNOWLEDGE, ESCALATE, RESOLVE }
    enum EventAction { REPORTED, ACKNOWLEDGE, ESCALATE, RESOLVE }
    enum PolicyStatus { NOT_CONFIGURED, CONFIGURED }
    record AtReport(UUID caseId,long policyVersion,Profile policyProfile,Instant ackDueAt,Instant resolutionDueAt,UUID initialQueueSiteId) {}
    record Report(String schemaVersion,UUID reportId,UUID tripId,long tripVersionAtReport,UUID assignmentId,long assignmentVersion,
        long reportSequence,Type type,String reason,DeclarationKind declarationKind,UUID reporterAccountId,Instant reportedAt,
        Evidence evidence,PolicyStatus handlingPolicyStatus,AtReport handlingAtReport) {}
    record Result(Report report,LinehaulPlanning.Receipt receipt) {}
    record History(String schemaVersion,UUID tripId,List<Report> items,long total,Long nextAfterSequence){public History{items=List.copyOf(items);}}
    record Inbox(String schemaVersion,UUID siteId,List<Report> items,long total,UUID nextAfter){public Inbox{items=List.copyOf(items);}}
    record CaseSnapshot(String schemaVersion,UUID caseId,UUID reportId,long policyVersion,Profile policyProfile,Instant ackDueAt,
        Instant resolutionDueAt,UUID queueSiteId,State state,long version,Instant firstAcknowledgedAt,Instant queueAcknowledgedAt,Instant createdAt,Instant updatedAt) {}
    record Entry(@JsonProperty("case") CaseSnapshot incidentCase,boolean ackOverdue,boolean resolutionOverdue) {}
    record CaseInbox(String schemaVersion,UUID siteId,List<Entry> items,long total,UUID nextAfter,Instant observedAt){public CaseInbox{items=List.copyOf(items);}}
    record Detail(String schemaVersion,@JsonProperty("case") CaseSnapshot incidentCase,Instant observedAt,boolean ackOverdue,boolean resolutionOverdue,List<Action> allowedActions){public Detail{allowedActions=List.copyOf(allowedActions);}}
    record Event(String schemaVersion,UUID eventId,UUID caseId,long version,EventAction action,State fromState,UUID fromSiteId,
        String reason,UUID actorId,UUID siteId,Instant occurredAt,@JsonProperty("case") CaseSnapshot incidentCase) {}
    record CaseHistory(String schemaVersion,UUID caseId,UUID reportId,List<Event> items,long total,Long nextAfterVersion){public CaseHistory{items=List.copyOf(items);}}
    record CaseResult(String schemaVersion,@JsonProperty("case") CaseSnapshot incidentCase,Event event,LinehaulPlanning.Receipt receipt) {}
    record OwnStatus(String schemaVersion,UUID reportId,UUID caseId,long policyVersion,State state,long version,
        Instant ackDueAt,Instant resolutionDueAt,Instant firstAcknowledgedAt,Instant updatedAt) {}
    record Command(UUID reportId,long expectedVersion,Action action,String reason) {}
    <T>T report(CourierAccess access,UUID key,LinehaulIncidentReports.Command command,Function<View<Result>,T> work);
    <T>T recover(CourierAccess access,UUID key,Function<View<Result>,T> work);
    <T>T courierHistory(CourierAccess access,UUID trip,Long after,int limit,Function<View<History>,T> work);
    <T>T ownStatus(CourierAccess access,UUID trip,UUID report,Function<View<OwnStatus>,T> work);
    <T>T opsReports(OpsAccess access,UUID site,UUID trip,UUID after,int limit,Function<View<Inbox>,T> work);
    <T>T opsReport(OpsAccess access,UUID site,UUID report,Function<View<Report>,T> work);
    <T>T inbox(OpsAccess access,UUID site,UUID after,int limit,Function<View<CaseInbox>,T> work);
    <T>T detail(OpsAccess access,UUID site,UUID report,Function<View<Detail>,T> work);
    <T>T history(OpsAccess access,UUID site,UUID report,Long after,int limit,Function<View<CaseHistory>,T> work);
    <T>T command(OpsAccess access,UUID site,UUID key,Command command,Function<View<CaseResult>,T> work);
    <T>T recoverCommand(OpsAccess access,UUID site,UUID key,Function<View<CaseResult>,T> work);
}
