package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.port.GatedRound
import com.github.oinsio.gnomish.domain.engine.port.RoundEnd
import com.github.oinsio.gnomish.domain.engine.port.RoundGate
import com.github.oinsio.gnomish.domain.engine.port.RunEndingRefusal

/**
 * A {@link RoundGate} for the engine's round-port specs (design D18 of add-subscription-limit-gate):
 * records every round it is asked about and every end it is told, in one ordered log, refuses the
 * rounds {@link #refusing} names with a {@link Refused}, and hands each admitted round an admission
 * that names it, so a spec sees which admission each end came back with.
 */
class RecordingRoundGate implements RoundGate {

    /** The gate's refusal: a run-ending refusal of this spec's own. */
    static class Refused extends RunEndingRefusal {
        Refused(String why) {
            super(why)
        }
    }

    /** The admission of the {@code n}th asked round. */
    static class Numbered implements RoundGate.Admission {
        final int n

        Numbered(int n) {
            this.n = n
        }
    }

    /** Every call, in order: {@code [ 'admit', round ]} or {@code [ 'told', admission number, end ]}. */
    final List<List> log = []

    /** Decides whether an asked round is refused; nothing is refused by default. */
    Closure<Boolean> refusing = { GatedRound round -> false }

    @Override
    RoundGate.Admission admit(GatedRound round) {
        log << ['admit', round]
        if (refusing.call(round)) {
            throw new Refused('held: ' + round.executor())
        }
        new Numbered(log.count { it[0] == 'admit' })
    }

    @Override
    void told(RoundGate.Admission admission, RoundEnd end) {
        log << [
            'told',
            (admission as Numbered).n,
            end
        ]
    }

    /** The kinds asked and told, in order: {@code Stage}, {@code told Executed}, ... */
    List<String> shape() {
        log.collect {
            it[0] == 'admit' ? it[1].getClass().simpleName : 'told ' + it[2].getClass().simpleName
        }
    }
}
