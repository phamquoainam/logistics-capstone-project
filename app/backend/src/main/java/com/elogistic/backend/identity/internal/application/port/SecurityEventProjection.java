package com.elogistic.backend.identity.internal.application.port;

import com.elogistic.backend.identity.api.IdentitySecurityEventQueries.Event;
import java.time.Instant;
import java.util.*;

/** Runs on the caller's existing Identity administration transaction and datasource. */
public interface SecurityEventProjection {
    void requireAvailable();
    List<Event> events(UUID actor,Instant from,Instant to,String type,Instant beforeTime,UUID beforeId,int limit);
    void audit(UUID actor,UUID request,Instant now);
}
