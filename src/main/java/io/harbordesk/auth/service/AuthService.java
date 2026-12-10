package io.harbordesk.auth.service;

import io.harbordesk.auth.dto.LoginClientContext;
import io.harbordesk.auth.dto.LoginRequest;
import io.harbordesk.auth.dto.RefreshTokenRequest;
import io.harbordesk.auth.dto.RegisterRequest;
import io.harbordesk.auth.token.IssuedAuthTokens;
import io.harbordesk.auth.vo.CurrentAccountView;
import io.harbordesk.auth.vo.LoginView;
import io.harbordesk.auth.vo.RegisterAccountView;

import java.util.UUID;

public interface AuthService {

    RegisterAccountView register(RegisterRequest request);

    IssuedAuthTokens login(LoginRequest request, LoginClientContext loginClientContext);

    IssuedAuthTokens refresh(RefreshTokenRequest request);

    CurrentAccountView getCurrentAccount(UUID accountId);

    void logout(UUID accountId, UUID sessionId);

    // void passwordChange(UUID accountId);
}
