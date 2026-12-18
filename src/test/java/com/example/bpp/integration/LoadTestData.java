package com.example.bpp.integration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.platform.BppProperties;
import com.example.bpp.support.TestJwts;
import com.example.bpp.voyage.VoyageTestData;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test data for loads. Inbox files are written to the test profile's inbox folders
 * ({@code application-test.yaml}), which are emptied before each test; fixtures are copied, never moved.
 */
public final class LoadTestData {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BppProperties properties;
    private final JdbcClient jdbc;
    private final Vessels vessels;
    private final Trades trades;

    public LoadTestData(BppProperties properties, JdbcClient jdbc, Vessels vessels, Trades trades) {
        this.properties = properties;
        this.jdbc = jdbc;
        this.vessels = vessels;
        this.trades = trades;
    }

    /** Vessels, trades KR-EU and KR-NA, ports (see {@link VoyageTestData#masterData()}). */
    public void masterData() {
        new VoyageTestData(vessels, trades, jdbc).masterData();
    }

    /** The inbox folder of a feed, for example {@code build/test-inbox/cargo/actuals}. */
    public Path feedFolder(String source, String feed) {
        Path inbox = switch (source) {
            case "ops" -> properties.integration().sources().ops().inboxDir();
            case "cargo" -> properties.integration().sources().cargo().inboxDir();
            case "finance" -> properties.integration().sources().finance().inboxDir();
            default -> throw new IllegalArgumentException("No file-mode source " + source + " in the test profile");
        };
        return inbox.resolve(feed);
    }

    /** Copies {@code fixtures/inbox/<source>/actuals/<base>.jsonl} and its {@code .ctl.json}. */
    public void copyActualsFixture(String source, String base) {
        Path folder = feedFolder(source, "actuals");
        for (String suffix : List.of(".jsonl", ".ctl.json")) {
            write(folder.resolve(base + suffix), read("fixtures/inbox/" + source + "/actuals/" + base + suffix));
        }
    }

    /** The three golden actual files: 20 records in all. */
    public void copyGoldenActuals() {
        copyActualsFixture("cargo", "2027-02-02-cargo");
        copyActualsFixture("finance", "2027-02-02-finance");
        copyActualsFixture("ops", "2027-02-02-ops");
    }

    /** {@code <base>.jsonl} with these lines and {@code <base>.ctl.json} with this text ({@code null}: no control file). */
    public void writeFile(String source, String feed, String base, List<String> lines, String control) {
        Path folder = feedFolder(source, feed);
        write(folder.resolve(base + ".jsonl"), String.join("\n", lines) + "\n");
        if (control != null) {
            write(folder.resolve(base + ".ctl.json"), control);
        }
    }

    public static String control(int count, String total) {
        return total == null
                ? "{\"recordCount\": " + count + ", \"valueTotal\": null}"
                : "{\"recordCount\": " + count + ", \"valueTotal\": \"" + total + "\"}";
    }

    /** An {@code ACTUALS} record for January 2027 on KR-EU without a voyage. */
    public static String actual(String sourceKey, String updatedAt, String accountCode, String value, String currency) {
        return "{\"sourceKey\":\"" + sourceKey + "\",\"updatedAt\":\"" + updatedAt
                + "\",\"deleted\":false,\"period\":\"2027-01\",\"tradeCode\":\"KR-EU\",\"voyageNo\":null,"
                + "\"accountCode\":\"" + accountCode + "\",\"value\":\"" + value + "\",\"currency\":"
                + (currency == null ? "null" : "\"" + currency + "\"") + "}";
    }

    /** A {@code VOYAGES} record on KR-EU with vessel 9000001 and known ports. */
    public static String voyage(String sourceKey, String voyageNo) {
        return "{\"sourceKey\":\"" + sourceKey + "\",\"updatedAt\":\"2027-01-05T03:00:00Z\",\"deleted\":false,"
                + "\"voyageNo\":\"" + voyageNo + "\",\"vesselImoNumber\":\"9000001\",\"tradeCode\":\"KR-EU\","
                + "\"loadPort\":\"KRPTK\",\"dischargePort\":\"DEBRV\",\"departureDate\":\"2027-01-06\","
                + "\"arrivalDate\":\"2027-02-05\",\"status\":\"SAILING\"}";
    }

    /** File names in {@code <feed folder>/<sub>} ({@code ""} for the folder itself), sorted. */
    public List<String> files(String source, String feed, String sub) {
        Path folder = sub.isEmpty() ? feedFolder(source, feed) : feedFolder(source, feed).resolve(sub);
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(Files::isRegularFile).map(path -> path.getFileName().toString()).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** {@code POST /api/v1/integration/loads}; returns the job id of the {@code 202}. */
    public static UUID startLoad(MockMvc mvc, String source, String feed) throws Exception {
        String body = mvc.perform(post("/api/v1/integration/loads")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"" + source + "\",\"feed\":\"" + feed + "\"}")
                        .with(TestJwts.scopes("bpp.integration")))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        JsonNode job = JSON.readTree(body);
        return UUID.fromString(job.get("id").stringValue());
    }

    public long count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }

    /** {@code status} of every batch by id. */
    public List<String> batchStatuses() {
        return jdbc.sql("select status from load_batch order by id").query(String.class).list();
    }

    /** {@code source_key status [reason]} of a batch's staged records, by id. */
    public List<String> stagedRecords(long loadBatchId) {
        return jdbc.sql("""
                        select source_key || ' ' || status || coalesce(' ' || reject_reason, '')
                        from stg_record where load_batch_id = :id order by id
                        """)
                .param("id", loadBatchId)
                .query(String.class)
                .list();
    }

    private static String read(String resource) {
        try {
            return new ClassPathResource(resource).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void write(Path file, String content) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
