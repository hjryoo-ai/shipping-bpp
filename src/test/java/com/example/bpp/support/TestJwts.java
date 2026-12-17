package com.example.bpp.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;

/**
 * JWTs for tests.
 *
 * <p>Usually use {@link #scopes(String...)}: it puts an already-authenticated JWT on a MockMvc
 * request without signing anything. {@link #bearer(String, String...)} makes a real HS256 token
 * with a key generated per test run; only the test profile's decoder accepts it.
 */
public final class TestJwts {

    public static final String DEFAULT_SUBJECT = "test-user";

    private static final SecretKey KEY = randomKey();

    private TestJwts() {}

    /** A JWT with subject {@value #DEFAULT_SUBJECT} and the given scopes; no scopes gives no authority. */
    public static JwtRequestPostProcessor scopes(String... scopes) {
        return user(DEFAULT_SUBJECT, scopes);
    }

    /** A JWT with the given subject ({@code sub}, used as actor) and scopes. */
    public static JwtRequestPostProcessor user(String subject, String... scopes) {
        return jwt().jwt(token -> token.subject(subject).claim("scope", String.join(" ", scopes)));
    }

    /** {@code Bearer <token>} signed for the test profile's decoder, valid for ten minutes. */
    public static String bearer(String subject, String... scopes) {
        return "Bearer " + mint(KEY, subject, List.of(scopes), Clock.systemUTC().instant(), Duration.ofMinutes(10));
    }

    static JwtDecoder decoder() {
        return NimbusJwtDecoder.withSecretKey(KEY).macAlgorithm(MacAlgorithm.HS256).build();
    }

    /** An HS256 token with {@code sub}, {@code scope} (space separated), {@code iat} and {@code exp}. */
    public static String mint(SecretKey key, String subject, Collection<String> scopes, Instant issuedAt, Duration ttl) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(subject)
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plus(ttl))
                .claim("scope", String.join(" ", scopes))
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return NimbusJwtEncoder.withSecretKey(key).algorithm(MacAlgorithm.HS256).build()
                .encode(JwtEncoderParameters.from(header, claims))
                .getTokenValue();
    }

    public static SecretKey hmacKey(byte[] secret) {
        return new SecretKeySpec(secret, "HmacSHA256");
    }

    private static SecretKey randomKey() {
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        return hmacKey(secret);
    }
}
