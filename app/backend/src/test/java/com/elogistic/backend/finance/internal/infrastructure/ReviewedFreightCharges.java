package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.internal.infrastructure.JdbcFreightDeductionApproval.Balances;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.core.env.Environment;

/** G3 fixture binds the same freight engine as the persistent TEST installation. */
@TestConfiguration(proxyBeanMethods = false)
public final class ReviewedFreightCharges extends JdbcReviewedFreightCharges {
    public ReviewedFreightCharges(DataSource source, Environment env, List<Balances> candidates,
                                  List<PayoutReview> reviewers) {
        super(source,SettlementTestConfiguration.enabled(env),candidates,reviewers);
    }

    /** Explicit E reader. Only committed independently verified documents supply
     * amounts and controls; Booking UNPAID and absent rows never establish either. */
    public static void installCommittedBalances(org.springframework.context.ConfigurableApplicationContext host,
            java.util.Map<UUID,Participants> roster,PayoutReview review){
        var beans=host.getBeanFactory();
        if(review==null || host.isActive() || !SettlementTestConfiguration.enabled(host.getEnvironment())
                || !(beans.getSingleton("dataSource") instanceof DataSource source)
                || beans.getBeanNamesForType(PayoutReview.class,true,false).length!=0
                || beans.getBeanNamesForType(Balances.class,true,false).length!=0)
            throw unavailable();
        var planned=java.util.Map.copyOf(roster);
        if(planned.isEmpty() || planned.values().stream().map(Participants::organization).distinct().count()!=1)
            throw unavailable();
        beans.registerSingleton("committedEReviewBalances",committedBalances(source,planned));
        beans.registerSingleton("originalPayoutReview",review);
    }

}
