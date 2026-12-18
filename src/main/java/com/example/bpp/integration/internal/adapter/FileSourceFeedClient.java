package com.example.bpp.integration.internal.adapter;

import com.example.bpp.integration.internal.domain.Feed;
import com.example.bpp.integration.internal.domain.FeedControl;
import com.example.bpp.integration.internal.domain.FeedPage;
import com.example.bpp.integration.internal.domain.LoadStatus;
import com.example.bpp.integration.internal.domain.SourceFeedClient;
import com.example.bpp.integration.internal.domain.SourceSystem;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * File mode ({@code docs/05-integration-batch.md} section 3): {@code <inbox-dir>/<feed>/<name>.jsonl}
 * with its control values in {@code <name>.ctl.json}. One file is one page; files go by name, one at a
 * time. A {@code .jsonl} without its {@code .ctl.json} is still being written and is left alone. When
 * the batch has ended, both files move to {@code done/} ({@code APPLIED}) or {@code failed/}. No cursor.
 */
public final class FileSourceFeedClient implements SourceFeedClient {

    static final String RECORDS_SUFFIX = ".jsonl";
    static final String CONTROL_SUFFIX = ".ctl.json";
    static final String DONE = "done";
    static final String FAILED = "failed";

    private static final Logger log = LoggerFactory.getLogger(FileSourceFeedClient.class);

    private final SourceSystem source;
    private final Path inboxDir;
    private final JsonMapper json;

    public FileSourceFeedClient(SourceSystem source, Path inboxDir, JsonMapper json) {
        this.source = source;
        this.inboxDir = inboxDir;
        this.json = json;
    }

    @Override
    public SourceSystem source() {
        return source;
    }

    @Override
    public Set<Feed> feeds() {
        return source.feeds().isEmpty() ? Set.of() : EnumSet.copyOf(source.feeds());
    }

    @Override
    public boolean usesCursor() {
        return false;
    }

    @Override
    public Optional<FeedPage> fetch(Feed feed, String cursor) {
        Optional<Path> next = nextReadyFile(feed);
        if (next.isEmpty()) {
            return Optional.empty();
        }
        Path records = next.get();
        try {
            String content = new String(Files.readAllBytes(records), StandardCharsets.UTF_8);
            List<String> lines = Arrays.stream(content.split("\n", -1))
                    .map(line -> line.endsWith("\r") ? line.substring(0, line.length() - 1) : line)
                    .filter(line -> !line.isBlank())
                    .toList();
            FeedControl control = readControl(controlFile(records)).orElse(null);
            return Optional.of(new FeedPage(lines, control, null, records.getFileName().toString()));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + records, e);
        }
    }

    @Override
    public void complete(Feed feed, FeedPage page, LoadStatus status) {
        Path folder = feedFolder(feed);
        Path records = folder.resolve(page.origin());
        Path target = folder.resolve(status == LoadStatus.APPLIED ? DONE : FAILED);
        try {
            Files.createDirectories(target);
            move(records, target);
            move(controlFile(records), target);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot move " + records + " to " + target, e);
        }
        log.info("Moved {} to {}/", page.origin(), target.getFileName());
    }

    private Optional<Path> nextReadyFile(Feed feed) {
        Path folder = feedFolder(feed);
        if (!Files.isDirectory(folder)) {
            return Optional.empty();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(RECORDS_SUFFIX))
                    .filter(path -> Files.isRegularFile(controlFile(path)))
                    .min(Comparator.comparing(path -> path.getFileName().toString()));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot list " + folder, e);
        }
    }

    private Optional<FeedControl> readControl(Path control) throws IOException {
        try {
            return FeedControl.fromJson(json.readTree(Files.readString(control, StandardCharsets.UTF_8)));
        } catch (JacksonException | java.nio.charset.CharacterCodingException e) {
            log.warn("Control file {} is not readable: {}", control.getFileName(), e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    Path feedFolder(Feed feed) {
        return inboxDir.resolve(feed.folderName());
    }

    private static Path controlFile(Path records) {
        String name = records.getFileName().toString();
        return records.resolveSibling(name.substring(0, name.length() - RECORDS_SUFFIX.length()) + CONTROL_SUFFIX);
    }

    private static void move(Path file, Path folder) throws IOException {
        if (Files.exists(file)) {
            Files.move(file, folder.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
