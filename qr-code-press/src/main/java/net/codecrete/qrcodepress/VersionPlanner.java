/*
 * QR Code Press
 *
 * Copyright (c) Manuel Bleichenbacher (MIT License)
 * https://github.com/manuelbl/qr-code-press
 */

package net.codecrete.qrcodepress;

import java.util.List;

/**
 * Chooses the segments, the version (size) and the error correction level of a QR code.
 * <p>
 * The smallest version that holds the data wins. At that version there is usually capacity left
 * over, as the versions come in discrete steps; boosting spends it on a higher error correction
 * level, which costs nothing in size and makes the QR code more robust.
 * </p>
 */
final class VersionPlanner {

    /** The error correction levels, in ascending order, as they are named to users. */
    private static final String ECC_LETTERS = "LMQH";

    /** The highest error correction level. */
    private static final int MAX_ECC = 3;

    private VersionPlanner() {
        // non-instantiable
    }

    /**
     * The segments, version and error correction level a QR code is to be built with.
     *
     * @param segments the segments to encode, as the segment source returned them for the version
     * @param version  the QR code version (1&ndash;40)
     * @param ecc      the error correction level (0&ndash;3)
     */
    record Plan(List<DataSegment> segments, int version, int ecc) {
    }

    /**
     * Plans the segments, version and error correction level of a QR code.
     * <p>
     * The segment source returns the segments to encode at a given version. It is asked once per
     * indicator band, with the band's first version in the range, walking the bands upwards from
     * the smallest acceptable version, and the walk stops at the first band holding a version the
     * segments fit into. Where the source returns the shortest segmentation for each band, the
     * version is therefore the smallest any segmentation of the payload allows, and a payload that
     * fits a version of the lowest band asks the source only once.
     * </p>
     *
     * @param segmentSource the segments to encode, per version; constant for a fixed list of segments
     * @param ecc           the error correction level (0&ndash;3); the minimum one if boosting
     * @param minVersion    the smallest acceptable version (1&ndash;40)
     * @param maxVersion    the largest acceptable version (1&ndash;40)
     * @param boostEcc      {@code true} to raise the error correction level as far as the chosen
     *                      version allows
     * @return the plan
     * @throws DataTooLongException if the data does not fit into a QR code of the specified range
     */
    static Plan plan(SegmentSource segmentSource, int ecc, int minVersion, int maxVersion,
            boolean boostEcc) {
        var first = minVersion;
        while (first <= maxVersion) {
            // The segments and their bit length are the same for all versions of a band.
            var band = QrCodeParameters.indicatorBand(first);
            var last = Math.min(QrCodeParameters.lastVersionOfBand(band), maxVersion);

            // Where not even the lower bound fits the band, the band is skipped uncompacted.
            if (segmentSource.minimumLength() <= QrCodeParameters.dataBitCapacity(last, ecc)) {
                var segments = segmentSource.segmentsFor(first);
                var bitLength = DataSegment.totalLength(segments, first);
                for (var version = first; version <= last; version += 1) {
                    if (fits(bitLength, version, ecc))
                        return new Plan(segments, version, boostEcc ? boostedEcc(bitLength, version, ecc) : ecc);
                }
            }

            first = last + 1;
        }

        throw new DataTooLongException(tooLongMessage(maxVersion, ecc));
    }

    /**
     * Returns the highest error correction level, starting from the specified one, that the
     * specified number of data bits still fits into at the specified version.
     * <p>
     * The bit length depends on the version, not on the error correction level, so the one the
     * version search settled on still applies.
     * </p>
     *
     * @param bitLength the number of data bits
     * @param version   the QR code version (1&ndash;40)
     * @param ecc       the minimum error correction level (0&ndash;3)
     * @return the error correction level
     */
    private static int boostedEcc(int bitLength, int version, int ecc) {
        while (ecc < MAX_ECC && fits(bitLength, version, ecc + 1))
            ecc += 1;
        return ecc;
    }

    /**
     * Indicates whether the specified number of data bits fits into a QR code of the specified
     * version and error correction level.
     *
     * @param bitLength the number of data bits
     * @param version   the QR code version (1&ndash;40)
     * @param ecc       the error correction level (0&ndash;3)
     * @return {@code true} if the data fits
     */
    private static boolean fits(int bitLength, int version, int ecc) {
        return bitLength <= QrCodeParameters.dataBitCapacity(version, ecc);
    }

    /**
     * Returns the letter naming the specified error correction level to users.
     *
     * @param ecc the error correction level (0&ndash;3)
     * @return the letter
     */
    static char eccLetter(int ecc) {
        return ECC_LETTERS.charAt(ecc);
    }

    /**
     * Returns the message for data exceeding the capacity of the version range.
     *
     * @param maxVersion the largest acceptable version (1&ndash;40)
     * @param ecc        the error correction level (0&ndash;3)
     * @return the message
     */
    private static String tooLongMessage(int maxVersion, int ecc) {
        // Naming the version is only a hint worth giving if the caller narrowed the range; at
        // version 40 the data is simply too long for a QR code at this error correction level.
        var level = eccLetter(ecc);
        return maxVersion < QrCodeParameters.MAX_VERSION
                ? "Data is too long to fit into a QR code with version " + maxVersion
                        + " and error correction level " + level + "."
                : "Data is too long to fit into a QR code with error correction level " + level + ".";
    }
}
