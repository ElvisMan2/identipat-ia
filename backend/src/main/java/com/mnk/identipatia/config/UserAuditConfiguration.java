package com.mnk.identipatia.config;

import com.mnk.identipatia.audit.AuditValuesFactory;
import com.mnk.identipatia.audit.ClientIpResolver;
import com.mnk.identipatia.audit.HttpAuditContextFactory;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.audit.JdbcAuditAdapter;
import com.mnk.identipatia.audit.TechnicalIdentityProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.List;

@Configuration
public class UserAuditConfiguration {
    @Bean
    public ClientIpResolver clientIpResolver() {
        // No proxy is trusted until its transport network is explicitly configured.
        return new ClientIpResolver(List.of());
    }

    @Bean
    public HttpAuditContextFactory httpAuditContextFactory(ClientIpResolver clientIpResolver) {
        return new HttpAuditContextFactory(clientIpResolver);
    }

    @Bean
    public AuditValuesFactory auditValuesFactory(Clock clock) {
        return new AuditValuesFactory(clock);
    }

    @Bean
    public JpaAuditAdapter jpaAuditAdapter(AuditValuesFactory values) {
        return new JpaAuditAdapter(values);
    }

    @Bean
    public JdbcAuditAdapter jdbcAuditAdapter(AuditValuesFactory values) {
        return new JdbcAuditAdapter(values);
    }

    @Bean
    public TechnicalIdentityProvider technicalIdentityProvider() {
        return TechnicalIdentityProvider.fromEnvironment();
    }
}
