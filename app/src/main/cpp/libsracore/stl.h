/*
 * stl.h - reader for Roland-style ".STL" auto-accompaniment style/pattern
 * files, and a converter to the smf_t model from smf.h so a parsed .STL
 * can be written out as a standard .mid file.
 *
 * UNLIKE smf.h/smf.c (a straight implementation of the published MMA
 * "Standard MIDI Files 1.0" spec), THIS FORMAT IS UNDOCUMENTED. Most of the
 * per-record layout below was reverse-engineered by hex-analyzing the 138
 * sample .STL files shipped alongside this library (the "STL" directory,
 * *.STL files). The overall 384-slot addressing scheme (part / arrangement
 * / chord-type / explicit length table) was cross-checked against, and
 * matches exactly, an independently written Python analysis script the
 * user supplied ("stl_analyser.py", not copied from - only used to verify
 * offsets and grouping, then re-derived and re-implemented here in C from
 * that understanding). The event-type dispatch values (which b1 byte means
 * Program Change / Control Change / Pitch Bend / end-of-list) were cross-
 * checked against a blog post independently reverse-engineering the same
 * "G8"-signed format for a different (Roland BK7m-family) instrument -
 * https://peterjazz.com/blognew/2018/03/11/ak47m-project-part-4/ - read
 * for its Pascal record-layout description only, not copied from (this is
 * a from-scratch C99 implementation); every value it named was independently
 * confirmed against this project's own 138-file corpus before being relied
 * on. The tempo formula (see offset 20-21 below), the arrangement_code
 * names for codes 3/6, and the identification of b1 == 0x8A as a real,
 * named message type (see the b1 dispatch list below) came from the same
 * author's separate from-scratch reader project for a related Roland
 * format - https://github.com/std66/RolandStyleReader - read only for its
 * enum member names, doc-comment constants, and short documented formulas
 * (never its surrounding implementation logic, which was not otherwise
 * relied on). Each was independently confirmed against this project's own
 * corpus before being relied on: the tempo formula (every resulting BPM
 * value landed within a couple hundredths of a whole number, and matched
 * genre expectations - e.g. "MARCH*" styles decode to 120 BPM,
 * "*BALLAD*"/"*SLOW*" decode to 55-60, "HOUSE" decodes to 130 - and that
 * source's own reader independently reads the identical offset, byte
 * order and formula); the arrangement_code names for 3/6 (this corpus has
 * zero non-sentinel slots under either code across all 138 files, which a
 * 2-variation-vs-4-variation format split fully explains and nothing in
 * this corpus contradicts); and the 0x8A message-type identification
 * (matches this corpus's own already-observed constant-field pattern for
 * that byte). Two other candidate reuses from the SAME source were checked
 * against this corpus and REJECTED rather than adopted: a per-instrument
 * "MIDI channel" byte table (this corpus's own per-track tag byte - see
 * below - only partially matches it, so it was not used) and an alternate
 * Program Change field mapping (its Program field disagrees with the GM-
 * verified b4 reading already in use here - see the b1 dispatch list).
 * The correct playback order for the six arrangement sections ("Intro,
 * Original, Fill->Variation, Variation, Fill->Original, Ending" - swapping
 * the two Fill sections from what an earlier version of this library
 * assumed from the arrangement_code numeric order) and the human names
 * for the Ac1-Ac6 parts ("Backing 1"-"Backing 6", officially - "Ac1-Ac6"
 * is this library's own placeholder naming) came from a genuinely
 * first-party source: Roland's own "Style Converter" tool manual
 * (Copyright 2006-2007 Roland Corporation), which documents the SMF
 * authoring conventions this compiled .STL format was built from - not a
 * reverse-engineered community document. No other vendor spec or outside
 * source code was used. Confidence varies by field; see the per-field
 * comments and the "Confidence" section below.
 *
 * ------------------------------------------------------------------
 * File layout:
 *
 *   offset  0..17  : style name, ASCII, padded with spaces or NUL bytes
 *                     to 18 bytes. Always begins with the 2 literal
 *                     characters "G8" (verified: all 138 samples), then
 *                     the human-readable style name.
 *   offset 18      : 1 byte, always 120 (0x78) in all 138 samples. Not a
 *                     usable tempo (see offset 20 below); meaning unresolved.
 *   offset 19      : 1 byte, always 0 in all 138 samples. Never seen to
 *                     vary; label "channel" (as a MIDI channel override)
 *                     is a guess by the source analysis script, unconfirmed.
 *   offset 20..21  : TEMPO, as a big-endian uint16 divisor: reading the two
 *                     bytes as one 16-bit big-endian value D (D = byte20*256
 *                     + byte21 - NOT little-endian), tempo_bpm = round(500000
 *                     / D). Verified across the whole 138-file corpus: every
 *                     resulting value lands within a couple hundredths of a
 *                     whole number (i.e. D was clearly chosen as
 *                     round(500000/intended_bpm) when the style was authored),
 *                     the range across the corpus is a musically sane 55-212
 *                     BPM, and specific styles land exactly where their genre
 *                     name implies - "MARCH1"/"MARCH2" both decode to 120 BPM
 *                     (the standard march tempo), "P_BALLAD" to 55, "P_SLOW"
 *                     to 60, "HOUSE" to 130, "DIXIE" to 180, "CHACHA1" to 121.
 *                     stl_to_smf() uses this exact value (see STL_TEMPO_DIVISOR_CONST).
 *                     An earlier version of this library, before this formula
 *                     was found, used a single fixed ear-calibrated 72 BPM
 *                     for every file - replaced now that a real per-file
 *                     value is known.
 *   offset 22..23  : uint16 LE, always 120 (0x0078) in all 138 samples.
 *                     Not used by this library; exposed nowhere.
 *   offset 24..55  : 16 x (nn, dd) byte pairs - time signatures, one per
 *                     "section" slot. nn/dd follow the exact same convention
 *                     as the SMF Time Signature meta-event (dd is the
 *                     denominator's power-of-two exponent): verified by
 *                     cross-checking that files named *WALTZ* show (03,02)
 *                     = 3/4 and plain 4/4 styles show (04,02). All 16
 *                     entries are identical within every sample file seen.
 *   offset 56..57  : 2-byte value, seen as 00 03 in every sample. Purpose
 *                     unknown; treated as a fixed marker, not validated.
 *
 *   offset 58..1593    (384 x uint32 LE): the ADDRESS TABLE. Entry nr is
 *     either a sentinel meaning "this slot is unused", or a byte offset
 *     elsewhere in the file where a track's data begins. Seven different
 *     sentinel values have been found, depending on which export tool
 *     wrote the file: 0x0A00418C in the smaller, older (1998) exports,
 *     0x8C0A6F4C in the larger, newer (2014) exports of the same style
 *     content (both from this project's original 138-file corpus); plus
 *     0xFFFFFFFF, 0x004227C8, 0x0A0074AC, and 0x0A005788, found in a
 *     second, later-added 70-file corpus ("STL2") from a visibly
 *     different export era/tool; plus 0x50617520 (readable as ASCII
 *     "Pau " - almost certainly leaked uninitialized-buffer content from
 *     whatever tool wrote these files, not a deliberately chosen constant),
 *     found in a third, later-added 45-file corpus ("STL5", Portuguese/
 *     Brazilian style names) from yet another visibly different export
 *     era/tool. Every file in all three corpora uses exactly one of these
 *     seven values, consistently, for every unused slot - never a mix of
 *     two within the same file.
 *
 *     Separately, 4 of the 45 STL5 files have exactly one non-sentinel
 *     slot each whose address, while in-range, points at a run of garbage
 *     bytes (seen: all-zero padding, then a few bytes that don't decode as
 *     a plausible record) BEFORE the slot's real, well-formed track data
 *     actually begins. The garbage run's length is not constant (740, 678,
 *     24, and 570 bytes across the 4 cases) and doesn't match any other
 *     field in the file, so there's no verified rule for skipping it -
 *     this looks like genuine data corruption in this particular
 *     (evidently less carefully produced) batch, not a structural
 *     convention, and this library makes no attempt to recover these 4
 *     slots; stl_load_memory() fails outright for a file containing one
 *     (STL_ERR_FORMAT), same as for a truly out-of-range address.
 *   offset 1594..2361  (384 x uint16 LE): the DECLARED LENGTH table. The
 *     low byte of entry nr encodes the slot's declared length as
 *     `2*bars - 1` (so it's always odd when meaningful), where one "bar"
 *     is a FIXED 480-tick unit (4 beats at the 120-PPQN this library uses
 *     throughout - independent of the file's own time signature; verified
 *     on a 2/4 style where using the file's actual beats-per-bar produced
 *     a systematic 2x error, while the fixed-480-tick reading matched).
 *     Decoded as declared_bars = (low_byte+1)/2 when low_byte is odd (94.6%
 *     of all non-sentinel slots in the corpus); left undetermined (-1)
 *     otherwise. Cross-checked against independently-summed note deltas
 *     for every non-sentinel slot in the corpus: the actual note content
 *     fits within the declared length 99.79% of the time. Usually
 *     identical across every slot referencing one physical track (i.e. one
 *     declared length per arrangement section) but NOT always - "Ending"
 *     arrangement slots frequently declare a different length per part,
 *     and occasionally per chord type, matching those parts' genuinely
 *     different note content length in that section. The high byte is
 *     NOT explained by declared length alone (two chord-type slots with
 *     the same low byte/declared length were seen with very different
 *     high bytes) and is left undecoded.
 *   offset 2362..3129  (384 x uint16 LE): the LENGTH TABLE. Entry nr gives
 *     the byte length of the track whose address is in the address table
 *     at the same index nr - i.e. the track spans
 *     [address_table[nr], address_table[nr] + length_table[nr]). Verified
 *     exactly against independently-inferred lengths (next distinct
 *     address in the table minus this one) for every slot checked.
 *
 *   There are exactly 384 = 8 parts x 8 arrangement-codes x 2 (basic/
 *   advanced) x 3 chord-types slots, addressed as:
 *
 *       nr = part*48 + arrangement_group*3 + chord_type
 *       arrangement_group = arrangement_code + (advanced ? 8 : 0)   (0-15)
 *
 *   part (nr / 48): 0=drums, 1=bass, 2..7=ac1..ac6 (6 general-purpose
 *   accompaniment parts - chord/pad/phrase instruments). "Ac1"-"Ac6" is
 *   this library's own placeholder naming; Roland's "Style Converter"
 *   manual (see the file header comment) gives their official names as
 *   "Backing 1" through "Backing 6" (with "Backing bass" and "Backing
 *   drums" for the other two parts). Verified: the per-record "tag" byte
 *   (see below) changes exactly at every part boundary computed this way,
 *   for every file in the corpus.
 *
 *   arrangement_code (0-7, low 3 bits of the arrangement_group): 0=intro,
 *   1=original ("main" variation), 2=variation, 3=variation2,
 *   4=fill-to-original, 5=fill-to-variation, 6=fill-to-variation2, 7=ending
 *   (codes 3 and 6 named from an external independent source - see the file
 *   header comment - matching the naming pattern of 2/5: a second variation
 *   and the fill leading into it). Verified: codes 3 and 6 have ZERO
 *   non-sentinel slots anywhere in this project's 138-file corpus (checked
 *   exhaustively, 13712 tracks total) - consistent with that same source
 *   describing a "2 variation" vs. "4 variation" STL sub-format split, and
 *   every sample file here being the 2-variation kind. Exposed as
 *   STL_ARR_CODE3 / STL_ARR_CODE6 since no file in the corpus exercises them
 *   and their behavior (e.g. whether they'd fit the same linear-walkthrough
 *   handling as codes 2/5) has not been observed, only their names.
 *
 *   chord_type (nr % 3): 0=Major, 1=minor, 2=seventh. Many part/arrangement
 *   combinations use the IDENTICAL address for all 3 chord types (chord-
 *   invariant parts like drums don't need separate harmonic variants);
 *   this library still records the specific chord_type of whichever slot
 *   first referenced a given physical track, for labeling purposes only.
 *
 * Each track (the bytes at [address, address+length)) is a run of 6-byte
 * records:
 *
 *     [ delta ][ b1 ][ tag ][ b3 ][ b4 ][ b5 ]
 *
 * `delta`, read naively as "ticks since the previous record", is off by
 * one record: a record's OWN delta does not place ITS OWN payload - it is
 * the gap held BEFORE THE NEXT record takes effect. So a record must be
 * attributed at the tick accumulated from every record before it (own
 * delta NOT yet added), and only afterwards does its own delta advance the
 * running clock for whatever comes next - a plain 0x80 filler record
 * included, since it carries no payload of its own but still must advance
 * the clock the same way a real event does. This is what makes the 0x80
 * "no-op" records load-bearing rather than pure padding (see below): since
 * one byte can only encode 0-255, a true gap of 255 or more between two
 * real events is spread across a chain of 0x80 filler records - as many
 * 255s as needed, the last carrying the remainder (or a further 255 if the
 * gap is an exact multiple, never a trailing 0) - immediately AFTER the
 * real event whose forward gap they complete. Ground-truth-verified: a
 * synthetic MIDI file with a set of hand-authored gaps of every size from
 * 254 up to 5000 ticks was compiled by the real, official StlConv.exe
 * (under Wine) and the resulting records were decoded byte-for-byte against
 * the known-true tick of every authored event - 32/32 exact matches, zero
 * exceptions, across two independent record types (Control Change and
 * Note) - see RENG_STL.md. Getting this ordering backwards (attributing a
 * record's payload AFTER adding its own delta, as an earlier version of
 * this library did) is invisible for any single small gap in isolation,
 * but desyncs every later event once a gap of 255+ ticks appears anywhere
 * in the track - which turned out to be nearly the entire corpus (206 of
 * 208 files, 22448 occurrences) - and was the root cause of a long-standing,
 * hard-to-pin-down "the beat feels off" complaint about converted output.
 * This also confirms that EVERY record consumes delta, not just notes:
 * Control Change and Pitch Bend runs are commonly interleaved with note
 * records throughout a track (e.g. a Control Change value ramping smoothly
 * from 0 to 127 and back, or a Pitch Bend run with a smoothly changing
 * 14-bit value, both spread across many records with small deltas - not
 * just a handful of records at the track's start); a parser that only
 * advances its tick position on NOTE records will progressively desync
 * every later note in the track.
 *
 * `tag` (byte 2) is constant across every record in one track (except the
 * terminator, see below); it matches the part derived from the 384-slot
 * addressing above (verified across the whole corpus, zero exceptions),
 * so it's redundant with the slot-derived part but kept as an independent
 * cross-check field.
 *
 * `b1` dispatches the rest of the record. Every b1 value that appears
 * anywhere in this project's 138-file corpus is listed here (verified
 * exhaustively - no unlisted value was found):
 *
 *   - b1 < 0x80: a NOTE record. b1 = MIDI note number (verified:
 *     0-127 in every sample, no exceptions). b3 = velocity, 0-127 for the
 *     record that actually starts a note (see the continuation mechanism
 *     below for the records where it isn't). b5 = gate length in ticks,
 *     0-255 in each individual raw record (e.g. bass notes were seen with
 *     gate only slightly shorter than the delta to the next note, i.e.
 *     legato, matching a real bass performance) - but see below, since a
 *     note's TRUE total duration can exceed 255 ticks.
 *
 *     b4 bit 0x80 ("continuation"): a note whose true gate exceeds 255
 *     ticks (more than one raw record can hold) is split into a chain: the
 *     first record has bit 0x80 clear and a real b3/b5, but b5 == 255
 *     (saturated - "at least this long, more to come"); every following
 *     record for the SAME note number has bit 0x80 SET and b5 == 255 again
 *     (verified: bit 0x80 set implies b5 == 255 in every one of 41172
 *     matching records across the corpus, and conversely bit 0x80 is
 *     always clear whenever b5 != 255, zero exceptions either way) until a
 *     final record for that note has bit 0x80 clear again and a real,
 *     non-255 b5 - the chain's true total gate. Because bit 0x80 turns out
 *     to be entirely redundant with b5 == 255 (see above), this library's
 *     parser doesn't need to inspect it at all: it merges a chain purely
 *     by tracking, per note number, whether a note is currently "open"
 *     (its last-seen b5 was 255) - any further record for that same note
 *     number, whatever its own fields, extends or closes that open note;
 *     a record for a note that ISN'T currently open always starts a new
 *     one. stl_note_t.gate is the reconstructed total, which can be any
 *     size, not just 0-255 - see stl_note_t. A continuation record's own
 *     b3 is NOT meaningful velocity data (it varies while the chain's
 *     actual velocity, from the first record, stays fixed) and is ignored.
 *
 *     b4 bits 0x40 and 0x08 appear independently of bit 0x80 (i.e. on both
 *     head and continuation records) and remain undecoded; exposed as-is
 *     in the merged note's flags field, with bit 0x80 cleared.
 *   - if b1 == 0x8F: end-of-track marker. Its own tag/b3/b4/b5 fields are
 *     NOT reliable (seen both matching the track's tag and hardcoded to
 *     0) and are ignored.
 *   - b1 == 0x8F: end-of-track marker. Its own tag/b3/b4/b5 fields are NOT
 *     reliable (seen both matching the track's tag and hardcoded to 0) and
 *     are ignored.
 *   - b1 == 0xE5: Program Change, program number = b4 (verified against
 *     the General MIDI program list: e.g. tracks whose notes are all in
 *     the bass register consistently show program 32-39, the GM "bass"
 *     family). NOT always the first record in a track and not always
 *     exactly one per track (62% of tracks have exactly one, the rest have
 *     0, 2, or a handful more, scattered through the track like Control
 *     Change/Pitch Bend - see stl_ctrl_event_t) - a mid-performance
 *     instrument change. b3 in this record is not converted to anything;
 *     it holds a small value (2, 3, or 4 in every occurrence checked) whose
 *     purpose is unresolved. An external independent source (see the file
 *     header comment) reads its own Program field from what corresponds to
 *     this project's b3, with b4 read as a Bank Select MSB instead - that
 *     reading does NOT hold up against this corpus (b3's small 2-4 values
 *     would misclassify every bass track as a piano-family instrument,
 *     contradicting the GM-verified b4 reading above), so it was checked
 *     and rejected rather than adopted.
 *   - b1 == 0xE6: Control Change, controller number = b4, value = b5
 *     (verified against GM: (10,64)=Pan center, (11,~100-105)=Expression,
 *     (91,*)=Reverb Send, (93,*)=Chorus Send were seen repeatedly at the
 *     start of nearly every track - but also seen as long smoothly-ramping
 *     runs spread through a track's whole duration, e.g. a Modulation
 *     Wheel (CC1) swell from 0 up to 127 and back down - a real-time
 *     performance controller curve, not just initial patch setup).
 *   - b1 == 0xEB: Pitch Bend. b4 = LSB, b5 = MSB of the standard 14-bit
 *     MIDI pitch bend value (0-16383, center 8192) - verified: decoding
 *     consecutive small-delta runs this way produces smoothly changing
 *     values in a plausible bend range, e.g. a steady downward sweep. b3
 *     is unused (0 in every occurrence seen). This is common - 46705
 *     occurrences across the corpus, more than Program Change - so
 *     misreading it as a generic Control Change (as an earlier version of
 *     this library did) pollutes the output with garbage CC messages on
 *     every one of them.
 *   - b1 == 0xEA: NRPN (Non-Registered Parameter Number): b3 = NRPN MSB,
 *     b4 = NRPN LSB, b5 = data entry value - a standard MIDI mechanism
 *     normally sent as 4 chained Control Change messages (CC99/98/6/38).
 *     Rare (70 occurrences across the corpus) and this library does not
 *     know which synth parameter any specific NRPN number controls, so it
 *     is recognized (to consume its delta and avoid being misread as a
 *     Control Change) but not converted to any output event.
 *   - b1 == 0x80: a pure delta-continuation filler, not an event of its
 *     own (seen in the corpus 15047 times; all of a 0x80 record's remaining
 *     fields are 0, consistent with carrying no payload). Its purpose -
 *     letting a single-byte delta field span a real gap of 255+ ticks by
 *     chaining as many of these as needed after the preceding real event -
 *     is ground-truth-confirmed (see the `delta` field description above
 *     and RENG_STL.md); no output event is produced for it, but its delta
 *     MUST still be consumed to keep the running tick position correct for
 *     every later record. Also unidentified in the external blog post
 *     above (its author flags it "data??") - that source's own parser
 *     doesn't handle it either, which is consistent with delta=255 chains
 *     being pervasive but easy to overlook without a ground-truth check.
 *   - b1 == 0x8A: named "Adaptive Chord Voicing" by an external independent
 *     source (see the file header comment - a real, documented message
 *     type there, not a guess), seen in the corpus 380 times with b4/b5 a
 *     constant 0x80/0x80 in every occurrence. That source's own class for
 *     this message type carries no further decoded fields either, so what
 *     the payload actually controls remains unknown. Unlike the other
 *     recognized-but-unconverted cases here (NRPN, 0x80), THIS one is kept
 *     by the reader rather than merely having its delta consumed: since
 *     it's a real, named event type and not filler, each occurrence is
 *     recorded into the track's stl_acv_event_t array (raw b3/b4/b5, tick-
 *     stamped like a note) so it's still visible to anything reading the
 *     parsed stl_file_t, even though stl_to_smf() has nothing decodable to
 *     convert it into and ignores the array entirely. (This is the message
 *     name that an earlier version of this library had mistakenly borrowed
 *     for the b4 bit-0x80 note-continuation mechanism instead - see the
 *     Confidence Summary.)
 *   - any OTHER b1 >= 0x80 (not observed in this project's corpus): falls
 *     back to the pre-exhaustive-cataloging heuristic (Program Change if
 *     b3 == 3, else Control Change) rather than erroring, for forward
 *     compatibility with STL files this library hasn't been validated
 *     against.
 *
 * Confidence summary:
 *   HIGH   - the six-arrangement-section playback order used by
 *            stl_to_smf() ("Intro, Original, Fill->Variation, Variation,
 *            Fill->Original, Ending") and the official names for the
 *            Ac1-Ac6 parts ("Backing 1"-"Backing 6"): both come directly
 *            from Roland's own "Style Converter" tool manual, a
 *            first-party source, not reverse-engineered. Replaces an
 *            earlier version of this library's own guessed order (the
 *            two Fill sections swapped), which had no such source.
 *   HIGH   - the 384-slot address/length table layout and the part /
 *            arrangement / chord-type decomposition of its index: matches
 *            an independent analysis exactly (part boundaries verified
 *            against the per-record tag byte for every file; lengths
 *            verified against independently-inferred track boundaries).
 *   HIGH   - note number, Program Change, Control Change semantics:
 *            validated by matching independently-known GM standard
 *            note/program/CC numbers, not just internal self-consistency.
 *   HIGH   - the b4 bit-0x80 continuation mechanism and the resulting
 *            merged note gate/velocity: the bit-0x80-implies-b5==255
 *            correlation (and its converse) holds with zero exceptions
 *            across the whole corpus. This was previously misdiagnosed as
 *            a separate, undecoded "adaptive chord voicing" note subtype
 *            (a term borrowed from an unrelated project without properly
 *            verifying it applied here) causing rapid, unmusical note
 *            retriggering roughly every 255 ticks in the harmonic
 *            accompaniment parts where it's concentrated - merging the
 *            chains removes that artifact.
 *   HIGH   - the declared-length table at offset 1594: low byte decodes as
 *            2*bars-1 in a fixed 480-tick ("always 4/4") unit; verified
 *            against independently-summed note deltas for every
 *            non-sentinel slot in the corpus (99.79% match rate).
 *   HIGH   - the b1 event-type dispatch (0xE5/0xE6/0xEB/0xEA/0x80/0x8A) and
 *            Pitch Bend's b4/b5 14-bit encoding: cross-checked against an
 *            external independent source (see the file header comment)
 *            and then independently confirmed against this project's own
 *            corpus (every b1 value found is accounted for; Pitch Bend's
 *            decoded values form plausible smooth curves). An earlier
 *            version of this library treated every non-Program-Change
 *            special record as Control Change, misreading 46705 Pitch
 *            Bend occurrences as garbage CC messages - fixed.
 *   HIGH   - that `delta` is consumed by every record, not just notes:
 *            Control Change and Pitch Bend runs are commonly interleaved
 *            with notes throughout a track's whole duration, not just at
 *            its start. An earlier version of this library only advanced
 *            its tick position on note records, silently dropping every
 *            Control Change/Pitch Bend record's delta and desyncing every
 *            later note in the track - fixed.
 *   HIGH   - that a record's own delta places the NEXT record, not itself:
 *            a record must be attributed at the tick accumulated from
 *            everything before it, and only afterwards does its own delta
 *            (and any 0x80 filler chain immediately following it) advance
 *            the clock for what comes next. This is the strongest-evidenced
 *            finding in this whole file: verified via a controlled ground-
 *            truth experiment (a synthetic MIDI file with hand-authored
 *            gaps of every size from 254 to 5000 ticks, compiled by the
 *            real, official StlConv.exe itself, not this library) with
 *            32/32 exact tick matches across two independent record types
 *            and zero exceptions - see the `delta` field description above
 *            and RENG_STL.md. An earlier version of this library attributed
 *            each record's payload AFTER adding its own delta instead,
 *            which is invisible for an isolated small gap but silently
 *            desyncs every event after the first gap of 255+ ticks
 *            anywhere in a track - present in 206 of this project's 208
 *            files (22448 occurrences) - and was the root cause of a long-
 *            standing "the beat feels off" complaint that earlier passes
 *            of this project had investigated and failed to explain.
 *   HIGH   - the offset 20..21 tempo formula (big-endian divisor,
 *            tempo_bpm = round(500000/divisor)): every value in the corpus
 *            lands within hundredths of a whole number, the resulting
 *            range (55-212 BPM) is musically sane, specific genre-named
 *            styles land on their expected tempo exactly (MARCH*->120,
 *            HOUSE->130, DIXIE->180, P_BALLAD->55), AND an external
 *            independent source's own reader reads the identical offset,
 *            the identical big-endian byte order, and the identical
 *            500000/divisor formula (found after this project had already
 *            derived and corpus-verified the same formula independently).
 *            Replaces an earlier version of this library's single fixed
 *            ear-calibrated 72 BPM used for every file.
 *   HIGH   - that a part whose declared_bars is shorter than a segment's
 *            length should just play once and go quiet for the rest of the
 *            segment, NOT loop to fill it. An earlier version of this
 *            library repeated such a part's content instead, reasoning
 *            from a corpus-wide 89.8% clean-divisor rate between mixed
 *            declared lengths in the same segment - but checking the parts
 *            that would actually get repeated found 88.84% of them have
 *            real note content that already overshoots their OWN declared
 *            length (by up to about half that length), which a recording
 *            meant to tile cleanly wouldn't do; repeating them collided
 *            each repetition's start with the still-sounding tail of the
 *            previous one. The clean-divisor rate turns out to be better
 *            explained as a side effect of bar counts being drawn from a
 *            small common set (1/2/4/6/8, which frequently divide each
 *            other) than as evidence of an intended loop.
 *   MEDIUM - arrangement codes 3 and 6 are "Variation2" / "Fill->Variation2"
 *            (named by an external independent source) and belong to a
 *            4-variation STL sub-format never seen in this corpus (every
 *            code-3/6 slot in all 138 files is unused) - the names are
 *            corpus-consistent (zero slots to contradict them) but their
 *            actual playback behavior has never been observed directly.
 *   MEDIUM - that b1 == 0x8A is a real, named "Adaptive Chord Voicing"
 *            message type (per an external independent source) rather than
 *            filler - but that source doesn't decode its payload either, so
 *            stl_to_smf() still has nothing to convert it into. Recorded
 *            as raw stl_acv_event_t entries by the reader regardless (see
 *            stl_track_t::acv_events), unlike the 0x80/NRPN no-op cases.
 *   LOW    - the declared-length table's high byte, the header's offset
 *            18/19 fields, the b4 bits 0x40/0x08 (independent of the 0x80
 *            continuation bit), the Program Change record's b3 field
 *            (small values 2-4 seen; an external source's differing
 *            interpretation of this byte was checked and rejected - see
 *            above), and NRPN's target parameter.
 *
 * None of this has been cross-checked against real Roland hardware output or
 * vendor documentation - only against the sample files, an independently
 * written analysis script, an independent blog post and an independent
 * from-scratch reader project both reverse-engineering the same format for
 * a different instrument, and General MIDI's published note/program/CC
 * tables. Treat stl_to_smf() output as a best-effort approximation, not a
 * guaranteed-faithful conversion.
 */
