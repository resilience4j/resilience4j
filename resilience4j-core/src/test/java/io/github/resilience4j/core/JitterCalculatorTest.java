package io.github.resilience4j.core;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class JitterCalculatorTest {

    @Test
    void noneLeavesTheBaseUntouched() {
        JitterConfig config = JitterConfig.none();

        long wait = apply(0L, config, "payment", 1L, fixed(0.0d, 0L));

        assertThat(wait).isZero();
    }

    @Test
    void negativeBaseIsNotJittered() {
        JitterConfig config = JitterConfig.of(JitterStrategy.FULL).withJitterMs(50L);

        long wait = apply(-1L, config, "payment", 1L, fixed(0.0d, 0L));

        assertThat(wait).isEqualTo(-1L);
    }

    @Test
    void randomizedMatchesTheSymmetricBand() {
        JitterConfig config = JitterConfig.of(JitterStrategy.RANDOMIZED).randomizationFactor(0.5d);

        assertThat(apply(100L, config, "payment", 1L, fixed(0.0d, 0L))).isEqualTo(50L);
        assertThat(apply(100L, config, "payment", 1L, fixed(0.5d, 0L))).isEqualTo(100L);
        assertThat(apply(100L, config, "payment", 1L, fixed(0.999d, 0L))).isEqualTo(150L);
    }

    @Test
    void narrowRandomizedWindowIsWidenedToMinSpread() {
        JitterConfig config = JitterConfig.of(JitterStrategy.RANDOMIZED)
            .randomizationFactor(0.1d)
            .minSpread(Duration.ofMillis(20));

        long widened = apply(10L, config, "payment", 1L, fixed(0.99d, 0L));

        assertThat(widened).isGreaterThan(11L);
    }

    @Test
    void fullJitterStaysInsideTheCapAndIsNeverZero() {
        JitterConfig config = JitterConfig.of(JitterStrategy.FULL).minSpread(Duration.ofMillis(20));

        for (long draw = 0; draw < 100; draw++) {
            long wait = apply(100L, config, "payment", 1L, fixed(0.0d, draw));
            assertThat(wait).isBetween(1L, 100L);
        }
    }

    @Test
    void fullJitterFloorDiffersByRetryName() {
        JitterConfig config = JitterConfig.of(JitterStrategy.FULL).minSpread(Duration.ofMillis(20));
        String left = nameWithResidue(0, 20);
        String right = nameWithResidue(1, 20);

        long leftWait = apply(1L, config, left, 1L, fixed(0.0d, 0L));
        long rightWait = apply(1L, config, right, 1L, fixed(0.0d, 0L));

        assertThat(leftWait).isGreaterThanOrEqualTo(1L);
        assertThat(rightWait).isGreaterThanOrEqualTo(1L);
        assertThat(leftWait).isNotEqualTo(rightWait);
    }

    @Test
    void decorrelatedSecondWaitDivergesAfterTheSameFirstDraw() {
        JitterConfig config = JitterConfig.of(JitterStrategy.DECORRELATED).minSpread(Duration.ofMillis(20));
        long first = JitterCalculator.apply(200L, config, "payment", 1L, 0L, false, fixed(0.0d, 0L));

        long again = JitterCalculator.apply(200L, config, "payment", 1L, first, true, fixed(0.0d, 0L));
        long other = JitterCalculator.apply(200L, config, "payment", 1L, first, true, fixed(0.0d, 40L));

        assertThat(again).isNotEqualTo(other);
    }

    @Test
    void jitterMsIsSaltedInsteadOfAddedRaw() {
        JitterConfig config = JitterConfig.none().withJitterMs(50L).minSpread(Duration.ofMillis(20));
        long seed = 7L;
        String name = "payment";

        long wait = apply(200L, config, name, seed, fixed(0.0d, 0L));
        long phase = expectedPhase(name, seed, 20L);

        assertThat(wait).isEqualTo(200L + phase);
        assertThat(wait).isNotEqualTo(250L);
        assertThat(phase).isBetween(1L, 20L);
    }

    @Test
    void sameJitterMsAndSameDrawDifferByName() {
        JitterConfig config = JitterConfig.none().withJitterMs(50L).minSpread(Duration.ofMillis(20));
        long seed = 7L;
        String left = nameWithSaltedResidue(seed, 0, 20);
        String right = nameWithSaltedResidue(seed, 1, 20);

        long leftWait = apply(200L, config, left, seed, fixed(0.0d, 0L));
        long rightWait = apply(200L, config, right, seed, fixed(0.0d, 0L));

        assertThat(leftWait).isNotEqualTo(rightWait);
        assertThat(leftWait - 200L).isBetween(1L, 70L);
        assertThat(rightWait - 200L).isBetween(1L, 70L);
    }

    @Test
    void strategyAndJitterMsBothContribute() {
        JitterConfig config = JitterConfig.of(JitterStrategy.FULL)
            .minSpread(Duration.ofMillis(20))
            .withJitterMs(50L);
        long seed = 11L;
        String name = "payment";

        long wait = apply(100L, config, name, seed, fixed(0.0d, 10L, 0L));

        long phase = expectedPhase(name, seed, 20L);
        assertThat(wait).isEqualTo(11L + phase);
    }

    @Test
    void overflowClampDoesNotPinEveryCallerToTheSameMaximum() {
        JitterConfig config = JitterConfig.none().withJitterMs(50L).minSpread(Duration.ofMillis(20));
        long seed = 3L;
        String left = nameWithSaltedResidue(seed, 0, 20);
        String right = nameWithSaltedResidue(seed, 1, 20);

        long leftWait = apply(Long.MAX_VALUE, config, left, seed, fixed(0.0d, 0L));
        long rightWait = apply(Long.MAX_VALUE, config, right, seed, fixed(0.0d, 0L));

        assertThat(leftWait).isLessThan(Long.MAX_VALUE);
        assertThat(rightWait).isLessThan(Long.MAX_VALUE);
        assertThat(leftWait).isNotEqualTo(rightWait);
    }

    private static long apply(long base, JitterConfig config, String name, long seed, JitterRandom random) {
        return JitterCalculator.apply(base, config, name, seed, 0L, false, random);
    }

    private static long expectedPhase(String name, long seed, long saltSpan) {
        return 1L + Math.floorMod(name.hashCode() ^ seed, saltSpan);
    }

    private static String nameWithResidue(int residue, int span) {
        return nameMatching(residue, span, name -> Math.floorMod(name.hashCode(), span));
    }

    private static String nameWithSaltedResidue(long seed, int residue, int span) {
        return nameMatching(residue, span, name -> (int) Math.floorMod(name.hashCode() ^ seed, span));
    }

    private static String nameMatching(int residue, int span, java.util.function.ToIntFunction<String> residueOf) {
        for (int i = 0; i < 10_000; i++) {
            String name = "downstream-" + i;
            if (residueOf.applyAsInt(name) == residue) {
                return name;
            }
        }
        throw new IllegalStateException("no name for residue " + residue + " of " + span);
    }

    private static JitterRandom fixed(double nextDouble, long... nextLongs) {
        return new JitterRandom() {
            private int index;

            @Override
            public long nextLong(long bound) {
                long raw = nextLongs[Math.min(index, nextLongs.length - 1)];
                index++;
                return Math.floorMod(raw, bound);
            }

            @Override
            public double nextDouble() {
                return nextDouble;
            }
        };
    }
}
