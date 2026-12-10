package io.harbordesk.auth.error;

import io.harbordesk.common.error.BaseException;

public class AuthException extends BaseException {

    public AuthException(AuthErrorCode authErrorCode) {
        super(authErrorCode);
    }

}
