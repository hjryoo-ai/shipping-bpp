package com.example.bpp.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.bpp.support.TestJwts;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

/** The local-profile decoder accepts tokens from the src/test token tool and nothing else. */
class LocalJwtConfigurationTests {

    private static final String SECRET = "local-development-secret-0123456789";

    @Test
    void acceptsATokenSignedWithTheSameSecret() {
        JwtDecoder decoder = LocalJwtConfiguration.decoder(SECRET);
        String token = TestJwts.mint(TestJwts.hmacKey(SECRET.getBytes(StandardCharsets.UTF_8)), "alice",
                List.of("bpp.read", "bpp.plan.write"), Clock.systemUTC().instant(), Duration.ofMinutes(5));

        Jwt jwt = decoder.decode(token);

        assertThat(jwt.getSubject()).isEqualTo("alice");
        assertThat(jwt.getClaimAsString("scope")).isEqualTo("bpp.read bpp.plan.write");
    }

    @Test
    void theActorIsTheSubjectAndScopesBecomeAuthorities() {
        String token = TestJwts.mint(TestJwts.hmacKey(SECRET.getBytes(StandardCharsets.UTF_8)), "alice",
                List.of("bpp.read", "bpp.close"), Clock.systemUTC().instant(), Duration.ofMinutes(5));

        // The resource server uses the default converter; controllers pass Authentication#getName() as actor.
        Authentication authentication = new JwtAuthenticationConverter().convert(LocalJwtConfiguration.decoder(SECRET).decode(token));

        assertThat(authentication.getName()).isEqualTo("alice");
        // Spring Security 7 also adds the factor authority FACTOR_BEARER; only SCOPE_ authorities matter here.
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .filteredOn(authority -> authority.startsWith("SCOPE_"))
                .containsExactlyInAnyOrder("SCOPE_bpp.read", "SCOPE_bpp.close");
    }

    @Test
    void rejectsATokenSignedWithAnotherSecret() {
        JwtDecoder decoder = LocalJwtConfiguration.decoder(SECRET);
        String token = TestJwts.mint(TestJwts.hmacKey("another-secret-of-sufficient-length-xx".getBytes(StandardCharsets.UTF_8)),
                "alice", List.of("bpp.read"), Clock.systemUTC().instant(), Duration.ofMinutes(5));

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void rejectsAnExpiredToken() {
        JwtDecoder decoder = LocalJwtConfiguration.decoder(SECRET);
        String token = TestJwts.mint(TestJwts.hmacKey(SECRET.getBytes(StandardCharsets.UTF_8)), "alice",
                List.of("bpp.read"), Clock.systemUTC().instant().minus(Duration.ofHours(2)), Duration.ofMinutes(5));

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void refusesASecretShorterThan32Bytes() {
        assertThatThrownBy(() -> LocalJwtConfiguration.decoder("too-short"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("BPP_LOCAL_JWT_SECRET");
    }
}
