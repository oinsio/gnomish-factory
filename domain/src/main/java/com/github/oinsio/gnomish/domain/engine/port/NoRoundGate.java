package com.github.oinsio.gnomish.domain.engine.port;

/**
 * The {@link RoundGate} of a run that consults no condition, {@link RoundGate#none()}: it admits
 * every round with {@link RoundGate.Admission#NONE} and does nothing when told.
 *
 * <p>Implements FR8 of add-subscription-limit-gate.
 */
final class NoRoundGate implements RoundGate {

    static final NoRoundGate INSTANCE = new NoRoundGate();

    private NoRoundGate() {}

    @Override
    public Admission admit(GatedRound round) {
        return Admission.NONE;
    }

    @Override
    public void told(Admission admission, RoundEnd end) {
        // Nothing was read, so nothing can be closed.
    }
}
