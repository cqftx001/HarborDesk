package com.campushub.auth.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public final class RegistrationPolicy {
    private final boolean emailVerificationRequired;

    public RegistrationPolicy(@Value("${desk.demo}") boolean demo, @Value("${desk.smtp}") boolean smtp) {
        this.emailVerificationRequired = !demo || smtp;
    }

    public boolean requiresEmailVerification() {
        return emailVerificationRequired;
    }
}
