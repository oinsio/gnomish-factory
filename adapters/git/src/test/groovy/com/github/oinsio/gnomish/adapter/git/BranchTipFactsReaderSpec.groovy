package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.branch.BranchShapeClassifier
import com.github.oinsio.gnomish.domain.branch.EnvelopeStatus
import com.github.oinsio.gnomish.domain.branch.TipRelation
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR1, FR3, FR13, FR15, NFR-R2 of harden-task-branch-contract: the last place the {@code
 * .gnomish-task/} wire format is interpreted turns a tip into facts — and turns every content
 * failure into a fact rather than an exception. FR11 of make-checkpoint-gate-durable: the recorded
 * position is read off the same tip's {@code state.json}, so a gate classifies by it. FR15, FR16, G8
 * of model-task-run-aggregate (design D19): the content fact is the task run, built through the
 * parse a resume uses, so a document the domain mapping refuses is an unreadable envelope.
 */
class BranchTipFactsReaderSpec extends Specification {

    /** A tip whose files are supplied verbatim, so the parsing cases need no repository. */
    static class FixedTip implements BranchTipSource {
        Map<String, String> files = [:]
        boolean cleaned = false
        TipRelation relation = new TipRelation.AtRegister()
        List<String> reads = []

        Optional<UntrustedText> readAtRegister(String path) {
            reads << path
            Optional.ofNullable(files[path]).map {
                UntrustedText.branchDocument(it)
            }
        }

        boolean registeredCleanup() {
            cleaned
        }

        TipRelation tipRelation() {
            relation
        }
    }

    def reader = new BranchTipFactsReader()
    def classifier = new BranchShapeClassifier()

    private static String taskJson(Map fields = [:]) {
        def base = [version: 2, taskId: 'PROJ-1', title: 'T', body: 'B',
            createdAt: '2026-07-18T09:00:00Z', baseCommit: 'abc', decisions: []] + fields
        toJson(base)
    }

    /**
     * The {@code state.json} the factory writes for {@code state}, rendered by the state mapper, with
     * {@code fields} laid over it; a field given as {@code null} is left out.
     */
    private static String stateJson(Map fields = [:], TaskState state = StartStates.at('implement')) {
        Map written = TaskStateJson.mapper().convertValue(StateJsonMapper.toDto(state), Map)
        toJson((written + fields).findAll { it.value != null })
    }

    /** A state at {@code position} in the first visit with one recorded round. */
    private static TaskState withRound(Position position = new Position.AtStage('implement')) {
        StartStates.inFirstVisit(position, 0, [
            AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
        ], UsageSnapshot.EMPTY, ExecutorVersions.none())
    }

    /** The run state the facts' run answers. */
    private static RunState stateOf(facts) {
        facts.run().get().runState()
    }

    private static String toJson(Object value) {
        TaskStateJson.mapper().writeValueAsString(value)
    }

    private static FixedTip tip(Map<String, String> files, boolean cleaned = false) {
        Map<String, String> prefixed = files.collectEntries { String k, String v ->
            [('.gnomish-task/' + k): v]
        } as Map<String, String>
        new FixedTip(files: prefixed, cleaned: cleaned)
    }

    // FR1: a freshly created branch reads as both envelopes present, nothing recorded.
    def "a STARTED tip reads as two parsed envelopes with nothing recorded"() {
        when:
        def facts = reader.read(tip([('task.json'): taskJson(), ('state.json'): stateJson(visit: STARTED)]))

        then:
        facts.taskEnvelope() == new EnvelopeStatus.Parsed()
        facts.stateEnvelope() == new EnvelopeStatus.Parsed()
        facts.run().get().outcome() == null
        facts.run().get().state().attempts().isEmpty()
        facts.run().get().state().visit().opening() == VisitOpening.STARTED
        !facts.registeredCleanup()
        classifier.classify(facts) == new BranchShape.Run(new RunState.Created())
    }

    // FR3: the pre-contract tip — task.json alone — is a legal absence, not a fault.
    def "a pre-contract tip reads as an absent state envelope"() {
        when:
        def facts = reader.read(tip([('task.json'): taskJson()]))

        then:
        facts.stateEnvelope() == new EnvelopeStatus.Absent()
        facts.run().isEmpty()
        !facts.taskRecordsOutcome()
        classifier.classify(facts) == new BranchShape.Run(new RunState.Created())
    }

