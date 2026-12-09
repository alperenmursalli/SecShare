package org.example.secshare.security;

import org.example.secshare.e2e.AbstractE2ETest;
import org.example.secshare.user.User;
import org.example.secshare.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HW3 — Broken access control and authentication.
 *
 * <p>Four exploits, each against a real feature of SecShare:
 *
 * <ol>
 *   <li><b>IDOR</b> on the download-audit log ({@code GET /api/files/{id}/downloads}). At
 *       {@code hw3-vulnerable} the service skips the ownership check, so any logged-in user can
 *       read who downloaded any file (recipient emails + IP addresses) by supplying another
 *       owner's file id. At {@code hw3-fixed} a non-owner gets {@code 403}.</li>
 *   <li><b>Missing role check</b> on {@code GET /api/files/all} (the admin "list every file"
 *       feature). At {@code hw3-vulnerable} both the method-level {@code @PreAuthorize} and the
 *       URL-level role rule are gone, so an ordinary USER lists every file in the system. At
 *       {@code hw3-fixed} a non-admin gets {@code 403} while an ADMIN still succeeds.</li>
 *   <li><b>Weak password storage.</b> At {@code hw3-vulnerable} passwords are stored as an
 *       unsalted hex SHA-256 digest (fast, precomputable, identical for equal passwords). At
 *       {@code hw3-fixed} they are salted BCrypt hashes.</li>
 *   <li><b>No rate limiting</b> on {@code POST /api/auth/login}. At {@code hw3-vulnerable} an
 *       attacker can brute-force a password with unlimited attempts (every try returns 401). At
 *       {@code hw3-fixed} repeated failures for one account are throttled with {@code 429}.</li>
 * </ol>
 *
 * <p>All tests assert the <em>safe</em> behaviour (A6 recommended pattern): they FAIL at
 * {@code hw3-vulnerable} and PASS at {@code hw3-fixed}.
 *
 * <p>Run: {@code ./mvnw test -Dtest=Hw3AccessControlAuthE2ETest}
 */
class Hw3AccessControlAuthE2ETest extends AbstractE2ETest {

    @Autowired
    private UserRepository userRepository;

    // ------------------------------------------------------------------ helpers

    private String login(String email, String password) {
        String creds = "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
        ResponseEntity<Map> resp = rest.postForEntity(url("/api/auth/login"), jsonEntity(creds), Map.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) resp.getBody().get("accessToken");
    }

    private void register(String email, String password) {
        String creds = "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
        ResponseEntity<Void> resp = rest.postForEntity(url("/api/auth/register"), jsonEntity(creds), Void.class);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
    }

    /** Marks an account's email verified directly in the DB (test shortcut for the verify link). */
    private void markEmailVerified(String email) {
        User user = userRepository.findByEmailIgnoreCase(email).orElseThrow();
        user.setEmailVerified(true);
        userRepository.save(user);
    }

