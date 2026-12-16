package org.example.secshare.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import org.example.secshare.auth.JwtService;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * HW4 — leaked secret / secure pipeline.
 *
 * The attacker only needs read access to the repository. If the JWT signing key is committed to
 * source (here as the built-in default of {@code app.jwt.secret} in application.properties), the
 * same {@link JwtService} the server uses to verify tokens will happily validate a token the
 * attacker forged offline with that key — including one claiming the ADMIN role. That is full
 * authentication bypass / account takeover without ever touching the running server.
 *
 * <p>Both tests assert the <em>safe</em> behaviour, so they FAIL at tag {@code hw4-vulnerable}
 * (the key is committed) and PASS at tag {@code hw4-fixed} (the key lives only in an env var /
 * vault and the committed default is empty).
 *
 * <p>Run just this test:
 * <pre>./mvnw -B test -Dtest=Hw4SecretLeakTest</pre>
 */
class Hw4SecretLeakTest {

    /** Pulls the ${JWT_SECRET:<default>} fallback literal out of the shipped application.properties. */
    private static String committedJwtSecretDefault() throws IOException {
        Properties props = new Properties();
        try (InputStream in = Hw4SecretLeakTest.class.getResourceAsStream("/application.properties")) {
            assertThat(in).as("application.properties on the classpath").isNotNull();
            props.load(in);
        }
        String raw = props.getProperty("app.jwt.secret", "");
        // Matches ${JWT_SECRET:<default>} and captures the default; base64 never contains ':' or '}'.
        Matcher m = Pattern.compile("\\$\\{JWT_SECRET:([^}]*)}").matcher(raw);
        if (m.find()) {
            return m.group(1);
        }
        // No placeholder at all => whatever literal is sitting there is itself a committed secret.
        return raw.startsWith("${") ? "" : raw;
    }

    @Test
    void jwt_signing_key_is_not_hardcoded_in_source() throws IOException {
        String committed = committedJwtSecretDefault();
        assertThat(committed)
                .as("app.jwt.secret must not ship with a hard-coded signing key; it must come "
                        + "from the JWT_SECRET env var / vault with an empty default")
                .isBlank();
    }

    @Test
    void leaked_key_cannot_forge_a_valid_admin_token() throws IOException {
        String leaked = committedJwtSecretDefault();
        if (leaked.isBlank()) {
            // hw4-fixed: no key is recoverable from the repository, so there is nothing to forge.
            return;
        }

        // hw4-vulnerable: reconstruct the server's signer from the committed key and forge an
        // ADMIN token for an arbitrary attacker identity.
        JwtService signer = new JwtService(leaked, 60);
        String forged = signer.generateToken(
                UUID.randomUUID(), "attacker@evil.test", List.of("ADMIN"));

        // The very same verifier the application uses accepts the forged token.
        Jws<Claims> parsed = signer.parseAndValidate(forged);
        List<?> roles = parsed.getPayload().get("roles", List.class);

        fail("LEAKED JWT KEY: the signing key committed in application.properties (%s…) forged a "
                        + "token the server would accept, carrying roles=%s for %s — full account "
                        + "takeover from repo read access alone.",
                leaked.substring(0, Math.min(8, leaked.length())),
                roles,
                parsed.getPayload().get("email", String.class));
    }

    @Test
    void no_other_known_weak_key_is_shipped() throws IOException {
        // Guards against swapping the literal for an equally guessable placeholder.
        String committed = committedJwtSecretDefault().strip();
        List<String> wellKnown = List.of(
                "changeme", "change-me", "secret", "dev", "test",
                new String("Y2hhbmdlbWU=".getBytes(StandardCharsets.UTF_8)));
        assertThat(committed).isNotIn(wellKnown);
    }
}
