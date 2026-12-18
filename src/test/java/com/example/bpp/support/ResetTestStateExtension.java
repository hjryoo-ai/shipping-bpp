package com.example.bpp.support;

import com.example.bpp.platform.BppProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/**
 * Before each test: empty business tables, reset the clock, empty the file-mode inbox folders of the
 * test profile. Registered by {@link IntegrationTest}.
 */
public final class ResetTestStateExtension implements BeforeEachCallback {

    @Override
    public void beforeEach(ExtensionContext context) {
        ApplicationContext applicationContext = SpringExtension.getApplicationContext(context);
        applicationContext.getBean(DatabaseCleaner.class).truncateBusinessTables();
        applicationContext.getBean(TestClock.class).reset();
        applicationContext.getBean(RecordingSpanProcessor.class).clear();
        emptyInboxes(applicationContext.getBean(BppProperties.class));
    }

    private static void emptyInboxes(BppProperties properties) {
        BppProperties.Sources sources = properties.integration().sources();
        Stream.of(sources.ops(), sources.cargo(), sources.finance(), sources.crm(), sources.market())
                .map(BppProperties.Source::inboxDir)
                .filter(Objects::nonNull)
                .forEach(ResetTestStateExtension::deleteRecursively);
    }

    static void deleteRecursively(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            List<Path> all = paths.sorted(Comparator.reverseOrder()).toList();
            for (Path path : all) {
                Files.delete(path);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot empty " + root, e);
        }
    }
}
