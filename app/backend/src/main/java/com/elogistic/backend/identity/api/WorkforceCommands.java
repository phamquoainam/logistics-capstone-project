package com.elogistic.backend.identity.api;

import java.util.UUID;

/** Accepted M0 workforce commands; the producer derives authority from the current SYSTEM request. */
public interface WorkforceCommands {
    enum Purpose { SUPPORT,OPERATIONS,COURIER }
    record Invitation(String displayName,String email,Purpose purpose,String reason) {
        @Override public String toString(){return "WorkforceInvitation[redacted]";}
    }
    record Receipt(UUID operationId,UUID targetId,String operation,long committedVersion,String outcome,boolean replayed) {}
    record StateChange(UUID accountId,long expectedVersion,String state,String reason) {
        @Override public String toString(){return "WorkforceStateChange[redacted]";}
    }
    record InvitationDisposition(UUID accountId,long expectedVersion,String action,String reason) {
        @Override public String toString(){return "WorkforceInvitationDisposition[redacted]";}
    }
    Receipt invite(UUID requestId,UUID operationId,Invitation command);
    Receipt invite(StaffAdministration.Context context,UUID operationId,Invitation command);
    Receipt state(UUID requestId,UUID operationId,StateChange command);
    Receipt state(StaffAdministration.Context context,UUID operationId,StateChange command);
    Receipt disposition(UUID requestId,UUID operationId,InvitationDisposition command);
    Receipt disposition(StaffAdministration.Context context,UUID operationId,InvitationDisposition command);
}
