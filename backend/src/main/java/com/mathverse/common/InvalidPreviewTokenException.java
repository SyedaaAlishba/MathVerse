package com.mathverse.common;

import org.springframework.http.HttpStatus;

public class InvalidPreviewTokenException extends IllegalArgumentException implements ApiProblem {

    public InvalidPreviewTokenException(String message) {
        super(message);
    }

    public InvalidPreviewTokenException(String message, Throwable cause) {
        super(message, cause);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.BAD_REQUEST;
    }

    @Override
    public String code() {
        return "INVALID_PREVIEW_TOKEN";
    }

    @Override
    public String publicMessage() {
        return "This preview is no longer valid or has expired. Preview the file again, then confirm the new preview.";
    }
}
