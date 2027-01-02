package com.github.oinsio.gnomish.app.conformance;

import com.github.oinsio.gnomish.executorcontract.Answer;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * What the conformance kit asks and accepts in its signal case (FR17 of add-signal-transitions;
 * design D23, D24): the {@code transform} request offers {@link #OFFERED}, and a {@code completed}
 * result passes only when its answer is a signal of that name. An executor whose describe declares
 * {@code signals} promises that it reads the offered names, so no answer, an answer of another kind
 * and another name each fail the case. {@link CaseJudgement} judges the schema breaches and the status
 * first and reads the answer; a blank name is refused by that reading.
 *
 * <p>Implements FR17 of add-signal-transitions.
 */
@NullMarked
final class SignalCase {

    /** The one name the case's request offers in {@code roleInputs.signals}. */
    static final String OFFERED = "conformance-signal";

    private SignalCase() {}

    /** The verdict on a result that is {@code completed} and carries no answer. */
    static CaseVerdict unanswered() {
        return new CaseVerdict.Failed("completed with no answer, although the request offered the signal '" + OFFERED
                + "' and asked for a 'signal' answer");
    }

    /**
     * The verdict on {@code answer}, the well-formed answer of a {@code completed} result.
     *
     * @param answer what the candidate answered; never null
     * @return the case's verdict; never null
     */
    static CaseVerdict answered(Answer answer) {
        return answer instanceof Answer.Signal signal
                ? named(signal.name())
                : new CaseVerdict.Failed(CaseJudgement.done(answer) + " where a signal was asked");
    }

    private static CaseVerdict named(UntrustedText name) {
        return CaseJudgement.offered(name, List.of(OFFERED))
                ? new CaseVerdict.Passed()
                : new CaseVerdict.Failed("gave the signal '" + name.excerpt(CaseJudgement.REASON_CAP_CHARS)
                        + "', and the request offered '" + OFFERED + "'");
    }
}
