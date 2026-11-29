package com.elogistic.backend.notifications.internal.application;

import com.elogistic.backend.identity.api.admin.AdminFailure;
import com.elogistic.backend.notifications.api.AdminWorkNotificationReads;
import java.time.*;
import java.util.*;

public final class CurrentAdminWorkNotifications implements AdminWorkNotificationReads {
    private final Source source;private final Clock clock;
    public CurrentAdminWorkNotifications(Source source,Clock clock){this.source=Objects.requireNonNull(source);this.clock=Objects.requireNonNull(clock);}
    public void requireAuthority(){source.requireAuthority();}
    public Result read(UUID requestId,Input input){
        requireAuthority();Window window;
        try{
            if(requestId==null||input==null||!utc(input.from())||!utc(input.to())||input.page()!=null&&!input.page().matches("0|[1-9][0-9]?|100"))throw new IllegalArgumentException();
            Instant from=Instant.parse(input.from()),to=Instant.parse(input.to());int page=input.page()==null?0:Integer.parseInt(input.page());
            if(!from.isBefore(to)||to.isAfter(clock.instant())||Duration.between(from,to).compareTo(Duration.ofDays(31))>0)throw new IllegalArgumentException();
            window=new Window(from,to,page);
        }catch(RuntimeException invalid){throw new AdminFailure("VALIDATION_FAILED");}
        SourcePage value=source.read(requestId,window);
        if(value==null||value.observedAt()==null||value.observedAt().isAfter(clock.instant())||value.observedAt().isBefore(window.to())||value.page()!=window.page()||value.items().size()>20||value.hasNext()&&value.items().size()!=20)throw unavailable();
        var ids=new HashSet<UUID>();var apps=new HashSet<UUID>();Fact previous=null;var result=new ArrayList<Item>();
        for(Fact fact:value.items()){
            if(fact==null||fact.id()==null||fact.applicationId()==null||fact.id().equals(new UUID(0,0))||fact.applicationId().equals(new UUID(0,0))||fact.revision()<1||fact.revision()>9007199254740991L||fact.assignmentVersion()<1||fact.assignmentVersion()>9007199254740991L||fact.occurredAt()==null||fact.occurredAt().isBefore(window.from())||!fact.occurredAt().isBefore(window.to())||fact.occurredAt().isAfter(value.observedAt())||!ids.add(fact.id())||!apps.add(fact.applicationId()))throw unavailable();
            if(previous!=null&&(previous.occurredAt().isBefore(fact.occurredAt())||previous.occurredAt().equals(fact.occurredAt())&&previous.id().toString().compareTo(fact.id().toString())<=0))throw unavailable();
            result.add(new Item(fact.id(),"MERCHANT_REVIEW_ASSIGNED",fact.applicationId(),fact.revision(),fact.assignmentVersion(),fact.occurredAt(),"/admin/merchants/applications?applicationId="+fact.applicationId()));previous=fact;
        }
        return new Result("CURRENT_ASSIGNEE",value.observedAt(),result,window.page(),20,value.hasNext(),new Coverage("CURRENT_ASSIGNMENTS_ONLY","SOURCE_NOT_IMPLEMENTED","SOURCE_NOT_IMPLEMENTED","SOURCE_NOT_IMPLEMENTED","SOURCE_NOT_IMPLEMENTED","SOURCE_NOT_IMPLEMENTED","SOURCE_NOT_IMPLEMENTED"));
    }
    private static boolean utc(String value){return value!=null&&value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](\\.[0-9]{1,6})?Z");}
    private static AdminFailure unavailable(){return new AdminFailure("SERVICE_UNAVAILABLE");}
}
