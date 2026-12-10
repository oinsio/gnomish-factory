package com.github.oinsio.gnomish.domain.engine.port;

/**
 * The round port (design D18 of add-subscription-limit-gate): asked before the engine starts an
 * executor, and told at that round's final result. The engine holds a round's executor, its block
 * and, later, its result together in three places only, each at the call that starts an executor —
 * the stage round, an executor check and the consult — and asks this port at each of them; a round
 * an earlier pickup started and this one only polls asks nothing and is told nothing.
 *
 * <p><b>Asked</b> ({@link #admit}): the port either refuses the round with a {@link
 * RunEndingRefusal} — a provider condition in force covers the round's executor, account and
 * configured model (D7), and the round is not started — or returns an {@link Admission}: what it
 * read before the round, which only it can read back. <b>Told</b> ({@link #told}): the round's
 * final result, for the conditions of that admission the round may prove ended (D6, D18).
 *
 * <p>A role interface in {@code :domain} because the engine that asks it lives here and {@code
 * :domain} reaches no tracker: the application's provider conditions implement it, specs fake it.
 * Which runs consult conditions is the binding's choice, never the engine's.
 *
 * <p>Implements FR8, FR10, FR13, NFR-C1 of add-subscription-limit-gate.
 */
public interface RoundGate {

    /**
     * The port of a run that consults no condition — {@code run}, which has no tracker (a Local
     * Default of this module, {@code process-invariants.md}): every round is admitted with {@link
     * Admission#NONE}, and being told anything does nothing.
     *
     * @return the port that admits every round and acts on nothing; never null
     */
    static RoundGate none() {
        return NoRoundGate.INSTANCE;
    }

    /**
     * Asks whether {@code round} may start.
     *
     * @param round the round about to start an executor: its kind, executor name and block; never null
     * @return the admission the round runs under, handed back to {@link #told}; never null
     * @throws RunEndingRefusal when a condition in force covers the round: the run ends and the round
     *     is not started
     */
    Admission admit(GatedRound round);

    /**
     * Tells the port the final result of a round it admitted: the terminal answer of its start or,
     * for a round that went pending, of its last poll. Never called for a round that threw.
     *
     * @param admission what {@link #admit} returned for the round; never null
     * @param end the round's final result; never null
     */
    void told(Admission admission, RoundEnd end);

    /**
     * What a port read before a round, handed back to it at the round's end. Opaque to the engine,
     * which only carries it from the one call to the other.
     */
    interface Admission {

        /** The admission of a port that read nothing. */
        Admission NONE = new Admission() {};
    }
}
