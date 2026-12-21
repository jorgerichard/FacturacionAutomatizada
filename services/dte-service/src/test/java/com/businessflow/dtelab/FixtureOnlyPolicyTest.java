package com.businessflow.dtelab;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FixtureOnlyPolicyTest {
    @Test
    void permitsOnlyExplicitFixtureModeAndLoopback() {
        for (String provider : List.of("disabled", "appdte", "sii", "real", "production")) {
            assertThatThrownBy(() -> new FixtureDteAdapter(provider, "127.0.0.1"))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("DTE_FIXTURE_ONLY");
        }
        assertThatThrownBy(() -> new FixtureDteAdapter("fixture", "0.0.0.0"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("DTE_FIXTURE_LOOPBACK_ONLY");
    }

    @Test
    void concurrentDuplicatesShareOneResultAndKeepStableIdentifierAfterRestart() {
        var adapter = new FixtureDteAdapter("fixture", "127.0.0.1");
        var results = IntStream.range(0, 30).parallel()
                .mapToObj(index -> adapter.submit("BF-FIXTURE-SAME", true)).toList();
        assertThat(results).containsOnly(results.get(0));
        assertThat(adapter.inspect("BF-FIXTURE-SAME")).isSameAs(results.get(0));
        assertThat(new FixtureDteAdapter("fixture", "127.0.0.1").submit("BF-FIXTURE-SAME", true))
                .isEqualTo(results.get(0));
    }
}