#ifndef STL_H
#define STL_H

#include <stddef.h>
#include <stdint.h>

#include "smf.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef enum {
    STL_OK         = 0,
    STL_ERR_ARG    = -1,
    STL_ERR_MEMORY = -2,
    STL_ERR_IO     = -3,
    STL_ERR_FORMAT = -4,

    /* stl_to_smf_sra1() only: this file doesn't meet stage 1's documented
       preconditions (any Fill-type segment longer than 1 bar, Main
       A/B/C/D's LCM over 16 bars, a Main segment where some part's
       declared_bars doesn't evenly divide the segment's bar count, or
       IntroA/B/C/D or EndingA/B/C/D disagreeing in bar count/presence
       between the three chords) - see RENG_STL.md's "Fill 超過 1 小節 +
       Main 最小公倍數 >16 + Main 空白非倍數" union/intersection table
       (19 known files) and the Intro/Ending cross-chord rule added after
       it. Rejected rather than guessed at, per this library's stance
       elsewhere. */
    STL_ERR_IRREGULAR = -5
} stl_status_t;

const char *stl_strerror(stl_status_t code);

#define STL_NUM_TIMESIG 16
#define STL_NUM_PARTS   8
#define STL_NUM_SLOTS   384 /* STL_NUM_PARTS * 8 arrangement-codes * 2 (basic/advanced) * 3 chords */

