package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.internal.application.port.InvitationIssuer;
import com.elogistic.backend.identity.internal.domain.ActionProof;

import java.time.*;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Independent maintenance and sender threads: SMTP cannot starve purge. No business transaction spans I/O. */
public final class IamInvitationJobs implements AutoCloseable {
    private final JdbcInvitationOutbox outbox;
    private final SmtpCustomerDelivery transport;
    private final BooleanSupplier available;
    private final Clock clock;
    private volatile Instant maintained;
    private volatile boolean closed;
    private ScheduledExecutorService scheduler;
    public IamInvitationJobs(JdbcInvitationOutbox outbox,SmtpCustomerDelivery transport,BooleanSupplier available,Clock clock){
        this.outbox=Objects.requireNonNull(outbox);this.transport=transport;this.available=Objects.requireNonNull(available);this.clock=Objects.requireNonNull(clock);
    }
    public boolean ready(){
        Instant last=maintained,now=clock.instant();
        return !closed&&last!=null&&!now.isBefore(last)&&now.isBefore(last.plusSeconds(5))&&available.getAsBoolean();
    }
    /** Recheck inside the owned administration transaction, including after waiting for locks. */
    public InvitationIssuer guard(InvitationIssuer delegate){
        Objects.requireNonNull(delegate);
        return (account,destination,now)->{
            if(!ready())throw new IllegalStateException("IAM_MAINTENANCE_UNAVAILABLE");
            var prepared=delegate.prepare(account,destination,now);
            return new InvitationIssuer.Prepared(){
                public ActionProof proof(){return prepared.proof();}
                public byte[] tokenHash(){return prepared.tokenHash();}
                public String verifierKeyId(){return prepared.verifierKeyId();}
                public void appendDeliveryIntent(){if(!ready())throw new IllegalStateException("IAM_MAINTENANCE_UNAVAILABLE");prepared.appendDeliveryIntent();}
                public void close(){prepared.close();}
                @Override public String toString(){return "MaintenanceCheckedInvitation[redacted]";}
            };
        };
    }
    public void maintain(){
        try{
            if(closed||!available.getAsBoolean())throw new IllegalStateException();
            int count=0;for(int batch=0;batch<10;batch++){count=outbox.purge();if(count<100)break;}
            maintained=clock.instant();
            if(count==100)org.slf4j.LoggerFactory.getLogger(IamInvitationJobs.class).warn("IAM_MAINTENANCE_BACKLOG");
        }catch(RuntimeException failure){maintained=null;throw new IllegalStateException("IAM_MAINTENANCE_UNAVAILABLE");}
    }
    public boolean sendOne(){
        if(transport==null||!ready())return false;
        var claim=outbox.claim();if(claim.isEmpty())return false;var lease=claim.get();JdbcInvitationOutbox.Outcome result;
        try(var delivery=outbox.open(lease)){
            var sent=transport.sendIamInvitation(delivery);
            result=switch(sent.kind()){case ACCEPTED_BY_PROVIDER->JdbcInvitationOutbox.Outcome.SENT;case TRANSIENT_FAILURE->JdbcInvitationOutbox.Outcome.TRANSIENT_FAILURE;default->JdbcInvitationOutbox.Outcome.PERMANENT_FAILURE;};
        }
        outbox.complete(lease,result);return true;
    }
    public synchronized void start(){
        if(scheduler!=null)throw new IllegalStateException("IAM_SCHEDULE_ALREADY_STARTED");
        maintain(); // Fail startup closed before issuance is published.
        scheduler=Executors.newScheduledThreadPool(2,task->{var thread=new Thread(task,"iam-invitation-worker");thread.setDaemon(true);return thread;});
        scheduler.scheduleWithFixedDelay(()->{try{maintain();}catch(RuntimeException failed){warn("IAM_MAINTENANCE_UNAVAILABLE");}},1,1,TimeUnit.SECONDS);
        scheduler.scheduleWithFixedDelay(()->{try{for(int n=0;n<10&&sendOne();n++){/* bounded claims */}}catch(RuntimeException failed){warn("IAM_DELIVERY_UNAVAILABLE");}},1,1,TimeUnit.SECONDS);
    }
    private static void warn(String code){org.slf4j.LoggerFactory.getLogger(IamInvitationJobs.class).warn(code);}
    @Override public synchronized void close(){closed=true;maintained=null;if(scheduler!=null)scheduler.shutdownNow();}
}
