package com.mnk.identipatia.config;

import com.mnk.identipatia.analysis.AdmissionTestClockConfiguration;
import com.mnk.identipatia.audit.AuditValuesFactory;
import com.mnk.identipatia.audit.JdbcAuditAdapter;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.legal.repository.LegalDocumentRepository;
import com.mnk.identipatia.legal.service.TermsAcceptanceService;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class UserAuditConfigurationTest {
    @Test
    void productionAuditBeansConstructTermsServiceWithoutDatabase() {
        try (var context = new AnnotationConfigApplicationContext(
                TimeConfig.class, UserAuditConfiguration.class, OfflineLegalJpa.class,
                TermsAcceptanceService.class)) {
            var factory = context.getBean(AuditValuesFactory.class);
            assertEquals(1, context.getBeansOfType(AuditValuesFactory.class).size());
            assertSame(factory, ReflectionTestUtils.getField(context.getBean(JpaAuditAdapter.class), "values"));
            assertSame(factory, ReflectionTestUtils.getField(context.getBean(JdbcAuditAdapter.class), "values"));
            assertSame(factory, ReflectionTestUtils.getField(context.getBean(TermsAcceptanceService.class), "auditValues"));
        }
    }

    @Test
    void admissionClockIsReadyForAuditConstructionBeforeAnyReset() {
        try (var context = new AnnotationConfigApplicationContext(
                TimeConfig.class, UserAuditConfiguration.class, AdmissionTestClockConfiguration.class)) {
            var clock = context.getBean(AdmissionTestClockConfiguration.AdjustableUtcClock.class);
            var factory = context.getBean(AuditValuesFactory.class);
            assertSame(clock, context.getBean(Clock.class));
            assertSame(clock, ReflectionTestUtils.getField(factory, "clock"));
            assertEquals(ZoneOffset.UTC, clock.getZone());
            assertNotNull(clock.instant());

            Instant firstCase = Instant.parse("2026-12-19T15:00:00Z");
            Instant nextCase = firstCase.minusSeconds(60);
            clock.resetTo(firstCase);
            assertEquals(firstCase, clock.instant());
            clock.resetTo(nextCase);
            assertEquals(nextCase, clock.instant());
            assertEquals(ZoneOffset.UTC, clock.getZone());
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableJpaRepositories(basePackageClasses = LegalDocumentRepository.class)
    static class OfflineLegalJpa {
        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory() {
            var emf = new LocalContainerEntityManagerFactoryBean();
            emf.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            emf.setPackagesToScan("com.mnk.identipatia.legal.model", "com.mnk.identipatia.model");
            emf.setJpaPropertyMap(Map.of(
                    "hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect",
                    "hibernate.temp.use_jdbc_metadata_defaults", "false",
                    "hibernate.hbm2ddl.auto", "none"));
            return emf;
        }
    }
}
