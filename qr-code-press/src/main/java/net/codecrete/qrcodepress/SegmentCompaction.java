/*
 * QR Code Press
 *
 * Copyright (c) Manuel Bleichenbacher (MIT License)
 * https://github.com/manuelbl/qr-code-press
 */

package net.codecrete.qrcodepress;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Splits data into the sequence of data segments with the shortest bit stream.
 * <p>
 * Each byte is first assigned the mode that encodes it on its own in the fewest bits (numeric,
 * alphanumeric or binary), and consecutive bytes with the same mode are collected into blocks.
 * Since every segment costs a mode indicator and a character count indicator, a block is not always
 * worth a segment of its own: a short numeric run between two alphanumeric runs is cheaper as part
 * of the alphanumeric segment around it. A dynamic program therefore assigns each block the segment
 * mode minimizing the length of the entire bit stream, and consecutive blocks sharing a mode become
 * one segment.
 * </p>
 * <p>
 * Kanji mode encodes a pair of bytes, and which bytes pair up is itself a choice: a pair's trail
 * byte may be an uppercase letter better left to an alphanumeric segment, and a byte may be the
 * trail byte of one possible pair and the lead byte of the next. A byte that can be part of a Kanji
 * pair therefore forms a block of its own, and the dynamic program considers a Kanji segment over
 * any two such blocks forming a pair, besides the modes encoding them singly.
 * </p>
 * <p>
 * The result is the shortest bit stream any segmentation of the data achieves, not merely a shorter
 * one. It depends on the QR code version, as the width of the character count indicator does, but
 * only through its indicator band ({@link QrCodeParameters#indicatorBand}): all versions of a band
 * yield the same segmentation.
 * </p>
 * <p>
 * An instance holds one payload and compacts it lazily, at most once per band. The blocks do not
 * depend on the version and are built once; only the mode assignment runs per band.
 * </p>
 */
final class SegmentCompaction implements SegmentSource {

    private final ByteSlice data;
    private final DataSegmentEci eciSegment;
    private final Block[] blocks;
    private final List<DataSegment>[] segmentsPerBand;
    private final int minimumLength;

    @SuppressWarnings("unchecked")
    private SegmentCompaction(ByteSlice data, Eci eci, boolean considerKanjiMode) {
        this.data = data;
        this.eciSegment = Eci.NONE.equals(eci) ? null : new DataSegmentEci(eci);
        this.blocks = buildBlocks(data, considerKanjiMode);
        this.segmentsPerBand = new List[QrCodeParameters.INDICATOR_BAND_COUNT];
        this.minimumLength = lowerBound(blocks, eciSegment);
    }

    /**
     * Returns a lower bound of the bit length of the segments, at any version.
     * <p>
     * It is computed from the blocks alone, without assigning modes: each byte costs at least what
     * its cheapest mode charges for it, half a Kanji character included where the byte can be part
     * of a pair, the data takes at least one mode indicator, and the ECI segment is included in
     * full. Character count indicators are left out.
     * </p>
     *
     * @return the lower bound, in bits
     */
    @Override
    public int minimumLength() {
        return minimumLength;
    }

    private static int lowerBound(Block[] blocks, DataSegmentEci eciSegment) {
        var length = eciSegment != null ? eciSegment.totalLength(QrCodeParameters.MIN_VERSION) : 0;
        if (blocks.length == 0)
            return length;

        var cost = 0;
        var pairEnd = false; // the block can be the trail byte of a Kanji pair
        for (var block : blocks) {
            var byteCost = BYTE_COSTS[block.mode().ordinal()];
            if (block.pairStart() || pairEnd)
                byteCost = Math.min(byteCost, BYTE_COSTS[KANJI]);
            cost += block.length() * byteCost;
            pairEnd = block.pairStart();
        }
        return length + 4 + roundUpToBits(cost) / 6;
    }

    /**
     * Prepares the compaction of the specified data.
     * <p>
     * The data is not copied. The resulting segments refer to it, so it must be owned by the
     * library.
     * </p>
     * <p>
     * Kanji mode is used only if {@code considerKanjiMode} is {@code true}. As many scanners
     * assume that data in Kanji mode is Shift-JIS text, it should be enabled only if the data
     * really is Shift-JIS text.
     * </p>
     *
     * @param data              the data to encode
     * @param eci               the ECI designator, placed in a segment ahead of the data, or
     *                          {@link Eci#NONE} for no ECI segment
     * @param considerKanjiMode {@code true} if Kanji mode may be used
     * @return the compaction
     */
    static SegmentCompaction of(ByteSlice data, Eci eci, boolean considerKanjiMode) {
        return new SegmentCompaction(data, eci, considerKanjiMode);
    }

    /**
     * Prepares the compaction of the specified text.
     * <p>
     * The text is encoded as {@link DataSegment#encodeText} does, and Kanji mode is considered if
     * the Kanji strategy applies to the ECI designator actually used.
     * </p>
     *
     * @param text          the text to encode
     * @param eci           the ECI designator
     * @param charset       the character set to encode the text with, or {@code null} to derive it
     *                      from the designator
     * @param kanjiStrategy the Kanji strategy
     * @return the compaction
     */
    static SegmentCompaction ofText(String text, Eci eci, Charset charset, KanjiStrategy kanjiStrategy) {
        var encoded = DataSegment.encodeText(text, eci, charset);
        return new SegmentCompaction(ByteSlice.of(encoded.data()), encoded.eci(),
                kanjiStrategy.appliesTo(encoded.eci()));
    }

    /**
     * Returns the segments encoding the data with the shortest bit stream at the specified version.
     * <p>
     * The ECI segment, if any, comes first. The list is computed once per indicator band and then
     * shared by every caller asking for a version of that band, so it is unmodifiable.
     * </p>
     *
     * @param version the QR code version (1&ndash;40)
     * @return the segments
     */
    @Override
    public List<DataSegment> segmentsFor(int version) {
        var band = QrCodeParameters.indicatorBand(version);
        var segments = segmentsPerBand[band];
        if (segments == null) {
            segments = Collections.unmodifiableList(buildSegments(version));
            segmentsPerBand[band] = segments;
        }
        return segments;
    }

    /**
     * Builds the segments for the specified version.
     *
     * @param version the QR code version (1&ndash;40)
     * @return the segments, the ECI segment first
     */
    private List<DataSegment> buildSegments(int version) {
        if (blocks.length == 0)
            return eciSegment != null ? List.of(eciSegment) : List.of();

        var modes = assignModes(blocks, version);

        // Consecutive blocks assigned the same mode form a single segment, so the assigned modes
        // are counted first and the list never has to grow.
        var segments = new ArrayList<DataSegment>(countRuns(modes) + 1);
        if (eciSegment != null)
            segments.add(eciSegment);

        var offset = 0;
        var length = 0;
        for (var i = 0; i < blocks.length; i += 1) {
            length += blocks[i].length();
            if (i + 1 == blocks.length || modes[i + 1] != modes[i]) {
                segments.add(modes[i].newSegment(data.slice(offset, length)));
                offset += length;
                length = 0;
            }
        }

        return segments;
    }

    // region Blocks

    /**
     * Builds the blocks of consecutive bytes sharing the mode that encodes them most compactly on
     * their own.
     * <p>
     * A byte that can be part of a Kanji pair, as its lead or its trail byte, forms a block of its
     * own, so the mode assignment can pair it, or not, independently of its neighbours.
     * </p>
     *
     * @param data              the data to encode
     * @param considerKanjiMode {@code true} if Kanji mode may be used
     * @return the blocks, in the order of the data
     */
    private static Block[] buildBlocks(ByteSlice data, boolean considerKanjiMode) {
        var length = data.length();
        var blocks = new Block[length];
        var blockCount = 0;

        var runStart = 0;
        DataSegmentMode runMode = null; // the mode of the run being collected, or null if there is none
        var pairEnd = false; // the current byte can be the trail byte of a Kanji pair
        for (var i = 0; i < length; i += 1) {
            var b = data.at(i);
            var mode = singleByteMode(b);
            var pairStart = considerKanjiMode && i + 1 < length
                    && DataSegmentKanji.isShiftJisDoubleByte(b, data.at(i + 1));
            var single = pairStart || pairEnd;

            if (runMode != null && (single || mode != runMode)) {
                blocks[blockCount] = new Block(runMode, i - runStart, false);
                blockCount += 1;
                runMode = null;
            }

            if (single) {
                blocks[blockCount] = new Block(mode, 1, pairStart);
                blockCount += 1;
            } else if (runMode == null) {
                runMode = mode;
                runStart = i;
            }

            pairEnd = pairStart;
        }

        if (runMode != null) {
            blocks[blockCount] = new Block(runMode, length - runStart, false);
            blockCount += 1;
        }

        return blockCount == length ? blocks : Arrays.copyOf(blocks, blockCount);
    }

    /**
     * Returns the mode encoding the specified byte on its own in the fewest bits.
     * <p>
     * Numeric mode takes 3&frac13; bits per byte, alphanumeric mode 5&frac12; and binary mode 8,
     * which is the order the modes are tried in. Kanji mode encodes pairs of bytes only and is
     * left to the mode assignment.
     * </p>
     *
     * @param b the byte
     * @return the mode
     */
    private static DataSegmentMode singleByteMode(byte b) {
        if (DataSegmentNumeric.isNumeric(b))
            return DataSegmentMode.NUMERIC;
        if (DataSegmentAlphanumeric.isAlphanumeric(b))
            return DataSegmentMode.ALPHANUMERIC;
        return DataSegmentMode.BINARY;
    }

    /**
     * Counts the runs of equal modes.
     *
     * @param modes the modes, at least one
     * @return the number of runs
     */
    private static int countRuns(DataSegmentMode[] modes) {
        var count = 1;
        var previousMode = modes[0];
        for (DataSegmentMode currentMode : modes) {
            if (currentMode != previousMode) {
                count += 1;
                previousMode = currentMode;
            }
        }
        return count;
    }

    /**
     * A run of consecutive bytes sharing the mode that encodes them most compactly on their own.
     *
     * @param mode      the mode encoding the bytes most compactly on their own: numeric,
     *                  alphanumeric or binary
     * @param length    the number of bytes
     * @param pairStart {@code true} if the block is a single byte that forms a Kanji pair with the
     *                  byte of the next block
     */
    private record Block(DataSegmentMode mode, int length, boolean pairStart) {
    }

    // endregion

    // region Mode assignment

    /**
     * The modes a block can be encoded in, in the order the costs below are indexed in. It is the
     * declaration order of {@link DataSegmentMode}, so a mode's ordinal is its index.
     */
    private static final DataSegmentMode[] MODES = {
            DataSegmentMode.NUMERIC, DataSegmentMode.ALPHANUMERIC, DataSegmentMode.KANJI, DataSegmentMode.BINARY
    };

    /** The number of modes a block can be encoded in. */
    private static final int MODE_COUNT = MODES.length;

    /** The index of Kanji mode in {@link #MODES}. */
    private static final int KANJI = DataSegmentMode.KANJI.ordinal();

    /**
     * The bits per byte of each mode, in sixths of a bit so that every value is a whole number:
     * numeric 3&frac13;, alphanumeric 5&frac12;, Kanji 6&frac12; and binary 8.
     */
    private static final int[] BYTE_COSTS = { 20, 33, 39, 48 };

    /** A cost larger than any real one, standing for a mode that cannot encode a block. */
    private static final int INFINITY = Integer.MAX_VALUE / 2;

    /**
     * Assigns each block the mode of the segment encoding it, so that the bit stream is shortest.
     * <p>
     * For each block and each mode able to encode it, the shortest bit stream up to and including
     * the block is computed, either by continuing the segment of the previous block or by starting
     * a new segment, which adds a header. That is a shortest-path problem with one node per (block,
     * mode) pair, solved block by block. Which mode a step came from is recorded, so the assignment
     * is read back by walking the winning path backwards from the last block.
     * </p>
     * <p>
     * Kanji mode is the exception: it encodes a block only together with the block before it, the
     * two forming a pair, so its step spans two blocks and starts from the costs before the
     * earlier of them.
     * </p>
     * <p>
     * Costs are counted in sixths of a bit, since three of the four modes encode a byte in a
     * fractional number of bits. A segment's real length is the sum of its byte costs rounded up to
     * whole bits, so rounding up wherever a segment ends makes the cost exact.
     * </p>
     *
     * @param blocks  the blocks, each with the mode encoding it most compactly on its own
     * @param version the QR code version (1&ndash;40)
     * @return the mode of the segment encoding each block
     */
    private static DataSegmentMode[] assignModes(Block[] blocks, int version) {
        // A block of length 0 costs exactly the segment header (mode and character count indicator).
        var headerCosts = new int[MODE_COUNT];
        for (var m = 0; m < MODE_COUNT; m += 1)
            headerCosts[m] = 6 * MODES[m].headerLength(version);

        var blockCount = blocks.length;
        var earlierCosts = new int[MODE_COUNT]; // the shortest bit stream up to the block before the previous one, per mode
        var previousCosts = new int[MODE_COUNT]; // the shortest bit stream up to the previous block, per mode
        var costs = new int[MODE_COUNT]; // the shortest bit stream up to the current block, per mode
        var previousModes = new byte[blockCount * MODE_COUNT]; // the mode the step came from

        for (var i = 0; i < blockCount; i += 1) {
            var swap = earlierCosts;
            earlierCosts = previousCosts;
            previousCosts = costs;
            costs = swap;

            var block = blocks[i];
            for (var m = 0; m < MODE_COUNT; m += 1) {
                int[] fromCosts;
                boolean first;
                int dataCost;
                if (m == KANJI) {
                    if (i == 0 || !blocks[i - 1].pairStart()) {
                        costs[m] = INFINITY;
                        continue;
                    }
                    fromCosts = earlierCosts;
                    first = i == 1;
                    dataCost = 2 * BYTE_COSTS[KANJI];
                } else {
                    if (!canEncode(MODES[m], block.mode())) {
                        costs[m] = INFINITY;
                        continue;
                    }
                    fromCosts = previousCosts;
                    first = i == 0;
                    dataCost = block.length() * BYTE_COSTS[m];
                }

                if (first) {
                    costs[m] = headerCosts[m] + dataCost;
                    continue;
                }

                // Continue the segment of the previous step, which costs no header. It is tried
                // first and only beaten strictly, so it also wins a tie.
                var best = fromCosts[m] + dataCost;
                var bestPrevious = m;

                // Or end a segment of another mode and start a new one.
                for (var p = 0; p < MODE_COUNT; p += 1) {
                    var previousCost = fromCosts[p];
                    if (p == m || previousCost >= INFINITY)
                        continue;

                    var cost = roundUpToBits(previousCost) + headerCosts[m] + dataCost;
                    if (cost < best) {
                        best = cost;
                        bestPrevious = p;
                    }
                }

                costs[m] = best;
                previousModes[i * MODE_COUNT + m] = (byte) bestPrevious;
            }
        }

        // The cheapest mode for the last block ends the winning path; walk it back to the first block.
        var mode = 0;
        for (var m = 1; m < MODE_COUNT; m += 1) {
            if (roundUpToBits(costs[m]) < roundUpToBits(costs[mode]))
                mode = m;
        }

        var assigned = new DataSegmentMode[blockCount];
        var i = blockCount - 1;
        while (i >= 0) {
            var previousMode = previousModes[i * MODE_COUNT + mode];
            assigned[i] = MODES[mode];
            if (mode == KANJI) {
                i -= 1;
                assigned[i] = MODES[mode];
            }
            i -= 1;
            mode = previousMode;
        }
        return assigned;
    }

    /**
     * Rounds a cost in sixths of a bit up to whole bits, still counted in sixths.
     *
     * @param cost the cost, in sixths of a bit
     * @return the rounded cost, in sixths of a bit
     */
    private static int roundUpToBits(int cost) {
        return (cost + 5) / 6 * 6;
    }

    /**
     * Indicates whether a segment of the specified mode can encode a block of the specified mode.
     * <p>
     * Binary mode encodes every block. Alphanumeric mode additionally encodes a numeric block, as
     * the digits are part of its character set. Kanji mode encodes pairs of blocks rather than a
     * block, and {@link #assignModes} handles it without asking.
     * </p>
     *
     * @param segmentMode the mode of the segment
     * @param blockMode   the mode encoding the block most compactly on its own
     * @return {@code true} if the segment can encode the block
     */
    private static boolean canEncode(DataSegmentMode segmentMode, DataSegmentMode blockMode) {
        return segmentMode == DataSegmentMode.BINARY
                || segmentMode == blockMode
                || (segmentMode == DataSegmentMode.ALPHANUMERIC && blockMode == DataSegmentMode.NUMERIC);
    }

    // endregion
}