typedef enum {
    STL_PART_DRUMS = 0,
    STL_PART_BASS  = 1,
    STL_PART_AC1   = 2,
    STL_PART_AC2   = 3,
    STL_PART_AC3   = 4,
    STL_PART_AC4   = 5,
    STL_PART_AC5   = 6,
    STL_PART_AC6   = 7
} stl_part_t;

/* See the "arrangement_code" doc above: 3 and 6 are named "Variation2" and
   "Fill->Variation2" by an external source, but every slot under either
   code is unused (sentinel) in this project's whole 138-file corpus. */
typedef enum {
    STL_ARR_INTRO        = 0,
    STL_ARR_ORIGINAL     = 1,
    STL_ARR_VARIATION    = 2,
    STL_ARR_CODE3        = 3,
    STL_ARR_FILL_TO_ORIG = 4,
    STL_ARR_FILL_TO_VAR  = 5,
    STL_ARR_CODE6        = 6,
    STL_ARR_ENDING       = 7
} stl_arrangement_t;

typedef enum {
    STL_CHORD_MAJOR   = 0,
    STL_CHORD_MINOR   = 1,
    STL_CHORD_SEVENTH = 2
} stl_chord_t;

/* Human-readable label helpers, e.g. for building track names. Never
   return NULL. */
