package com.example.bpp.platform;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.validation.annotation.Validated;

/**
 * All {@code bpp.*} settings ({@code docs/01-architecture.md} section 9, and the per-source
 * {@code cron} of {@code docs/05-integration-batch.md} section 4). Validated at startup: a bad value
 * stops the application. Inject this record where a setting is needed.
 *
 * <p>A {@code base-url} with credentials ({@code user:password@host}) is refused: secrets come from
 * environment variables only, and a URL ends up in exception messages and logs. The check is on a
 * boolean method, so the validation error shows {@code false}, never the URL.
 */
@ConfigurationProperties(prefix = "bpp")
@Validated
public record BppProperties(
        @Valid @NotNull @DefaultValue Plan plan,
        @Valid @NotNull @DefaultValue Integration integration,
        @Valid @NotNull @DefaultValue Deployment deployment) {

    /** @param maxLinesPerRequest the largest bulk line update ({@code bpp.plan.max-lines-per-request}) */
    public record Plan(@Min(1) @DefaultValue("5000") int maxLinesPerRequest) {}

    /** @param chunkSize records per load chunk ({@code bpp.integration.chunk-size}) */
    public record Integration(
            @Min(1) @DefaultValue("500") int chunkSize,
            @Valid @NotNull @DefaultValue Sources sources) {}

    /** One entry per source system ({@code bpp.integration.sources.<source>}). */
    public record Sources(
            @Valid @NotNull @DefaultValue Source ops,
            @Valid @NotNull @DefaultValue Source cargo,
            @Valid @NotNull @DefaultValue Source finance,
            @Valid @NotNull @DefaultValue Source crm,
            @Valid @NotNull @DefaultValue Source market) {}

    /**
     * @param mode {@code file}, {@code http} or {@code disabled} (default)
     * @param inboxDir required in file mode
     * @param baseUrl required in http mode
     * @param cron Spring cron expression for scheduled loads; none means no schedule
     */
    public record Source(@NotNull @DefaultValue("disabled") SourceMode mode, Path inboxDir, URI baseUrl, String cron) {

        @AssertTrue(message = "inbox-dir is required when mode is file")
        public boolean isInboxDirPresentForFileMode() {
            return mode != SourceMode.FILE || inboxDir != null;
        }

        @AssertTrue(message = "base-url is required when mode is http")
        public boolean isBaseUrlPresentForHttpMode() {
            return mode != SourceMode.HTTP || baseUrl != null;
        }

        @AssertTrue(message = BASE_URL_WITHOUT_CREDENTIALS)
        public boolean isBaseUrlWithoutCredentials() {
            return hasNoCredentials(baseUrl);
        }

        @AssertTrue(message = "cron must be a valid Spring cron expression")
        public boolean isCronValid() {
            return cron == null || CronExpression.isValidExpression(cron);
        }
    }

    public enum SourceMode {
        FILE,
        HTTP,
        DISABLED
    }

    /**
     * {@code true} when {@code url} is absent or has no user information. The raw authority is checked as
     * well, because {@link URI} leaves the user information unparsed when the host is not a valid
     * server name.
     */
    static boolean hasNoCredentials(URI url) {
        if (url == null) {
            return true;
        }
        String authority = url.getRawAuthority();
        return url.getRawUserInfo() == null && (authority == null || authority.indexOf('@') < 0);
    }

    static final String BASE_URL_WITHOUT_CREDENTIALS =
            "base-url must not contain credentials (user:password@); pass secrets as environment variables";

    public record Deployment(@Valid @NotNull @DefaultValue Optimizer optimizer) {}

    /**
     * @param mode {@code greedy} (default) or {@code http}
     * @param baseUrl required in http mode
     */
    public record Optimizer(@NotNull @DefaultValue("greedy") OptimizerMode mode, URI baseUrl) {

        @AssertTrue(message = "base-url is required when mode is http")
        public boolean isBaseUrlPresentForHttpMode() {
            return mode != OptimizerMode.HTTP || baseUrl != null;
        }

        @AssertTrue(message = BASE_URL_WITHOUT_CREDENTIALS)
        public boolean isBaseUrlWithoutCredentials() {
            return hasNoCredentials(baseUrl);
        }
    }

    public enum OptimizerMode {
        GREEDY,
        HTTP
    }
}
