package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The lines of the guard's record stream one read could not turn into records, counted across that
 * read, and the one aggregate line that reports them (NFR-O1 of fix-egress-denial-channel). Owns
 * the drop accounting of a read so {@link GuardRecords} owns only the read: one line per read,
 * whatever the volume, because the count is what tells an operator whether they are looking at
 * one odd line or a guard whose whole stream the factory no longer parses.
 *
 * <p>No reason travels with the count on purpose (design D3): {@link GuardRecordParse} answers
 * none, since a dropped line's own bytes are box-influenced.
 */
final class GuardDenialDrops {

    private static final Logger log = LoggerFactory.getLogger(GuardDenialDrops.class);

    private int notRecords;

    /**
     * Counts one line of the guard's record stream that is not a whole record of a known type
     * (design D3 of fix-egress-denial-channel).
     */
    void notRecord() {
        notRecords++;
    }

    /**
     * The one aggregate line of a read (NFR-O1 of fix-egress-denial-channel), naming the box and
     * the number dropped; nothing when the read dropped nothing.
     *
     * @param key the environment key of the box whose guard was read
     */
    void report(String key) {
        if (notRecords == 0) {
            return;
        }
        log.warn(
                OperatorEvent.GUARD_DENIAL_EVENTS_DROPPED.head()
                        + "dropped {} line(s) of the guard's record stream for {} that are not a guard record;"
                        + " any denials among them are missing from the findings",
                notRecords,
                key);
    }
}
