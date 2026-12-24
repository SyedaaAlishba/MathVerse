package com.mathverse.config;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.orm.jpa.EntityManagerFactoryBuilder;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
public class CompetitionDeletionPersistenceConfiguration {

    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource")
    public DataSourceProperties applicationDataSourceProperties() {
        return new DataSourceProperties();
    }

    @Bean(name = "dataSource", destroyMethod = "close")
    @Primary
    @ConfigurationProperties("spring.datasource.hikari")
    public HikariDataSource applicationDataSource(
            @Qualifier("applicationDataSourceProperties") DataSourceProperties properties) {
        return properties.initializeDataSourceBuilder()
                .type(HikariDataSource.class)
                .build();
    }

    @Bean
    @Lazy
    @ConfigurationProperties("app.deletion.datasource")
    public DataSourceProperties competitionDeletionDataSourceProperties() {
        return new DataSourceProperties();
    }

    @Bean(name = "competitionDeletionDataSource", destroyMethod = "close")
    @Lazy
    @ConfigurationProperties("app.deletion.datasource.hikari")
    public HikariDataSource competitionDeletionDataSource(
            @Qualifier("competitionDeletionDataSourceProperties") DataSourceProperties properties) {
        return properties.initializeDataSourceBuilder()
                .type(HikariDataSource.class)
                .build();
    }

    @Bean(name = "entityManagerFactory")
    @Primary
    public LocalContainerEntityManagerFactoryBean applicationEntityManagerFactory(
            EntityManagerFactoryBuilder builder,
            @Qualifier("dataSource") DataSource dataSource) {
        return builder.dataSource(dataSource)
                .packages("com.mathverse")
                .persistenceUnit("mathverse")
                .build();
    }

    @Bean(name = "competitionDeletionEntityManagerFactory")
    @Lazy
    public LocalContainerEntityManagerFactoryBean competitionDeletionEntityManagerFactory(
            EntityManagerFactoryBuilder builder,
            @Qualifier("competitionDeletionDataSource") DataSource dataSource) {
        return builder.dataSource(dataSource)
                .packages("com.mathverse")
                .persistenceUnit("mathverseCompetitionDeletion")
                .properties(Map.of("hibernate.hbm2ddl.auto", "none"))
                .build();
    }

    @Bean(name = "transactionManager")
    @Primary
    public PlatformTransactionManager applicationTransactionManager(
            @Qualifier("entityManagerFactory") EntityManagerFactory entityManagerFactory) {
        return new JpaTransactionManager(entityManagerFactory);
    }

    @Bean(name = "competitionDeletionTransactionManager")
    @Lazy
    public PlatformTransactionManager competitionDeletionTransactionManager(
            @Qualifier("competitionDeletionEntityManagerFactory") EntityManagerFactory entityManagerFactory) {
        return new JpaTransactionManager(entityManagerFactory);
    }

    @Bean
    @Profile("prod")
    public ApplicationRunner requireCompetitionDeletionCredentials(
            @Value("${DB_DELETION_USERNAME:}") String username,
            @Value("${DB_DELETION_PASSWORD:}") String password) {
        return (ApplicationArguments args) -> {
            if (username.isBlank() || password.isBlank()) {
                throw new IllegalStateException(
                        "DB_DELETION_USERNAME and DB_DELETION_PASSWORD must both be configured");
            }
        };
    }
}
