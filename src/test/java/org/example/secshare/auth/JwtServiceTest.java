package org.example.secshare.auth;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Regression test for the hard-coded-secret finding: {@link JwtService} must refuse to start
 * unless a real, sufficiently long base64 secret is supplied — there is intentionally no default.
 */
class JwtServiceTest {

    private static String base64Of(int bytes) {
        return Base64.getEncoder().encodeToString(new byte[bytes]);
    }

    @Test
    void refuses_to_start_without_a_secret() {
        assertThatThrownBy(() -> new JwtService("", 60))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtService(null, 60))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refuses_a_secret_shorter_than_32_bytes() {
        assertThatThrownBy(() -> new JwtService(base64Of(16), 60))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refuses_a_non_base64_secret() {
        assertThatThrownBy(() -> new JwtService("not valid base64 !!!", 60))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void accepts_a_valid_secret_and_issues_a_token() {
        JwtService jwt = new JwtService(base64Of(32), 60);
        String token = jwt.generateToken(java.util.UUID.randomUUID(), "user@example.com", java.util.List.of("USER"));
        assertThat(token).isNotBlank();
        assertThat(jwt.parseAndValidate(token).getPayload().get("email", String.class))
                .isEqualTo("user@example.com");
    }
}
