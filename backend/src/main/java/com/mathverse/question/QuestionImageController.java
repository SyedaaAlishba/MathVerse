package com.mathverse.question;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.UUID;

@RestController
@PreAuthorize("hasAnyRole('ADMIN', 'TEAM')")
public class QuestionImageController {

    private final ObjectProvider<QuestionImageService> questionImageServiceProvider;
    private final AdminUserRepository adminUserRepository;
    private final ObjectProvider<TeamRepository> teamRepositoryProvider;

    @Autowired
    public QuestionImageController(
            ObjectProvider<QuestionImageService> questionImageServiceProvider,
            AdminUserRepository adminUserRepository,
            ObjectProvider<TeamRepository> teamRepositoryProvider
    ) {
        this.questionImageServiceProvider = questionImageServiceProvider;
        this.adminUserRepository = adminUserRepository;
        this.teamRepositoryProvider = teamRepositoryProvider;
    }

    @PostMapping(value = "/api/v1/admin/question-images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public QuestionImageUploadResponse upload(
            @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        AdminUser admin = resolveAdmin(principal);
        if (file == null || file.isEmpty()) {
            throw new InvalidRequestException("Image file must not be empty");
        }
        if (file.getSize() > QuestionImageService.MAX_IMAGE_BYTES) {
            throw new InvalidRequestException("Image must not exceed 5 MB");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new InvalidRequestException("Image file could not be read", e);
        }
        return questionImageService().upload(bytes, file.getContentType(), admin);
    }

    @GetMapping(value = "/api/v1/question-images/{imageId}")
    public ResponseEntity<byte[]> getImage(@PathVariable UUID imageId, @AuthenticationPrincipal AuthPrincipal principal) {
        requireActiveImageReader(principal);

        QuestionImage image;
        if (principal.role() == AuthPrincipal.Role.ADMIN) {
            image = questionImageService().findImage(imageId)
                    .orElseThrow(() -> new ResourceNotFoundException("Question image not found"));
        } else if (principal.role() == AuthPrincipal.Role.TEAM) {
            image = questionImageService().getImageForActiveTeam(imageId, principal.id());
        } else {
            throw new ForbiddenOperationException("Authorized active Admin or Team is required");
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(image.getContentType()));
        headers.set(HttpHeaders.CONTENT_DISPOSITION, "inline");
        headers.set(HttpHeaders.CACHE_CONTROL, "private, max-age=3600");
        headers.set("X-Content-Type-Options", "nosniff");
        byte[] content = image.getData() == null ? new byte[0] : image.getData().clone();
        return new ResponseEntity<>(content, headers, HttpStatus.OK);
    }

    private QuestionImageService questionImageService() {
        return questionImageServiceProvider.getObject();
    }

    private void requireActiveImageReader(AuthPrincipal principal) {
        if (principal == null || principal.id() == null) {
            throw new AuthenticationRequiredException("Authentication required");
        }
        if (principal.role() == AuthPrincipal.Role.ADMIN) {
            resolveAdmin(principal);
            return;
        }
        if (principal.role() == AuthPrincipal.Role.TEAM) {
            Team team = teamRepositoryProvider.getObject().findById(principal.id())
                    .orElseThrow(() -> new ForbiddenOperationException("Authorized active Team is required"));
            if (team.getStatus() != TeamStatus.ACTIVE) {
                throw new ForbiddenOperationException("Authorized active Team is required");
            }
            return;
        }
        throw new ForbiddenOperationException("Authorized active Admin or Team is required");
    }

    private AdminUser resolveAdmin(AuthPrincipal principal) {
        if (principal == null || principal.id() == null) {
            throw new AuthenticationRequiredException("Authentication required");
        }
        if (principal.role() != AuthPrincipal.Role.ADMIN) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
        AdminUser admin = adminUserRepository.findById(principal.id())
                .orElseThrow(() -> new ForbiddenOperationException("Authorized active Admin is required"));
        if (admin.getStatus() != AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
        return admin;
    }
}