const char *stl_part_name(stl_part_t part);
const char *stl_arrangement_name(stl_arrangement_t arr);
const char *stl_chord_name(stl_chord_t chord);

/* Decodes stl_file_t::tempo_divisor into a real tempo in BPM - see the
   offset-20..21 file layout comment above. */
int stl_tempo_bpm(uint16_t tempo_divisor);

/* A Program Change / Control Change / Pitch Bend event, timestamped like a
   note (see stl_note_t) since these are commonly interleaved with notes
   throughout a track, not confined to its start - see the b1 dispatch
   list in the file layout comment above. */
typedef enum {
    STL_CTRL_PROGRAM_CHANGE = 0, /* data1 = GM program number, data2 unused */
    STL_CTRL_CONTROL_CHANGE = 1, /* data1 = CC number, data2 = value */
    STL_CTRL_PITCH_BEND     = 2  /* data1 = LSB, data2 = MSB of the 14-bit value */
} stl_ctrl_kind_t;

typedef struct {
    uint32_t tick;    /* absolute tick position within this track, from its own start */
    stl_ctrl_kind_t kind;
    uint8_t data1;
    uint8_t data2;
} stl_ctrl_event_t;

/* A raw "Adaptive Chord Voicing" event (b1 == 0x8A - see the b1 dispatch
   list in the file layout comment above). Its payload is not decoded by
   this library (nor by the external source that named it), so there is
   nothing meaningful to convert into a MIDI event - stl_to_smf() ignores
   these entirely. The reader still records them (rather than silently
   discarding them like the still-unidentified 0x80 no-op) since it IS a
   real, named event type, not filler; b3/b4/b5 are kept as raw record
   bytes for whenever the payload gets decoded.

   All three payload bytes are CONSTANT across every single occurrence in
   this project's whole corpus (1087 events total, STL+STL2+STL5 - see
   RENG_STL.md's "使用者追問:ACV 是不是用來標示 PAD 性質" section): b3=0,
   b4=0x80, b5=0x80, with zero exceptions. Since there is no byte-level
   variation at all, none of these three bytes can be a value that
   toggles between two or more states (e.g. a "is this a sustained/pad
   voicing" flag) - whatever this event means, the information has to be
   in the fact that it occurs (and where/when), not in any byte value
   it carries. A statistical correlation WAS found between a track having
   any ACV event at all and that track's own notes being much longer than
   average (median note gate ~361 ticks with ACV present vs ~67 ticks
   without, across 24932 non-Drums tracks) - consistent with the
   "Adaptive Chord Voicing" name describing a sustained/pad-style playing
   mode, triggered by the event's mere presence/position rather than by
   decoding its (constant) payload - but this remains a statistical
   association, not a decoded meaning.

   Further supporting a TRACK-level-attribute reading over a "random
   live-performance event" one: every single one of the 1087 events sits
   at tick == 0 of its own track (100%, zero exceptions) - never
   scattered mid-performance the way a real Control Change/Pitch Bend
   run is - and a track's ACV presence/absence is 99.92% consistent
   across all three chord copies of the exact same (part, arrangement,
   basic/advanced, container) segment (8355/8362 comparable groups; the
   7 exceptions are all the same part, `Ac5`, in just 2 files, always
   absent for Major and present for minor/7th - see RENG_STL.md). So
   while it's encoded using the same 6-byte record format as Program
   Change/Control Change, it behaves like a once-per-track declaration
   (closer in spirit to Program Change's "this segment uses instrument
   X" than to a CC ramp's continuously-varying data), not a scattered or
   randomly-timed event. */
