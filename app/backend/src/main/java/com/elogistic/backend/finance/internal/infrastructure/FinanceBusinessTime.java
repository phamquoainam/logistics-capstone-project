package com.elogistic.backend.finance.internal.infrastructure;

import java.sql.Timestamp;
import java.util.UUID;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/** Same clock as the isolated TEST triggers. Security never uses this adapter. */
final class FinanceBusinessTime {
    private FinanceBusinessTime() {}
    static Timestamp now(JdbcTemplate jdbc, UUID organization) {
        boolean postgres=Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) c->
                "PostgreSQL".equals(c.getMetaData().getDatabaseProductName())));
        if(postgres && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT to_regprocedure('finance.e_test_business_now(uuid)') IS NOT NULL",Boolean.class)))
            return jdbc.queryForObject("SELECT finance.e_test_business_now(?)",Timestamp.class,organization);
        return jdbc.queryForObject("SELECT clock_timestamp()",Timestamp.class);
    }
}
