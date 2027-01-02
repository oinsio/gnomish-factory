package com.github.oinsio.gnomish.domain.branch

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR1, FR3, FR13, FR15, NFR-R2 of harden-task-branch-contract, FR1 and FR2 of
 * fix-claim-epoch-fence: one classifier maps a tip's file set and envelope versions onto exactly
 * one named shape — including the pre-contract tip, the unsupported version, the unreadable
 * envelope and the unrecognized combination, none of which may throw. A readable tip is a run in
 * the state the run answers (FR15, FR16, G8 of model-task-run-aggregate, design D19).
 */
class BranchShapeClassifierSpec extends Specification {

    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    static final RecordedOutcome ESCALATED = new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(3))
    static final RecordedOutcome PAUSED = new RecordedOutcome.Paused('build')
    static final RecordedOutcome ABORTED = new RecordedOutcome.Aborted('TASK-1/build/0', UntrustedText.subprocess('disk full'))
    static final RecordedOutcome COMPLETED = new RecordedOutcome.Completed()
    static final Position AT_STAGE = new Position.AtStage('implement')
    static final Position GATE = new Position.AwaitingApproval('review')
    /** The reason a visit opened {@code signalled} carries (design D7 of add-signal-transitions). */
    static final EntryReason SIGNALLED_BY = new EntryReason(new RuleRef('review', new Signal('needs-revision')), SignalSource.STAGE)

    /** A run at {@code position} with {@code outcome}, holding one round or none, in a visit opened {@code opening}. */
    static TaskRun run(Map spec = [:]) {
        def position = (spec.position ?: AT_STAGE) as Position
        def opening = (spec.opening ?: VisitOpening.STARTED) as VisitOpening
        def visit = opening == VisitOpening.STARTED ? StageVisit.first()
                : opening == VisitOpening.SIGNALLED ? new StageVisit(2, opening, Optional.of(SIGNALLED_BY))
                : new StageVisit(2, opening)
        def rounds = spec.rounds ? [
            AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
            .inVisit(visit.number())
        ] : []
        def state = new TaskState(position, visit, 0, rounds, UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
        new TaskRun(CONTEXT, state, spec.outcome as RecordedOutcome, null, false)
    }

    private static BranchTipFacts facts(Map overrides = [:]) {
        def base = [
            taskEnvelope: new EnvelopeStatus.Parsed(),
            stateEnvelope: new EnvelopeStatus.Parsed(),
            run: Optional.of(run()),
            taskRecordsOutcome: false,
            registeredCleanup: false,
            tipRelation: new TipRelation.AtRegister()
        ] + overrides
        new BranchTipFacts(
                base.taskEnvelope as EnvelopeStatus,
                base.stateEnvelope as EnvelopeStatus,
                base.run as Optional<TaskRun>,
                base.taskRecordsOutcome as boolean,
                base.registeredCleanup as boolean,
                base.tipRelation as TipRelation)
    }

    private static BranchShape shape(RunState state) {
        new BranchShape.Run(state)
    }

    def classifier = new BranchShapeClassifier()

    // FR1: the happy-path progression, one row per shape it passes through — every row read with
    // the tip at the register (FR13 of tighten-spec-contract), the default of facts() above.
    // Scenario: lifecycle/task-branch-contract / The tip equals the register
    // Scenario: lifecycle/task-branch-contract / A branch ref with no STARTED commit is Bare
    // Scenario: lifecycle/task-branch-contract / A started branch with no completed round is Created
    // Scenario: lifecycle/task-branch-contract / A run underway is InProgress
    // Scenario: lifecycle/task-branch-contract / An outcome awaiting a human at a non-gate position is Parked
    // Scenario: lifecycle/task-branch-contract / An appended decision with the outcome cleared is Answered
    // Scenario: lifecycle/task-branch-contract / A recorded completion awaiting cleanup is CompletedUncleaned
    // Scenario: lifecycle/task-branch-contract / A cleanup commit in the task's own history is Delivered
    // Scenario: lifecycle/task-branch-contract / An aborted outcome is Aborted
    def "the content progression classifies to #expected"() {
        expect:
        classifier.classify(facts(overrides)) == expected

        where:
        overrides || expected
        [taskEnvelope: new EnvelopeStatus.Absent(), stateEnvelope: new EnvelopeStatus.Absent(), run: Optional.empty()] || new BranchShape.Bare()
        [:] || shape(new RunState.Created())
        [run: Optional.of(run(rounds: true))] || shape(new RunState.InProgress())
        [run: Optional.of(run(rounds: true, outcome: ESCALATED))] || shape(new RunState.Parked())
        [run: Optional.of(run(rounds: true, outcome: PAUSED))] || shape(new RunState.Parked())
        [run: Optional.of(run(rounds: true, outcome: ABORTED))] || shape(new RunState.Aborted())
        [run: Optional.of(run(opening: VisitOpening.DECIDED))] || shape(new RunState.Answered())
        [run: Optional.of(run(rounds: true, position: new Position.PipelineEnd(), outcome: COMPLETED))] || shape(new RunState.CompletedUncleaned())
        [registeredCleanup: true, taskEnvelope: new EnvelopeStatus.Absent(),
            stateEnvelope: new EnvelopeStatus.Absent(), run: Optional.empty()] || new BranchShape.Delivered()
    }

    // FR15, FR16 of model-task-run-aggregate (design D19): the classifier holds no rule of its own
    // about a readable run — the shape carries the state the run answers, whatever it is.
    def "a readable tip is a run in the state the run itself answers"() {
        given:
        def runs = [
            run(),
            run(rounds: true),
            run(opening: VisitOpening.DECIDED),
            run(position: GATE),
            run(outcome: ESCALATED),
            run(outcome: ABORTED),
            run(position: new Position.PipelineEnd(), outcome: COMPLETED)
        ]

        expect:
        runs.collect {
            classifier.classify(facts(run: Optional.of(it)))
        } == runs.collect {
            shape(it.runState())
        }
        runs*.runState()*.getClass() as Set == RunState.permittedSubclasses as Set
    }

    // FR3: a branch created before this contract carries task.json alone — a legal initial shape
    // that resumes the first stage from scratch, never a corruption.
    // Scenario: git/git-task-persistence / A pre-contract tip is a legal shape
    // Scenario: lifecycle/task-branch-contract / Pre-contract tip is a legal initial shape
    def "a pre-contract tip is a Created run, not corrupt"() {
        expect:
        classifier.classify(facts(stateEnvelope: new EnvelopeStatus.Absent(), run: Optional.empty())) == shape(new RunState.Created())
    }

    // FR15, NFR-R1 of model-task-run-aggregate (design D19 as amended 2026-12-20): no run can be
    // built without a state, and no writer of this format lands an outcome without state.json, so
    // the tip is a combination the contract does not recognize, never a guessed run state.
    // Scenario: lifecycle/task-branch-contract / An outcome recorded without a state file is Unknown
    def "a task.json recording #kind with no state.json is Unknown"() {
        when:
        def result = classifier.classify(facts(stateEnvelope: new EnvelopeStatus.Absent(), run: Optional.empty(), taskRecordsOutcome: true))

        then:
        result == new BranchShape.Unknown('task.json records an outcome without state.json')

        where:
        kind << [
            'an escalation',
            'a pause',
            'an abort',
            'a completion'
        ]
    }

    // NFR-R2: parsed envelopes the reader built no run from are a combination this contract does
    // not recognize — Unknown naming both files, never a guessed run state.
    def "both envelopes parsed with no run is Unknown"() {
        when:
        def result = classifier.classify(facts(run: Optional.empty()))

        then:
        result instanceof BranchShape.Unknown
        (result as BranchShape.Unknown).reason() == 'task.json and state.json parsed without a task run'
    }

    // FR1: a decision followed by a round is a run underway again, not a still-Answered branch —
    // the attempt history, reset by the decision commit itself, is what separates the two.
    // Scenario: lifecycle/task-branch-contract / A run underway is InProgress
    def "a decision with a round recorded since is InProgress"() {
        expect:
        classifier.classify(facts(run: Optional.of(run(opening: VisitOpening.DECIDED, rounds: true)))) == shape(new RunState.InProgress())
    }

    // FR3 of model-task-run-aggregate (design D4): with no round recorded, the opening of the
    // current visit alone separates Answered from Created — only a visit a decision opened is
    // answered, so a bare return is Created whatever older decisions the task holds.
    // Scenario: lifecycle/task-branch-contract / A visit a decision opened with no round is Answered
    // Scenario: lifecycle/task-branch-contract / A visit a bare return opened is Created though an older decision exists
    def "a visit opened #opening with no round is #expected"() {
        expect:
        classifier.classify(facts(run: Optional.of(run(opening: opening)))) == expected

        where:
        opening || expected
        VisitOpening.DECIDED || shape(new RunState.Answered())
        VisitOpening.RESUMED || shape(new RunState.Created())
        VisitOpening.STARTED || shape(new RunState.Created())
        VisitOpening.ADVANCED || shape(new RunState.Created())
        VisitOpening.APPROVED || shape(new RunState.Created())
    }

    // FR1: delivery is searched for in history, so a commit made after cleanup does not hide it —
    // and a delivered branch stays delivered even if a later commit re-adds a broken state file.
    // Scenario: lifecycle/task-branch-contract / A cleanup commit in the task's own history is Delivered
    def "delivery in history wins over whatever the tip carries now"() {
        expect:
        classifier.classify(facts(
                        registeredCleanup: true,
                        stateEnvelope: new EnvelopeStatus.Unreadable('truncated'))) == new BranchShape.Delivered()
    }

    // FR15: an unsupported version is its own shape, and its diagnosis names the file and versions.
    // Scenario: lifecycle/task-branch-contract / Unsupported envelope version is its own shape, not a parse failure
    // Scenario: lifecycle/task-branch-contract / An unsupported version never reads as its closest legal shape
    def "an unsupported #file version is its own shape"() {
        when:
        def shape = classifier.classify(facts(overrides))

        then:
        shape == new BranchShape.UnsupportedVersion(file, 4, 1)

        where:
        file | overrides
        'task.json' | [taskEnvelope: new EnvelopeStatus.UnsupportedVersion(4, 1)]
        'state.json' | [stateEnvelope: new EnvelopeStatus.UnsupportedVersion(4, 1)]
    }

    // FR15, NFR-R2: unreadable content is a Corrupt shape naming the offending file, never a throw.
    // Scenario: lifecycle/task-branch-contract / Unreadable or self-contradictory content is Corrupt
    def "an unreadable #file is Corrupt naming the file"() {
        when:
        def shape = classifier.classify(facts(overrides))

        then:
        shape == new BranchShape.Corrupt(file + ': truncated')

        where:
        file | overrides
        'task.json' | [taskEnvelope: new EnvelopeStatus.Unreadable('truncated')]
        'state.json' | [stateEnvelope: new EnvelopeStatus.Unreadable('truncated')]
    }

    // FR15: identity comes before state, so a tip with both envelopes broken names task.json.
    def "the task envelope is diagnosed before the state envelope"() {
        expect:
        classifier.classify(facts(
                        taskEnvelope: new EnvelopeStatus.UnsupportedVersion(4, 1),
                        stateEnvelope: new EnvelopeStatus.Unreadable('truncated')))
                == new BranchShape.UnsupportedVersion('task.json', 4, 1)
    }

    // FR15: a version diagnosis outranks a parse failure on the same envelope's sibling, so the
    // version can be named rather than reported as "unreadable".
    // Scenario: lifecycle/task-branch-contract / Unsupported envelope version is its own shape, not a parse failure
    // Scenario: lifecycle/task-branch-contract / An unsupported version never reads as its closest legal shape
    def "a version fault outranks a parse fault"() {
        expect:
        classifier.classify(facts(
                        taskEnvelope: new EnvelopeStatus.Unreadable('truncated'),
                        stateEnvelope: new EnvelopeStatus.UnsupportedVersion(4, 1)))
                == new BranchShape.Corrupt('task.json: truncated')
    }

    // FR1: a combination this contract does not recognize is Unknown — never a closest match.
    // Scenario: lifecycle/task-branch-contract / A legal but unrecognized combination is Unknown
    def "state without task is Unknown, not Bare"() {
        when:
        def shape = classifier.classify(facts(taskEnvelope: new EnvelopeStatus.Absent()))

        then:
        shape instanceof BranchShape.Unknown
        (shape as BranchShape.Unknown).reason().contains('state.json')
        (shape as BranchShape.Unknown).reason().contains('task.json')
    }

    // FR1: an outcome recorded without any round is legal — an abort before the first round
    // persists produces exactly that — and classifies by the outcome rather than as Created.
    def "an outcome with no rounds still classifies by the outcome"() {
        expect:
        classifier.classify(facts(run: Optional.of(run(outcome: outcome)))) == expected

        where:
        outcome || expected
        ESCALATED || shape(new RunState.Parked())
        ABORTED || shape(new RunState.Aborted())
        COMPLETED || shape(new RunState.CompletedUncleaned())
    }

    // FR11 of make-checkpoint-gate-durable: a tip at a gate classifies by its position, not by the
    // park — a lost park (no outcome), a landed park (paused) and a stale earlier outcome all name
    // the same owed step, and never InProgress or Parked.
    // Scenario: lifecycle/task-branch-contract / A gate classifies by its position, not by the park
    def "a gate with #variant classifies as AwaitingApproval"() {
        expect:
        classifier.classify(facts(run: Optional.of(run(position: GATE, rounds: true, outcome: outcome, opening: opening)))) ==
        shape(new RunState.AwaitingApproval())

        where:
        variant | outcome | opening
        'no outcome (park lost)' | null | VisitOpening.STARTED
        'the paused outcome (park landed)' | PAUSED | VisitOpening.STARTED
        'a stale earlier outcome' | COMPLETED | VisitOpening.DECIDED
    }

    // FR11 of make-checkpoint-gate-durable: only the gate position reroutes — a tip at a stage or
    // at the pipeline end keeps classifying by its outcome and rounds.
    def "a non-gate position #position classifies by the content progression"() {
        expect:
        classifier.classify(facts(run: Optional.of(run(position: position, rounds: true, outcome: outcome)))) == expected

        where:
        position | outcome || expected
        AT_STAGE | null || shape(new RunState.InProgress())
        AT_STAGE | ESCALATED || shape(new RunState.Parked())
        new Position.PipelineEnd() | COMPLETED || shape(new RunState.CompletedUncleaned())
    }

    // FR11 of make-checkpoint-gate-durable: the gate check runs after delivery and the envelope
    // diagnoses — a delivered branch stays delivered, and a broken task envelope is still named.
    def "delivery and envelope faults outrank the gate"() {
        given:
        def gate = Optional.of(run(position: GATE))

        expect:
        classifier.classify(facts(run: gate, registeredCleanup: true)) == new BranchShape.Delivered()
        classifier.classify(facts(run: gate, taskEnvelope: new EnvelopeStatus.Unreadable('truncated'))) ==
        new BranchShape.Corrupt('task.json: truncated')
        classifier.classify(facts(run: gate, taskEnvelope: new EnvelopeStatus.Absent())) instanceof BranchShape.Unknown
    }
}
