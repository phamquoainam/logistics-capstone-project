package com.elogistic.backend.orders.internal.domain;

import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/** Pure policy shared by the Personal and Organization cases; no persistence or authority. */
public final class SupportCasePolicy {
    private SupportCasePolicy() {}
    public static final Set<String> STATES=Set.of("NEW","IN_PROGRESS","NEEDS_INFORMATION","RESOLVED","CLOSED");
    public static final Set<String> PERSONAL_CATEGORIES=Set.of("ACCOUNT_HELP","SHIPMENT_TRACE","FEE_REVIEW","OTHER");
    public static final Set<String> ORGANIZATION_CATEGORIES=Set.of("ACCOUNT_HELP","SHIPMENT_TRACE","DAMAGE_REPORT","LOSS_REPORT","FEE_REVIEW","OTHER");
    public static final Set<String> PRIORITIES=Set.of("LOW","NORMAL","HIGH");
    public static String text(String value,int max,boolean nfc){
        if(value==null)throw new IllegalArgumentException("VALIDATION_FAILED");
        String result=value.replace("\r\n","\n").strip();
        if(nfc)result=Normalizer.normalize(result,Normalizer.Form.NFC);
        if(result.isEmpty()||result.codePointCount(0,result.length())>max||result.codePoints().anyMatch(c->Character.isISOControl(c)&&!(max==4000&&(c==10||c==9))||c==127))throw new IllegalArgumentException("VALIDATION_FAILED");
        return result;
    }
    public static boolean customerReply(String state){return Set.of("NEW","IN_PROGRESS","NEEDS_INFORMATION").contains(state);}
    public static String transition(String state,boolean review,String action){
        return switch(action){
            case "START" -> state.equals("NEW")?"IN_PROGRESS":null;
            case "REQUEST_INFORMATION" -> state.equals("IN_PROGRESS")?"NEEDS_INFORMATION":null;
            case "RESOLVE" -> state.equals("IN_PROGRESS")?"RESOLVED":null;
            case "REOPEN" -> state.equals("RESOLVED")&&review?"IN_PROGRESS":null;
            default -> null;
        };
    }

    /** Immutable policy data, never issued authority or proof that a policy is active. */
    public record SlaPolicy(String reference,String version,Duration responseTarget,Duration resolutionTarget){
        public SlaPolicy{
            if(reference==null||reference.isBlank()||!reference.equals(reference.strip())||reference.chars().anyMatch(Character::isISOControl)
                    ||version==null||version.isBlank()||!version.equals(version.strip())||version.chars().anyMatch(Character::isISOControl)
                    ||responseTarget==null||responseTarget.isZero()||responseTarget.isNegative()
                    ||resolutionTarget==null||resolutionTarget.compareTo(responseTarget)<0)
                throw new IllegalArgumentException("SUPPORT_SLA_POLICY_INVALID");
        }
    }
    /** Pure clock values. Owning workflows must supply genuine events and a persisted policy snapshot. */
    public record SlaTargets(SlaPolicy policy,Instant createdAt,Instant resolutionCycleStartedAt){
        public SlaTargets{
            Objects.requireNonNull(policy,"SUPPORT_SLA_POLICY_UNAVAILABLE");
            Objects.requireNonNull(createdAt,"SUPPORT_SLA_SOURCE_UNAVAILABLE");
            Objects.requireNonNull(resolutionCycleStartedAt,"SUPPORT_SLA_SOURCE_UNAVAILABLE");
            if(resolutionCycleStartedAt.isBefore(createdAt))throw new IllegalArgumentException("SUPPORT_SLA_SOURCE_INVALID");
            // Reject unrepresentable configuration before exposing any partially valid deadline.
            createdAt.plus(policy.responseTarget());resolutionCycleStartedAt.plus(policy.resolutionTarget());
        }
        public Instant responseDueAt(){return createdAt.plus(policy.responseTarget());}
        public Instant resolutionDueAt(){return resolutionCycleStartedAt.plus(policy.resolutionTarget());}
    }
    public enum SlaStatus { UNPUBLISHED, WAITING, MET, BREACHED }
    public static SlaTargets startSla(SlaPolicy policy,Instant createdAt){return new SlaTargets(policy,createdAt,createdAt);}
    /** Does not authorize REOPEN; the existing state/assignment workflow must already have done so. */
    public static SlaTargets reopenSla(SlaTargets previous,Instant reopenedAt){
        Objects.requireNonNull(previous,"SUPPORT_SLA_POLICY_UNAVAILABLE");
        Objects.requireNonNull(reopenedAt,"SUPPORT_SLA_SOURCE_UNAVAILABLE");
        if(reopenedAt.isBefore(previous.resolutionCycleStartedAt()))throw new IllegalArgumentException("SUPPORT_SLA_SOURCE_INVALID");
        return new SlaTargets(previous.policy(),previous.createdAt(),reopenedAt);
    }
    /** Classifies already verified owning public-message facts; these booleans are not client authority. */
    public static boolean firstResponseEvent(String operation,boolean publicMessage,boolean humanAuthored){
        return publicMessage&&humanAuthored&&operation!=null&&Set.of("START","REQUEST_INFORMATION","RESOLVE").contains(operation);
    }
    public static SlaStatus responseSla(SlaTargets targets,Instant respondedAt,Instant observedAt){
        return targets==null?SlaStatus.UNPUBLISHED:deadline(targets.createdAt(),targets.responseDueAt(),respondedAt,observedAt);
    }
    public static SlaStatus resolutionSla(SlaTargets targets,Instant resolvedAt,Instant observedAt){
        return targets==null?SlaStatus.UNPUBLISHED:deadline(targets.resolutionCycleStartedAt(),targets.resolutionDueAt(),resolvedAt,observedAt);
    }
    private static SlaStatus deadline(Instant startedAt,Instant dueAt,Instant completedAt,Instant observedAt){
        Objects.requireNonNull(observedAt,"SUPPORT_SLA_CLOCK_UNAVAILABLE");
        if(observedAt.isBefore(startedAt)||completedAt!=null&&(completedAt.isBefore(startedAt)||completedAt.isAfter(observedAt)))
            throw new IllegalArgumentException("SUPPORT_SLA_SOURCE_INVALID");
        Instant assessedAt=completedAt==null?observedAt:completedAt;
        if(assessedAt.isAfter(dueAt))return SlaStatus.BREACHED;
        return completedAt==null?SlaStatus.WAITING:SlaStatus.MET;
    }
}
