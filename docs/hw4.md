# HW4 — Secure pipeline and secrets (leaked JWT signing key)

## 1. Vulnerable feature
Authentication. Every signed-in action in SecShare is authorised by a JWT that the server signs
and verifies with a single HMAC key, read from `app.jwt.secret`.

At tag `hw4-vulnerable` that key is **hard-coded as the default of the property**:

- `src/main/resources/application.properties:6`
  ```properties
  app.jwt.secret=${JWT_SECRET:8Rh4LEDMbNTx3RzyLUYohfTSyaS+CMkp+e+WnAGgXes=}
  ```
- Consumed by `src/main/java/org/example/secshare/auth/JwtService.java` (constructor `@Value("${app.jwt.secret:}")`),
  which uses it both to **sign** issued tokens and to **verify** incoming ones.

Because the default is committed to source control, the signing key is known to anyone who can read
the repository — it is a leaked secret, not a configuration value.

## 2. Attacker
From our threat model, the attacker is an outsider who obtains **read access to the repository** but
has no valid account on the running service: e.g. a former collaborator on this private repo, anyone
the repo is later cloned/forked to, or a laptop/backup leak. Their goal is to read other users'
shared files and to act as an administrator without stealing anyone's password — the signing key is
enough.

## 3. Exploit
The signing key is public knowledge (it is in `application.properties`), so the attacker can forge a
token **offline** and the server will accept it as genuine.

Steps (automated in `tests/security/Hw4SecretLeakTest.java`):
1. Read the committed default of `app.jwt.secret` from the repo.
2. Build a signer from that exact key and mint a token for an arbitrary identity with
   `roles=[ADMIN]`.
3. Verify the forged token with the **same** `JwtService` the server uses — it validates.

Run the exploit test:
```bash
./mvnw -B test -Dtest=Hw4SecretLeakTest
```
Expected (at `hw4-vulnerable`): FAIL, with
```
LEAKED JWT KEY: the signing key committed in application.properties (8Rh4LEDM…) forged a
token the server would accept, carrying roles=[ADMIN] for attacker@evil.test — full account
takeover from repo read access alone.
```
The CI `secret-scan` job (gitleaks) also goes **red** on this commit: `leaks found: 1`.

## 4. Impact
**Critical.** A forged token lets the attacker authenticate as any user, including an administrator,
with no credentials. That means reading/downloading any user's shared files, acting on admin-only
endpoints, and full account takeover across the whole system. The blast radius is every account at
once, and the key is reusable until it is rotated.

## 5. Fix
See the diff between `hw4-vulnerable` and `hw4-fixed`.

**Root cause** — the signing key must never live in source control. We removed the committed default
so the key comes only from the environment:
- `src/main/resources/application.properties:6` → `app.jwt.secret=${JWT_SECRET:}` (empty default).
  `JwtService` already refuses to start on a blank/short/non-base64 secret, so there is no insecure
  fallback.

**Rotation** — the leaked key `8Rh4LEDM…` is burned (it is in git history forever). We generated a
fresh key with `openssl rand -base64 32` and set it only in the runtime environment / CI secret
store (`JWT_SECRET`), never in the repo. Every token signed with the old key is thereby invalidated.

**Defense-in-depth layers added:**
1. **Secret scanning (gating):** gitleaks runs in CI (`.github/workflows/security.yml` → `secret-scan`)
   with a tuned rule in `.gitleaks.toml`; any committed secret fails the build.
2. **SAST:** Semgrep (`p/java`, `p/secrets`) as a `sast` job (reporting).
3. **Dependency audit:** Trivy filesystem scan of the Maven project as a `dependency-audit` job
   (reporting).
4. **HW1–HW3 + HW4 exploit tests** run in the `security-tests` job.
5. Secrets are supplied via env vars; `.env` is git-ignored and `.env.example` ships only
   placeholders.

## 6. Verification
The test asserts the **safe behaviour**, so the *same* test flips across the two tags:
- `hw4-vulnerable`: `Hw4SecretLeakTest` fails (forged ADMIN token is accepted; key is committed).
- `hw4-fixed`: `Hw4SecretLeakTest` passes (`Tests run: 3, Failures: 0`) — the committed default is
  empty, so there is no key to forge with, and the well-known-key guard passes.

At `hw4-fixed`, gitleaks reports `no leaks found` (exit 0) and the full `security` workflow is green.
CI run (all four jobs green): https://github.com/alperenmursalli/SecShare/actions/runs/49762893273

For contrast, the `hw4-vulnerable` run is **red**: the `secret-scan` job fails with `leaks found: 1`
and `Hw4SecretLeakTest` fails — i.e. the pipeline catches the deliberately leaked key.

## 7. Residual risk
- The old key `8Rh4LEDM…` remains in git history at `hw4-vulnerable`; rotation (not deletion) is the
  real mitigation. With more time we would rewrite history (`git filter-repo`) and force-push, and
  wire a pre-commit gitleaks hook so a secret never reaches a commit.
- SAST and dependency-audit are currently **reporting, not gating**, to avoid false-positive red
  builds; a hardened pipeline would triage and then gate on agreed severities.
- The runtime still trusts whoever holds `JWT_SECRET` (env/CI secret store); a compromise there is
  out of scope here and would be addressed with a managed vault + short-lived keys.

## 8. Contribution
- **Alperen Mursallı (05220000313):** introduced the leaked-key vulnerability, wrote
  `Hw4SecretLeakTest`, built the CI pipeline (gitleaks/Semgrep/Trivy), performed the fix and
  rotation.
- **Özgür Say (05220001004):** threat-model mapping, `.gitleaks.toml` tuning and false-positive
  triage, write-up and verification of the green CI run.
