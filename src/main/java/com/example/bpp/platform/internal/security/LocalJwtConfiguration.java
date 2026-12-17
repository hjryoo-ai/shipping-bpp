package com.example.bpp.platform.internal.security;

import java.nio.charset.StandardCharsets;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * {@code local} profile: tokens signed with HS256 and the key in the environment variable
 * {@code BPP_LOCAL_JWT_SECRET} (at least 32 bytes). The token tool lives in {@code src/test} only.
 */
@Configuration(proxyBeanMethods = false)
@Profile("local")
class LocalJwtConfiguration {

    static final int MIN_SECRET_BYTES = 32;

    @Bean
    JwtDecoder localJwtDecoder(@Value("${BPP_LOCAL_JWT_SECRET}") String secret) {
        return decoder(secret);
    }

    static JwtDecoder decoder(String secret) {
        byte[] key = secret.getBytes(StandardCharsets.UTF_8);
        if (key.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "BPP_LOCAL_JWT_SECRET must be at least " + MIN_SECRET_BYTES + " bytes for HS256");
        }
        return NimbusJwtDecoder.withSecretKey(new SecretKeySpec(key, "HmacSHA256"))
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }
}
