package com.github.oinsio.gnomish.app.condition;

import com.github.oinsio.gnomish.app.ProviderAccounts;
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker;
import com.github.oinsio.gnomish.domain.engine.port.RoundGate;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import java.time.InstantSource;

/**
 * The invocation's condition wiring (design D18 of add-subscription-limit-gate): what a run assembly
 * carries so the round port of each run is built where the run's {@code EnginePorts} is, over the law
 * the run was bound to at its claim — the task's own law, never the one the process started with. One
 * binding per command (D7, D8):
 *
 * <ul>
 *   <li>{@link #refusing} — {@code serve} and bare {@code take}: a round a condition in force covers is
 *       not started;
 *   <li>{@link #admittingAll} — an explicit {@code take <ref>}: every round starts (task 8.4 makes its
 *       completed round the one early close);
 *   <li>{@link #NONE} — {@code run}, which has no tracker: the engine's own no-op, {@link
 *       RoundGate#none()}.
 * </ul>
 *
 * <p>A role interface of this module: the run assembly and the slot wiring hold it, specs fake it.
 *
 * <p>Implements FR8, FR13 of add-subscription-limit-gate.
 */
public interface ConditionWiring {

    /** The wiring of a run that consults no condition: every run gets {@link RoundGate#none()}. */
    ConditionWiring NONE = law -> RoundGate.none();

    /**
     * The round port of one run, over {@code law}.
     *
     * @param law the law the run was bound to: its declared executors judge which conditions concern
     *     the run, its declarations name a stage round's model; never null
     * @return the run's round port; never null
     */
    RoundGate gateFor(PipelineDefinition law);

    /**
     * The wiring of {@code serve} and bare {@code take}.
     *
     * @param tracker the tracker the conditions are listed from; never null
     * @param accounts the factory's accounts; never null
     * @param clock the slot's clock, which judges the in-force rule; never null
     * @return the wiring; never null
     */
    static ConditionWiring refusing(ConditionTracker tracker, ProviderAccounts accounts, InstantSource clock) {
        return law -> ProviderRoundGate.refusing(conditions(tracker, accounts, clock, law), law.executors());
    }

    /**
     * The wiring of an explicit {@code take <ref>} (D8): reads as {@link #refusing} does, refuses nothing.
     *
     * @param tracker the tracker the conditions are listed from; never null
     * @param accounts the factory's accounts; never null
     * @param clock the slot's clock; never null
     * @return the wiring; never null
     */
    static ConditionWiring admittingAll(ConditionTracker tracker, ProviderAccounts accounts, InstantSource clock) {
        return law -> ProviderRoundGate.admittingAll(conditions(tracker, accounts, clock, law), law.executors());
    }

    private static ProviderConditions conditions(
            ConditionTracker tracker, ProviderAccounts accounts, InstantSource clock, PipelineDefinition law) {
        return new ProviderConditions(tracker, accounts, DeclaredExecutors.of(law), clock);
    }
}
