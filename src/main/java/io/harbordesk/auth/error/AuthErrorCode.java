package io.harbordesk.auth.error;

import io.harbordesk.common.error.ErrorCode;
import org.springframework.http.HttpStatus;

public enum AuthErrorCode implements ErrorCode {
    EMAIL_ALREADY_REGISTERED(
            "AUTH_1001",
            "Email is already registered",
            HttpStatus.CONFLICT
    ),

    USERNAME_ALREADY_TAKEN(
            "AUTH_1002",
            "Username is already taken",
            HttpStatus.CONFLICT
    ),

    IDENTIFIER_ALREADY_REGISTERED(
            "AUTH_1003",
            "Username or Email is already registered",
            HttpStatus.CONFLICT
    ),

    INVALID_CREDENTIALS(
            "AUTH_1004",
            "Identifier or password is incorrect",
            HttpStatus.UNAUTHORIZED
    ),

    ACCESS_TOKEN_INVALID(
            "AUTH_1005",
            "Access token is missing, invalid, or expired",
            HttpStatus.UNAUTHORIZED
    ),




    SESSION_ALREADY_REVOKED(
            "AUTH_1009",
            "Session is already revoked",
            HttpStatus.BAD_REQUEST
    ),

    SESSION_ALREADY_EXPIRED(
            "AUTH_1010",
            "Session is already expired",
            HttpStatus.BAD_REQUEST
    ),

    REFRESH_TOKEN_LENGTH_INVALID(
            "AUTH_1011",
            "Refresh token hash must be a SHA-256 hexadecimal value.",
            HttpStatus.BAD_REQUEST
    ),

    REFRESH_TOKEN_EXPIRED(
           "AUTH_1012",
            "Refresh token is already expired",
            HttpStatus.BAD_REQUEST
    ),

    REFRESH_TOKEN_NON_USABLE(
            "AUTH_1013",
            "Only an active, unexpired refresh token can be used",
            HttpStatus.BAD_REQUEST
    ),

    ACCOUNT_DISABLED(
            "AUTH_1014",
            "Account is disabled",
            HttpStatus.FORBIDDEN
    ),

    REFRESH_TOKEN_INVALID(
            "AUTH_1015",
            "Refresh token is invalid or expired",
            HttpStatus.UNAUTHORIZED
    ),

    SESSION_REGISTRY_UNAVAILABLE(
            "AUTH_1016",
            "Authentication session is temporarily unavailable",
            HttpStatus.SERVICE_UNAVAILABLE
    ),

    LOGIN_RATE_LIMITED(
        "AUTH_1017",
        "Too many failed login attempts. Try again later",
        HttpStatus.TOO_MANY_REQUESTS
    ),

    LOGIN_PROTECTION_UNAVAILABLE(
            "AUTH_1018",
            "Login protection is temporarily unavailable",
            HttpStatus.SERVICE_UNAVAILABLE
    ),




    ;


    private String code;
    private String description;
    private HttpStatus httpStatus;

    AuthErrorCode(String code, String description, HttpStatus httpStatus) {
        this.code = code;
        this.description = description;
        this.httpStatus = httpStatus;
    }

    @Override
    public String getCode() {
        return this.code;
    }

    @Override
    public String getMessage() {
        return this.description;
    }

    @Override
    public HttpStatus getHttpStatus() {
        return this.httpStatus;
    }
}
