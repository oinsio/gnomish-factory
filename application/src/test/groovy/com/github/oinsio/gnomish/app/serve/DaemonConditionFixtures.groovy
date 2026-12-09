package com.github.oinsio.gnomish.app.serve

import com.github.oinsio.gnomish.app.condition.ProviderHoldTexts
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.testfixtures.logging.RepeatSuppressorFixture
import java.nio.file.Path
import java.time.Duration
import java.time.ZoneOffset

/**
 * Shared Spock fixture for a {@link DaemonCondition} that starts (and, absent
 * {@link DaemonCondition#openOnFailure}, stays) closed. {@link BaseRefGit#UNWIRED} is safe here
 * because a closed gate's {@code probeIfDue()} never calls it. Extracted because an identical
 * private {@code closedGate()} helper was hand-duplicated across {@code FeedCycleSpec} and
 * {@code FeedCyclePollFinishedDeclineSpec} (FR14 of add-base-ref-resolution).
 */
class DaemonConditionFixtures {

    static DaemonConditions closedConditions() {
        new DaemonConditions(closedGate(), [])
    }

    static DaemonCondition closedGate() {
        new DaemonCondition(
                ConditionSubject.remote(BaseRefGit.UNWIRED, Path.of('.')), new VirtualClock(), new Random(0), Duration.ofSeconds(1), Duration.ofMinutes(1))
    }

    /**
     * The daemon's provider-hold lines over a quiet suppressor and a UTC renderer: the log of a feed
     * cycle built by hand whose subject is not the hold's operator lines (NFR-O1 of
     * add-subscription-limit-gate).
     */
    static ProviderHoldLog holdLog() {
        new ProviderHoldLog(RepeatSuppressorFixture.quiet(), new ProviderHoldTexts(new ProviderHoldLine(ZoneOffset.UTC)))
    }
}