    // FR15, NFR-R1 of model-task-run-aggregate (design D19 as amended 2026-12-20): the outcome of
    // a task.json with no state.json beside it is the one fact read where no run can be built.
    // Scenario: lifecycle/task-branch-contract / An outcome recorded without a state file is Unknown
    def "a task.json recording a #kind outcome with no state.json reads the fact, and is Unknown"() {
        when:
        def facts = reader.read(tip([('task.json'): taskJson(outcome: outcome)]))

        then:
        facts.run().isEmpty()
        facts.taskRecordsOutcome()
        classifier.classify(facts) == new BranchShape.Unknown('task.json records an outcome without state.json')

        where:
        kind | outcome
        'completed' | [type: 'completed']
        'paused' | [type: 'paused', passedStage: 'implement']
        'escalated' | [type: 'escalated', report: [type: 'cannotExecute', cause: 'executor down', denials: []]]
        'aborted' | [type: 'aborted', failedAt: 'implement#1', cause: 'disk full']
    }

    // FR15 of model-task-run-aggregate: an unreadable or absent task.json records no outcome.
    def "a #label task.json records no outcome"() {
        expect:
        !reader.read(tip(files)).taskRecordsOutcome()

        where:
        label | files
        'absent' | [('state.json'): '{}']
        'unreadable' | [('task.json'): '{not json']
    }

    // FR1; D19 of model-task-run-aggregate: each recorded outcome kind reaches the run whole, and
    // the run answers the state; an abort is its own state.
    def "a recorded #kind outcome reads into the run, which is #expected"() {
        when:
        def facts = reader.read(tip([('task.json'): taskJson(outcome: outcome), ('state.json'): stateJson()]))

        then:
        type.isInstance(facts.run().get().outcome())
        stateOf(facts) == expected

        where:
        kind | outcome | type || expected
        'completed' | [type: 'completed'] | RecordedOutcome.Completed || new RunState.CompletedUncleaned()
        'paused' | [type: 'paused', passedStage: 'implement'] | RecordedOutcome.Paused || new RunState.Parked()
        'escalated' | [type: 'escalated', report: [type: 'cannotExecute', cause: 'executor down', denials: []]] | RecordedOutcome.Escalated || new RunState.Parked()
        'aborted' | [type: 'aborted', failedAt: 'implement#1', cause: 'disk full'] | RecordedOutcome.Aborted || new RunState.Aborted()
    }

    // FR1: a recorded round makes the tip InProgress, whatever the visit opening says.
    def "recorded rounds and the visit opening are read off the envelopes"() {
        when:
        def facts = reader.read(tip([
            ('task.json'): taskJson(decisions: [[body: 'do it', author: 'a']]),
            ('state.json'): stateJson([visit: [number: 1, openedBy: 'decided']], withRound())
        ]))

        then:
        facts.run().get().state().visit().opening() == VisitOpening.DECIDED
        !facts.run().get().state().attempts().isEmpty()
        classifier.classify(facts) == new BranchShape.Run(new RunState.InProgress())
    }

    private static final Map STARTED = [number: 1, openedBy: 'started']
    private static final Map DECIDED = [number: 2, openedBy: 'decided']
    private static final Map RESUMED = [number: 3, openedBy: 'resumed']

    // FR3 of model-task-run-aggregate (design D4): the opening is read off the state file's visit
    // record, so a visit a decision opened with no round since is Answered.
    // Scenario: lifecycle/task-branch-contract / A visit a decision opened with no round is Answered
    def "a visit a decision opened with no round reads as Answered"() {
        when:
        def facts = reader.read(tip([
            ('task.json'): taskJson(decisions: [[body: 'do it']]),
            ('state.json'): stateJson(visit: DECIDED)
        ]))

        then:
        facts.run().get().state().visit().opening() == VisitOpening.DECIDED
        classifier.classify(facts) == new BranchShape.Run(new RunState.Answered())
    }

    // FR3 of model-task-run-aggregate (design D4): a decision from an earlier visit does not make a
    // bare return's visit answered — the opening, not the decision list, is read.
    // Scenario: lifecycle/task-branch-contract / A visit a bare return opened is Created though an older decision exists
    def "a visit a bare return opened reads as Created though an older decision exists"() {
        when:
        def facts = reader.read(tip([
            ('task.json'): taskJson(decisions: [[body: 'an earlier answer']]),
            ('state.json'): stateJson(visit: RESUMED)
        ]))

        then:
        facts.run().get().state().visit().opening() == VisitOpening.RESUMED
        classifier.classify(facts) == new BranchShape.Run(new RunState.Created())
    }

