# HW2 exploit test — stored XSS

**Test:** [`Hw2StoredXssE2ETest.java`](./Hw2StoredXssE2ETest.java) (JUnit 5 + Testcontainers Postgres, full HTTP stack).

This directory is registered as an extra Maven test-source root via `build-helper-maven-plugin`
(see `pom.xml`), so the test compiles and runs with the normal test phase and in CI
(`.github/workflows/security.yml`).

## Run

```bash
./mvnw test -Dtest=Hw2StoredXssE2ETest
```

## What it proves

- `benign_share_page_still_shows_the_real_filename` — the server-rendered share page
  (`GET /s/<token>`) is a real, working feature.
- `stored_xss_in_filename_is_encoded_and_page_sends_csp` — uploads a file whose **name** is an
  `<img onerror>` payload, shares it, opens the public page and asserts the **safe** behaviour: the
  executable tag must not appear raw in the HTML, and the response must carry a strict CSP.
- `jwt_is_issued_in_an_httponly_samesite_cookie` — asserts the session token is set in an
  `HttpOnly`/`SameSite` cookie so injected script cannot read it.

Pattern (A6): the tests assert safe behaviour, so they **FAIL at `hw2-vulnerable`** (the file name
is reflected unescaped, there is no CSP, and the JWT lives in `localStorage`) and **PASS at
`hw2-fixed`** (context-aware output encoding + CSP + HttpOnly/SameSite cookie).
