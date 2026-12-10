package io.harbordesk.auth.controller;

import io.harbordesk.auth.dto.*;
import io.harbordesk.auth.error.AuthErrorCode;
import io.harbordesk.auth.error.AuthException;
import io.harbordesk.auth.security.RefreshTokenCookieManager;
import io.harbordesk.auth.service.AuthService;
import io.harbordesk.auth.token.IssuedAuthTokens;
import io.harbordesk.auth.vo.CurrentAccountView;
import io.harbordesk.auth.vo.LoginView;
import io.harbordesk.auth.vo.RegisterAccountView;
import io.harbordesk.common.base.ResponseResult;
import io.harbordesk.common.security.AuthenticatedAccount;
import io.harbordesk.common.utils.RequestUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import static io.harbordesk.auth.security.RefreshTokenCookieManager.COOKIE_NAME;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final RefreshTokenCookieManager refreshTokenCookieManager;

    public AuthController(
            AuthService authService,
            RefreshTokenCookieManager refreshTokenCookieManager
    ) {
        this.authService = authService;
        this.refreshTokenCookieManager = refreshTokenCookieManager;
    }

    @PostMapping("/register")
    public ResponseEntity<ResponseResult<RegisterAccountView>> register(
            @Valid @RequestBody RegisterRequest request,
            HttpServletRequest servletRequest
    ){
        RegisterAccountView account = authService.register(request);

        String requestId = RequestUtils.getOrCreateRequestId(servletRequest);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ResponseResult.success(account, requestId));
    }

    /**
     * Login: Identifier / Oauth
     * @return
     */
    @PostMapping("/login")
    public ResponseEntity<ResponseResult<LoginView>> login(
            @Valid @RequestBody LoginRequest loginRequest,
            HttpServletRequest request,
            HttpServletResponse response
    ){
        LoginClientContext loginClientContext =
                new LoginClientContext(
                        request.getHeader("User-Agent"),
                        request.getRemoteAddr()
                );

        IssuedAuthTokens tokens = authService.login(loginRequest, loginClientContext);


        response.addHeader(
                HttpHeaders.SET_COOKIE,
                refreshTokenCookieManager
                        .create(tokens.refreshToken(), tokens.sessionExpiresAt())
                        .toString()
        );

        String requestId = RequestUtils.getOrCreateRequestId(request);

        return ResponseEntity
                .status(HttpStatus.OK)
                .body(ResponseResult.success(LoginView.from(tokens), requestId));
    }

    @PostMapping("/logout")
    public ResponseEntity<ResponseResult<Void>> logout(
            @AuthenticationPrincipal AuthenticatedAccount account,
            HttpServletRequest request,
            HttpServletResponse response
    ){
        String requestId = RequestUtils.getOrCreateRequestId(request);

        authService.logout(account.accountId(), account.sessionId());

        response.addHeader(HttpHeaders.SET_COOKIE,
                refreshTokenCookieManager.clear().toString()
        );

        return ResponseEntity
                .status(HttpStatus.OK)
                .body(ResponseResult.success(requestId));
    }

    @PostMapping("/token/refresh")
    public ResponseEntity<ResponseResult<LoginView>> refreshToken(
            @CookieValue(
                    name = COOKIE_NAME,
                    required = false
            )
            String rawRefreshToken,

            HttpServletRequest request,
            HttpServletResponse response
    ){
        RefreshTokenRequest refreshTokenRequest = refreshRequestFromCookie(rawRefreshToken);

        IssuedAuthTokens tokens = authService.refresh(refreshTokenRequest);

        response.addHeader(
                HttpHeaders.SET_COOKIE,
                refreshTokenCookieManager
                        .create(
                                tokens.refreshToken(),
                                tokens.sessionExpiresAt()
                        )
                        .toString()
        );

        String requestId = RequestUtils.getOrCreateRequestId(request);

        return ResponseEntity
                .status(HttpStatus.OK)
                .body(ResponseResult.success(LoginView.from(tokens), requestId));
    }

    @GetMapping("/me")
    public ResponseEntity<ResponseResult<CurrentAccountView>> currentAccount(
            @AuthenticationPrincipal AuthenticatedAccount authenticatedAccount,
            HttpServletRequest request
    ) {
        String requestId = RequestUtils.getOrCreateRequestId(request);
        CurrentAccountView accountView = authService.getCurrentAccount(authenticatedAccount.accountId());

        return ResponseEntity
                .status(HttpStatus.OK)
                .body(ResponseResult.success(accountView, requestId));
    }


    // --- helper ---
    private RefreshTokenRequest refreshRequestFromCookie(
            String rawRefreshToken
    ) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()
                || rawRefreshToken.length() > RefreshTokenRequest.MAXIMUM_TOKEN_LENGTH) {
            throw new AuthException(AuthErrorCode.REFRESH_TOKEN_INVALID);
        }

        return new RefreshTokenRequest(rawRefreshToken);
    }
}
