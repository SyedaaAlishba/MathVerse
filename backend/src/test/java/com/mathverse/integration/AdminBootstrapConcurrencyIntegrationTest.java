package com.mathverse.integration;

import com.mathverse.admin.AdminBootstrapOutcome;
import com.mathverse.admin.AdminBootstrapService;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real-database concurrency check: simultaneous bootstrap attempts serialize on
 * the transaction-scoped advisory lock + re-check and create at most one Admin.
 * Isolated test-owned schema; synthetic test-only credentials.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class AdminBootstrapConcurrencyIntegrationTest {

    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("admin_bootstrap_concurrency");

    @DynamicPropertySource
    static void registerIsolatedSchema(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.register(registry, TEST_SCHEMA);
        registry.add("ADMIN_BOOTSTRAP_USERNAME", () -> "");
        registry.add("ADMIN_BOOTSTRAP_PASSWORD", () -> "");
    }

    @AfterAll
    static void dropTestSchema() {
        IsolatedTestSchema.dropSchema(TEST_SCHEMA);
    }

    @Autowired
    private AdminBootstrapService adminBootstrapService;

    @Autowired
    private AdminUserRepository adminUserRepository;

    @Test
    void concurrentBootstrapAttemptsCreateExactlyOneActiveAdmin() throws Exception {
        int attempts = 4;
        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch ready = new CountDownLatch(attempts);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<AdminBootstrapOutcome>> futures = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting to start concurrent bootstrap");
                    }
                    return adminBootstrapService.bootstrapInitialAdmin("concurrent-admin", "ConcurrentPass1!");
                }));
            }

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<AdminBootstrapOutcome> outcomes = new ArrayList<>();
            for (Future<AdminBootstrapOutcome> future : futures) {
                outcomes.add(future.get(30, TimeUnit.SECONDS));
            }

            assertThat(outcomes.stream().filter(o -> o == AdminBootstrapOutcome.CREATED).count()).isEqualTo(1);
            assertThat(outcomes.stream().filter(o -> o == AdminBootstrapOutcome.SKIPPED_ACTIVE_ADMIN_EXISTS).count())
                    .isEqualTo(attempts - 1L);
        } finally {
            pool.shutdownNow();
        }

        assertThat(adminUserRepository.count()).isEqualTo(1);
        assertThat(adminUserRepository.findByStatus(AdminUserStatus.ACTIVE)).hasSize(1);
    }
}
