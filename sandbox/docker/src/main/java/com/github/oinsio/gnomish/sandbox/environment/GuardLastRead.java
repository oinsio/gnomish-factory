package com.github.oinsio.gnomish.sandbox.environment;

import java.util.Map;

/**
 * The last sequence number a reader returned, per guard start (design D5 of
 * fix-egress-denial-channel): the in-memory position of a guard read. A record numbered at or
 * below its start's number was returned before and is skipped; the first one above it, when not
 * exactly one above, is a gap. A start the reader never saw stands at 0, so its first record read
 * is a gap only when it is not number one.
 *
 * <p>It lives only in memory, held by the caller between two reads of one guard: no document
 * carries it (FR10), and a reader with none — a new box, the kept-box read, the self-check — starts
 * from {@link #NONE}.
 *
 * <p>Implements FR4, FR11 of fix-egress-denial-channel.
 *
 * @param numbers the last number returned, by start id; copied
 */
record GuardLastRead(Map<String, Long> numbers) {

    /** No record read yet: every start stands at 0. */
    static final GuardLastRead NONE = new GuardLastRead(Map.of());

    GuardLastRead {
        numbers = Map.copyOf(numbers);
    }

    /** The last number returned for {@code start}; 0 when none was. */
    long of(String start) {
        return numbers.getOrDefault(start, 0L);
    }
}
