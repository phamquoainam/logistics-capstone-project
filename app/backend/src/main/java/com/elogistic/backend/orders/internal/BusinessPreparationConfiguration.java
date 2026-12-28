package com.elogistic.backend.orders.internal;
import com.elogistic.backend.orders.api.BusinessPreparations;
import com.elogistic.backend.orders.api.BusinessImports;
import com.elogistic.backend.orders.internal.application.ShippingDraftApplication;
import com.elogistic.backend.orders.internal.infrastructure.*;
import java.time.Clock;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.StreamReadFeature;

@Configuration @Profile("customer") @Import(DeliveryRestrictionConfiguration.class)
public class BusinessPreparationConfiguration {
    @Bean com.elogistic.backend.orders.api.MerchantFacilityWork merchantFacilityWork(DataSource source,com.elogistic.backend.orders.api.BusinessShipments shipments,BusinessPreparationProtection protection,Environment env,@Qualifier("identityHttpClock")Clock clock){boolean enabled=Set.of("LOCAL","TEST").contains(env.getProperty("shipping.pilot.environment","DISABLED"))&&"SANDBOX".equals(env.getProperty("customer.rollout"))&&!env.acceptsProfiles(org.springframework.core.env.Profiles.of("production","prod"));return new JdbcMerchantFacilityWork(source,shipments,protection,clock,enabled);}
    @Bean com.elogistic.backend.orders.api.OrganizationActions organizationActions(DataSource source,BusinessPreparationProtection protection,Environment env,@Qualifier("identityHttpClock")Clock clock){boolean enabled=Set.of("LOCAL","TEST").contains(env.getProperty("shipping.pilot.environment","DISABLED"))&&"SANDBOX".equals(env.getProperty("customer.rollout"))&&!env.acceptsProfiles(org.springframework.core.env.Profiles.of("production","prod"));return new JdbcOrganizationActions(source,protection,clock,enabled);}
    @Bean JdbcBusinessShipmentManagement businessShipmentManagement(DataSource source,com.elogistic.backend.orders.api.BusinessShipments shipments,BusinessPreparationProtection protection,Environment env,@Qualifier("identityHttpClock")Clock clock,com.elogistic.backend.orders.api.PilotHandling handling){boolean enabled=Set.of("LOCAL","TEST").contains(env.getProperty("shipping.pilot.environment","DISABLED"))&&"SANDBOX".equals(env.getProperty("customer.rollout"))&&!env.acceptsProfiles(org.springframework.core.env.Profiles.of("production","prod"));return new JdbcBusinessShipmentManagement(source,shipments,protection,clock,enabled,handling);}
    @Bean com.elogistic.backend.orders.api.BusinessShipments businessShipments(DataSource source,BusinessPreparations drafts,BusinessPreparationProtection protection,Environment env,@Qualifier("identityHttpClock")Clock clock,JdbcDeliveryRestrictionReads restrictions,java.util.Optional<com.elogistic.backend.pricing.api.HistoricalTariffServices> tariffs){boolean enabled=Set.of("LOCAL","TEST").contains(env.getProperty("shipping.pilot.environment","DISABLED"))&&"SANDBOX".equals(env.getProperty("customer.rollout"))&&!env.acceptsProfiles(org.springframework.core.env.Profiles.of("production","prod"));return new JdbcBusinessShipments(source,drafts,protection,clock,enabled,restrictions,tariffs.orElse(null));}
    @Bean BusinessPreparationProtection businessPreparationProtection(Environment env){
        Map<String,byte[]> keys=new HashMap<>();try{var root=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build().readTree(env.getRequiredProperty("merchant.customer-profile.receipt-keys"));if(root==null||!root.isObject()||root.isEmpty()||root.size()>16)throw new IllegalArgumentException();for(var e:root.properties()){if(!e.getValue().isString())throw new IllegalArgumentException();String value=e.getValue().asString();byte[] key=Base64.getDecoder().decode(value);if(!Base64.getEncoder().encodeToString(key).equals(value))throw new IllegalArgumentException();keys.put(e.getKey(),key);}return new BusinessPreparationProtection(keys,env.getRequiredProperty("merchant.customer-profile.current-receipt-key"));}catch(Exception invalid){throw new IllegalStateException("BUSINESS_PREPARATION_CONFIGURATION_INVALID");}finally{keys.values().forEach(bytes->Arrays.fill(bytes,(byte)0));}
    }
    @Bean @DependsOnDatabaseInitialization BusinessPreparations businessPreparations(DataSource source,BusinessPreparationProtection protection,@Qualifier("identityHttpClock")Clock clock){return new JdbcBusinessPreparations(source,clock,protection);}
    @Bean @DependsOnDatabaseInitialization BusinessImports businessImports(DataSource source,BusinessPreparations drafts,BusinessPreparationProtection protection,@Qualifier("identityHttpClock")Clock clock){return new JdbcBusinessImports(source,drafts,protection,clock);}
    public com.elogistic.backend.orders.api.BusinessShipments businessShipments(DataSource source,BusinessPreparations drafts,BusinessPreparationProtection protection,Environment env,Clock clock){return businessShipments(source,drafts,protection,env,clock,new DeliveryRestrictionConfiguration().deliveryRestrictionReads(source,env),java.util.Optional.empty());}
}
