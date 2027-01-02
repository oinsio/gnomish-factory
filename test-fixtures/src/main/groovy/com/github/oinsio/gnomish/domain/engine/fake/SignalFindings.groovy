package com.github.oinsio.gnomish.domain.engine.fake

import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.FindingFingerprint
import com.github.oinsio.gnomish.domain.engine.ResultLevel
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer

/**
 * Findings a round gives with its signal, for the specs of their way through the record to the briefing
 * (FR12, FR13 of add-signal-transitions).
 */
final class SignalFindings {

    /** A finding that names its rule, its place and its details, so it has a fingerprint. */
    static final VerdictAnswer.Result BLOCKING = new VerdictAnswer.Result(ResultLevel.ERROR,
    new Finding('load may answer null', 'src/Foo.java:12', 'seen when the cache is cold'),
    FindingFingerprint.of(Optional.of('missing-null-check'), Optional.of('src/Foo.java'), Optional.of('Foo.load')))

    /** A finding that names no rule and no place, so it has none. */
    static final VerdictAnswer.Result PLAIN = new VerdictAnswer.Result(ResultLevel.NOTE,
    new Finding('the changelog is not updated', null, null), Optional.empty())

    /** Both, in the order the round wrote them. */
    static final List<VerdictAnswer.Result> TWO = [BLOCKING, PLAIN]

    private SignalFindings() {}
}
