/*
 * QR Code Press
 *
 * Copyright (c) Manuel Bleichenbacher (MIT License)
 * https://github.com/manuelbl/qr-code-press
 */

package net.codecrete.qrcodepress;

import com.google.zxing.qrcode.decoder.Version;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.IntStream;
import java.util.stream.Stream;

import static net.codecrete.qrcodepress.QrCodeParameters.MAX_VERSION;
import static net.codecrete.qrcodepress.QrCodeParameters.MIN_VERSION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * Pins the transcribed ISO/IEC 18004 tables.
 * <p>
 * The capacity and alignment pattern tables are cross-checked against ZXing, an independent QR code
 * implementation. The format and version information tables are lookup tables in both libraries, so
 * they are instead cross-checked against the BCH polynomial arithmetic they encode.
 * </p>
 */
class QrCodeParametersTest {

    static IntStream versions() {
        return IntStream.rangeClosed(MIN_VERSION, MAX_VERSION);
    }

    static Stream<Arguments> versionsAndEccLevels() {
        return versions().boxed()
                .flatMap(version -> IntStream.range(0, ZxingSupport.ECC_LEVELS.length)
                        .mapToObj(ecc -> arguments(version, ecc)));
    }

    @ParameterizedTest(name = "version {0}")
    @MethodSource("versions")
    @DisplayName("size matches ZXing")
    void sizeMatchesZxing(int version) {
        var expected = Version.getVersionForNumber(version).getDimensionForVersion();

        assertThat(QrCodeParameters.size(version)).isEqualTo(expected);
    }

    @Test
    @DisplayName("size spans 21 to 177 modules")
    void sizeSpansStandardRange() {
        assertThat(QrCodeParameters.size(MIN_VERSION)).isEqualTo(21);
        assertThat(QrCodeParameters.size(MAX_VERSION)).isEqualTo(177);
    }

    @ParameterizedTest(name = "version {0}")
    @MethodSource("versions")
    @DisplayName("total codeword capacity matches ZXing")
    void codewordCapacityMatchesZxing(int version) {
        var expected = ZxingSupport.totalCodewords(version);

        assertThat(QrCodeParameters.codewordCapacity(version)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "version {0}, ECC level {1}")
    @MethodSource("versionsAndEccLevels")
    @DisplayName("data codeword capacity matches ZXing")
    void dataCodewordCapacityMatchesZxing(int version, int ecc) {
        var expected = IntStream.of(ZxingSupport.blockDataLengths(version, ecc)).sum();

        assertThat(QrCodeParameters.dataCodewordCapacity(version, ecc)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "version {0}, ECC level {1}")
    @MethodSource("versionsAndEccLevels")
    @DisplayName("block count matches ZXing")
    void blockCountMatchesZxing(int version, int ecc) {
        var expected = ZxingSupport.blockDataLengths(version, ecc).length;

        assertThat(QrCodeParameters.blockCount(version, ecc)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "version {0}, ECC level {1}")
    @MethodSource("versionsAndEccLevels")
    @DisplayName("error correction codewords split evenly across the blocks")
    void errorCorrectionCodewordsSplitEvenly(int version, int ecc) {
        var blocks = QrCodeParameters.blockCount(version, ecc);
        var eccCodewords = QrCodeParameters.codewordCapacity(version)
                - QrCodeParameters.dataCodewordCapacity(version, ecc);

        assertThat(eccCodewords % blocks).isZero();
        assertThat(eccCodewords / blocks).isEqualTo(ZxingSupport.blockEccLength(version, ecc));
    }

    @ParameterizedTest(name = "version {0}")
    @MethodSource("versions")
    @DisplayName("alignment pattern positions match ZXing")
    void alignmentPatternPositionsMatchZxing(int version) {
        var expected = Version.getVersionForNumber(version).getAlignmentPatternCenters();

        assertThat(QrCodeParameters.alignmentPatternPositions(version)).containsExactly(expected);
    }

    static IntStream eccLevels() {
        return IntStream.range(0, ZxingSupport.ECC_LEVELS.length);
    }

    @ParameterizedTest(name = "ECC level {0}, mask {1}")
    @MethodSource("eccLevelsAndMasks")
    @DisplayName("format information matches the BCH(15, 5) code over ZXing's level indicator")
    void formatInformationBitsMatchBchCode(int ecc, int pattern) {
        // The 5 data bits are the error correction level indicator followed by the mask pattern,
        // so taking the indicator from ZXing checks the level order of the table as well as its
        // code words.
        var data = (ZxingSupport.ECC_LEVELS[ecc].getBits() << 3) | pattern;
        var expected = (data << 10 | bchRemainder(data, 10, 0x537)) ^ 0x5412;

        assertThat(QrCodeParameters.formatInformationBits(ecc, pattern)).isEqualTo(expected);
    }

    static Stream<Arguments> eccLevelsAndMasks() {
        return eccLevels().boxed()
                .flatMap(ecc -> IntStream.range(0, 8).mapToObj(pattern -> arguments(ecc, pattern)));
    }

    @ParameterizedTest(name = "version {0}")
    @MethodSource("versionsWithVersionInformation")
    @DisplayName("version information matches the BCH(18, 6) code")
    void versionInformationBitsMatchBchCode(int version) {
        var expected = version << 12 | bchRemainder(version, 12, 0x1f25);

        assertThat(QrCodeParameters.versionInformationBits(version)).isEqualTo(expected);
    }

    static IntStream versionsWithVersionInformation() {
        return IntStream.rangeClosed(7, MAX_VERSION);
    }

    /**
     * Computes the remainder of the polynomial division used by the BCH codes of the specification.
     *
     * @param data      the data bits
     * @param bits      the number of remainder bits
     * @param generator the generator polynomial
     * @return the remainder
     */
    private static int bchRemainder(int data, int bits, int generator) {
        var remainder = data;
        for (var i = 0; i < bits; i += 1) {
            remainder = (remainder << 1) ^ ((remainder >>> (bits - 1)) * generator);
        }
        return remainder;
    }
}
