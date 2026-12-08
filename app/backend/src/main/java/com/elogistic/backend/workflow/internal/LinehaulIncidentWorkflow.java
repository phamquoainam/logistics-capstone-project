package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulIncidentReports;
import com.elogistic.backend.identity.api.staff.*;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Native admission and owning report port; no cross-owner repository or fabricated incident. */
@Component @Profile("customer & identity")
public final class LinehaulIncidentWorkflow {
    private final OperationalStaffAdmission ops;private final CourierAdmission couriers;private final LinehaulIncidentReports reports;
    public LinehaulIncidentWorkflow(OperationalStaffAdmission ops,CourierAdmission couriers,LinehaulIncidentReports reports){
        this.ops=ops;this.couriers=couriers;this.reports=reports;
    }
    private LinehaulIncidentReports.CourierAccess access(CourierAdmission.Context c){return new LinehaulIncidentReports.CourierAccess(){
        public UUID accountId(){couriers.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){couriers.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){couriers.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){couriers.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){couriers.requireCurrent(c,resource);}
    };}
    private LinehaulIncidentReports.OpsAccess access(OperationalStaffAdmission.Context c){return new LinehaulIncidentReports.OpsAccess(){
        public UUID accountId(){ops.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){ops.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){ops.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){ops.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){ops.requireCurrent(c,resource);}
    };}
    public LinehaulIncidentReports.ContextPage courierContexts(CourierAdmission.Context c,UUID after,int limit){
        return reports.courierContexts(access(c),after,limit,v->{couriers.requireCurrent(c);return v.snapshot();});
    }
    public LinehaulIncidentReports.History courierHistory(CourierAdmission.Context c,UUID trip,Long after,int limit){
        return reports.courierHistory(access(c),trip,after,limit,v->{couriers.requireCurrent(c);return v.snapshot();});
    }
    public LinehaulIncidentReports.Result report(CourierAdmission.Context c,UUID key,LinehaulIncidentReports.Command command){
        return reports.report(access(c),key,command,v->{couriers.requireCurrent(c);return v.snapshot();});
    }
    public LinehaulIncidentReports.Result recover(CourierAdmission.Context c,UUID key){
        return reports.recover(access(c),key,v->{couriers.requireCurrent(c);return v.snapshot();});
    }
    public LinehaulIncidentReports.Inbox opsHistory(OperationalStaffAdmission.Context c,UUID site,UUID trip,UUID after,int limit){
        return reports.opsHistory(access(c),site,trip,after,limit,v->{ops.requireCurrent(c);return v.snapshot();});
    }
    public LinehaulIncidentReports.Report opsDetail(OperationalStaffAdmission.Context c,UUID site,UUID report){
        return reports.opsDetail(access(c),site,report,v->{ops.requireCurrent(c);return v.snapshot();});
    }
}
