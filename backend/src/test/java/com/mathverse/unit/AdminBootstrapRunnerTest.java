package com.mathverse.unit;

import com.mathverse.admin.AdminBootstrapOutcome;
import com.mathverse.admin.AdminBootstrapRunner;
import com.mathverse.admin.AdminBootstrapService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminBootstrapRunnerTest {

    @Mock
    private AdminBootstrapService adminBootstrapService;
    @Mock
    private Environment environment;

    @BeforeEach
    void setUp() {
        lenient().when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(false);
    }

    @Test
    void passesExternallySuppliedCredentialsToServiceWithoutHardcoding() {
        when(adminBootstrapService.bootstrapInitialAdmin("runner-admin", "RunnerPass1!"))
                .thenReturn(AdminBootstrapOutcome.CREATED);
        AdminBootstrapRunner runner =
                new AdminBootstrapRunner(adminBootstrapService, environment, "runner-admin", "RunnerPass1!");

        runner.run(new DefaultApplicationArguments());

        verify(adminBootstrapService).bootstrapInitialAdmin("runner-admin", "RunnerPass1!");
    }

    @Test
    void nullCredentialsBecomeBlankAndServiceDecidesToSkip() {
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(false);
        when(adminBootstrapService.bootstrapInitialAdmin("", ""))
                .thenReturn(AdminBootstrapOutcome.SKIPPED_CREDENTIALS_NOT_PROVIDED);
        AdminBootstrapRunner runner = new AdminBootstrapRunner(adminBootstrapService, environment, null, null);

        runner.run(new DefaultApplicationArguments());

        verify(adminBootstrapService).bootstrapInitialAdmin("", "");
    }

    @Test
    void existingActiveAdminIsPreservedWhenCredentialsProvided() {
        when(adminBootstrapService.bootstrapInitialAdmin("runner-admin", "RunnerPass1!"))
                .thenReturn(AdminBootstrapOutcome.SKIPPED_ACTIVE_ADMIN_EXISTS);
        AdminBootstrapRunner runner =
                new AdminBootstrapRunner(adminBootstrapService, environment, "runner-admin", "RunnerPass1!");

        runner.run(new DefaultApplicationArguments());

        verify(adminBootstrapService).bootstrapInitialAdmin("runner-admin", "RunnerPass1!");
    }

    @Test
    void partialCredentialsFailStartupInProductionWithoutLeakingValues() {
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(true);
        AdminBootstrapRunner runner =
                new AdminBootstrapRunner(adminBootstrapService, environment, "runner-admin", "");

        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Admin bootstrap configuration is incomplete. Set both ADMIN_BOOTSTRAP_USERNAME and ADMIN_BOOTSTRAP_PASSWORD, or leave both unset.")
                .hasMessageNotContaining("runner-admin");

        verifyNoInteractions(adminBootstrapService);
    }

    @Test
    void partialCredentialsSkipSafelyOutsideProduction() {
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(false);
        AdminBootstrapRunner runner =
                new AdminBootstrapRunner(adminBootstrapService, environment, "", "RunnerPass1!");

        assertThatCode(() -> runner.run(new DefaultApplicationArguments())).doesNotThrowAnyException();

        verifyNoInteractions(adminBootstrapService);
    }

    @Test
    void missingCredentialsWithNoActiveAdminDoNotBlockProductionStartup() {
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(true);
        when(adminBootstrapService.bootstrapInitialAdmin("", ""))
                .thenReturn(AdminBootstrapOutcome.SKIPPED_CREDENTIALS_NOT_PROVIDED);
        AdminBootstrapRunner runner = new AdminBootstrapRunner(adminBootstrapService, environment, "", "");

        assertThatCode(() -> runner.run(new DefaultApplicationArguments())).doesNotThrowAnyException();

        verify(adminBootstrapService).bootstrapInitialAdmin("", "");
    }

    @Test
    void missingCredentialsWithExistingActiveAdminDoNotBlockProductionStartup() {
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(true);
        when(adminBootstrapService.bootstrapInitialAdmin("", ""))
                .thenReturn(AdminBootstrapOutcome.SKIPPED_ACTIVE_ADMIN_EXISTS);
        AdminBootstrapRunner runner = new AdminBootstrapRunner(adminBootstrapService, environment, "", "");

        assertThatCode(() -> runner.run(new DefaultApplicationArguments())).doesNotThrowAnyException();

        verify(adminBootstrapService).bootstrapInitialAdmin("", "");
        verify(adminBootstrapService, never()).bootstrapInitialAdmin("runner-admin", "RunnerPass1!");
    }
}
