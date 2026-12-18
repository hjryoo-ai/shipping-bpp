package com.example.bpp.integration.internal.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.integration.internal.domain.Feed;
import com.example.bpp.integration.internal.domain.FeedControl;
import com.example.bpp.integration.internal.domain.FeedPage;
import com.example.bpp.integration.internal.domain.LoadStatus;
import com.example.bpp.integration.internal.domain.SourceSystem;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class FileSourceFeedClientTests {

    @TempDir
    Path inbox;

    FileSourceFeedClient client() {
        return new FileSourceFeedClient(SourceSystem.CARGO, inbox, JsonMapper.builder().build());
    }

    @Test
    void readsTheFirstReadyFileByName() throws IOException {
        write("actuals/2027-02-03.jsonl", "{\"sourceKey\":\"b\"}\n");
        write("actuals/2027-02-03.ctl.json", "{\"recordCount\": 1, \"valueTotal\": \"0\"}");
        write("actuals/2027-02-02.jsonl", "{\"sourceKey\":\"a1\"}\r\n\n   \n{\"sourceKey\":\"a2\"}");
        write("actuals/2027-02-02.ctl.json", "{\"recordCount\": 2, \"valueTotal\": \"7.5\"}");
        write("actuals/2027-02-01.jsonl", "{\"sourceKey\":\"still-writing\"}\n");

        FeedPage page = client().fetch(Feed.ACTUALS, "ignored").orElseThrow();

        assertThat(page.origin()).isEqualTo("2027-02-02.jsonl");
        assertThat(page.rawRecords()).containsExactly("{\"sourceKey\":\"a1\"}", "{\"sourceKey\":\"a2\"}");
        assertThat(page.control()).isEqualTo(new FeedControl(2, new BigDecimal("7.5")));
        assertThat(page.nextCursor()).isNull();
        assertThat(client().usesCursor()).isFalse();
    }

    @Test
    void hasNothingWithoutAReadyFile() throws IOException {
        assertThat(client().fetch(Feed.ACTUALS, null)).as("no folder").isEmpty();

        write("actuals/2027-02-01.jsonl", "{}\n");
        write("actuals/done/2027-01-01.jsonl", "{}\n");
        write("actuals/done/2027-01-01.ctl.json", "{\"recordCount\": 1}");

        assertThat(client().fetch(Feed.ACTUALS, null)).isEmpty();
    }

    @Test
    void anUnreadableControlFileGivesNoControlValues() throws IOException {
        write("voyages/v.jsonl", "{}\n");
        write("voyages/v.ctl.json", "{\"recordCount\": \"one\"}");

        assertThat(client().fetch(Feed.VOYAGES, null).orElseThrow().control()).isNull();
    }

    @Test
    void movesAnAppliedFileToDoneAndAnyOtherToFailed() throws IOException {
        write("actuals/a.jsonl", "{}\n");
        write("actuals/a.ctl.json", "{\"recordCount\": 1, \"valueTotal\": \"0\"}");
        write("actuals/done/a.jsonl", "older copy");
        FeedPage a = client().fetch(Feed.ACTUALS, null).orElseThrow();
        client().complete(Feed.ACTUALS, a, LoadStatus.APPLIED);

        write("actuals/b.jsonl", "{}\n");
        write("actuals/b.ctl.json", "{\"recordCount\": 2, \"valueTotal\": \"0\"}");
        FeedPage b = client().fetch(Feed.ACTUALS, null).orElseThrow();
        client().complete(Feed.ACTUALS, b, LoadStatus.RECON_FAILED);

        write("actuals/c.jsonl", "{}\n");
        write("actuals/c.ctl.json", "{\"recordCount\": 1, \"valueTotal\": \"0\"}");
        FeedPage c = client().fetch(Feed.ACTUALS, null).orElseThrow();
        client().complete(Feed.ACTUALS, c, LoadStatus.FAILED);

        assertThat(files("actuals")).isEmpty();
        assertThat(files("actuals/done")).containsExactly("a.ctl.json", "a.jsonl");
        assertThat(Files.readString(inbox.resolve("actuals/done/a.jsonl"))).isEqualTo("{}\n");
        assertThat(files("actuals/failed")).containsExactly("b.ctl.json", "b.jsonl", "c.ctl.json", "c.jsonl");
        assertThat(client().fetch(Feed.ACTUALS, null)).isEmpty();
    }

    @Test
    void keepsInvalidBytesAsReplacementCharacters() throws IOException {
        Path file = inbox.resolve("actuals/x.jsonl");
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[] {'{', '"', 'a', '"', ':', '"', (byte) 0xff, '"', '}', '\n'});
        write("actuals/x.ctl.json", "{\"recordCount\": 1, \"valueTotal\": \"0\"}");

        assertThat(client().fetch(Feed.ACTUALS, null).orElseThrow().rawRecords()).containsExactly("{\"a\":\"\uFFFD\"}");
    }

    private void write(String relative, String content) throws IOException {
        Path file = inbox.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private List<String> files(String relative) throws IOException {
        try (Stream<Path> files = Files.list(inbox.resolve(relative))) {
            return files.filter(Files::isRegularFile).map(path -> path.getFileName().toString()).sorted().toList();
        }
    }
}
