package io.github.resilience4j.commons.configuration.retry.configure;

import io.github.resilience4j.commons.configuration.exception.ConfigParseException;
import io.github.resilience4j.core.JitterStrategy;
import org.apache.commons.configuration2.Configuration;
import org.apache.commons.configuration2.MapConfiguration;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class CommonsConfigurationRetryJitterTest {

    @Test
    void readsJitterSettings() {
        CommonsConfigurationRetryConfiguration configuration = CommonsConfigurationRetryConfiguration.of(root(Map.of(
            "resilience4j.retry.instances.backend.jitterMs", "50",
            "resilience4j.retry.instances.backend.jitterStrategy", "full",
            "resilience4j.retry.instances.backend.jitterMinSpread", "PT0.02S"
        )));

        var instance = configuration.getInstances().get("backend");
        assertThat(instance.getJitterMs()).isEqualTo(50L);
        assertThat(instance.getJitterStrategy()).isEqualTo(JitterStrategy.FULL);
        assertThat(instance.getJitterMinSpread().toMillis()).isEqualTo(20L);
    }

    @Test
    void rejectsInvalidJitterMs() {
        assertRejected("1.5");
        assertRejected("0");
        assertRejected("-1");
        assertRejected("");
        assertRejected("   ");
        assertRejected("50ms");
        assertRejected("true");
        assertRejected("foo");
    }

    @Test
    void rejectsInvalidStrategy() {
        Throwable thrown = catchThrowable(() -> CommonsConfigurationRetryConfiguration.of(root(Map.of(
            "resilience4j.retry.instances.backend.jitterStrategy", "sometimes"
        ))));

        assertThat(thrown).isInstanceOf(ConfigParseException.class);
        assertThat(thrown.getCause())
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("sometimes");
    }

    private static void assertRejected(String jitterMs) {
        Throwable thrown = catchThrowable(() -> CommonsConfigurationRetryConfiguration.of(root(Map.of(
            "resilience4j.retry.instances.backend.jitterMs", jitterMs
        ))));

        assertThat(thrown).isInstanceOf(ConfigParseException.class);
        assertThat(thrown.getCause())
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
    }

    private static Configuration root(Map<String, String> entries) {
        return new MapConfiguration(new HashMap<>(entries));
    }
}
