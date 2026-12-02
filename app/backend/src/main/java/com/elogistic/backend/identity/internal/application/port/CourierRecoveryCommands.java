package com.elogistic.backend.identity.internal.application.port;
import java.util.UUID;
/** Fixed native Courier boundary. Unknown/ineligible email has the same outward202. */
public interface CourierRecoveryCommands{
    void request(String email,UUID requestId);
    void confirm(UUID proofId,byte[] verifier,String password,UUID requestId);
}