typedef struct {
    uint32_t tick;    /* absolute tick position within this track, from its own start */
    uint8_t b0;       /* the record's own delta - NOT part of the ACV payload; kept so
                          the complete 6-byte record can be reported verbatim.  Corpus:
                          0x00 (992x) or 0xFF (117x) - the only byte that ever varies */
    uint8_t b2;       /* the track tag byte - observed as a constant 0 in all 1109
                          occurrences across the 425-file corpus */
    uint8_t b3;       /* observed as a constant 0 in every occurrence in this corpus */
    uint8_t b4;       /* observed as a constant 0x80 in every occurrence in this corpus */
    uint8_t b5;       /* observed as a constant 0x80 in every occurrence in this corpus */
} stl_acv_event_t;

/* One note event, already merged from any "continuation" records the raw
   format used to represent a duration too long for one record - see the
   b4 bit-0x80 "continuation" mechanism in the file layout comment above.
   See "Confidence summary" above regarding velocity/gate. */
typedef struct {
    uint32_t tick;        /* absolute tick position within this track, from its own start */
    uint8_t note;         /* MIDI note number, 0-127 */
    uint8_t velocity;     /* 0-127, clamped (see header comment); taken from
                              the record that started this note, continuation
                              records' own b3 byte is not meaningful velocity
                              and is ignored */
    uint32_t gate;        /* duration in ticks - the sum of every chained
                              continuation record's contribution, so this can
                              exceed the 0-255 range any single raw record
                              could represent */
    uint8_t flags;        /* the head record's b4 byte with bit 0x80 (the
                              continuation marker, already consumed during
                              merging) cleared - remaining undecoded bits
                              0x40/0x08 exposed as-is */
} stl_note_t;

