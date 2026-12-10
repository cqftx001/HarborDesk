package io.harbordesk.auth.vo;

import java.util.UUID;

public record RegisterAccountView(
        UUID accountId,
        String username,
        String email
) {
}
