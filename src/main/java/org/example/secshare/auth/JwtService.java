package org.example.secshare.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.UUID;

@Service
public class JwtService {

    private final SecretKey key;
    private final long expirationMinutes;

    public JwtService(
            @Value("${app.jwt.secret:}") String secretBase64,
            @Value("${app.jwt.expiration-minutes}") long expirationMinutes
    ) {
        if (secretBase64 == null || secretBase64.isBlank()) {
            throw new IllegalStateException(
                    "JWT_SECRET is not set. Provide a base64-encoded secret of at least 32 bytes "
                            + "(e.g. `openssl rand -base64 32`); there is intentionally no default.");
        }

        byte[] secretBytes;
        try {
            secretBytes = Decoders.BASE64.decode(secretBase64);
        } catch (RuntimeException e) {
            throw new IllegalStateException("JWT_SECRET must be valid base64.", e);
        }

        if (secretBytes.length < 32) {
            throw new IllegalStateException("JWT secret must be at least 32 bytes (base64-decoded).");
        }

        this.key = Keys.hmacShaKeyFor(secretBytes);
        this.expirationMinutes = expirationMinutes;
    }

    public String generateToken(UUID userId, String email, List<String> roles) {
        Instant now = Instant.now();
        Instant exp = now.plus(expirationMinutes, ChronoUnit.MINUTES);

        return Jwts.builder()
                .subject(userId.toString())
                .claim("email", email)
                .claim("roles", roles)
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    public Jws<Claims> parseAndValidate(String token) throws JwtException {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token);
    }

}