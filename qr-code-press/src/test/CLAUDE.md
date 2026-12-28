# Tests

Test strategy for QR Code Press. The rules about which test-resource directory may be
written by hand live in the root `CLAUDE.md`.

- **Verified data tests** (`VerifiedDataTest`, `VerifiedData`). 112 cases in
  `src/test/resources/verified/`, asserting the exact module layout, version, ECC and mask. The
  data has been verified once and is the baseline everything else is tested against.
  `VerifiedDataExport`, a Java program in the test tree, regenerates it, and
  `VerifiedDataExportTest` asserts that
  regenerating reproduces the committed bytes exactly, the whole of `verified/` with nothing
  subtracted, which is what the input split buys. That exporter runs the library under test, so
  re-running it re-derives the data rather than cross-checking it. The independent checks are the
  ZXing round-trip and the Reed-Solomon cross-check below.
- **ZXing round-trip** (`ZxingRoundTripTest`). Every generated QR code is decoded with
  `com.google.zxing:core` and must round-trip with zero errors corrected. A module-flip negative
  control proves the assertion has teeth.
- **Reed-Solomon cross-check** (`ReedSolomonTest`). ECC codewords against ZXing's independent
  `ReedSolomonEncoder`.
- **Render snapshots** (`SvgTest`, `PngTest`). Committed expected output in
  `src/test/resources/render/`, hand-made and hand-maintained; no exporter writes it. `RectangleTest`,
  `OutlineTest` and `awt.QrCodeGraphicsTest` pin no files and assert invariants instead — for the
  outlines, that rasterizing the polygons again, under the nonzero rule and the even-odd rule alike,
  reproduces exactly the dark modules of every verified case. Every rendered image is
  also decoded again, pixel by pixel and through ZXing's detector, which is what proves the quiet
  zone and scale land where a scanner expects them.
- **Specification tables** (`QrCodeParametersTest`). The transcribed ISO/IEC 18004 tables: sizes,
  codeword capacities, block counts and alignment pattern positions against ZXing, the format and
  version information against the BCH codes they encode.
- **Version selection** (`VersionPlannerTest`). Binary payloads of every length up to the version 40
  maximum, at each ECC level, must get the smallest version they fit into. There is no such sweep for
  the other modes.
- **Exhaustive oracle** (`SegmentCompactionTest.matchesExhaustiveOptimum`). Compaction claims the
  shortest bit stream of *any* segmentation, so it is held to a brute-force search over the
  segmentations of the bytes. The oracle shares neither the blocks, the cost model nor the length
  formulas of the code it checks, which is why the payloads are short enough to search exhaustively.
- **Stage fixtures**. Segment compaction, codewords, fixed patterns, mask patterns and the
  Structured Append split are each pinned against the verified test data, so a defect surfaces in the
  stage that caused it rather than six steps later as a wrong QR code. The split fixture is the only
  one whose payloads are not the texts in `input/texts/`. Those are too short for a sequence, so a
  case in `input/sequences.tsv` names a generator, a length and a seed that `RandomText` resolves.
