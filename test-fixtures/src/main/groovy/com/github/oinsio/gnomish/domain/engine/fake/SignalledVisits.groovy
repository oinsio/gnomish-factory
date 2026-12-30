package com.github.oinsio.gnomish.domain.engine.fake

import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.pipeline.SignalSource

/**
 * A visit a signal opened, for a spec that takes the source of the signal as data: a signal of an
 * arbiter or a human names the decision that gave it, a round's own signal names none ({@link
 * StageVisit#decision}). A spec whose subject is that number builds the visit itself.
 */
final class SignalledVisits {

    private SignalledVisits() {}

    /** The visit {@code number}, opened by {@code source}'s signal for {@code rule}; {@code decision} is ignored for a round's. */
    static StageVisit opened(int number, RuleRef rule, SignalSource source, int decision = 1) {
        new StageVisit(number, VisitOpening.SIGNALLED, Optional.of(new EntryReason(rule, source)),
                source.givenByDecision() ? OptionalInt.of(decision) : OptionalInt.empty())
    }
}