    // FR3 of model-task-run-aggregate (design D4; G6): a state envelope that is absent or not
    //     readable yields no run, so no decision in task.json is read as an opening
    def "a tip with a decision and #label reads no run"() {
        when:
        def facts = reader.read(tip(files))

        then:
        facts.run().isEmpty()

        where:
        label | files
        'no state file' | [('task.json'): taskJson(decisions: [[body: 'do it']])]
        'a state file with no visit' | [('task.json'): taskJson(decisions: [[body: 'do it']]), ('state.json'): stateJson(visit: null)]
        'a visit that names no opening' | [('task.json'): taskJson(decisions: [[body: 'do it']]),
            ('state.json'): stateJson(visit: [number: 1, openedBy: 'guessed'])]
    }

    // FR3 of model-task-run-aggregate (design D4): the opening is the recorded one, whatever the
    //     decisions say
    def "a recorded #word visit with a decision and no round keeps its opening"() {
        when:
        def facts = reader.read(tip([
            ('task.json'): taskJson(decisions: [[body: 'do it']]),
            ('state.json'): stateJson(visit: [number: 1, openedBy: word])
        ]))

        then:
        facts.run().get().state().visit().opening() == opening

        where:
        word || opening
        'started' || VisitOpening.STARTED
        'advanced' || VisitOpening.ADVANCED
        'approved' || VisitOpening.APPROVED
        'decided' || VisitOpening.DECIDED
        'resumed' || VisitOpening.RESUMED
    }

    // FR4 of model-task-run-aggregate (D3): version 2 records the visit, so a document without it
    //     is a corrupt branch whose diagnosis names the file and the field
    // Scenario: git/git-task-persistence / A version 2 state file with no visit is unreadable
    def "a version 2 state file with no visit is an unreadable envelope naming the file and the field"() {
        when:
        def facts = reader.read(tip([('task.json'): taskJson(), ('state.json'): stateJson(visit: null)]))

        then:
        facts.stateEnvelope() == new EnvelopeStatus.Unreadable('visit is missing')
        classifier.classify(facts) == new BranchShape.Corrupt('state.json: visit is missing')
    }

    // UX2 of model-task-run-aggregate (task 11.4): the classifier is the one place that names the
    //     file, so a content refusal of the document reaches the diagnosis as its detail alone and
    //     the file is named exactly once.
    def "a malformed #file classifies to a diagnosis naming the file exactly once (#scenario)"() {
        when:
        def shape = classifier.classify(reader.read(tip([('task.json'): task, ('state.json'): state])))

        then:
        shape == new BranchShape.Corrupt(diagnosis)
        shape.reason().count(file) == 1

        where:
        file | scenario | task | state || diagnosis
        'state.json' | 'no visit' | taskJson() | stateJson(visit: null) || 'state.json: visit is missing'
        'state.json' | 'attempt with no visit' | taskJson() | stateJson(attempts: [[number: 1]]) || 'state.json: an attempt names no visit'
        'task.json' | 'malformed base ref' | taskJson(baseRef: 'a..b', baseRule: 'designator') | stateJson() || "task.json: baseRef 'a..b' is not a well-formed ref name: must not contain '..' or '@{'"
    }

    // NFR-R2; FR4 of model-task-run-aggregate: a visit the state mapper refuses makes the state
    // envelope unreadable — a Corrupt shape, never a thrown exception.
    def "a visit that names no opening is an unreadable state envelope, not a throw"() {
        when:
        def facts = reader.read(tip([('task.json'): taskJson(),
            ('state.json'): stateJson(visit: [number: 1, openedBy: 'guessed'])]))

        then:
        facts.stateEnvelope() instanceof EnvelopeStatus.Unreadable
        classifier.classify(facts) instanceof BranchShape.Corrupt
    }

    // FR11 of make-checkpoint-gate-durable: every position token is read into the run.
    def "a recorded #token position is read off state.json"() {
        when:
        def facts = reader.read(tip([('task.json'): taskJson(), ('state.json'): stateJson(position: wire)]))

        then:
        facts.run().get().state().position() == expected

        where:
        token | wire || expected
        'atStage' | [type: 'atStage', stage: 'implement'] || new Position.AtStage('implement')
        'awaitingApproval' | [type: 'awaitingApproval', stage: 'review'] || new Position.AwaitingApproval('review')
        'pipelineEnd' | [type: 'pipelineEnd'] || new Position.PipelineEnd()
    }