typedef struct {
    uint32_t file_offset;  /* byte offset of this track in the source file (diagnostic) */
    uint32_t length;        /* byte length of this track, from the explicit length table */
    uint8_t tag;             /* per-track part identifier read from the records themselves;
                                 redundant with `part` below, kept as a cross-check */

    /* Identity of the FIRST address-table slot (in table order) that
       referenced this physical track - for labeling only; the same track
       is often shared by several slots (see file layout comment above). */
    stl_part_t part;
    stl_arrangement_t arrangement;
    int advanced;            /* 0 = basic, 1 = advanced variant of `arrangement` */
    stl_chord_t chord;

    /* Declared length, in fixed 480-tick ("always 4/4") bars, from the
       FIRST slot that referenced this track - see the offset-1594 file
       layout comment above. -1 if that slot's declared-length byte didn't
       decode cleanly (rare - see stl.h). Other slots sharing this same
       physical track occasionally declare a different length (seen mostly
       for "Ending" arrangement slots) - check stl_file_t::slots directly
       if you need the length as declared by a SPECIFIC slot rather than
       the first one. */
    int declared_bars;

    /* Program Change / Control Change / Pitch Bend events, in the order
       they appear in the track (which is already tick-ascending - unlike
       `notes`, these never need re-sorting after parsing). */
    stl_ctrl_event_t *ctrl_events; /* dynamic array, owned */
    uint32_t ctrl_count;
    stl_note_t *notes;      /* dynamic array, owned */
    uint32_t note_count;

    /* Raw Adaptive Chord Voicing events (b1 == 0x8A), recorded but not
       used by stl_to_smf() - see stl_acv_event_t. */
    stl_acv_event_t *acv_events; /* dynamic array, owned */
    uint32_t acv_count;
} stl_track_t;

