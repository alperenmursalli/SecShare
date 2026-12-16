# HW4 exploit test — leaked JWT signing key

**Test:** [`Hw4SecretLeakTest.java`](./Hw4SecretLeakTest.java) (plain JUnit 5; no Docker needed).

This directory is registered as an extra Maven test-source root via `build-helper-maven-plugin`
(see `pom.xml`), so the test compiles and runs with the normal test phase and in CI
(`.github/workflows/security.yml`, `security-tests` job).

## Run

```bash
./mvnw test -Dtest=Hw4SecretLeakTest
```

## What it proves

- `jwt_signing_key_is_not_hardcoded_in_source` — the default of `app.jwt.secret` in the shipped
  `application.properties` must be **empty**; a committed literal is a leaked signing key.
- `leaked_key_cannot_forge_a_valid_admin_token` — the exploit. If a key is committed, the test
  reconstructs the server's signer from it, forges a token with `roles=[ADMIN]`, and shows the very
  same `JwtService` the app uses accepts it → full account takeover from repo read access. At
  `hw4-fixed` there is no committed key, so nothing can be forged.
- `no_other_known_weak_key_is_shipped` — guards against swapping the literal for a guessable
  placeholder (`changeme`, `secret`, ...).

Pattern (A6): the tests assert safe behaviour, so they **FAIL at `hw4-vulnerable`** (key committed,
ADMIN token forged) and **PASS at `hw4-fixed`** (key removed, rotated, supplied only via the
`JWT_SECRET` env var).

## Pipeline

The leaked key is also caught by the `secret-scan` job (**gitleaks**, `.gitleaks.toml`): `leaks
found: 1` at `hw4-vulnerable`, `no leaks found` at `hw4-fixed`. Defense-in-depth jobs **sast**
(Semgrep `p/java`,`p/secrets`) and **dependency-audit** (Trivy) run as reporting steps.