    // FR11 of make-checkpoint-gate-durable: with no readable state.json there is no run, so no position.
    def "a tip without state.json reads no run"() {
        expect:
        reader.read(tip([('task.json'): taskJson()])).run() == Optional.empty()
    }

    // FR11 of make-checkpoint-gate-durable: a gate classifies by its position whatever the outcome
    // says — the park lost (no outcome) and the park landed (paused) read the same.
    // Scenario: lifecycle/task-branch-contract / A gate classifies by its position, not by the park
    def "a tip at a gate reads as AwaitingApproval with #label"() {
        when:
        def facts = reader.read(tip([
            ('task.json'): taskJson(outcomeField),
            ('state.json'): stateJson([:], withRound(new Position.AwaitingApproval('review')))
        ]))

        then:
        classifier.classify(facts) == new BranchShape.Run(new RunState.AwaitingApproval())

        where:
        label | outcomeField
        'no outcome' | [:]
        'the paused outcome' | [outcome: [type: 'paused', passedStage: 'review']]
    }

    // NFR-R2; FR11 of make-checkpoint-gate-durable: a position the domain refuses (a blank stage)
    // makes the state envelope unreadable — a Corrupt shape, never a thrown exception.
    def "a blank-stage position is an unreadable state envelope, not a throw"() {
        when:
        def facts = reader.read(tip([('task.json'): taskJson(),
            ('state.json'): stateJson(position: [type: 'awaitingApproval', stage: ' '])]))

        then:
        facts.stateEnvelope() instanceof EnvelopeStatus.Unreadable
        facts.run() == Optional.empty()
        classifier.classify(facts) instanceof BranchShape.Corrupt
    }

    // D19 of model-task-run-aggregate: the run is built through the parse a resume uses, so a state
    //     file that reads as a document and fails the mapping to the domain (a round that names an
    //     unknown result) is an unreadable envelope, and the branch is Corrupt where the classifier
    //     once read a run state a resume could not load.
    // Scenario: lifecycle/task-branch-contract / Unreadable or self-contradictory content is Corrupt
    def "a state file that reads as a document and fails the mapping to the domain is Corrupt"() {
        given:
        Map written = TaskStateJson.mapper().convertValue(StateJsonMapper.toDto(withRound()), Map)
        written.attempts[0].result = 'guessed'
        def stateText = toJson(written)

        when: 'the document alone reads'
        StateJsonMapper.readDto(UntrustedText.branchDocument(stateText))

        then:
        noExceptionThrown()

        when:
        def facts = reader.read(tip([('task.json'): taskJson(), ('state.json'): stateText]))

        then: 'the state envelope is unreadable, no run is built, and the classifier answers Corrupt'
        facts.stateEnvelope() instanceof EnvelopeStatus.Unreadable
        facts.run().isEmpty()
        def shape = classifier.classify(facts)
        shape instanceof BranchShape.Corrupt
        (shape as BranchShape.Corrupt).reason().startsWith('state.json: ')
    }

    // FR15, NFR-R2: an unsupported version is a fact carrying both versions, never a thrown refusal.
    def "an unsupported #file version becomes a fact, not an exception"() {
        when:
        def facts = reader.read(tip(files))

        then:
        classifier.classify(facts) == new BranchShape.UnsupportedVersion(file, 7, 2)

        where:
        file | files
        'task.json' | [('task.json'): taskJson(version: 7), ('state.json'): stateJson()]
        'state.json' | [('task.json'): taskJson(), ('state.json'): stateJson(version: 7)]
    }

    // NFR-R2: malformed content is an unreadable envelope carrying the parser's own message.
    def "malformed #file becomes Corrupt naming the file"() {
        when:
        def facts = reader.read(tip(files))
        def shape = classifier.classify(facts)

        then:
        shape instanceof BranchShape.Corrupt
        (shape as BranchShape.Corrupt).reason().startsWith(file + ':')

        where:
        file | files
        'task.json' | [('task.json'): '{ truncated', ('state.json'): stateJson()]
        'state.json' | [('task.json'): taskJson(), ('state.json'): '{ truncated']
    }

    // NFR-R2: content that parses as JSON but not as the envelope is equally a fact.
    def "content that binds to nothing is unreadable rather than fatal"() {
        when:
        def facts = reader.read(tip([('task.json'): '{"version": 2, "decisions": 7}']))

        then:
        facts.taskEnvelope() instanceof EnvelopeStatus.Unreadable
    }

