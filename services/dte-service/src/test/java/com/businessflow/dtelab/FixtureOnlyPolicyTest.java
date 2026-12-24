package com.businessflow.dtelab;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FixtureOnlyPolicyTest {
    @TempDir Path temporary;

    @Test
    void permitsOnlyExplicitFixtureModeAndLoopbackAndExplicitStore() {
        for (String provider : List.of("disabled", "appdte", "sii", "real", "production")) {
            assertThatThrownBy(() -> new FixtureDteAdapter(provider, "127.0.0.1", "memory"))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("DTE_FIXTURE_ONLY");
        }
        assertThatThrownBy(() -> new FixtureDteAdapter("fixture", "0.0.0.0", "memory"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("DTE_FIXTURE_LOOPBACK_ONLY");
        for (String invalid : List.of("", "jdbc:h2:tcp://example.test/db", "relative", "/tmp/lab;INIT=example")) {
            assertThatThrownBy(() -> new FixtureDteAdapter("fixture", "127.0.0.1", invalid))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("DTE_FIXTURE_STORE_REQUIRED");
        }
    }

    @Test
    void concurrentDuplicatesShareOneResultAndLookupSurvivesRestart() {
        String path = temporary.resolve("fixture-ledger").toString();
        var adapter = new FixtureDteAdapter("fixture", "127.0.0.1", path);
        // Exercise the same database across two adapter instances.
        var restarted = new FixtureDteAdapter("fixture", "127.0.0.1", path);
        var results = IntStream.range(0, 100).parallel()
                .mapToObj(index -> (index % 2 == 0 ? adapter : restarted).submit("BF-FIXTURE-SAME", true)).toList();
        assertThat(results).containsOnly(results.get(0));
        assertThat(new FixtureDteAdapter("fixture", "127.0.0.1", path)
                .inspect("BF-FIXTURE-SAME")).isEqualTo(results.get(0));
        assertThat(adapter.inspect("BF-FIXTURE-SAME")).isEqualTo(results.get(0));
    }

    @Test
    void unavailableLedgerDoesNotBecomeAnEmptyHealthyStore() throws Exception {
        Path file = temporary.resolve("lost");
        var adapter = new FixtureDteAdapter("fixture", "127.0.0.1", file.toString());
        adapter.submit("BF-FIXTURE-PERSIST", true);
        adapter.verifyAvailable();
        java.nio.file.Files.delete(file.resolveSibling("lost.mv.db"));
        for (Runnable action : List.<Runnable>of(adapter::verifyAvailable,
                () -> adapter.inspect("BF-FIXTURE-PERSIST"), () -> adapter.submit("BF-FIXTURE-OTHER", true))) {
            assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                    ex -> assertThat(ex.getStatusCode().value()).isEqualTo(503));
        }
        assertThat(java.nio.file.Files.exists(file.resolveSibling("lost.mv.db"))).isFalse();
    }

    @Test
    void capacityRejectsOnlyNewReferencesAndPreservesExistingLookup() {
        var adapter = new FixtureDteAdapter("fixture", "127.0.0.1", "memory");
        IntStream.range(0, 500).forEach(index -> adapter.submit("BF-FIXTURE-C" + index, true));
        assertThatThrownBy(() -> adapter.submit("BF-FIXTURE-OVER", true))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode().value()).isEqualTo(503));
        assertThat(adapter.submit("BF-FIXTURE-C0", true)).isEqualTo(adapter.inspect("BF-FIXTURE-C0"));
        assertThatThrownBy(() -> adapter.inspect("BF-FIXTURE-OVER"))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode().value()).isEqualTo(404));
    }
}
