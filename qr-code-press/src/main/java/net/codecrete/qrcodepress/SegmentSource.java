/*
 * QR Code Press
 *
 * Copyright (c) Manuel Bleichenbacher (MIT License)
 * https://github.com/manuelbl/qr-code-press
 */

package net.codecrete.qrcodepress;

import java.util.List;

/**
 * The segments of a payload, per version, as {@link VersionPlanner#plan} asks for them.
 * <p>
 * {@link SegmentCompaction} compacts a payload once per indicator band; a lambda returning a fixed
 * list serves segments set by the caller.
 * </p>
 */
@FunctionalInterface
interface SegmentSource {

    /**
     * Returns the segments to encode at the specified version.
     *
     * @param version the QR code version (1&ndash;40)
     * @return the segments, not to be modified
     */
    List<DataSegment> segmentsFor(int version);

    /**
     * Returns a lower bound of the bit length of the segments, at any version.
     * <p>
     * The planner skips an indicator band without asking for its segments where even this bound
     * exceeds the band's capacity. The bound 0 never skips a band.
     * </p>
     *
     * @return the lower bound, in bits
     */
    default int minimumLength() {
        return 0;
    }
}