    // FR1: delivery comes from the medium's history answer, not from the file set.
    def "a cleaned-up tip reads as delivered"() {
        when:
        def facts = reader.read(tip([:], true))

        then:
        facts.registeredCleanup()
        classifier.classify(facts) == new BranchShape.Delivered()
    }

    // FR1: a branch ref carrying nothing the factory wrote is Bare, not a failure to read.
    def "an empty tip reads as Bare"() {
        expect:
        classifier.classify(reader.read(tip([:]))) == new BranchShape.Bare()
    }

    // NFR-S1, UX2: the Unreadable reason travels straight into the quarantine tracker report
    //     (BranchQuarantineReport -> BranchShapeDiagnosis.phrase), and a tracker issue may be
    //     public. The reason must therefore say what went wrong and NOTHING of the document: no
    //     offending token, no source excerpt. This spec is what stops a later change from surfacing
    //     the parser's message (Jackson's includes an "at [Source: ...]" excerpt whenever source
    //     inclusion is on).
    // UX2 of model-task-run-aggregate (task 11.4a): for every kind of failure the reason is the
    //     fault alone, without the file name, and the classifier, the one place that names the
    //     file, names it exactly once in the diagnosis.
    def "the #file unreadable reason names neither the file nor the document's content (#scenario)"() {
        given:
        def files = [('task.json'): taskJson(), ('state.json'): stateJson()]
        files[file] = document

        when:
        def facts = reader.read(tip(files))
        def envelope = file == 'task.json' ? facts.taskEnvelope() : facts.stateEnvelope()

        then: 'the envelope is a fact, not a throw'
        envelope instanceof EnvelopeStatus.Unreadable

        and: 'the reason is the fault alone, without the file name'
        def reason = (envelope as EnvelopeStatus.Unreadable).reason()
        reason == fault
        !reason.contains('.json')

        and: 'it leaks no byte of the document itself'
        !reason.contains(SECRET)
        !reason.contains('Source:')

        and: 'the diagnosis of the classified shape names the file exactly once'
        def shape = classifier.classify(facts)
        shape == new BranchShape.Corrupt(file + ': ' + fault)
        shape.reason().count(file) == 1

        where:
        file | scenario | document || fault
        'task.json' | 'malformed JSON' | '{ "token": "' + SECRET + '"' || 'malformed JSON'
        'state.json' | 'malformed JSON' | '{ "token": "' + SECRET + '"' || 'malformed JSON'
        'task.json' | 'failed bind' | '{"version": 2, "decisions": "' + SECRET + '"}' || 'failed to bind TaskJsonDto'
        'state.json' | 'failed bind' | '{"version": 2, "attempts": "' + SECRET + '"}' || 'failed to bind StateJsonDto'
        'task.json' | 'refused field' | taskJson(title: SECRET, baseRef: 'a..b', baseRule: 'designator') || "baseRef 'a..b' is not a well-formed ref name: must not contain '..' or '@{'"
        'state.json' | 'refused field' | stateJson(note: SECRET, visit: null) || 'visit is missing'
        'state.json' | 'refused position' | stateJson(note: SECRET, position: [type: 'atStage', stage: ' ']) || 'Position.AtStage.name must not be blank'
    }

    /** A token no diagnosis may echo: recognizable, and shaped like the credentials a tip could hold. */
    private static final String SECRET = 'ghp-must-never-reach-the-tracker'

    // NFR-S3 of add-base-ref-resolution (task 12.2): a pinned base ref that is not a well-formed
    // ref name is a content fault of task.json — the shape names the document and the rule, and
    // the resume that would have fetched the name is never reached.
    def "a task.json whose pinned baseRef is malformed reads as an unreadable envelope naming the document"() {
        when:
        def facts = reader.read(tip([('task.json'): taskJson(baseRef: 'release/../../x', baseRule: 'designator'),
            ('state.json'): stateJson()]))

        then:
        facts.taskEnvelope() instanceof EnvelopeStatus.Unreadable
        (facts.taskEnvelope() as EnvelopeStatus.Unreadable).reason().contains("baseRef 'release/../../x'")

        and: 'the classifier makes it the corrupt shape every reader refuses on'
        def shape = classifier.classify(facts)
        shape instanceof BranchShape.Corrupt
        (shape as BranchShape.Corrupt).reason().contains('task.json')
    }
}
