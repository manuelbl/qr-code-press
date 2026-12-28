/*
 * QR Code Press
 *
 * Copyright (c) Manuel Bleichenbacher (MIT License)
 * https://github.com/manuelbl/qr-code-press
 */

package net.codecrete.qrcodepress;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Helpers shared by the data segment tests.
 */
final class SegmentTestSupport {

    static final Charset SHIFT_JIS = Eci.SHIFT_JIS.getCharset();

    private SegmentTestSupport() {
        // non-instantiable
    }

    /**
     * Writes the encoded data of the segment (without the header) to a bit stream.
     *
     * @param segment the segment
     * @return the bit stream
     */
    static BitStream encode(DataSegment segment) {
        var bitStream = new BitStream(segment.encodedLength() / 8 + 4);
        segment.writeToBitStream(bitStream);
        return bitStream;
    }

    /**
     * Returns the encoded data of the segment (without the header), padded to whole bytes.
     *
     * @param segment the segment
     * @return the codewords
     */
    static byte[] codewords(DataSegment segment) {
        return encode(segment).codewords();
    }

    /**
     * Returns the unencoded data of the segment.
     *
     * @param segment the segment
     * @return the data
     */
    static byte[] dataOf(DataSegment segment) {
        return segment.data().toArray();
    }

    /**
     * Returns the payload the specified QR code of a sequence carries, headers excluded.
     *
     * @param code the segments of the QR code
     * @return the payload bytes
     */
    static byte[] payloadOf(List<DataSegment> code) {
        var payload = new ByteArrayOutputStream();
        for (var segment : code) {
            if (segment.getMode().isDataMode())
                payload.writeBytes(dataOf(segment));
        }
        return payload.toByteArray();
    }

    /**
     * Returns the number of payload bytes each QR code of a sequence carries, headers excluded.
     * <p>
     * The Structured Append and ECI segments hold no data bytes, but they are filtered by mode
     * rather than by length, so a header that ever gained one would not silently be counted as
     * payload.
     * </p>
     *
     * @param codes the segments of each QR code, in sequence order
     * @return the payload lengths, in sequence order
     */
    static int[] payloadLengths(List<List<DataSegment>> codes) {
        return codes.stream().mapToInt(code -> payloadOf(code).length).toArray();
    }

    /**
     * Returns the parity a Structured Append sequence of a Latin-1 text carries.
     *
     * @param text the text
     * @return the parity, the XOR of all payload bytes
     */
    static int parityOf(String text) {
        var parity = 0;
        for (var b : text.getBytes(StandardCharsets.ISO_8859_1))
            parity ^= b & 0xff;
        return parity;
    }

    /**
     * Segments a text as {@link QrCode#builder()} does with the default Kanji strategy: encodes it
     * as the ECI designator prescribes, then compacts it for the specified version.
     *
     * @param text    the text
     * @param eci     the ECI designator
     * @param version the QR code version (1&ndash;40) the segments are compacted for
     * @return the segments, the ECI segment first
     */
    static List<DataSegment> segmentText(String text, Eci eci, int version) {
        return SegmentCompaction.ofText(text, eci, null, KanjiStrategy.AUTOMATIC).segmentsFor(version);
    }

    static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static byte[] shiftJis(String text) {
        return text.getBytes(SHIFT_JIS);
    }

    static ByteSlice sliceOfUtf8(String text) {
        return ByteSlice.of(utf8(text));
    }

    static ByteSlice sliceOfShiftJis(String text) {
        return ByteSlice.of(shiftJis(text));
    }
}
