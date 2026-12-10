package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulIncidentHandling;
import com.elogistic.backend.dispatch.api.LinehaulIncidentReports;
import com.elogistic.backend.identity.api.staff.*;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Same current Native/browser admission, one owning Dispatch handling engine. */
@Component @Profile("customer & identity")
public final class LinehaulIncidentHandlingWorkflow {
    private final OperationalStaffAdmission ops;private final CourierAdmission couriers;private final LinehaulIncidentHandling handling;
    public LinehaulIncidentHandlingWorkflow(OperationalStaffAdmission ops,CourierAdmission couriers,LinehaulIncidentHandling handling){this.ops=ops;this.couriers=couriers;this.handling=handling;}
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
    public LinehaulIncidentHandling.Result report(CourierAdmission.Context c,UUID key,LinehaulIncidentReports.Command command){return handling.report(access(c),key,command,v->{couriers.requireCurrent(c);return v.snapshot();});}
    public LinehaulIncidentHandling.Result recover(CourierAdmission.Context c,UUID key){return handling.recover(access(c),key,v->{couriers.requireCurrent(c);return v.snapshot();});}
    public LinehaulIncidentHandling.History courierHistory(CourierAdmission.Context c,UUID trip,Long after,int limit){return handling.courierHistory(access(c),trip,after,limit,v->{couriers.requireCurrent(c);return v.snapshot();});}
    public LinehaulIncidentHandling.OwnStatus ownStatus(CourierAdmission.Context c,UUID trip,UUID report){return handling.ownStatus(access(c),trip,report,v->{couriers.requireCurrent(c);return v.snapshot();});}
    public LinehaulIncidentHandling.Inbox opsReports(OperationalStaffAdmission.Context c,UUID site,UUID trip,UUID after,int limit){return handling.opsReports(access(c),site,trip,after,limit,v->{ops.requireCurrent(c);return v.snapshot();});}
    public LinehaulIncidentHandling.Report opsReport(OperationalStaffAdmission.Context c,UUID site,UUID report){return handling.opsReport(access(c),site,report,v->{ops.requireCurrent(c);return v.snapshot();});}
    public LinehaulIncidentHandling.CaseInbox inbox(OperationalStaffAdmission.Context c,UUID site,UUID after,int limit){return handling.inbox(access(c),site,after,limit,v->{ops.requireCurrent(c);return v.snapshot();});}
    public LinehaulIncidentHandling.Detail detail(OperationalStaffAdmission.Context c,UUID site,UUID report){return handling.detail(access(c),site,report,v->{ops.requireCurrent(c);return v.snapshot();});}
    public LinehaulIncidentHandling.CaseHistory history(OperationalStaffAdmission.Context c,UUID site,UUID report,Long after,int limit){return handling.history(access(c),site,report,after,limit,v->{ops.requireCurrent(c);return v.snapshot();});}
    public LinehaulIncidentHandling.CaseResult command(OperationalStaffAdmission.Context c,UUID site,UUID key,LinehaulIncidentHandling.Command command){return handling.command(access(c),site,key,command,v->{ops.requireCurrent(c);return v.snapshot();});}
    public LinehaulIncidentHandling.CaseResult recoverCommand(OperationalStaffAdmission.Context c,UUID site,UUID key){return handling.recoverCommand(access(c),site,key,v->{ops.requireCurrent(c);return v.snapshot();});}
}
