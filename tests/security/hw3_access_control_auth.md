# HW3 exploit test — broken access control and authentication

**Test:** [`Hw3AccessControlAuthE2ETest.java`](./Hw3AccessControlAuthE2ETest.java) (JUnit 5 +
Testcontainers Postgres, full HTTP stack).

This directory is registered as an extra Maven test-source root via `build-helper-maven-plugin`
(see `pom.xml`), so the test compiles and runs with the normal test phase and in CI
(`.github/workflows/security.yml`).

## Run

```bash
./mvnw test -Dtest=Hw3AccessControlAuthE2ETest
```

## What it proves

- `download_audit_log_is_readable_only_by_the_file_owner` — **IDOR.** A non-owner calling
  `GET /api/files/{id}/downloads` must get `403`; at `hw3-vulnerable` it gets `200` and another
  owner's recipient emails/IPs. Also asserts the owner can still read their own log.
- `list_all_files_requires_the_admin_role` — **missing role check.** A normal USER calling
  `GET /api/files/all` must get `403`; at `hw3-vulnerable` it gets `200` + every file. Also asserts
  a real ADMIN still succeeds and a normal user can still list their own files.
- `passwords_are_stored_as_salted_strong_hashes` — **weak hashing.** The stored hash must be a
  salted BCrypt hash, not the unsalted `SHA-256(password)`; two accounts with the same password
  must get different hashes.
- `repeated_failed_logins_are_rate_limited` — **no rate limiting.** Repeated wrong passwords for
  one account must start returning `429`; at `hw3-vulnerable` every attempt is `401`. Also asserts
  an unrelated account can still log in.

Pattern (A6): the tests assert safe behaviour, so they **FAIL at `hw3-vulnerable`** and **PASS at
`hw3-fixed`** (server-side authorization + method/URL role checks + BCrypt + login rate limiting).
