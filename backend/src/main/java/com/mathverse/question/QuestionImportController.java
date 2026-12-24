package com.mathverse.question;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.UUID;

/**
 * Admin bulk question import for the whole competition from a single CSV/Excel
 * file. Each row carries a {@code round} column ({@code ROUND_1}..{@code
 * ROUND_4}); questions are grouped and validated by round automatically -
 * exactly 9 per round (3 EASY + 3 MEDIUM + 3 HARD) - and confirmed imports
 * are assigned to their rounds automatically. There is no per-round upload and
 * no manual question selection or round-wise assignment. Mirrors the team CSV
 * import preview-and-confirm workflow: upload, preview grouped by round and
 * difficulty, then confirm. Confirmed questions are created as DRAFT; Admin
 * verifies and marks them READY manually. No round or competition state is
 * modified; nothing is published or started. Requires an authorized active
 * ADMIN; CSRF is required on POST.
 */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
public class QuestionImportController {

    private final QuestionImportService questionImportService;
    private final AdminUserRepository adminUserRepository;

    @Autowired
    public QuestionImportController(QuestionImportService questionImportService, AdminUserRepository adminUserRepository) {
        this.questionImportService = questionImportService;
        this.adminUserRepository = adminUserRepository;
    }

    /** Preview a competition-wide bulk question import; returns every row, valid or invalid, grouped by round. */
    @PostMapping(value = "/questions/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public QuestionImportPreviewResponse previewCompetitionImport(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam UUID competitionId,
            @RequestParam("file") MultipartFile file
    ) throws IOException {
        AdminUser admin = resolveAdmin(principal);
        if (file == null) {
            throw new InvalidRequestException("A .xlsx or .csv file is required");
        }
        return questionImportService.previewCompetitionImport(
                competitionId,
                file.isEmpty() ? new byte[0] : file.getBytes(),
                file.getOriginalFilename(),
                admin
        );
    }

    /** Confirm a previously previewed competition-wide import; creates DRAFT questions assigned to their rounds. */
    @PostMapping(value = "/questions/import/confirm", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public QuestionImportConfirmResponse confirmCompetitionImport(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam UUID competitionId,
            @RequestParam("file") MultipartFile file,
            @RequestParam("token") String token
    ) throws IOException {
        AdminUser admin = resolveAdmin(principal);
        if (file == null) {
            throw new InvalidRequestException("A .xlsx or .csv file is required");
        }
        return questionImportService.confirmCompetitionImport(
                competitionId,
                file.isEmpty() ? new byte[0] : file.getBytes(),
                file.getOriginalFilename(),
                token,
                admin
        );
    }

    /** Download a sample Excel (.xlsx) template with required + optional columns (including {@code round}). */
    @GetMapping("/questions/import/template")
    public ResponseEntity<byte[]> downloadSampleTemplate(@AuthenticationPrincipal AuthPrincipal principal) {
        resolveAdmin(principal);
        byte[] template = questionImportService.generateSampleTemplate();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + QuestionImportService.TEMPLATE_FILENAME + "\"")
                .contentType(MediaType.parseMediaType(QuestionImportService.XLSX_CONTENT_TYPE))
                .body(template);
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
