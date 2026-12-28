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
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static net.codecrete.qrcodepress.SegmentTestSupport.codewords;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class DataSegmentEciTest {

    static Stream<Arguments> encodingCases() {
        return Stream.of(
                Arguments.of(0, new int[] { 0b0000_0000 }),
                Arguments.of(127, new int[] { 0b0111_1111 }),
                Arguments.of(128, new int[] { 0b1000_0000, 0b1000_0000 }),
                Arguments.of(16383, new int[] { 0b1011_1111, 0b1111_1111 }),
                Arguments.of(16384, new int[] { 0b1100_0000, 0b0100_0000, 0b0000_0000 }),
                Arguments.of(999999, new int[] { 0b1100_1111, 0b0100_0010, 0b0011_1111 }));
    }

    @ParameterizedTest
    @MethodSource("encodingCases")
    @DisplayName("encodes the designator in one, two or three bytes")
    void encodeEci(int value, int[] expected) {
        var segment = new DataSegmentEci(Eci.of(value));

        assertThat(codewords(segment)).containsExactly(expected);
        assertThat(segment.encodedLength()).isEqualTo(8 * expected.length);
        assertThat(segment.totalLength(1)).isEqualTo(4 + segment.encodedLength());
    }

    @Test
    @DisplayName("rejects the designators that are instructions to the encoder")
    void rejectsNonDesignators() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DataSegmentEci(Eci.NONE))
                .withMessageContaining("Eci.NONE");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DataSegmentEci(Eci.AUTOMATIC))
                .withMessageContaining("Eci.AUTOMATIC");
    }
}
