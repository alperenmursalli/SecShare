# HW3 — Broken access control and authentication

This homework introduces, exploits and fixes **four** flaws, covering both required areas and
all three required fix techniques (server-side authorization on every request, BCrypt for
passwords, and login rate limiting):

| # | Class | Feature | CWE |
|---|-------|---------|-----|
| 1 | Broken access control — IDOR | Download-audit log `GET /api/files/{id}/downloads` | CWE-639 / CWE-284 |
| 2 | Broken access control — missing function-level role check | Admin "list all files" `GET /api/files/all` | CWE-862 |
| 3 | Broken authentication — weak password storage | Credential hashing for every account | CWE-916 / CWE-759 |
| 4 | Broken authentication — no rate limiting | `POST /api/auth/login` | CWE-307 |

## 1. Vulnerable feature

All four live in genuine, user-facing features. Line numbers are at tag `hw3-vulnerable`.

1. **IDOR — download-audit log.** Owners can see who downloaded each of their files
   (`GET /api/files/{id}/downloads`, backing the dashboard's "Downloads" view).
   `DownloadAuditService.listForFile` (`src/main/java/org/example/secshare/file/DownloadAuditService.java:70-71`)
   queries the audit rows straight from the file id with **no ownership check** — the
   `getOwnedFileOrThrow` guard that the secure version had is gone.
2. **Missing role check — list all files.** The admin-only inventory endpoint
   `GET /api/files/all` (`FileController.listAllFiles`,
   `src/main/java/org/example/secshare/file/FileController.java:72-74`) has **no**
   `@PreAuthorize`, and `SecurityConfig` (`.../auth/SecurityConfig.java:41`) no longer carries the
   `requestMatchers("/api/files/all").hasRole("ADMIN")` rule — it falls through to
   `anyRequest().authenticated()`, so any logged-in USER reaches it.
3. **Weak password storage.** `SecurityConfig.passwordEncoder`
   (`.../auth/SecurityConfig.java:50-51`) returns a `Sha256PasswordEncoder` that stores the
   password as a bare, **unsalted** hex SHA-256 digest
   (`.../auth/Sha256PasswordEncoder.java`).
4. **No rate limiting.** `AuthService.login` (`.../auth/AuthService.java:133-139`) checks the
   password and returns `401` on mismatch with **no throttling** — an attacker may try passwords
   as fast as the server answers.

## 2. Attacker

The **malicious insider** from our threat model: an ordinary registered SecShare user (or a
recipient a file was shared with). They have a valid account/token but are only entitled to their
own files and the files explicitly shared with them. Their goals here are to (a) learn who else a
file was shared with and from where they downloaded it (IDOR, #1), (b) enumerate every file in the
system without being an admin (#2), and — for an attacker who later obtains a copy of the `users`
table (e.g. via the HW1 SQL-injection class, or a stolen backup) — (c) recover plaintext passwords
cheaply because of weak hashing (#3) or (d) brute-force a specific account's password online
because nothing stops repeated guesses (#4).

## 3. Exploit

One automated test class drives all four attacks end-to-end over HTTP against a real Postgres
(Testcontainers): `tests/security/Hw3AccessControlAuthE2ETest.java`.

Run:

```bash
./mvnw test -Dtest=Hw3AccessControlAuthE2ETest
```

1. **IDOR** (`download_audit_log_is_readable_only_by_the_file_owner`): an owner uploads a file and
   shares it (USER grant) with a recipient; the recipient downloads it, writing an audit row that
   contains the recipient's email and IP. A third, unrelated user then calls
   `GET /api/files/{id}/downloads` with the same file id.
   - Expected (safe): `403 Forbidden`.
   - Actual at `hw3-vulnerable`: `200 OK` with the recipient's email in the body — the attacker
     reads another owner's private audit log.
2. **Missing role check** (`list_all_files_requires_the_admin_role`): a normal USER calls
   `GET /api/files/all`.
   - Expected (safe): `403 Forbidden`.
   - Actual at `hw3-vulnerable`: `200 OK` with every file in the system.
3. **Weak hashing** (`passwords_are_stored_as_salted_strong_hashes`): two accounts register with
   the *same* password; the test reads the stored hashes via `UserRepository`.
   - Expected (safe): a BCrypt hash (`$2…`), different for the two accounts, not equal to
     `SHA-256(password)`.
   - Actual at `hw3-vulnerable`: both hashes equal each other and equal the unsalted
     `SHA-256(password)` hex — trivially reversible with a rainbow table.
4. **No rate limiting** (`repeated_failed_logins_are_rate_limited`): the test sends up to 20 wrong
   passwords for one account.
   - Expected (safe): the endpoint starts answering `429 Too Many Requests`.
   - Actual at `hw3-vulnerable`: every attempt returns `401` — unlimited guessing.

## 4. Impact

- **#1 IDOR — High.** Leaks the recipient list, email addresses, IP addresses, timestamps and
  burn state of any file's downloads to any logged-in user. That is PII plus a map of who received
  what, usable for targeted phishing. It is read-only but system-wide.
- **#2 Missing role check — High.** Confidentiality break of the whole tenant: a normal user
  enumerates every file (names, sizes, owners' upload times) in the system.
- **#3 Weak hashing — Critical (given a hash leak).** Unsalted SHA-256 is GPU-crackable at
  billions/sec and fully precomputable; identical passwords share a hash, so one cracked hash
  breaks every account that reused the password. Turns any future `users` read into mass account
  takeover.
- **#4 No rate limiting — High.** Enables online brute force and credential stuffing against any
  known email; with common-password lists a weak account falls in minutes.

## 5. Fix

See the diff between `hw3-vulnerable` and `hw3-fixed`. Each fix addresses the root cause, and we
added defense-in-depth layers.

1. **Server-side authorization on the audit log (IDOR).**
   `DownloadAuditService.listForFile` now calls `fileService.getOwnedFileOrThrow(fileId, principal)`
   before returning any row (`.../file/DownloadAuditService.java:71`). The check is enforced on the
   **server for every request** from the identity in the JWT — it cannot be bypassed from the
   client. Root cause (missing object-level authorization) removed.
2. **Function-level role check restored, in two layers (defense in depth).**
   - Method-level: `@PreAuthorize("hasRole('ADMIN')")` on `FileController.listAllFiles`
     (`.../file/FileController.java:74`), enforced by `@EnableMethodSecurity`.
   - URL-level: `requestMatchers("/api/files/all").hasRole("ADMIN")` in `SecurityConfig`
     (`.../auth/SecurityConfig.java:41`).
   Either layer alone blocks a non-admin; both must be removed to reopen the hole. The test proves
   an ADMIN still succeeds, so this is a real role check, not a blanket deny.
3. **Strong, salted password hashing (BCrypt).** `SecurityConfig.passwordEncoder` returns
   `new BCryptPasswordEncoder(12)` (`.../auth/SecurityConfig.java:53`) and the weak
   `Sha256PasswordEncoder` class was deleted. BCrypt is adaptive (work factor 12) and salts every
   hash, so equal passwords get different hashes and offline cracking is orders of magnitude harder.
   The 8–72 char policy in `RegisterRequest` stays in place as a supporting control.
4. **Login rate limiting.** New `LoginRateLimiter` (`.../auth/LoginRateLimiter.java`) counts
   consecutive failed attempts per `(account, client-IP)` pair and, after 5 failures, locks that
   pair out for 15 minutes with `429`. `AuthService.login` calls `checkAllowed` **before** verifying
   the password (so a correct guess during lockout is still refused), `recordFailure` on a bad
   attempt, and `recordSuccess` to clear the counter on success
   (`.../auth/AuthService.java:143,148,152`). Scoping by account avoids locking unrelated users
   out; scoping by IP stops an attacker washing the counter by cycling accounts.

Defense-in-depth summary: object-level authz (#1), method-level **and** URL-level role checks (#2),
adaptive salted hashing plus length policy (#3), per-account/per-IP throttle that runs before
credential verification (#4).

## 6. Verification

Test: `tests/security/Hw3AccessControlAuthE2ETest.java` (JUnit 5, full HTTP stack on a
Testcontainers Postgres). It is compiled and run by the normal `mvn test` phase via
`build-helper-maven-plugin` (see `pom.xml`) and executed in CI
(`.github/workflows/security.yml`).

We used the recommended **safe-behaviour** pattern (A6), consistent with HW1/HW2: every assertion
checks the *secure* outcome, so the same four tests **fail at `hw3-vulnerable`** (the four
assertions above do not hold) and **pass at `hw3-fixed`**. Each test also asserts the real feature
still works for the legitimate actor — the owner reads their own audit log, a normal user lists
their own files, an ADMIN lists all files, and an unrelated account still logs in — so the fixes
are not blanket denials.

CI is green for the fixed commit (the security workflow runs all three homeworks' tests):
https://github.com/alperenmursalli/SecShare/actions/workflows/security.yml

## 7. Residual risk

- The rate limiter is **in-memory per instance**: behind multiple replicas an attacker could
  spread guesses across instances, and the counter resets on restart. Next step: back it with a
  shared store (Redis) and add an account-wide cap independent of IP, plus CAPTCHA/step-up after
  repeated lockouts. It also trusts `X-Forwarded-For`, which is only safe behind our own proxy.
- BCrypt is strong but truncates input at 72 bytes; the 72-char limit documents that. Argon2id is a
  reasonable future upgrade for memory-hardness.
- Authorization is enforced per endpoint in the service layer. We audited the other `/{id}` routes
  (download, delete, share create/list/revoke, audience members) and they already call
  `getOwnedFileOrThrow` / `getAccessibleFileOrThrow`; a centralized policy check (or a method-level
  `@PostAuthorize` on returned resources) would make a future missing check harder to introduce.
- The admin role is coarse (`ADMIN,USER` string column). A richer permission model would be better
  if the admin surface grows.

## 8. Contribution

- Alperen Mursallı (05220000313): built the IDOR and missing-role-check exploits, restored the
  server-side authorization (audit-log ownership check + method/URL role checks), and wrote the
  report.
- Özgür Say (05220001004): implemented the authentication fixes — migrated hashing to BCrypt and
  built the `LoginRateLimiter` and its integration into `AuthService.login` — wrote the weak-hashing
  and rate-limit exploit tests, and updated the CI workflow.

Both of us can explain every line of the vulnerable and fixed code.
