package com.mathverse.unit;

import com.mathverse.admin.AdminUserRepository;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.superover.SuperOverController;
import com.mathverse.superover.SuperOverService;
import com.mathverse.submission.SubmissionResult;
import com.mathverse.superover.SuperOverSubmissionRequest;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThat;

class SuperOverControllerRequestValidationTest {

    @Test
    void successfulSuperOverSubmissionReturnsContractStatusAccepted() {
        SuperOverService service = mock(SuperOverService.class);
        SuperOverController controller = new SuperOverController(service, mock(AdminUserRepository.class));
        AuthPrincipal team = new AuthPrincipal(UUID.randomUUID(), "TEAM-001", "Team", AuthPrincipal.Role.TEAM);
        UUID tieBreakQuestionId = UUID.randomUUID();
        when(service.acceptSuperOverAnswer(team.id(), tieBreakQuestionId,
                UUID.fromString("00000000-0000-0000-0000-000000000001")))
                .thenReturn(new SubmissionResult(UUID.randomUUID(), UUID.randomUUID(), java.time.Instant.now(), false));

        var response = controller.submitSuperOverAnswer(team, tieBreakQuestionId,
                new SuperOverSubmissionRequest(UUID.fromString("00000000-0000-0000-0000-000000000001")));

        assertThat(response.status()).isEqualTo("ACCEPTED");
    }

    @Test
    void superOverSubmission_nullRequest_isInvalidRequest_notNullPointer500() {
        SuperOverService superOverService = mock(SuperOverService.class);
        SuperOverController controller = new SuperOverController(superOverService, mock(AdminUserRepository.class));
        AuthPrincipal team = new AuthPrincipal(
                UUID.randomUUID(), "TEAM-001", "Team Alpha", AuthPrincipal.Role.TEAM);

        assertThatThrownBy(() -> controller.submitSuperOverAnswer(team, UUID.randomUUID(), null))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("selectedOptionId");
        verifyNoInteractions(superOverService);
    }
}
