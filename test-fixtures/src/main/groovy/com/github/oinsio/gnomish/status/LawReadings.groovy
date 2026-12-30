package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * The readings of a task's law a spec builds a {@link StatusReport} against (FR16 of
 * add-signal-transitions): {@link #NOT_READ} where the law is not the subject, and the three forms
 * over one small {@link #LAW} where it is.
 *
 * <p>Test fixture, not production code.
 */
final class LawReadings {

    /** The reading of a spec whose subject is not the law. */
    static final StatusLawReading NOT_READ =
    new StatusLawReading.NotRead(UntrustedText.factory('the spec reads no law'))

    /** What a report shows of a task that took no transition, for a spec that builds the report by hand. */
    static final StatusStanding NO_TRANSITIONS = StandingAgainstLaw.of(StartStates.at('plan'), NOT_READ)

    /** {@code review}'s signal that sends the task back to {@code implement}. */
    static final Signal NEEDS_REVISION = new Signal('needs-revision')

    /** The signal {@code release}'s gate can hold; its rule leads to {@code implement} too. */
    static final Signal CHANGES_NEEDED = new Signal('changes-needed')

    static final ObjectId COMMIT = new ObjectId('7c3f0e9d8b7a6c5d4e3f2a1b0c9d8e7f6a5b4c3d')

    private static final AutonomyLimits ATTEMPTS = new AutonomyLimits(3)

    /**
     * plan, implement, review, release (a gate). review gives needs-revision and release gives
     * changes-needed, both to implement. The rule limit is 5 and the task limit 15.
     */
    static final PipelineDefinition LAW = law([
        stage('plan'),
        stage('implement'),
        stage('review', AdvancementMode.AUTO, [
            toImplement(NEEDS_REVISION)
        ]),
        stage('release', AdvancementMode.MANUAL, [
            toImplement(CHANGES_NEEDED)
        ])
    ])

    /** The same pipeline after its transition rules were dropped. */
    static final PipelineDefinition RULES_DROPPED = law([
        stage('plan'),
        stage('implement'),
        stage('review'),
        stage('release', AdvancementMode.MANUAL)
    ])

    static final StatusLawReading OF_RUN = new StatusLawReading.OfRun(LAW)

    static final StatusLawReading AT_COMMIT = new StatusLawReading.AtCommit(LAW, COMMIT)

    private LawReadings() {}

    private static PipelineDefinition law(List<StageDefinition> stages) {
        new PipelineDefinition('1', ATTEMPTS, stages, null, [], [], [], new TransitionLimits(5, 15))
    }

    private static StageDefinition stage(
            String name, AdvancementMode mode = AdvancementMode.AUTO, List<TransitionRule> rules = []) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], ATTEMPTS, mode, false, null, rules, null)
    }

    private static TransitionRule toImplement(Signal signal) {
        new TransitionRule(signal, 'implement', [
            SignalSource.STAGE,
            SignalSource.HUMAN
        ] as Set, OptionalInt.empty(), Optional.empty())
    }
}
