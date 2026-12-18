package com.example.bpp.voyage;

import static com.example.bpp.voyage.VoyageTestData.OPS;
import static com.example.bpp.voyage.VoyageTestData.T1;
import static com.example.bpp.voyage.VoyageTestData.T2;
import static com.example.bpp.voyage.VoyageTestData.T3;
import static com.example.bpp.voyage.VoyageTestData.deletion;
import static com.example.bpp.voyage.VoyageTestData.record;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.shared.IngestOutcome;
import com.example.bpp.shared.IngestOutcome.Applied;
import com.example.bpp.shared.IngestOutcome.Rejected;
import com.example.bpp.shared.IngestOutcome.Skipped;
import com.example.bpp.shared.RejectReason;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.TestJwts;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class VoyageIngestionTests {

    @Autowired
    VoyageIngestion ingestion;

    @Autowired
    Voyages voyages;

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    MockMvc mvc;

    VoyageTestData data;

    @BeforeEach
    void masterData() {
        data = new VoyageTestData(vessels, trades, jdbc);
        data.masterData();
    }

    @Test
    void insertsANewVoyageWithItsReferences() {
        IngestOutcome outcome = ingestion.ingest(OPS, record("V-2027-0001", "EU2701A", T1));

        assertThat(outcome).isEqualTo(new Applied(true));
        VoyageView voyage = voyages.findByVoyageNo("EU2701A").orElseThrow();
        assertThat(voyage.vesselImoNumber()).isEqualTo("9000001");
        assertThat(voyage.tradeCode()).isEqualTo("KR-EU");
        assertThat(voyage.loadPort()).isEqualTo("KRPTK");
        assertThat(voyage.dischargePort()).isEqualTo("DEBRV");
        assertThat(voyage.departureDate()).isEqualTo(LocalDate.parse("2027-01-06"));
        assertThat(voyage.arrivalDate()).isEqualTo(LocalDate.parse("2027-02-05"));
        assertThat(voyage.status()).isEqualTo(VoyageStatus.SAILING);
        assertThat(voyages.findById(voyage.id())).contains(voyage);
        assertThat(vessels.findById(voyage.vesselId()).orElseThrow().imoNumber()).isEqualTo("9000001");
        assertThat(trades.findById(voyage.tradeId()).orElseThrow().code()).isEqualTo("KR-EU");
    }

    @Test
    void isIdempotentLikeActualLines() {
        VoyageRecord first = record("V-2027-0001", "EU2701A", T2);
        VoyageRecord older = withStatus(record("V-2027-0001", "EU2701A", T1), "COMPLETED");
        VoyageRecord same = withStatus(record("V-2027-0001", "EU2701A", T2), "COMPLETED");
        VoyageRecord newer = withStatus(record("V-2027-0001", "EU2701A", T3), "COMPLETED");

        assertThat(ingestion.ingest(OPS, first)).isEqualTo(new Applied(true));
        assertThat(ingestion.ingest(OPS, older)).isEqualTo(new Skipped());
        assertThat(ingestion.ingest(OPS, same)).isEqualTo(new Skipped());
        assertThat(voyages.findByVoyageNo("EU2701A").orElseThrow().status()).isEqualTo(VoyageStatus.SAILING);
        assertThat(ingestion.ingest(OPS, newer)).isEqualTo(new Applied(false));

        assertThat(voyages.findByVoyageNo("EU2701A").orElseThrow().status()).isEqualTo(VoyageStatus.COMPLETED);
        assertThat(data.stored("V-2027-0001")).endsWith("COMPLETED 2027-01-07T03:00:00Z");
        assertThat(data.count()).isEqualTo(1);
    }

    @Test
    void theSameSourceKeyFromAnotherSourceIsAnotherVoyage() {
        assertThat(ingestion.ingest(OPS, record("V-1", "EU2701A", T1))).isEqualTo(new Applied(true));
        assertThat(ingestion.ingest("CARGO", record("V-1", "EU2701B", T1))).isEqualTo(new Applied(true));

        assertThat(data.count()).isEqualTo(2);
    }

    @Test
    void aNewerVersionMayRenumberItsVoyage() {
        ingestion.ingest(OPS, record("V-1", "EU2701A", T1));

        assertThat(ingestion.ingest(OPS, record("V-1", "EU2701X", T2))).isEqualTo(new Applied(false));

        assertThat(voyages.findByVoyageNo("EU2701A")).isEmpty();
        assertThat(voyages.findByVoyageNo("EU2701X")).isPresent();
    }

    @Test
    void rejectsAVoyageNumberUsedByAnotherSourceKey() {
        ingestion.ingest(OPS, record("V-1", "EU2701A", T1));

        IngestOutcome outcome = ingestion.ingest(OPS, record("V-2", "EU2701A", T2));

        assertThat(outcome).isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD,
                "voyageNo EU2701A is already used by OPS/V-1"));
        assertThat(data.stored("V-2")).isNull();
        assertThat(data.stored("V-1")).startsWith("EU2701A ");
    }

    @Test
    void rejectsMissingRequiredValues() {
        VoyageRecord empty = new VoyageRecord(null, null, null, null, null, null, null, null, null, null, null);

        assertThat(ingestion.ingest(OPS, empty)).isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD,
                "missing required field(s): sourceKey, updatedAt, voyageNo, vesselImoNumber, tradeCode, "
                        + "departureDate, arrivalDate, status"));
        assertThat(data.count()).isZero();
    }

    @Test
    void rejectsAnUnknownStatus() {
        IngestOutcome outcome = ingestion.ingest(OPS, withStatus(record("V-1", "EU2701A", T1), "DOCKED"));

        assertThat(outcome).isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD,
                "status must be one of PLANNED, SAILING, COMPLETED, CANCELLED: DOCKED"));
    }

    @Test
    void rejectsAnArrivalBeforeTheDeparture() {
        IngestOutcome outcome = ingestion.ingest(OPS, VoyageTestData.record("V-1", "EU2701A", "KR-EU", "2027-01-06", "2027-01-05"));

        assertThat(outcome).isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD,
                "arrivalDate 2027-01-05 is before departureDate 2027-01-06"));
        assertThat(data.count()).isZero();
    }

    @Test
    void acceptsAnArrivalOnTheDepartureDay() {
        assertThat(ingestion.ingest(OPS, VoyageTestData.record("V-1", "EU2701A", "KR-EU", "2027-01-06", "2027-01-06")))
                .isEqualTo(new Applied(true));
    }

    @Test
    void rejectsTextsTooLongForTheirColumns() {
        VoyageRecord record = new VoyageRecord("K".repeat(101), T1, false, "N".repeat(31), "9000001", "KR-EU", null,
                null, LocalDate.parse("2027-01-06"), LocalDate.parse("2027-02-05"), "PLANNED");

        assertThat(ingestion.ingest(OPS, record)).isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD,
                "sourceKey must be at most 100 characters; voyageNo must be at most 30 characters"));
    }

    @Test
    void rejectsUnknownVesselTradeAndPorts() {
        VoyageRecord record = new VoyageRecord("V-1", T1, false, "EU2701A", "9999999", "KR-XX", "NLRTM", "BEANR",
                LocalDate.parse("2027-01-06"), LocalDate.parse("2027-02-05"), "PLANNED");

        assertThat(ingestion.ingest(OPS, record)).isEqualTo(new Rejected(RejectReason.UNKNOWN_REFERENCE,
                "unknown vessel 9999999, trade KR-XX, load port NLRTM, discharge port BEANR"));
        assertThat(data.count()).isZero();
    }

    @Test
    void rejectsOneUnknownPortAndNeverCreatesIt() {
        VoyageRecord record = new VoyageRecord("V-1", T1, false, "EU2701A", "9000001", "KR-EU", "KRPTK", "NLRTM",
                LocalDate.parse("2027-01-06"), LocalDate.parse("2027-02-05"), "PLANNED");

        assertThat(ingestion.ingest(OPS, record)).isEqualTo(new Rejected(RejectReason.UNKNOWN_REFERENCE,
                "unknown discharge port NLRTM"));
        assertThat(jdbc.sql("select count(*) from port").query(Long.class).single()).isEqualTo(3);
    }

    @Test
    void appliesAVoyageOnceItsPortsAreRegisteredThroughTheApi() throws Exception {
        registerPort("NLRTM", "Sample West Harbor");
        VoyageRecord record = new VoyageRecord("V-1", T1, false, "EU2701A", "9000001", "KR-EU", "NLRTM", "BEANR",
                LocalDate.parse("2027-01-06"), LocalDate.parse("2027-02-05"), "PLANNED");

        assertThat(ingestion.ingest(OPS, record)).isEqualTo(new Rejected(RejectReason.UNKNOWN_REFERENCE,
                "unknown discharge port BEANR"));
        assertThat(data.count()).isZero();

        registerPort("BEANR", "Sample North Harbor");

        assertThat(ingestion.ingest(OPS, record)).isEqualTo(new Applied(true));
        VoyageView voyage = voyages.findByVoyageNo("EU2701A").orElseThrow();
        assertThat(voyage.loadPort()).isEqualTo("NLRTM");
        assertThat(voyage.dischargePort()).isEqualTo("BEANR");
    }

    @Test
    void leavesPortsEmptyWhenTheRecordHasNone() {
        assertThat(ingestion.ingest(OPS, VoyageTestData.record("V-1", "NA2701A", "KR-NA", "2027-01-10", "2027-01-30")))
                .isEqualTo(new Applied(true));

        VoyageView voyage = voyages.findByVoyageNo("NA2701A").orElseThrow();
        assertThat(voyage.loadPort()).isNull();
        assertThat(voyage.dischargePort()).isNull();
    }

    @Test
    void deletesAVoyageWhenTheDeletionIsNewer() {
        ingestion.ingest(OPS, record("V-1", "EU2701A", T1));

        assertThat(ingestion.ingest(OPS, deletion("V-1", T1))).isEqualTo(new Skipped());
        assertThat(ingestion.ingest(OPS, deletion("V-1", T2))).isEqualTo(new Applied(false));

        assertThat(data.count()).isZero();
        assertThat(voyages.findByVoyageNo("EU2701A")).isEmpty();
    }

    @Test
    void skipsTheDeletionOfAVoyageThatDoesNotExist() {
        assertThat(ingestion.ingest(OPS, deletion("V-404", T1))).isEqualTo(new Skipped());
        assertThat(ingestion.ingest(OPS, deletion("V-404", T1))).isEqualTo(new Skipped());
    }

    @Test
    void aDeletionNeedsOnlyItsSourceKeyAndTime() {
        assertThat(ingestion.ingest(OPS, new VoyageRecord(null, null, true, null, null, null, null, null, null, null, null)))
                .isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD, "missing required field(s): sourceKey, updatedAt"));
    }

    @Test
    void refusesToDeleteAVoyageThatActualLinesAreLinkedTo() {
        ingestion.ingest(OPS, record("V-1", "EU2701A", T1));
        linkActualLine("EU2701A");

        IngestOutcome outcome = ingestion.ingest(OPS, deletion("V-1", T2));

        assertThat(outcome).isEqualTo(new Rejected(RejectReason.INVALID_PAYLOAD,
                "voyage of source key V-1 has actual lines and cannot be deleted"));
        assertThat(voyages.findByVoyageNo("EU2701A")).isPresent();
    }

    @Test
    void aRejectedRecordDoesNotUndoTheOthersOfTheSameTransaction() {
        ingestion.ingest(OPS, record("V-1", "EU2701A", T1));
        linkActualLine("EU2701A");
        List<IngestOutcome> outcomes = new ArrayList<>();

        transactions.executeWithoutResult(status -> {
            outcomes.add(ingestion.ingest(OPS, record("V-2", "EU2702A", T1)));
            outcomes.add(ingestion.ingest(OPS, withStatus(record("V-3", "EU2703A", T1), "DOCKED")));
            // A database error (foreign key from actual_line), isolated by the savepoint.
            outcomes.add(ingestion.ingest(OPS, deletion("V-1", T2)));
            outcomes.add(ingestion.ingest(OPS, record("V-4", "EU2704A", T1)));
        });

        assertThat(outcomes).containsExactly(
                new Applied(true),
                new Rejected(RejectReason.INVALID_PAYLOAD,
                        "status must be one of PLANNED, SAILING, COMPLETED, CANCELLED: DOCKED"),
                new Rejected(RejectReason.INVALID_PAYLOAD,
                        "voyage of source key V-1 has actual lines and cannot be deleted"),
                new Applied(true));
        assertThat(data.stored("V-2")).isNotNull();
        assertThat(data.stored("V-4")).isNotNull();
        assertThat(data.stored("V-1")).isNotNull();
        assertThat(data.count()).isEqualTo(3);
    }

    @Test
    void rejectsABlankSourceSystemAsAProgrammingError() {
        assertThatThrownBy(() -> ingestion.ingest(" ", record("V-1", "EU2701A", T1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ingestion.ingest(OPS, null)).isInstanceOf(NullPointerException.class);
    }

    /** An actual line of the performance module linked to the voyage, written with SQL for this test only. */
    private void linkActualLine(String voyageNo) {
        jdbc.sql("""
                        insert into actual_line (period, trade_id, voyage_id, account_id, value, currency,
                                                 source_system, source_key, source_updated_at, load_batch_id)
                        select date '2027-01-01', v.trade_id, v.id, a.id, 100, null, 'OPS', 'a-1', now(), 1
                        from voyage v, account a
                        where v.voyage_no = :voyageNo and a.code = 'DAYS_VOYAGE'
                        """)
                .param("voyageNo", voyageNo)
                .update();
    }

    private void registerPort(String unlocode, String name) throws Exception {
        mvc.perform(post("/api/v1/ports").with(TestJwts.scopes("bpp.masterdata.write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unlocode\":\"" + unlocode + "\",\"name\":\"" + name + "\"}"))
                .andExpect(status().isCreated());
    }

    private static VoyageRecord withStatus(VoyageRecord r, String status) {
        return new VoyageRecord(r.sourceKey(), r.updatedAt(), r.deleted(), r.voyageNo(), r.vesselImoNumber(),
                r.tradeCode(), r.loadPort(), r.dischargePort(), r.departureDate(), r.arrivalDate(), status);
    }
}
