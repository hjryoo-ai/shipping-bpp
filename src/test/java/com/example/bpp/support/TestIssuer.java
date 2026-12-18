package com.example.bpp.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * A token issuer for the default (production) profile, served by {@link FakeExternalSystems} under
 * {@code /issuer}: the OpenID discovery document and a JWKS with one RSA key made per test run. The
 * application finds both through {@code spring.security.oauth2.resourceserver.jwt.issuer-uri}, exactly
 * as it would with a real issuer. Uses Nimbus and Spring Security's encoder, already on the classpath.
 */
public final class TestIssuer {

    private static final RSAKey KEY = generate("bpp-test-issuer");
    private static final RSAKey OTHER_KEY = generate("bpp-test-issuer");

    private TestIssuer() {}

    /** {@code http://127.0.0.1:<port>/issuer}: the {@code issuer-uri} and the {@code iss} of valid tokens. */
    public static String issuer() {
        return FakeExternalSystems.baseUrl() + FakeExternalSystems.ISSUER;
    }

    /** A token of this issuer for {@code subject} with {@code scopes}, valid for ten minutes from now. */
    public static String token(String subject, String... scopes) {
        return mint(KEY, issuer(), subject, List.of(scopes), Clock.systemUTC().instant(), Duration.ofMinutes(10));
    }

    /** Like {@link #token} but signed with another RSA key under the same key id. */
    public static String tokenSignedWithAnotherKey(String subject, String... scopes) {
        return mint(OTHER_KEY, issuer(), subject, List.of(scopes), Clock.systemUTC().instant(), Duration.ofMinutes(10));
    }

    /** Like {@link #token} but with another {@code iss}. */
    public static String tokenOfAnotherIssuer(String subject, String... scopes) {
        return mint(KEY, FakeExternalSystems.baseUrl() + "/another-issuer", subject, List.of(scopes),
                Clock.systemUTC().instant(), Duration.ofMinutes(10));
    }

    /** Like {@link #token} but expired an hour ago, well past any allowed clock skew. */
    public static String expiredToken(String subject, String... scopes) {
        return mint(KEY, issuer(), subject, List.of(scopes), Clock.systemUTC().instant().minus(Duration.ofHours(2)),
                Duration.ofHours(1));
    }

    /** The discovery document or the JWKS for a path under {@code /issuer}. */
    static Optional<String> answer(String path) {
        return switch (path) {
            case "/.well-known/openid-configuration" -> Optional.of("""
                    {"issuer": "%1$s", "jwks_uri": "%1$s/jwks", "subject_types_supported": ["public"],
                     "response_types_supported": ["code"], "id_token_signing_alg_values_supported": ["RS256"]}"""
                    .formatted(issuer()));
            case "/jwks" -> Optional.of(new JWKSet(KEY.toPublicJWK()).toString());
            default -> Optional.empty();
        };
    }

    private static String mint(RSAKey key, String issuer, String subject, List<String> scopes, Instant issuedAt,
            Duration ttl) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(subject)
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plus(ttl))
                .claim("scope", String.join(" ", scopes))
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(key.getKeyID()).build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)))
                .encode(JwtEncoderParameters.from(header, claims))
                .getTokenValue();
    }

    private static RSAKey generate(String keyId) {
        try {
            return new RSAKeyGenerator(2048).keyID(keyId).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException("Cannot generate an RSA key", e);
        }
    }
}
