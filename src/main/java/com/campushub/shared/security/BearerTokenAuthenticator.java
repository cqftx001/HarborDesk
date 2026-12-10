package com.campushub.shared.security;

import java.util.Optional;

/**
 * Validates a raw bearer access token outside the servlet filter chain
 * (for example a STOMP CONNECT frame). Implemented by the auth module so that
 * other modules never depend on JWT internals.
 */
public interface BearerTokenAuthenticator {

    /** Returns the account for a valid, non-revoked token; empty otherwise. */
    Optional<AuthenticatedAccount> authenticate(String rawToken);
}
