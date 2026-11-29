package com.elogistic.backend.identity.internal.application;

import com.elogistic.backend.identity.api.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

/** D7 cursor binds the target as well as current subject/Realm and every filter. */
final class IamOperationWindow {
    static final Set<String> TYPES=Set.of("IDENTITY_ACCOUNT_PROVISIONED","IDENTITY_INVITATION_RESENT","IDENTITY_ACCOUNT_DISABLED","IDENTITY_ACCOUNT_REACTIVATED");
    private static final Pattern TUPLE=Pattern.compile("\\[1,\"([^\"]+)\",\"([^\"]+)\",\"([^\"]+)\",\"([^\"]+)\",\"([^\"]+)\",(null|\"[A-Z_]+\"),\"([^\"]+)\",\"([^\"]+)\"\\]");
    final UUID actor,realm,target,beforeId;final Instant from,to,beforeAt;final String type;final int limit;
    private IamOperationWindow(UUID actor,UUID realm,UUID target,Instant from,Instant to,String type,int limit,Instant beforeAt,UUID beforeId){this.actor=actor;this.realm=realm;this.target=target;this.from=from;this.to=to;this.type=type;this.limit=limit;this.beforeAt=beforeAt;this.beforeId=beforeId;}
    private static IdentityCommandFailure invalid(){return new IdentityCommandFailure(IdentityCommandFailure.Code.VALIDATION_FAILED);}
    static IamOperationWindow parse(IdentityIamOperationsQueries.Query q,UUID actor,UUID realm,Instant now){
        Instant from=SecurityEventWindow.instant(q.from()),to=SecurityEventWindow.instant(q.to());int limit=q.limit()==null?25:q.limit();
        if(!from.isBefore(to)||to.isAfter(now)||Duration.between(from,to).compareTo(Duration.ofDays(31))>0||limit<1||limit>50||q.type()!=null&&!TYPES.contains(q.type()))throw invalid();
        var first=new IamOperationWindow(actor,realm,q.accountId(),from,to,q.type(),limit,null,null);if(q.before()==null)return first;
        try{
            if(!q.before().matches("[A-Za-z0-9_-]{1,512}"))throw invalid();
            String decoded=new String(Base64.getUrlDecoder().decode(q.before()),StandardCharsets.UTF_8);var match=TUPLE.matcher(decoded);if(!match.matches())throw invalid();
            if(!match.group(1).equals(actor.toString())||!match.group(2).equals(realm.toString())||!match.group(3).equals(q.accountId().toString())||!match.group(4).equals(from.toString())||!match.group(5).equals(to.toString())||!match.group(6).equals(q.type()==null?"null":"\""+q.type()+"\""))throw invalid();
            Instant at=SecurityEventWindow.instant(match.group(7));UUID id=UUID.fromString(match.group(8));
            if(id.equals(new UUID(0,0))||!id.toString().equals(match.group(8))||at.isBefore(from)||!at.isBefore(to)||!first.cursor(at,id).equals(q.before()))throw invalid();
            return new IamOperationWindow(actor,realm,q.accountId(),from,to,q.type(),limit,at,id);
        }catch(IllegalArgumentException failure){throw invalid();}
    }
    String cursor(Instant at,UUID id){String tuple="[1,\""+actor+"\",\""+realm+"\",\""+target+"\",\""+from+"\",\""+to+"\","+(type==null?"null":"\""+type+"\"")+",\""+at+"\",\""+id+"\"]";return Base64.getUrlEncoder().withoutPadding().encodeToString(tuple.getBytes(StandardCharsets.UTF_8));}
    boolean contains(IdentityIamOperationsQueries.Event row){return row!=null&&row.id()!=null&&!row.id().equals(new UUID(0,0))&&TYPES.contains(row.type())&&(type==null||type.equals(row.type()))&&row.occurredAt()!=null&&row.occurredAt().getNano()%1000==0&&!row.occurredAt().isBefore(from)&&row.occurredAt().isBefore(to);}
    static void validate(IdentityIamOperationsQueries.Invitation row,Instant observed){
        if(row==null||row.createdAt()==null||row.expiresAt()==null||row.nextAttemptAt()==null||row.status()==null||!Set.of("PENDING","LEASED","SENT","FAILED","EXPIRED").contains(row.status())||row.attempts()<0||row.attempts()>10)throw new IllegalStateException("IAM_DELIVERY_INVALID");
        if(!row.expiresAt().equals(row.createdAt().plus(Duration.ofHours(24)))||row.createdAt().isAfter(observed)||row.nextAttemptAt().isBefore(row.createdAt())||row.nextAttemptAt().isAfter(row.expiresAt()))throw new IllegalStateException("IAM_DELIVERY_INVALID");
        boolean active=Set.of("PENDING","LEASED").contains(row.status());
        if(active!=(row.finishedAt()==null)||row.finishedAt()!=null&&(row.finishedAt().isBefore(row.createdAt())||row.finishedAt().isAfter(observed)))throw new IllegalStateException("IAM_DELIVERY_INVALID");
        for(Instant time:new Instant[]{row.createdAt(),row.expiresAt(),row.nextAttemptAt(),row.finishedAt()})if(time!=null&&time.getNano()%1000!=0)throw new IllegalStateException("IAM_DELIVERY_INVALID");
        boolean outcome=switch(row.status()){
            case "PENDING","LEASED"->row.lastOutcome()==null||"TRANSIENT_FAILURE".equals(row.lastOutcome());
            case "SENT"->"SENT".equals(row.lastOutcome());
            case "FAILED"->row.lastOutcome()!=null&&Set.of("PERMANENT_FAILURE","ATTEMPTS_EXHAUSTED").contains(row.lastOutcome());
            default->"NOT_ELIGIBLE".equals(row.lastOutcome());
        };
        if(!outcome||Set.of("LEASED","SENT","FAILED").contains(row.status())&&row.attempts()<1)throw new IllegalStateException("IAM_DELIVERY_INVALID");
    }
}
