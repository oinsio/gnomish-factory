package com.github.oinsio.gnomish.domain.branch

import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import spock.lang.Specification

/**
 * M2, FR1, NFR-R2 of harden-task-branch-contract, FR1 of fix-claim-epoch-fence, FR23 of
 * harden-verification-integrity:
 * property-generated branch tips — every combination of envelope statuses, a task run or none
 * (FR15, FR16, G8 of model-task-run-aggregate, design D19), the delivery flag and the tip's
 * relation to the register — classify to exactly one shape, and no generated input throws. The
 * runs themselves span every recorded outcome, every position (FR11 of
 * make-checkpoint-gate-durable), a round or none, and every opening a visit records.
 *
 * <p>The generation is exhaustive rather than random: the fact space is small enough to enumerate
 * in full (a few hundred tips), which is a stronger guarantee than sampling it and needs no seed
 * to reproduce a failure.
 */
class BranchShapeClassifierPropertySpec extends Specification {

    private static final List<EnvelopeStatus> ENVELOPES = [
        new EnvelopeStatus.Absent(),
        new EnvelopeStatus.Parsed(),
        new EnvelopeStatus.UnsupportedVersion(2, 1),
        new EnvelopeStatus.UnsupportedVersion(-1, 1),
        new EnvelopeStatus.Unreadable('malformed JSON')
    ]

    // FR11 of make-checkpoint-gate-durable: the recorded position is a fact of the run, gate included.
    private static final List<Position> POSITIONS = [
        new Position.AtStage('implement'),
        new Position.AwaitingApproval('review'),
        new Position.PipelineEnd()
    ]

    private static final List<RecordedOutcome> OUTCOMES = [
        null,
        BranchShapeClassifierSpec.ESCALATED,
        BranchShapeClassifierSpec.PAUSED,
        BranchShapeClassifierSpec.ABORTED,
        BranchShapeClassifierSpec.COMPLETED
    ]

    /** Every opening a visit can record; {@code UNRECORDED} names no event and makes no visit. */
    private static final List<VisitOpening> OPENINGS = VisitOpening.values().findAll {
        it != VisitOpening.UNRECORDED
    }

    /** No run, and every run of every outcome, position, round count and opening. */
    static List<Optional<TaskRun>> everyRun() {
        def runs = [Optional.<TaskRun> empty()]
        for (outcome in OUTCOMES) {
            for (position in POSITIONS) {
                for (rounds in [true, false]) {
                    for (opening in OPENINGS) {
                        runs << Optional.of(BranchShapeClassifierSpec.run(
                                        outcome: outcome, position: position, rounds: rounds, opening: opening))
                    }
                }
            }
        }
        runs
    }

    // FR13 of tighten-spec-contract: the tip's relation to the factory register is a fact too.
    private static final List<TipRelation> RELATIONS = [
        new TipRelation.AtRegister(),
        new TipRelation.AboveRegister('a' * 40, 'b' * 40),
        new TipRelation.Diverged('a' * 40, 'b' * 40),
        new TipRelation.NoRegister('refs/gnomish-factory/PROJ-1', 'b' * 40, true),
        new TipRelation.NoRegister('refs/gnomish-factory/PROJ-1', 'b' * 40, false)
    ]

    static List<BranchTipFacts> everyTip() {
        def tips = []
        def runs = everyRun()
        for (taskEnvelope in ENVELOPES) {
            for (stateEnvelope in ENVELOPES) {
                for (run in runs) {
                    for (recordsOutcome in [true, false]) {
                        for (cleanup in [true, false]) {
                            for (relation in RELATIONS) {
                                tips << new BranchTipFacts(taskEnvelope, stateEnvelope, run, recordsOutcome, cleanup, relation)
                            }
                        }
                    }
                }
            }
        }
        tips
    }

    def classifier = new BranchShapeClassifier()

