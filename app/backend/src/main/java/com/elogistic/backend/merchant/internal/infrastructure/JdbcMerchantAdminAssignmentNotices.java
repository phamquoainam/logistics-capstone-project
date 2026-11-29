package com.elogistic.backend.merchant.internal.infrastructure;

import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.merchant.api.*;
import com.elogistic.backend.merchant.api.MerchantGovernance.*;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import static com.elogistic.backend.merchant.api.GovernanceFailure.Code.*;

/** Merchant-owned bounded projection. Referenced-subject admission performs no DML in this GET. */
public final class JdbcMerchantAdminAssignmentNotices implements MerchantAdminAssignmentNotices {
    private static final Set<String> REQUIRED=Set.of("task.read","application.read","application.review");
    private final JdbcTemplate jdbc;private final AdminAdmission reads;private final AdminCommandAdmission commands;private final MerchantGovernance governance;private final Clock clock;private final boolean enabled;
    public JdbcMerchantAdminAssignmentNotices(DataSource source,AdminAdmission reads,AdminCommandAdmission commands,MerchantGovernance governance,Clock clock,boolean enabled){jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);this.reads=reads;this.commands=commands;this.governance=governance;this.clock=clock;this.enabled=enabled;}
    private record Authority(GovernanceContext context,String identity,UUID session,long authVersion,String environment,Map<UUID,String> policies){}
    private Authority authority(AdminReadContext actor){
        jdbc.execute("SET LOCAL statement_timeout='3s'");
        actor.require(AdminReadContext.ENTRY);actor.require(AdminReadContext.MERCHANT);var context=governance.context(actor);var policies=new LinkedHashMap<UUID,String>();
        for(var assignment:context.assignments())if("POLICY".equals(assignment.scopeType())&&assignment.permissions().containsAll(REQUIRED)){
            var target=new Target(Kind.POLICY,assignment.policyId());policies.put(assignment.policyId(),governance.withScope(actor,target,scope->{for(String code:REQUIRED)scope.require(code,target);return scope.version();}));
        }
        if(policies.isEmpty())throw fail(ACCESS_DENIED);return new Authority(context,actor.permissionVersion(),actor.sessionId(),actor.authVersion(),actor.environment(),Map.copyOf(policies));
    }
    public void requireAuthority(){reads.execute(actor->{authority(actor);return null;});}
    private void current(AdminReadContext actor,Authority original){Authority value;try{value=authority(actor);}catch(GovernanceFailure changed){if(changed.code()==ACCESS_DENIED||changed.code()==RESOURCE_NOT_FOUND)throw fail(SNAPSHOT_EXPIRED);throw changed;}if(!value.equals(original))throw fail(SNAPSHOT_EXPIRED);}
    private record Candidate(UUID application,UUID applicant,UUID reviewer,UUID reviewerScope,UUID policy,long revision,long version,long applicationVersion,UUID event,Instant at,UUID eventRealm,UUID eventApplication,UUID eventPolicy,UUID eventTarget,String actorKind,String targetType,String operation,Instant eventAt){}
    private static final String SELECT="SELECT a.id,a.applicant_account_id,a.current_revision,a.version AS application_version,x.reviewer_account_id,x.reviewer_scope_id,x.policy_id,x.version,x.event_id,x.assigned_at,e.realm_id,e.application_id AS event_application,e.policy_id AS event_policy,e.target_id,e.actor_kind,e.target_type,e.operation,e.occurred_at FROM merchant.application a JOIN merchant.application_reviewer_assignment x ON x.application_id=a.id JOIN merchant.governance_event e ON e.id=x.event_id ";
    private static final org.springframework.jdbc.core.RowMapper<Candidate> MAPPER=(r,n)->new Candidate(r.getObject("id",UUID.class),r.getObject("applicant_account_id",UUID.class),r.getObject("reviewer_account_id",UUID.class),r.getObject("reviewer_scope_id",UUID.class),r.getObject("policy_id",UUID.class),r.getLong("current_revision"),r.getLong("version"),r.getLong("application_version"),r.getObject("event_id",UUID.class),r.getTimestamp("assigned_at").toInstant(),r.getObject("realm_id",UUID.class),r.getObject("event_application",UUID.class),r.getObject("event_policy",UUID.class),r.getObject("target_id",UUID.class),r.getString("actor_kind"),r.getString("target_type"),r.getString("operation"),r.getTimestamp("occurred_at").toInstant());
    private static final String LIVE="a.state IN ('SUBMITTED','UNDER_REVIEW') AND a.submitted_revision=a.current_revision AND e.revision=a.current_revision AND a.policy_id=x.policy_id";
    private Candidate find(UUID application){return jdbc.query(SELECT+"WHERE a.id=? AND "+LIVE,MAPPER,application).stream().findFirst().orElse(null);}
    private void sourceValid(Candidate c,Authority original){if(!c.reviewer().equals(original.context().accountId())||!c.eventRealm().equals(original.context().realmId())||!c.application().equals(c.eventApplication())||!c.application().equals(c.eventTarget())||!c.policy().equals(c.eventPolicy())||!"SYSTEM".equals(c.actorKind())||!"APPLICATION".equals(c.targetType())||!"ASSIGN_REVIEWER".equals(c.operation())||!c.at().equals(c.eventAt()))throw fail(SERVICE_UNAVAILABLE);}
    private boolean reviewerScope(Candidate c,UUID realm){return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM merchant.business_reviewer_scope WHERE id=? AND account_id=? AND realm_id=? AND scope_type='POLICY' AND policy_id=? AND state='ACTIVE' AND expires_at>? AND permissions @> ARRAY['application.review'])",Boolean.class,c.reviewerScope(),c.reviewer(),realm,c.policy(),Timestamp.from(clock.instant())));}
    private AdminCommandAdmission.ReferencedSubjects references(List<Candidate> candidates,UUID actor){return new AdminCommandAdmission.ReferencedSubjects(new HashSet<>(candidates.stream().map(Candidate::applicant).toList()),Set.of(actor));}
    private List<Candidate> check(UUID request,List<Candidate> candidates,Authority original){
        if(candidates.isEmpty())return List.of();try{return commands.execute(request,references(candidates,original.context().accountId()),actor->{
            jdbc.execute("SET LOCAL statement_timeout='3s'");
            if(!actor.accountId().equals(original.context().accountId())||!actor.realmId().equals(original.context().realmId())||!actor.permissionVersion().equals(original.identity())||!actor.sessionId().equals(original.session())||actor.authVersion()!=original.authVersion()||!actor.environment().equals(original.environment()))throw fail(SNAPSHOT_EXPIRED);
            var result=new ArrayList<Candidate>();for(var candidate:candidates){
                if(!candidate.equals(find(candidate.application())))throw fail(SNAPSHOT_EXPIRED);sourceValid(candidate,original);
                if(!actor.customer(candidate.applicant()).eligible())continue;var reviewer=actor.admin(candidate.reviewer());if(!reviewer.eligible()||!actor.realmId().equals(reviewer.realmId()))continue;
                var target=new Target(Kind.APPLICATION,candidate.application());governance.withScope(actor,target,scope->{for(String permission:REQUIRED)scope.require(permission,target);if(!Objects.equals(original.policies().get(candidate.policy()),scope.version()))throw fail(SNAPSHOT_EXPIRED);if(reviewerScope(candidate,actor.realmId()))result.add(candidate);return null;});
                if(!candidate.equals(find(candidate.application())))throw fail(SNAPSHOT_EXPIRED);actor.requireCurrent();
            }return result;
        });}catch(GovernanceFailure changed){if(changed.code()==ACCESS_DENIED||changed.code()==RESOURCE_NOT_FOUND)throw fail(SNAPSHOT_EXPIRED);throw changed;}
    }
    public Page read(UUID request,Query query){
        Authority original=reads.execute(this::authority);if(!enabled)throw fail(SERVICE_UNAVAILABLE);
        if(request==null||query==null||query.from()==null||query.to()==null||query.page()<0||query.page()>100||!query.from().isBefore(query.to())||query.to().isAfter(clock.instant())||Duration.between(query.from(),query.to()).compareTo(Duration.ofDays(31))>0)throw fail(VALIDATION_FAILED);
        long deadline=System.nanoTime()+Duration.ofSeconds(10).toNanos();int needed=(query.page()+1)*20+1,scanned=0;Candidate cursor=null;var visible=new ArrayList<Candidate>();
        while(visible.size()<needed){
            if(scanned>=5000)throw fail(SERVICE_UNAVAILABLE);
            bounded(deadline);Candidate after=cursor;
            var batch=reads.execute(actor->{current(actor,original);var args=new ArrayList<Object>();args.add(actor.accountId());args.add(actor.accountId());args.add(Timestamp.from(query.from()));args.add(Timestamp.from(query.to()));args.addAll(original.policies().keySet());
                String where=LIVE+" AND x.reviewer_account_id=? AND a.applicant_account_id<>? AND x.assigned_at>=? AND x.assigned_at<? AND x.policy_id IN ("+String.join(",",Collections.nCopies(original.policies().size(),"?"))+")";
                if(after!=null){where+=" AND (x.assigned_at,x.event_id)<(?,?)";args.add(Timestamp.from(after.at()));args.add(after.event());}
                return jdbc.query(SELECT+"WHERE "+where+" ORDER BY x.assigned_at DESC,x.event_id DESC LIMIT 50",MAPPER,args.toArray());
            });
            if(batch.isEmpty())break;scanned+=batch.size();if(scanned>5000)throw fail(SERVICE_UNAVAILABLE);
            visible.addAll(check(request,batch,original));bounded(deadline);cursor=batch.getLast();if(batch.size()<50)break;
        }
        int skip=query.page()*20;var selected=visible.stream().skip(skip).limit(21).toList();
        if(!selected.equals(check(request,selected,original)))throw fail(SNAPSHOT_EXPIRED);
        return reads.execute(actor->{current(actor,original);for(var candidate:selected)if(!candidate.equals(find(candidate.application()))||!reviewerScope(candidate,actor.realmId()))throw fail(SNAPSHOT_EXPIRED);bounded(deadline);return new Page(clock.instant().truncatedTo(ChronoUnit.MICROS),selected.stream().limit(20).map(c->new Fact(c.event(),c.application(),c.revision(),c.version(),c.at())).toList(),query.page(),selected.size()>20);});
    }
    private static void bounded(long deadline){if(System.nanoTime()>deadline)throw fail(SERVICE_UNAVAILABLE);}
    private static GovernanceFailure fail(GovernanceFailure.Code code){return new GovernanceFailure(code);}
}
