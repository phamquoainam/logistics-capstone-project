package com.elogistic.backend.identity.internal.application;

import com.elogistic.backend.identity.api.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

/** Canonical untrusted keyset boundary. Current admission, never the cursor, supplies authority. */
final class SecurityEventWindow {
    static final Set<String> TYPES=Set.of("IDENTITY_LOGIN","IDENTITY_REFRESH","IDENTITY_REFRESH_REPLAY","IDENTITY_LOGOUT");
    private static final Pattern TUPLE=Pattern.compile("\\[1,\"([^\"]+)\",\"([^\"]+)\",\"([^\"]+)\",\"([^\"]+)\",(null|\"[A-Z_]+\"),\"([^\"]+)\",\"([^\"]+)\"\\]");
    final UUID actor,realm,beforeId;
    final Instant from,to,beforeTime;
    final String type;
    final int limit;
    private SecurityEventWindow(UUID actor,UUID realm,Instant from,Instant to,String type,int limit,Instant beforeTime,UUID beforeId){this.actor=actor;this.realm=realm;this.from=from;this.to=to;this.type=type;this.limit=limit;this.beforeTime=beforeTime;this.beforeId=beforeId;}
    private static IdentityCommandFailure invalid(){return new IdentityCommandFailure(IdentityCommandFailure.Code.VALIDATION_FAILED);}
    static Instant instant(String value){
        try{if(value==null||value.length()>40||!value.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d{3}(?:\\d{3})?)?Z"))throw invalid();var parsed=Instant.parse(value);if(!parsed.toString().equals(value))throw invalid();return parsed;}catch(DateTimeException failure){throw invalid();}
    }
    private static UUID id(String value){try{var id=UUID.fromString(value);if(!id.toString().equals(value)||id.equals(new UUID(0,0)))throw invalid();return id;}catch(IllegalArgumentException invalid){throw invalid();}}
    static SecurityEventWindow parse(IdentitySecurityEventQueries.Query query,UUID actor,UUID realm,Instant now){
        Instant from=instant(query.from()),to=instant(query.to());int limit=query.limit()==null?25:query.limit();
        if(!from.isBefore(to)||to.isAfter(now)||Duration.between(from,to).compareTo(Duration.ofDays(31))>0||limit<1||limit>50||query.type()!=null&&!TYPES.contains(query.type()))throw invalid();
        var window=new SecurityEventWindow(actor,realm,from,to,query.type(),limit,null,null);
        if(query.before()==null)return window;
        try{
            if(!query.before().matches("[A-Za-z0-9_-]{1,512}"))throw invalid();
            String decoded=new String(Base64.getUrlDecoder().decode(query.before()),StandardCharsets.UTF_8);var match=TUPLE.matcher(decoded);if(!match.matches())throw invalid();
            if(!match.group(1).equals(actor.toString())||!match.group(2).equals(realm.toString())||!match.group(3).equals(from.toString())||!match.group(4).equals(to.toString())||!match.group(5).equals(query.type()==null?"null":"\""+query.type()+"\""))throw invalid();
            // Groups 1..5 are actor,realm,from,to,type; group6 is the boundary time.
            return window.boundary(query.before(),decoded);
        }catch(IllegalArgumentException failure){throw invalid();}
    }
    private SecurityEventWindow boundary(String encoded,String decoded){
        var match=TUPLE.matcher(decoded);if(!match.matches())throw invalid();
        Instant time=instant(match.group(6));UUID id=id(match.group(7));
        if(time.isBefore(from)||!time.isBefore(to)||!cursor(time,id).equals(encoded))throw invalid();
        return new SecurityEventWindow(actor,realm,from,to,type,limit,time,id);
    }
    String cursor(Instant time,UUID id){
        String json="[1,\""+actor+"\",\""+realm+"\",\""+from+"\",\""+to+"\","+(type==null?"null":"\""+type+"\"")+",\""+time+"\",\""+id+"\"]";
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
    boolean contains(IdentitySecurityEventQueries.Event event){return event!=null&&event.id()!=null&&!event.id().equals(new UUID(0,0))&&TYPES.contains(event.type())&&(type==null||type.equals(event.type()))&&event.occurredAt()!=null&&!event.occurredAt().isBefore(from)&&event.occurredAt().isBefore(to);}
}