    // M2: every generated tip yields exactly one shape, and no input throws.
    // Scenario: lifecycle/task-branch-contract / Every generated tip classifies to exactly one shape
    def "every generated tip classifies to exactly one shape without throwing"() {
        given:
        def tips = everyTip()

        when:
        def shapes = tips.collect { classifier.classify(it) }

        then: 'the space really was enumerated, not silently emptied'
        tips.size() == ENVELOPES.size()**2 * (1 + OUTCOMES.size() * POSITIONS.size() * 2 * OPENINGS.size()) * 2 * 2 * RELATIONS.size()

        and: 'each verdict is one shape of the closed set, with an owner and a disposition'
        shapes.every { it != null }
        shapes.every { it instanceof BranchShape }
        shapes.every { it.recoveryOwner() != null && it.disposition() != null }

        and: 'no generated tip is left unnamed — every shape reached is one of the closed set'
        shapes.collect {
            it.class
        }.toSet().every {
            it.enclosingClass == BranchShape
        }
    }

    // FR1: classification is a pure function of the facts — the same tip always yields the same
    // verdict, which is what lets three media share one classifier.
    def "classification is deterministic"() {
        expect:
        everyTip().every { classifier.classify(it) == classifier.classify(it) }
    }

    // NFR-R2: the closed set is genuinely reachable — a classifier that never emits a shape would
    // pass the totality assertion above while leaving that shape's recovery owner dead code.
    def "every shape of the closed set is reachable from some generated tip"() {
        given:
        def reached = everyTip().collect {
            classifier.classify(it).class
        }.toSet()

        expect:
        reached == BranchShape.permittedSubclasses as Set
        reached.containsAll([
            BranchShape.Bare,
            BranchShape.Run,
            BranchShape.Delivered,
            BranchShape.Unregistered,
            BranchShape.ForeignRange,
            BranchShape.UnsupportedVersion,
            BranchShape.Corrupt,
            BranchShape.Unknown
        ])
        reached.size() == 8
    }

    // FR15, FR16 of model-task-run-aggregate (design D19): every run state is reachable as a
    // readable tip, so no run state's owner is dead code.
    def "every run state is reachable from some generated tip"() {
        expect:
        everyTip().collect {
            classifier.classify(it)
        }.findAll {
            it instanceof BranchShape.Run
        }.collect {
            (it as BranchShape.Run).state().getClass()
        }.toSet() == RunState.permittedSubclasses as Set
    }

    // FR15, NFR-R1 of model-task-run-aggregate (design D19 as amended 2026-12-20): a parsed
    // task.json with no state.json and no run is a Created run only when it records no outcome.
    def "a task.json without state.json is Created only when it records no outcome"() {
        given:
        def stateless = everyTip().findAll {
            it.run().isEmpty() &&
            it.taskEnvelope() instanceof EnvelopeStatus.Parsed &&
            it.stateEnvelope() instanceof EnvelopeStatus.Absent &&
            !it.registeredCleanup() &&
            it.tipRelation() instanceof TipRelation.AtRegister
        }

        expect:
        stateless*.taskRecordsOutcome() as Set == [true, false] as Set
        stateless.every {
            classifier.classify(it) == (it.taskRecordsOutcome()
            ? new BranchShape.Unknown('task.json records an outcome without state.json')
            : new BranchShape.Run(new RunState.Created()))
        }
    }

    // FR11 of make-checkpoint-gate-durable: whenever the tip is readable, carries task.json and is
    // not delivered, a gate position classifies as AwaitingApproval whatever the outcome says — at
    // the register; above it the same gate is a foreign range (FR23 of harden-verification-integrity).
    def "every readable undelivered tip at a gate is AwaitingApproval, or a ForeignRange above it"() {
        given:
        def gates = everyTip().findAll {
            it.run().map { run ->
                run.state().position() instanceof Position.AwaitingApproval
            }.orElse(false) &&
            it.taskEnvelope() instanceof EnvelopeStatus.Parsed &&
            it.stateEnvelope() instanceof EnvelopeStatus.Parsed &&
            !it.registeredCleanup() &&
            (it.tipRelation() instanceof TipRelation.AtRegister || it.tipRelation() instanceof TipRelation.AboveRegister)
        }

        expect:
        gates.any { it.tipRelation() instanceof TipRelation.AtRegister }
        gates.any { it.tipRelation() instanceof TipRelation.AboveRegister }
        gates.every {
            classifier.classify(it) == (it.tipRelation() instanceof TipRelation.AtRegister
            ? new BranchShape.Run(new RunState.AwaitingApproval())
            : new BranchShape.ForeignRange('a' * 40, 'b' * 40))
        }
    }
}
