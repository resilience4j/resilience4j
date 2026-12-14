package io.github.resilience4j.core;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JitterValidationsTest {

    private static final long SPREAD = JitterValidations.DEFAULT_MIN_SPREAD_MILLIS;

    @Test
    void acceptsAPositiveWholeNumber() {
        assertThat(JitterValidations.parseJitterMs("50", SPREAD)).isEqualTo(50L);
        assertThat(JitterValidations.requireJitterMs(50L, SPREAD)).isEqualTo(50L);
    }

    @Test
    void rejectsNull() {
        assertThatThrownBy(() -> JitterValidations.requireJitterMs(null, SPREAD))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
        assertThatThrownBy(() -> JitterValidations.parseJitterMs(null, SPREAD))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
    }

    @Test
    void rejectsBlankZeroNegativeFractionalAndNonNumeric() {
        assertThatThrownBy(() -> JitterValidations.parseJitterMs("", SPREAD))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
        assertThatThrownBy(() -> JitterValidations.parseJitterMs("   ", SPREAD))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
        assertThatThrownBy(() -> JitterValidations.parseJitterMs("0", SPREAD))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("0");
        assertThatThrownBy(() -> JitterValidations.requireJitterMs(0L, SPREAD))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JitterValidations.parseJitterMs("-1", SPREAD))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("-1");
        assertThatThrownBy(() -> JitterValidations.requireJitterMs(-5L, SPREAD))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("-5");
        assertThatThrownBy(() -> JitterValidations.parseJitterMs("1.5", SPREAD))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("1.5");
        assertThatThrownBy(() -> JitterValidations.parseJitterMs("50ms", SPREAD))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("50ms");
        assertThatThrownBy(() -> JitterValidations.parseJitterMs("true", SPREAD))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("true");
        assertThatThrownBy(() -> JitterValidations.parseJitterMs("foo", SPREAD))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("foo");
    }

    @Test
    void rejectsABudgetThatCannotFitTheSalt() {
        long tooLarge = Integer.MAX_VALUE - SPREAD + 1;

        assertThatThrownBy(() -> JitterValidations.requireJitterMs(tooLarge, SPREAD))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
    }

    @Test
    void rejectsInvalidMinSpread() {
        assertThatThrownBy(() -> JitterValidations.requireMinSpreadMillis((Duration) null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMinSpread");
        assertThatThrownBy(() -> JitterValidations.requireMinSpreadMillis(Duration.ZERO))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JitterValidations.requireMinSpreadMillis(Duration.ofMillis(-1)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JitterValidations.requireMinSpreadMillis(Duration.ofNanos(500_000)))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnknownStrategyText() {
        assertThat(JitterStrategy.fromConfiguration("full")).isEqualTo(JitterStrategy.FULL);
        assertThatThrownBy(() -> JitterStrategy.fromConfiguration(null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterStrategy");
        assertThatThrownBy(() -> JitterStrategy.fromConfiguration("  "))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterStrategy");
        assertThatThrownBy(() -> JitterStrategy.fromConfiguration("sometimes"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("sometimes");
    }
}
