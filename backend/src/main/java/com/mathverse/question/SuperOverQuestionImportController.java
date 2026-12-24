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
 * Admin bulk Super Over question import from a single CSV/Excel file.
 * <p>
 * Completely separate from the competition-wide 36-question MAIN importer
 * ({@link QuestionImportController}): there is no {@code round} column, no MAIN
 * scope, no competition assignment, and exactly five HARD zero-point questions
 * per completed import. Mirrors the preview-and-confirm workflow: upload,
 * preview every row (valid or invalid), then confirm. Confirmed questions are
 * created as {@code DRAFT}; the Admin marks them {@code READY} before one or
 * two can be published for a Super Over. No round or competition state is
 * modified; nothing is published or started. Requires an authorized active
 * ADMIN; CSRF is required on POST.
 */
@RestController
@RequestMapping("/api/v1/admin/super-over/questions")
@PreAuthorize("hasRole('ADMIN')")
public class SuperOverQuestionImportController {

    private final SuperOverQuestionImportService superOverQuestionImportService;
    private final AdminUserRepository adminUserRepository;

    @Autowired
    public SuperOverQuestionImportController(
            SuperOverQuestionImportService superOverQuestionImportService,
            AdminUserRepository adminUserRepository
    ) {
        this.superOverQuestionImportService = superOverQuestionImportService;
        this.adminUserRepository = adminUserRepository;
    }

    /** Download a sample Excel (.xlsx) template for Super Over questions. */
    @GetMapping("/import/template")
    public ResponseEntity<byte[]> downloadSampleTemplate(@AuthenticationPrincipal AuthPrincipal principal) {
        resolveAdmin(principal);
        byte[] template = superOverQuestionImportService.generateSampleTemplate();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + SuperOverQuestionImportService.TEMPLATE_FILENAME + "\"")
                .contentType(MediaType.parseMediaType(SuperOverQuestionImportService.XLSX_CONTENT_TYPE))
                .body(template);
    }

    /** Preview a Super Over question import; returns every row, valid or invalid. */
    @PostMapping(value = "/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SuperOverQuestionImportPreviewResponse previewSuperOverImport(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam("file") MultipartFile file
    ) throws IOException {
        AdminUser admin = resolveAdmin(principal);
        if (file == null) {
            throw new InvalidRequestException("A .xlsx or .csv file is required");
        }
        return superOverQuestionImportService.previewSuperOverImport(
                file.isEmpty() ? new byte[0] : file.getBytes(),
                file.getOriginalFilename(),
                admin
        );
    }

    /** Confirm a previously previewed Super Over import; creates DRAFT questions. */
    @PostMapping(value = "/import/confirm", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public SuperOverQuestionImportConfirmResponse confirmSuperOverImport(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam("file") MultipartFile file,
            @RequestParam("token") String token
    ) throws IOException {
        AdminUser admin = resolveAdmin(principal);
        if (file == null) {
            throw new InvalidRequestException("A .xlsx or .csv file is required");
        }
        return superOverQuestionImportService.confirmSuperOverImport(
                file.isEmpty() ? new byte[0] : file.getBytes(),
                file.getOriginalFilename(),
                token,
                admin
        );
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