    private String uploadFile(String token, String filename, byte[] content) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        ByteArrayResource filePart = new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return filename;
            }
        };
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", filePart);
        ResponseEntity<Map> resp = rest.postForEntity(
                url("/api/files/upload"), new HttpEntity<>(body, headers), Map.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) resp.getBody().get("id");
    }

    private void createUserShare(String ownerToken, String fileId, String recipientEmail) {
        String reqBody = "{\"type\":\"USER\",\"recipientEmail\":\"" + recipientEmail + "\"}";
        ResponseEntity<Map> resp = rest.postForEntity(
                url("/api/files/" + fileId + "/shares"), jsonEntity(reqBody, ownerToken), Map.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /** A recipient opens a file shared with them; this writes a download-audit row. */
    private void downloadAsRecipient(String token, String fileId) {
        ResponseEntity<byte[]> resp = rest.exchange(
                url("/api/files/" + fileId), HttpMethod.GET,
                new HttpEntity<>(bearer(token)), byte[].class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private static String sha256Hex(String raw) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(hash);
    }

    // ------------------------------------------------------------------ 1. IDOR

    @Test
    void download_audit_log_is_readable_only_by_the_file_owner() {
        String owner = registerAndLogin(uniqueEmail(), "owner-password-1");

        // A recipient the file is really shared with — their email will land in the audit log.
        String recipientEmail = uniqueEmail();
        String recipient = registerAndLogin(recipientEmail, "recipient-password-1");
        markEmailVerified(recipientEmail); // shared-file access requires a verified email

        // The attacker: a totally unrelated, logged-in user. Neither owner nor recipient.
        String attacker = registerAndLogin(uniqueEmail(), "attacker-password-1");

        String fileId = uploadFile(owner, "salaries.xlsx", "secret".getBytes(StandardCharsets.UTF_8));
        createUserShare(owner, fileId, recipientEmail);
        downloadAsRecipient(recipient, fileId); // generates an audit row carrying recipientEmail

        // The real feature still works: the owner reads their own audit log and sees the download.
        ResponseEntity<String> ownerView = rest.exchange(
                url("/api/files/" + fileId + "/downloads"), HttpMethod.GET,
                new HttpEntity<>(bearer(owner)), String.class);
        assertThat(ownerView.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ownerView.getBody()).contains(recipientEmail);

        // The exploit: the attacker asks for the SAME file's audit log using its id (IDOR).
        ResponseEntity<String> attackerView = rest.exchange(
                url("/api/files/" + fileId + "/downloads"), HttpMethod.GET,
                new HttpEntity<>(bearer(attacker)), String.class);

        // SAFE behaviour — a non-owner must be refused. At hw3-vulnerable this returns 200.
        assertThat(attackerView.getStatusCode())
                .as("a non-owner must not read another user's download-audit log")
                .isEqualTo(HttpStatus.FORBIDDEN);

        // And the recipient's email must never reach the attacker. At hw3-vulnerable it does.
        assertThat(attackerView.getBody() == null ? "" : attackerView.getBody())
                .as("the attacker must not see who downloaded the file")
                .doesNotContain(recipientEmail);
    }

    // --------------------------------------------------- 2. Missing role check

    @Test
    void list_all_files_requires_the_admin_role() {
        // One file in the system so "list all" would actually leak something.
        String victim = registerAndLogin(uniqueEmail(), "victim-password-1");
        uploadFile(victim, "victim-tax-return.txt", "data".getBytes(StandardCharsets.UTF_8));

        // An ordinary USER calls the admin-only endpoint.
        String normalUser = registerAndLogin(uniqueEmail(), "user-password-1");
        ResponseEntity<String> asUser = rest.exchange(
                url("/api/files/all"), HttpMethod.GET, new HttpEntity<>(bearer(normalUser)), String.class);

        // SAFE behaviour — a non-admin must be refused. At hw3-vulnerable this returns 200 + list.
        assertThat(asUser.getStatusCode())
                .as("a non-admin must not list every file in the system")
                .isEqualTo(HttpStatus.FORBIDDEN);

        // The normal user can still list their OWN files (the ordinary feature is unaffected).
        ResponseEntity<String> ownFiles = rest.exchange(
                url("/api/files"), HttpMethod.GET, new HttpEntity<>(bearer(normalUser)), String.class);
        assertThat(ownFiles.getStatusCode()).isEqualTo(HttpStatus.OK);

        // And a genuine ADMIN still succeeds — the fix is a role check, not a blanket deny.
        String adminEmail = uniqueEmail();
        register(adminEmail, "admin-password-1");
        User admin = userRepository.findByEmailIgnoreCase(adminEmail).orElseThrow();
        admin.setRoles("ADMIN,USER");
        userRepository.save(admin);
        String adminToken = login(adminEmail, "admin-password-1"); // JWT now carries ADMIN

        ResponseEntity<String> asAdmin = rest.exchange(
                url("/api/files/all"), HttpMethod.GET, new HttpEntity<>(bearer(adminToken)), String.class);
        assertThat(asAdmin.getStatusCode())
                .as("an ADMIN must still be able to list all files")
                .isEqualTo(HttpStatus.OK);
    }

    // --------------------------------------------- 3. Weak password storage

    @Test
    void passwords_are_stored_as_salted_strong_hashes() throws Exception {
        String password = "correct horse battery staple";

        String emailA = uniqueEmail();
        register(emailA, password);
        String emailB = uniqueEmail();
        register(emailB, password); // same password, different account

        String hashA = userRepository.findByEmailIgnoreCase(emailA).orElseThrow().getPasswordHash();
        String hashB = userRepository.findByEmailIgnoreCase(emailB).orElseThrow().getPasswordHash();

        // SAFE behaviour 1 — not a bare, precomputable digest of the password.
        // At hw3-vulnerable the stored value is exactly this unsalted SHA-256 hex.
        assertThat(hashA)
                .as("password must not be stored as an unsalted SHA-256 digest")
                .isNotEqualToIgnoringCase(sha256Hex(password));

        // SAFE behaviour 2 — an adaptive, recognised algorithm (BCrypt identifier).
        assertThat(hashA)
                .as("password hash must use BCrypt ($2 identifier)")
                .startsWith("$2");

        // SAFE behaviour 3 — salted: two accounts with the SAME password get DIFFERENT hashes.
        // At hw3-vulnerable they are identical (unsalted), which enables rainbow-table attacks.
        assertThat(hashA)
                .as("equal passwords must not produce equal hashes (per-password salt)")
                .isNotEqualTo(hashB);
    }

    // ------------------------------------------------- 4. No rate limiting

    @Test
    void repeated_failed_logins_are_rate_limited() {
        String victimEmail = uniqueEmail();
        register(victimEmail, "victim-real-password-1");

        String wrongCreds = "{\"email\":\"" + victimEmail + "\",\"password\":\"wrong-guess\"}";

        boolean throttled = false;
        HttpStatus lastStatus = null;
        for (int attempt = 0; attempt < 20; attempt++) {
            ResponseEntity<String> resp = rest.postForEntity(
                    url("/api/auth/login"), jsonEntity(wrongCreds), String.class);
            lastStatus = HttpStatus.valueOf(resp.getStatusCode().value());
            if (resp.getStatusCode().value() == 429) {
                throttled = true;
                break;
            }
        }

        // SAFE behaviour — brute force must be stopped. At hw3-vulnerable every attempt is 401
        // and this is never true, so the test FAILS there.
        assertThat(throttled)
                .as("repeated failed logins for one account must be rate limited (429); last status was %s", lastStatus)
                .isTrue();

        // A different account is unaffected: legitimate users can still log in (per-account scope).
        String freshEmail = uniqueEmail();
        register(freshEmail, "fresh-password-1");
        String token = login(freshEmail, "fresh-password-1");
        assertThat(token).isNotBlank();
    }
}
