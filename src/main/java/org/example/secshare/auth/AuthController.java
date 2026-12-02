package org.example.secshare.auth;

import org.example.secshare.auth.dto.RegisterRequest;
import org.example.secshare.auth.dto.LoginRequest;
import org.example.secshare.auth.dto.AuthResponse;
import org.example.secshare.auth.dto.MeResponse;
import org.example.secshare.auth.security.UserPrincipal;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    /** Name of the cookie that carries the JWT for browser sessions. */
    public static final String AUTH_COOKIE = "access_token";

    private final AuthService authService;
    private final long cookieMaxAgeMinutes;
    private final boolean cookieSecure;

    public AuthController(AuthService authService,
                          @Value("${app.jwt.expiration-minutes:60}") long cookieMaxAgeMinutes,
                          @Value("${app.security.cookie-secure:false}") boolean cookieSecure) {
        this.authService = authService;
        this.cookieMaxAgeMinutes = cookieMaxAgeMinutes;
        this.cookieSecure = cookieSecure;
    }

    @PostMapping("/register")
    public ResponseEntity<Void> register(@Valid @RequestBody RegisterRequest request) {
        authService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    /**
     * Logs in and returns the JWT two ways: in the response body (for API clients / the usage
     * guide) and in an {@code HttpOnly}, {@code SameSite=Strict} cookie that the browser SPA uses.
     * Because the cookie is {@code HttpOnly} it is unreadable from JavaScript, so a successful XSS
     * can no longer exfiltrate the session token. {@code SameSite=Strict} also blocks the cookie
     * from riding along on cross-site requests (CSRF hardening).
     */
    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        AuthResponse auth = authService.login(request);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, authCookie(auth.accessToken(), cookieMaxAgeMinutes).toString())
                .body(auth);
    }

    /** Clears the auth cookie. Safe to call unauthenticated; it only expires the cookie. */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout() {
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, authCookie("", 0).toString())
                .build();
    }

    private ResponseCookie authCookie(String value, long maxAgeMinutes) {
        return ResponseCookie.from(AUTH_COOKIE, value)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path("/")
                .maxAge(Duration.ofMinutes(maxAgeMinutes))
                .build();
    }

    /** Clicked from the verification email; marks the account's email as verified. */
    @GetMapping("/verify")
    public ResponseEntity<String> verify(@RequestParam("token") String token) {
        authService.verifyEmail(token);
        return ResponseEntity.ok("Your email has been verified. You can now receive files shared with you.");
    }

    /** Re-sends the verification link to the signed-in (but still unverified) user. */
    @PostMapping("/resend-verification")
    public ResponseEntity<Void> resendVerification(@AuthenticationPrincipal UserPrincipal user) {
        authService.resendVerification(user);
        return ResponseEntity.accepted().build();
    }

    @GetMapping("/me")
    public MeResponse me(@AuthenticationPrincipal UserPrincipal user) {
        return authService.me(user);
    }
}