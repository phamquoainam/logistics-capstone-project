package com.elogistic.backend.identity.internal.application.port;

import com.elogistic.backend.identity.api.IdentityIamOperationsQueries.*;
import java.time.Instant;
import java.util.*;

public interface IamOperationsProjection {
    void requireAvailable();
    boolean ordinaryTarget(UUID target,UUID realm);
    Optional<Invitation> latestInvitation(UUID target,UUID realm);
    List<Event> events(UUID actor,UUID target,Instant from,Instant to,String type,Instant beforeAt,UUID beforeId,int limit);
    void audit(UUID actor,UUID target,UUID request,String event,Instant now);
}
