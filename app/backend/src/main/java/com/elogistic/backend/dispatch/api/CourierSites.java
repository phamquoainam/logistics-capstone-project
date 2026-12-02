package com.elogistic.backend.dispatch.api;
import java.util.*;
/** Current explicitly assigned sites only. Authentication never implies custody or a site grant. */
public interface CourierSites{
    /** Workflow maps an actual current Identity callback; no actor/scope from HTTP input. */
    interface Access{UUID accountId();void requireCurrent(Object physicalTransactionResource);}
    record Site(UUID id,String code,String name,String type,long version){}
    List<Site> current(Access access);
    final class ScopeChanged extends RuntimeException{public ScopeChanged(){super("AUTHORITY_REQUIRED");}}
}
