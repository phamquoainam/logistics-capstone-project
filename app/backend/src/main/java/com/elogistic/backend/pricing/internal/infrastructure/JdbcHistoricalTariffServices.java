package com.elogistic.backend.pricing.internal.infrastructure;

import com.elogistic.backend.pricing.api.HistoricalTariffServices;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Unwired source preparation. Historical metadata ignores current effective version/Quote TTL. */
public final class JdbcHistoricalTariffServices implements HistoricalTariffServices {
    private final DataSource source;private final JdbcTemplate jdbc;private final boolean enabled;
    public JdbcHistoricalTariffServices(DataSource source,boolean enabled){this.source=Objects.requireNonNull(source);jdbc=new JdbcTemplate(source);this.enabled=enabled;}
    @Override public Service get(Access access,String tariffVersion){
        Object physical=TransactionSynchronizationManager.getResource(source);
        if(!enabled||access==null||!TransactionSynchronizationManager.isActualTransactionActive()||!(physical instanceof ConnectionHolder))throw unavailable();
        access.requireCurrent(physical);
        if(tariffVersion==null||tariffVersion.length()>64||!tariffVersion.matches("[A-Za-z0-9][A-Za-z0-9._-]*"))throw unavailable();
        var rows=jdbc.query("SELECT service_code FROM pricing.pilot_tariff_version WHERE version=?",(r,n)->{
            String code=r.getString(1);if(code==null||code.length()>32||!code.matches("[A-Z][A-Z0-9_]*"))throw unavailable();
            return new Service(tariffVersion,code);
        },tariffVersion);
        if(rows.size()!=1)throw unavailable();access.requireCurrent(physical);return rows.getFirst();
    }
    private static IllegalStateException unavailable(){return new IllegalStateException("HISTORICAL_TARIFF_SERVICE_UNAVAILABLE");}
}
