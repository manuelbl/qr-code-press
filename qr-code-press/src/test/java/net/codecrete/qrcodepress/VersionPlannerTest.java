/*
 * QR Code Press
 *
 * Copyright (c) Manuel Bleichenbacher (MIT License)
 * https://github.com/manuelbl/qr-code-press
 */

package net.codecrete.qrcodepress;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static net.codecrete.qrcodepress.QrCodeParameters.MAX_VERSION;
import static net.codecrete.qrcodepress.QrCodeParameters.MIN_VERSION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class VersionPlannerTest {

    // region Verified data

    static Stream<Arguments> qrCodeCases() {
        return VerifiedData.qrCodeCases().stream().map(c -> arguments(c.index(), c));
    }

    @ParameterizedTest(name = "case {0}")
    @MethodSource("qrCodeCases")
    @DisplayName("version and error correction level match the verified data")
    void matchesVersionAndEcc(int caseIndex, VerifiedData.QrCodeCase testCase) {
        var segments = VerifiedData.segments(testCase.textIndex());

        var plan = VersionPlanner.plan(fixed(segments), testCase.requestedEcc().ordinal(),
                testCase.minVersion(), testCase.maxVersion(), testCase.boostEcc());

        assertThat(plan.version()).isEqualTo(testCase.effectiveVersion());
        assertThat(plan.ecc()).isEqualTo(testCase.effectiveEcc().ordinal());
    }

    // endregion

    // region Version selection

    @ParameterizedTest(name = "ECC level {0}")
    @ValueSource(ints = { 0, 1, 2, 3 })
    @DisplayName("chooses the smallest version the segments fit into, for every payload length")
    void choosesSmallestFittingVersion(int ecc) {
        // Every payload length is swept, so the versions where the character count indicator
        // widens are crossed with the data ending on either side of the boundary.
        for (var length = 0; length <= maxPayloadLength(ecc); length += 1) {
            var segments = binarySegments(length);

            var plan = VersionPlanner.plan(fixed(segments), ecc, MIN_VERSION, MAX_VERSION, false);

            assertThat(plan.version()).as("%d bytes at ECC level %d", length, ecc)
                    .isEqualTo(smallestFittingVersion(segments, ecc));
        }
    }

    /**
     * Finds the smallest fitting version by measuring the segments at every version, which is what
     * the planner avoids by measuring them once per indicator band.
     */
    private static int smallestFittingVersion(List<DataSegment> segments, int ecc) {
        for (var version = MIN_VERSION; version <= MAX_VERSION; version += 1) {
            if (fits(segments, version, ecc))
                return version;
        }
        throw new AssertionError("the payload was expected to fit");
    }

    @ParameterizedTest(name = "version {0}")
    @ValueSource(ints = { 1, 9, 10, 26, 27, 40 })
    @DisplayName("uses the pinned version even where a smaller one would do")
    void usesThePinnedVersion(int version) {
        var plan = VersionPlanner.plan(fixed(binarySegments(1)), 0, version, version, false);

        assertThat(plan.version()).isEqualTo(version);
    }

    @Test
    @DisplayName("starts the search at the smallest acceptable version")
    void startsAtTheMinimumVersion() {
        var segments = binarySegments(1);

        assertThat(VersionPlanner.plan(fixed(segments), 0, 15, 40, false).version()).isEqualTo(15);
        assertThat(VersionPlanner.plan(fixed(segments), 0, 1, 40, false).version()).isEqualTo(1);
    }

    // endregion

    // region Indicator bands

    @Test
    @DisplayName("asks for the segments only once when the payload fits the lowest band")
    void asksOnceForTheLowestBand() {
        var requested = new ArrayList<Integer>();

        VersionPlanner.plan(recording(requested, binarySegments(1)), 0, MIN_VERSION, MAX_VERSION, false);

        assertThat(requested).containsExactly(1);
    }

    @ParameterizedTest(name = "versions {0} to {1}")
    @CsvSource({ "1, 40, '1, 10, 27'", "5, 40, '5, 10, 27'", "12, 40, '12, 27'", "1, 30, '1, 10, 27'" })
    @DisplayName("walks the bands upwards, asking at the first version of each band in the range")
    void walksTheBandsUpwards(int minVersion, int maxVersion, String expected) {
        var requested = new ArrayList<Integer>();
        // fits version 27 at ECC level L, but not version 26
        var segments = binarySegments(QrCodeParameters.dataCodewordCapacity(26, 0));

        var plan = VersionPlanner.plan(recording(requested, segments), 0, minVersion, maxVersion, false);

        assertThat(plan.version()).isEqualTo(27);
        assertThat(requested).containsExactly(Stream.of(expected.split(", "))
                .map(Integer::valueOf).toArray(Integer[]::new));
    }

    @Test
    @DisplayName("skips a band without asking for its segments where the lower bound does not fit")
    void skipsABandTheLowerBoundRulesOut() {
        var requested = new ArrayList<Integer>();
        var segments = binarySegments(QrCodeParameters.dataCodewordCapacity(26, 0));
        // more than version 9 holds, less than version 10 does
        var source = withMinimumLength(recording(requested, segments),
                QrCodeParameters.dataBitCapacity(9, 0) + 1);

        var plan = VersionPlanner.plan(source, 0, MIN_VERSION, MAX_VERSION, false);

        assertThat(plan.version()).isEqualTo(27);
        assertThat(requested).containsExactly(10, 27);
    }

    @Test
    @DisplayName("reports data too long when the lower bound rules out every band")
    void reportsDataTooLongWhenTheLowerBoundRulesOutEveryBand() {
        var source = withMinimumLength(version -> {
            throw new AssertionError("no band was expected to be compacted");
        }, QrCodeParameters.dataBitCapacity(MAX_VERSION, 0) + 1);

        assertThatExceptionOfType(DataTooLongException.class)
                .isThrownBy(() -> VersionPlanner.plan(source, 0, MIN_VERSION, MAX_VERSION, false));
    }

    @Test
    @DisplayName("plans with the segments of the band it settles in")
    void usesTheSegmentsOfTheChosenBand() {
        // Too long for version 9 as the lowest band segments it, short as the middle band does.
        var lowBand = binarySegments(QrCodeParameters.dataCodewordCapacity(9, 0));
        var middleBand = binarySegments(1);
        SegmentSource source = version -> version < 10 ? lowBand : middleBand;

        var plan = VersionPlanner.plan(source, 0, MIN_VERSION, MAX_VERSION, false);

        assertThat(plan.version()).isEqualTo(10);
        assertThat(plan.segments()).isSameAs(middleBand);
    }

    // endregion

    // region Error correction level

    @ParameterizedTest(name = "ECC level {0}")
    @ValueSource(ints = { 0, 1, 2, 3 })
    @DisplayName("boosts the error correction level as far as the chosen version allows")
    void boostsEccWithinTheChosenVersion(int ecc) {
        for (var length = 0; length <= maxPayloadLength(ecc); length += 1) {
            var segments = binarySegments(length);
            var unboosted = VersionPlanner.plan(fixed(segments), ecc, MIN_VERSION, MAX_VERSION, false);

            var plan = VersionPlanner.plan(fixed(segments), ecc, MIN_VERSION, MAX_VERSION, true);

            var where = String.format("%d bytes at ECC level %d", length, ecc);
            assertThat(plan.version()).as("%s: boosting never grows the version", where)
                    .isEqualTo(unboosted.version());
            assertThat(plan.ecc()).as("%s: boosting never lowers the level", where)
                    .isBetween(ecc, 3);
            assertThat(fits(segments, plan.version(), plan.ecc()))
                    .as("%s: the boosted level still fits", where).isTrue();
            if (plan.ecc() < 3)
                assertThat(fits(segments, plan.version(), plan.ecc() + 1))
                        .as("%s: the next level does not fit", where).isFalse();
        }
    }

    @ParameterizedTest(name = "ECC level {0}")
    @ValueSource(ints = { 0, 1, 2, 3 })
    @DisplayName("keeps the requested error correction level when not boosting")
    void keepsTheRequestedEcc(int ecc) {
        var plan = VersionPlanner.plan(fixed(binarySegments(1)), ecc, MIN_VERSION, MAX_VERSION, false);

        assertThat(plan.ecc()).isEqualTo(ecc);
    }

    @Test
    @DisplayName("boosts an empty payload to the highest error correction level")
    void boostsEmptyPayloadToTheHighestEcc() {
        var plan = VersionPlanner.plan(fixed(List.of()), 0, MIN_VERSION, MAX_VERSION, true);

        assertThat(plan.version()).isEqualTo(1);
        assertThat(plan.ecc()).isEqualTo(3);
    }

    // endregion

    // region Data too long

    @ParameterizedTest(name = "version {0}, ECC level {1}")
    @CsvSource({
            "1, 0, 'version 1 and error correction level L'",
            "5, 2, 'version 5 and error correction level Q'",
            "39, 3, 'version 39 and error correction level H'"
    })
    @DisplayName("names the version the range was narrowed to when the data does not fit")
    void reportsTheNarrowedVersion(int maxVersion, int ecc, String expected) {
        var segments = fixed(binarySegments(QrCodeParameters.dataCodewordCapacity(maxVersion, ecc)));

        assertThatExceptionOfType(DataTooLongException.class)
                .isThrownBy(() -> VersionPlanner.plan(segments, ecc, MIN_VERSION, maxVersion, false))
                .withMessageContaining(expected);
    }

    @ParameterizedTest(name = "ECC level {0}")
    @CsvSource({ "0, L", "1, M", "2, Q", "3, H" })
    @DisplayName("names only the error correction level when not even version 40 suffices")
    void reportsTheEccLevelAlone(int ecc, String level) {
        var segments = fixed(binarySegments(maxPayloadLength(ecc) + 1));

        assertThatExceptionOfType(DataTooLongException.class)
                .isThrownBy(() -> VersionPlanner.plan(segments, ecc, MIN_VERSION, MAX_VERSION, false))
                .withMessage("Data is too long to fit into a QR code with error correction level "
                        + level + ".")
                .withMessageNotContaining("version");
    }

    @Test
    @DisplayName("does not fall back to a lower error correction level")
    void doesNotLowerTheEccToMakeTheDataFit() {
        // The payload fits into version 1 at ECC level L, but the caller asked for H.
        var segments = fixed(binarySegments(QrCodeParameters.dataCodewordCapacity(1, 3)));

        assertThatExceptionOfType(DataTooLongException.class)
                .isThrownBy(() -> VersionPlanner.plan(segments, 3, 1, 1, true));
    }

    // endregion

    /** Indicates whether the segments fit into a QR code of the version and error correction level. */
    private static boolean fits(List<DataSegment> segments, int version, int ecc) {
        return DataSegment.totalLength(segments, version)
                <= QrCodeParameters.dataBitCapacity(version, ecc);
    }

    /** The longest binary payload a version 40 QR code holds at the error correction level. */
    private static int maxPayloadLength(int ecc) {
        // The header is the 4-bit mode indicator plus the 16-bit character count indicator.
        return (QrCodeParameters.dataBitCapacity(MAX_VERSION, ecc) - 20) / 8;
    }

    /** A segment source returning the same segments at every version. */
    private static SegmentSource fixed(List<DataSegment> segments) {
        return version -> segments;
    }

    /** A segment source returning the same segments at every version, recording each request. */
    private static SegmentSource recording(List<Integer> requested, List<DataSegment> segments) {
        return version -> {
            requested.add(version);
            return segments;
        };
    }

    /** A segment source delegating to the specified one, but reporting the specified lower bound. */
    private static SegmentSource withMinimumLength(SegmentSource source, int minimumLength) {
        return new SegmentSource() {
            @Override
            public List<DataSegment> segmentsFor(int version) {
                return source.segmentsFor(version);
            }

            @Override
            public int minimumLength() {
                return minimumLength;
            }
        };
    }

    private static List<DataSegment> binarySegments(int payloadLength) {
        return payloadLength == 0
                ? List.of()
                : List.of(DataSegment.of(DataSegmentMode.BINARY, new byte[payloadLength]));
    }
}
