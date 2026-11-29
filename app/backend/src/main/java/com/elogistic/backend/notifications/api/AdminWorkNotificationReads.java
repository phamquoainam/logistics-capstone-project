package com.elogistic.backend.notifications.api;

import java.time.Instant;
import java.util.*;

/** Notifications owns the wire projection; workflow supplies facts through public owner ports. */
public interface AdminWorkNotificationReads {
    void requireAuthority();
    Result read(UUID requestId,Input input);
    record Input(String from,String to,String page){}
    record Window(Instant from,Instant to,int page){}
    record Fact(UUID id,UUID applicationId,long revision,long assignmentVersion,Instant occurredAt){}
    record SourcePage(Instant observedAt,List<Fact> items,int page,boolean hasNext){public SourcePage{items=List.copyOf(items);}}
    interface Source {void requireAuthority();SourcePage read(UUID requestId,Window query);}
    record Item(UUID id,String kind,UUID applicationId,long revision,long assignmentVersion,Instant occurredAt,String targetPath){}
    record Coverage(String merchantReviewAssignments,String decisionAlerts,String securityIncidents,String serviceNetworkChanges,String integrationAlerts,String readTracking,String historicalInbox){}
    record Result(String scope,Instant observedAt,List<Item> items,int page,int size,boolean hasNext,Coverage coverage){public Result{items=List.copyOf(items);}}
}
