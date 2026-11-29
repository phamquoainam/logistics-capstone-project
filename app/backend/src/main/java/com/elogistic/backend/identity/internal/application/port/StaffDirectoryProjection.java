package com.elogistic.backend.identity.internal.application.port;

import com.elogistic.backend.identity.api.IdentityStaffDirectoryQueries.Entry;
import java.time.Instant;
import java.util.*;

/** Joins the caller's existing administration transaction; no independent commit or authority. */
public interface StaffDirectoryProjection {
    void requireAvailable();
    Optional<Entry> detail(UUID account);
    void audit(UUID actor,UUID target,UUID request,boolean detail,Instant now);
}
