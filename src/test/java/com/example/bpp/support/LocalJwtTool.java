package com.example.bpp.support;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/**
 * Prints a JWT for the {@code local} profile, signed with {@code BPP_LOCAL_JWT_SECRET}.
 *
 * <pre>
 * export BPP_LOCAL_JWT_SECRET=...   # at least 32 bytes
 * ./gradlew -q localJwt --args='alice bpp.read bpp.plan.write'
 * curl -H "Authorization: Bearer $(...)" http://localhost:8080/api/v1/accounts
 * </pre>
 *
 * Lives in {@code src/test} on purpose: it must never ship with the application.
 */
public final class LocalJwtTool {

    static final Duration VALIDITY = Duration.ofHours(8);

    private LocalJwtTool() {}

    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("Usage: localJwt <subject> [scope...]");
            System.exit(2);
        }
        String secret = System.getenv("BPP_LOCAL_JWT_SECRET");
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            System.err.println("Set BPP_LOCAL_JWT_SECRET to at least 32 bytes");
            System.exit(2);
        }
        System.out.println(token(secret, args[0], Arrays.asList(args).subList(1, args.length)));
    }

    static String token(String secret, String subject, List<String> scopes) {
        return TestJwts.mint(TestJwts.hmacKey(secret.getBytes(StandardCharsets.UTF_8)), subject, scopes,
                Clock.systemUTC().instant(), VALIDITY);
    }
}
