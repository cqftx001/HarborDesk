package io.harbordesk.auth.security;

import io.harbordesk.auth.domain.RoleCode;
import io.harbordesk.auth.error.AuthException;
import io.harbordesk.auth.token.AccessTokenRegistry;
import io.harbordesk.auth.token.JwtAccessTokenParser;
import io.harbordesk.auth.token.ParsedAccessToken;
import io.harbordesk.common.security.AuthenticatedAccount;
import io.harbordesk.common.security.BearerTokenAuthenticator;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Same checks as {@link JwtAuthenticationFilter}: signature/claims, then the
 * Redis registry so that revoked sessions cannot open a WebSocket either.
 */
@Component
public class JwtBearerTokenAuthenticator implements BearerTokenAuthenticator {

    private final JwtAccessTokenParser parser;
    private final AccessTokenRegistry registry;

    public JwtBearerTokenAuthenticator(JwtAccessTokenParser parser, AccessTokenRegistry registry) {
        this.parser = parser;
        this.registry = registry;
    }

    @Override
    public Optional<AuthenticatedAccount> authenticate(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }

        try {
            ParsedAccessToken token = parser.parse(rawToken.strip());

            if (!registry.isCurrent(token.accountId(), token.sessionId(), token.tokenId())) {
                return Optional.empty();
            }

            return Optional.of(new AuthenticatedAccount(
                    token.accountId(),
                    token.sessionId(),
                    token.roles().stream().map(RoleCode::name).collect(Collectors.toUnmodifiableSet())
            ));
        } catch (AuthException | DataAccessException exception) {
            return Optional.empty();
        }
    }
}
