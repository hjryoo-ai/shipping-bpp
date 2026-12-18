package com.example.bpp.integration.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LoadGateTests {

    static final LoadGate.Key CARGO_ACTUALS = new LoadGate.Key(SourceSystem.CARGO, Feed.ACTUALS);
    static final LoadGate.Key OPS_VOYAGES = new LoadGate.Key(SourceSystem.OPS, Feed.VOYAGES);
    static final LoadGate.Key OPS_ACTUALS = new LoadGate.Key(SourceSystem.OPS, Feed.ACTUALS);

    final LoadGate gate = new LoadGate();

    @Test
    @DisplayName("INV-L2 같은 원천과 피드를 동시에 요청하면 하나만 점유한다")
    void onlyOneOfManySimultaneousClaimsWins() throws Exception {
        int threads = 32;
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger won = new AtomicInteger();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    gate.tryClaim(List.of(CARGO_ACTUALS), id -> false).ifPresent(claim -> won.incrementAndGet());
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        }

        assertThat(won).hasValue(1);
    }

    @Test
    @DisplayName("INV-L2 여러 피드는 모두 점유하거나 하나도 점유하지 않는다")
    void claimsAllKeysOrNone() {
        gate.tryClaim(List.of(OPS_ACTUALS), id -> false).orElseThrow();

        assertThat(gate.tryClaim(List.of(OPS_VOYAGES, OPS_ACTUALS), id -> false)).isEmpty();
        assertThat(gate.isHeld(OPS_VOYAGES)).isFalse();
    }

    @Test
    void releasingFreesTheKeys() {
        LoadGate.Claim claim = gate.tryClaim(List.of(OPS_VOYAGES, OPS_ACTUALS), id -> false).orElseThrow();

        gate.release(claim);
        gate.release(claim);

        assertThat(gate.isHeld(OPS_VOYAGES)).isFalse();
        assertThat(gate.tryClaim(List.of(OPS_ACTUALS), id -> false)).isPresent();
    }

    @Test
    void aClaimWhoseJobIsOverIsTakenOver() {
        LoadGate.Claim stale = gate.tryClaim(List.of(OPS_VOYAGES, OPS_ACTUALS), id -> false).orElseThrow();
        UUID jobId = UUID.randomUUID();
        stale.attach(jobId);

        assertThat(gate.tryClaim(List.of(OPS_ACTUALS), id -> false)).as("job still running").isEmpty();
        Optional<LoadGate.Claim> taken = gate.tryClaim(List.of(OPS_ACTUALS), jobId::equals);

        assertThat(taken).isPresent();
        assertThat(gate.isHeld(OPS_VOYAGES)).as("the stale claim is released entirely").isFalse();
        gate.release(stale);
        assertThat(gate.isHeld(OPS_ACTUALS)).as("releasing the stale claim leaves the new one").isTrue();
    }
}