/* One of the 384 address-table entries, decoded. track_index is -1 for an
   unused (sentinel) slot, otherwise an index into stl_file_t::tracks (many
   slots commonly share the same track_index - see file layout above). */
typedef struct {
    stl_part_t part;
    stl_arrangement_t arrangement;
    int advanced;
    stl_chord_t chord;
    int track_index;
    int declared_bars; /* this slot's own declared length in fixed 480-tick
                           bars, -1 if undetermined - see the offset-1594
                           file layout comment above. Populated even for an
                           unused (sentinel) slot; check track_index == -1
                           to tell whether the slot is actually in use. */
} stl_slot_t;

typedef struct {
    char name[19];                        /* NUL-terminated, trimmed */
    uint8_t header_field_18;               /* raw byte, see file layout comment; always 120 in the corpus */
    uint8_t header_field_19;               /* raw byte, see file layout comment; always 0 in the corpus */
    uint16_t tempo_divisor;                /* raw big-endian value of the offset-20/21 byte pair -
                                                see the offset-20..21 file layout comment for the
                                                tempo_bpm = round(500000/tempo_divisor) formula;
                                                stl_to_smf() applies it, this raw form is exposed
                                                for diagnostics/verification */
    uint8_t time_sig_num[STL_NUM_TIMESIG];
    uint8_t time_sig_den_pow2[STL_NUM_TIMESIG]; /* SMF dd convention: denom = 2^dd */

    stl_slot_t slots[STL_NUM_SLOTS];       /* all 384 address-table entries, decoded */
    stl_track_t *tracks;                  /* unique physical tracks, owned */
    uint32_t track_count;

    /* A SECOND, complete, independently-structured 384-slot container
       (identical byte layout to the primary one above - another "G8" magic,
       header, time-signature table, and address/declared-length/length
       tables - all relative to its OWN start, not the whole file), found
       immediately after the primary container's last referenced byte, with
       no gap and no leftover trailing bytes.

       Ground-truth-confirmed source: files produced by `StlConv3.exe`
       (Roland "Style Converter" version 3, 2008) rather than the original
       `StlConv.exe` (2006-2007) used for every other sample in this
       project's corpora. StlConv3's own manual documents FOUR variations
       per division (Intro/Main/Fill/Ending), not the two (Basic/Advanced)
       this library's primary container alone can represent - see
       STL_ARR_INTRO through STL_ARR_ENDING above. Rather than inventing a
       new on-disk structure to hold the other two variations, StlConv3
       simply concatenates a second full legacy-shaped container after the
       first one, and spreads the 4 variations across BOTH containers'
       Basic/Advanced axis (2 variations each) - confirmed by converting
       the official `StyleConverter3/QuickStart/Sample_*.mid` example
       (whose 4 Intro variations are 1/4/2/4 bars and 4 Ending variations
       are 1/5/5/5 bars - distinct enough to locate by elimination): the
       primary container holds Intro=2bars(Basic)/4bars(Advanced) and
       Ending=5/5, while this second container holds Intro=1/4 and
       Ending=1/5 - between the two, all four of each are accounted for
       with none missing and none duplicated.

       What is NOT yet established: a general rule for which specific
       VARIATION NUMBER (1-4, in StlConv3's own terms) corresponds to
       (container, Basic/Advanced) - the single ground-truth sample only
       let bar-count differences disambiguate 2 of the 4 slots per
       division type; the other 2 were equal-length and thus ambiguous.
       Nor is it established whether Main/Fill-type content always
       populates both containers the way Intro/Ending did in the sample -
       in that one sample, the second container left Original/Variation/
       CODE3 entirely unpopulated (sentinel) for all chords, apparently
       because every "Main" variation in the untouched sample happened to
       hold identical content (the QuickStart exercise's own un-edited
       starting state), consistent with this format's established
       "don't store an exact duplicate" behavior (see STL_ARR_CODE3/CODE6
       above) extended across containers, not a structural limit on what
       a second container CAN hold.

       has_variation2 is 1 for 51 of this project's 249 readable corpus
       files - NOT just the one StlConv3 ground-truth sample used to
       discover this: specifically, the 10 "2014-era, no-underscore"
       re-exports in the original 138-file corpus (16B Pop1/2, 8B
       Pop1-8[S] - exactly the same 10 files that needed
       STL_UNUSED_SENTINEL_2 just to parse at all) and 41 of the 45 STL5
       files (every one except the 4 already known to have unrelated
       corruption) - i.e. "newer export era/tool" correlates exactly with
       "has a second container" in every case checked. This was MISSED
       entirely until this was specifically looked for: nothing in this
       library's prior conversion output, round-trip checks, or
       timidity playback validation could have caught it, since a
       second container's bytes simply sit past everything the primary
       container's address table ever points to - silently unread, not
       silently wrong. stl_to_smf() appends a second full walkthrough of
       this container's content (when present) after the primary
       container's, labeling it distinctly in track/segment names rather
       than claiming a specific variation number it cannot verify - see
       stl_to_smf(). */
    int has_variation2;
    stl_slot_t slots2[STL_NUM_SLOTS];
    stl_track_t *tracks2;
    uint32_t track_count2;
} stl_file_t;

stl_file_t *stl_load_file(const char *path, stl_status_t *out_status);
stl_file_t *stl_load_memory(const uint8_t *buf, size_t len, stl_status_t *out_status);
void stl_free(stl_file_t *stl);
/* Writes a human-readable GCV report for this style to `out_path`
   (UTF-8 text, overwritten if it exists) - what stl2mid's --gcv option
   produces alongside the .mid.

   For each of the six accompaniment parts Ac1-Ac6 it lists every
   (part x arrangement x chord) track with that track's COMPLETE, raw
   ACV records - all six bytes of each 0x8A record plus its tick, not
   just the acv_count > 0 answer the converter actually consumes - so a
   reader can see exactly how much of the source attribute is being
   used.  `source_name` and `mid_name` are written into the header as
   provenance and may be NULL.

   Returns STL_OK, or STL_ERR_IO if the file could not be written. */
