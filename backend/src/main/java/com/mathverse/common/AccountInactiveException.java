package com.mathverse.common;

import org.springframework.http.HttpStatus;

/**
 * Thrown when an authenticated or credential-verified team account is inactive.
 * The public response is a fixed, non-sensitive message so the client can show
 * the deactivation notice without exposing credentials or internal details.
 */
public class AccountInactiveException extends RuntimeException implements ApiProblem {

    public static final String CODE = "ACCOUNT_INACTIVE";
    public static final String MESSAGE =
            "Your account has been deactivated. Please contact the administrator.";
    public static final HttpStatus HTTP_STATUS = HttpStatus.FORBIDDEN;

    public AccountInactiveException() {
        super(MESSAGE);
    }

    @Override
    public HttpStatus status() {
        return HTTP_STATUS;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String publicMessage() {
        return MESSAGE;
    }
}