stl_status_t stl_write_gcv_report(const stl_file_t *stl,
                                   const char *source_name,
                                   const char *mid_name,
                                   const char *out_path);

/*
 * Converts a parsed .STL to a new smf_t: format 1, PPQN division, ONE MIDI
 * track per PART that has any real data (at most 8 - Drums, Bass, Ac1-Ac6 -
 * fewer if a part is entirely unused in this file), plus a leading meta
 * track carrying tempo/time-signature/name and a Marker at the start of
 * every segment (see below). A part with no real data anywhere in the
 * file gets no track at all.
 *
 * Since the source format is a bank of interchangeable, mutually exclusive
 * patterns (not a linear song - see stl.h), this reconstructs a linear
 * "walkthrough" of the whole style: every (basic/advanced, chord-type,
 * arrangement) combination that has real data in at least one part is
 * treated as one SEGMENT, placed on the shared timeline in this fixed,
 * OUTERMOST-TO-INNERMOST order (basic before advanced; within each, Major
 * before minor before seventh; within each of those, the full arrangement
 * sequence):
 *
 *   basic, then advanced
 *     x Major, minor, then seventh
 *       x Intro, Original, Fill->Variation, Variation, Fill->Original, Ending
 *         (this order - not the arrangement_code numeric order - comes
 *         from Roland's own "Style Converter" tool manual, which
 *         documents it as how the source material is authored; codes 3
 *         and 6 are omitted - no identified role, see stl.h)
 *
 * i.e. the complete basic/Major walkthrough (Intro..Ending) plays first,
 * then the complete basic/minor walkthrough, then basic/seventh, then the
 * three advanced walkthroughs in the same chord order.
 *
 * A segment with no data in ANY part is skipped entirely (no gap left on
 * the timeline). Every segment starts exactly on a bar boundary: each
 * segment's length is the LONGEST declared_bars among the parts that
 * contribute to it (see stl_track_t), always a whole number of the fixed
 * 480-tick bar unit, so the next segment's start is bar-aligned too. A
 * part with no data for a given segment is simply silent for that
 * segment's duration in its own track - its next segment (whenever it
 * next has data) still starts at that segment's own correct bar-aligned
 * position on the shared timeline, so all parts remain aligned to each
 * other segment-by-segment even though any single part's track may have
 * gaps. This includes a part whose own declared_bars is SHORTER than the
 * segment's: it plays its own recorded content once, starting at the
 * segment's start, then goes quiet for whatever's left of the segment -
 * it is NOT looped/repeated to fill the remaining length (see the
 * Confidence Summary for why an earlier version of this library did loop
 * such parts, and why that was reverted).
 *
 * Each contributing part's Program Change / Control Change / Pitch
 * Bend events (see stl_ctrl_event_t) are placed at their own recorded tick
 * within the segment, same as notes - not all dumped at the segment's
 * start - since the source data commonly interleaves them with notes
 * throughout a track (e.g. a Pitch Bend sweep or a Control Change swell).
 * A Program Change is only actually written to the output track when the
 * program differs from whatever this part's last Program Change (in any
 * earlier segment) set it to, to avoid redundant repeats.
 *
 * Channel assignment is fixed, not a heuristic: STL_PART_DRUMS always maps
 * to channel 10 (index 9) - this is a reliably-identified structural part
 * of the format (see stl.h), not a guess from note ranges. Every other
 * part gets its own fixed channel (Bass=1, Ac1=2, ..., Ac6=7 in 1-based
 * numbering).
 *
 * The PPQN used for the output file's division is 120 (STL_PPQN). The tempo
 * is stl_tempo_bpm(stl->tempo_divisor) - see the offset-20..21 file layout
 * comment above for the formula and how it was verified.
 */
smf_t *stl_to_smf(const stl_file_t *stl, smf_status_t *out_status);

/* "SRA 節奏格式" stage 0 - the same walkthrough as stl_to_smf(), kept at
   the full Major/minor/seventh chord loop: the SRA skeleton is defined
   with "x3 種和弦" and .STL genuinely has 3 distinct chord variants to
   show (unlike .STY, which only has one native chord and needs
   sty_to_smf_sra1() to artificially triple it just to reach this same
   skeleton shape - see RENG_STL.md's "SRA 節奏格式"/"使用者更正"
   sections). This function's output is therefore identical to
   stl_to_smf()'s - it exists only to label the walkthrough explicitly as
   "SRA stage 0" for side-by-side comparison with .STY's. Returns NULL on
   error (check *out_status). */
smf_t *stl_to_smf_sra(const stl_file_t *stl, smf_status_t *out_status);

/* "SRA 節奏格式" stage 1 - builds on stage 0 (stl_to_smf_sra(), itself
   untouched by this function; same full x3-chord loop kept): within a
   Main segment ONLY, fills a part's blank measures by repeating its own
   earlier bars wherever the gap is an exact multiple (Intro/Fill/Ending
   are never filled this way - their blank measure's multiple
   relationship is never validated), expands MainA/B/C/D to a single
   GLOBAL LCM folded across all three chords (12 values, not 4 - every
   Main segment in the output ends up the same length regardless of
   chord, each looped as a whole), and rejects the whole file (STL_ERR_IRREGULAR)
   rather than guessing at a fill when any Fill-type segment is >1 bar
   (any chord), the global Main LCM is >16, a Main segment's blank
   measure isn't an exact multiple (any chord), or IntroA/B/C/D or
   EndingA/B/C/D disagrees in bar count or presence between the three
   chords - see RENG_STL.md's "Fill 超過 1 小節 + Main 最小公倍數 >16 +
   Main 空白非倍數" section and the Intro/Ending cross-chord rule added
   after it.
   Note out_status here is stl_status_t, not the smf_status_t
   stl_to_smf()/stl_to_smf_sra() use - this function's distinguishing
   failure mode is STL-specific, not an SMF-writing problem. Returns NULL
   on error (check *out_status). */
smf_t *stl_to_smf_sra1(const stl_file_t *stl, stl_status_t *out_status);

#ifdef __cplusplus
}
#endif

#endif /* STL_H */
