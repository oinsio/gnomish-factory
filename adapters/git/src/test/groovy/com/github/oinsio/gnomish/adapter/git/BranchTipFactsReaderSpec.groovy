package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.branch.BranchShapeClassifier
import com.github.oinsio.gnomish.domain.branch.EnvelopeStatus
import com.github.oinsio.gnomish.domain.branch.RecordedTerminal
import com.github.oinsio.gnomish.domain.branch.TipRelation
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR1, FR3, FR13, FR15, NFR-R2 of harden-task-branch-contract: the last place the {@code
 * .gnomish-task/} wire format is interpreted turns a tip into facts — and turns every content
 * failure into a fact rather than an exception. FR11 of make-checkpoint-gate-durable: the recorded
 * position is read off the same tip's {@code state.json}, so a gate classifies by it.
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
        def base = [version: 1, taskId: 'PROJ-1', title: 'T', body: 'B',
            createdAt: '2026-07-18T09:00:00Z', baseCommit: 'abc', decisions: []] + fields
        toJson(base)
    }

    private static String stateJson(Map fields = [:]) {
        def base = [version: 1, position: [type: 'atStage', stage: 'implement'],
            attemptsUsed: 0, attempts: [],
            totals: [byRole: [:], cost: [priced: 0, unpricedTokens: [:], complete: true], rounds: 0]] + fields
        toJson(base)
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
        facts.recordedOutcome() == RecordedTerminal.NONE
        !facts.roundsRecorded()
        facts.visitOpening() == VisitOpening.STARTED
        !facts.registeredCleanup()
        classifier.classify(facts) == new BranchShape.Created()
    }

    // FR3: the pre-contract tip — task.json alone — is a legal absence, not a fault.
    def "a pre-contract tip reads as an absent state envelope"() {
        when:
        def facts = reader.read(tip([('task.json'): taskJson()]))

        then:
        facts.stateEnvelope() == new EnvelopeStatus.Absent()
        classifier.classify(facts) == new BranchShape.Created()
    }

    // FR1: the four recorded outcome kinds collapse to the two the classification needs.
    def "a recorded #kind outcome reads as #expected"() {
        when:
        def facts = reader.read(tip([('task.json'): taskJson(outcome: outcome), ('state.json'): stateJson()]))

        then:
        facts.recordedOutcome() == expected

        where:
        kind | outcome || expected
        'completed' | [type: 'completed'] || RecordedTerminal.COMPLETED
        'paused' | [type: 'paused', passedStage: 'implement'] || RecordedTerminal.PARKED
        'escalated' | [type: 'escalated', report: [type: 'cannotExecute', cause: 'executor down']] || RecordedTerminal.PARKED
        'aborted' | [type: 'aborted', failedAt: 'implement#1', cause: 'disk full'] || RecordedTerminal.PARKED
    }

    // FR1: a recorded round makes the tip InProgress, whatever the visit opening says.
    def "recorded rounds and the visit opening are read off the envelopes"() {
        when:
        def facts = reader.read(tip([
            ('task.json'): taskJson(decisions: [[text: 'do it', author: 'a']]),
            ('state.json'): stateJson(visit: DECIDED, attempts: [
                [round: 1, result: 'passed', startedAt: '2026-07-18T09:00:00Z',
                    checks: [], denials: [], visit: 2]
            ])
        ]))

        then:
        facts.visitOpening() == VisitOpening.DECIDED
        facts.roundsRecorded()
        classifier.classify(facts) == new BranchShape.InProgress()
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
            ('task.json'): taskJson(decisions: [[text: 'do it']]),
            ('state.json'): stateJson(visit: DECIDED)
        ]))

        then:
        facts.visitOpening() == VisitOpening.DECIDED
        classifier.classify(facts) == new BranchShape.Answered()
    }

    // FR3 of model-task-run-aggregate (design D4): a decision from an earlier visit does not make a
    // bare return's visit answered — the opening, not the decision list, is read.
    // Scenario: lifecycle/task-branch-contract / A visit a bare return opened is Created though an older decision exists
    def "a visit a bare return opened reads as Created though an older decision exists"() {
        when:
        def facts = reader.read(tip([
            ('task.json'): taskJson(decisions: [[text: 'an earlier answer']]),
            ('state.json'): stateJson(visit: RESUMED)
        ]))

        then:
        facts.visitOpening() == VisitOpening.RESUMED
        classifier.classify(facts) == new BranchShape.Created()
    }

    // FR4 of model-task-run-aggregate (design D4, D12): a state file with no visit record is a
    // legacy record, and the facts reader alone reads "no round and a decision recorded" as a visit
    // a decision opened — the rule the classifier applied before the visit was recorded.
    // Scenario: lifecycle/task-branch-contract / A legacy tip with a decision and no round is Answered
    def "a legacy tip with #label reads the opening #opening and classifies #expected"() {
        when:
        def facts = reader.read(tip(files))

        then:
        facts.visitOpening() == opening
        classifier.classify(facts) == expected

        where:
        label | files || opening | expected
        'a decision and no round' | [('task.json'): taskJson(decisions: [[text: 'do it']]), ('state.json'): stateJson()] ||
        VisitOpening.DECIDED | new BranchShape.Answered()
        'a decision and no state file' | [('task.json'): taskJson(decisions: [[text: 'do it']])] ||
        VisitOpening.DECIDED | new BranchShape.Answered()
        'no decision and no round' | [('task.json'): taskJson(), ('state.json'): stateJson()] ||
        VisitOpening.UNRECORDED | new BranchShape.Created()
        'a decision and a round' | [('task.json'): taskJson(decisions: [[text: 'do it']]), ('state.json'): stateJson(attempts: [
                [round: 1, result: 'failed', startedAt: '2026-07-18T09:00:00Z', checks: [], denials: []]
            ])] || VisitOpening.UNRECORDED | new BranchShape.InProgress()
    }

    // FR4 of model-task-run-aggregate: the legacy arm reads a record that names no visit only — a
    // recorded visit's opening is never replaced, whatever the decisions say.
    def "a recorded #word visit with a decision and no round keeps its opening"() {
        when:
        def facts = reader.read(tip([
            ('task.json'): taskJson(decisions: [[text: 'do it']]),
            ('state.json'): stateJson(visit: [number: 1, openedBy: word])
        ]))

        then:
        facts.visitOpening() == opening

        where:
        word || opening
        'started' || VisitOpening.STARTED
        'advanced' || VisitOpening.ADVANCED
        'approved' || VisitOpening.APPROVED
        'resumed' || VisitOpening.RESUMED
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

    // FR11 of make-checkpoint-gate-durable: every position token is read into the facts.
    def "a recorded #token position is read off state.json"() {
        when:
        def facts = reader.read(tip([('task.json'): taskJson(), ('state.json'): stateJson(position: wire)]))

        then:
        facts.recordedPosition() == Optional.of(expected)

        where:
        token | wire || expected
        'atStage' | [type: 'atStage', stage: 'implement'] || new Position.AtStage('implement')
        'awaitingApproval' | [type: 'awaitingApproval', stage: 'review'] || new Position.AwaitingApproval('review')
        'pipelineEnd' | [type: 'pipelineEnd'] || new Position.PipelineEnd()
    }

    // FR11 of make-checkpoint-gate-durable: with no readable state.json there is no position.
    def "a tip without state.json records no position"() {
        expect:
        reader.read(tip([('task.json'): taskJson()])).recordedPosition() == Optional.empty()
    }

    // FR11 of make-checkpoint-gate-durable: a gate classifies by its position whatever the outcome
    // says — the park lost (no outcome) and the park landed (paused) read the same.
    // Scenario: lifecycle/task-branch-contract / A gate classifies by its position, not by the park
    def "a tip at a gate reads as AwaitingApproval with #label"() {
        when:
        def facts = reader.read(tip([
            ('task.json'): taskJson(outcomeField),
            ('state.json'): stateJson(position: [type: 'awaitingApproval', stage: 'review'], attempts: [
                [round: 1, result: 'passed', startedAt: '2026-07-18T09:00:00Z', checks: [], denials: []]
            ])
        ]))

        then:
        classifier.classify(facts) == new BranchShape.AwaitingApproval()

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
        facts.recordedPosition() == Optional.empty()
        classifier.classify(facts) instanceof BranchShape.Corrupt
    }

    // FR15, NFR-R2: an unsupported version is a fact carrying both versions, never a thrown refusal.
    def "an unsupported #file version becomes a fact, not an exception"() {
        when:
        def facts = reader.read(tip(files))

        then:
        classifier.classify(facts) == new BranchShape.UnsupportedVersion(file, 7, 1)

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
        def facts = reader.read(tip([('task.json'): '{"version": 1, "decisions": 7}']))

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
    //     public. The reason must therefore name the file and what went wrong and NOTHING of the
    //     document — no offending token, no source excerpt. Today that holds because
    //     StateFileVersionGate wraps the parser failure in an UncheckedIOException with its own
    //     message; this spec is what stops a later change from surfacing the parser's message
    //     (Jackson's includes an "at [Source: ...]" excerpt whenever source inclusion is on).
    def "the #file unreadable reason never carries document content (#scenario)"() {
        when:
        def facts = reader.read(tip([(file): document]))
        def envelope = file == 'task.json' ? facts.taskEnvelope() : facts.stateEnvelope()

        then: 'the envelope is a fact, not a throw'
        envelope instanceof EnvelopeStatus.Unreadable

        and: 'it names the file and the failure'
        def reason = (envelope as EnvelopeStatus.Unreadable).reason()
        reason.startsWith(file + ':')

        and: 'and leaks no byte of the document itself'
        !reason.contains(SECRET)
        !reason.contains('Source:')

        where:
        file | scenario | document
        'task.json' | 'malformed JSON' | '{ "token": "' + SECRET + '"'
        'state.json' | 'malformed JSON' | '{ "token": "' + SECRET + '"'
        'task.json' | 'binds to nothing' | '{"version": 1, "decisions": "' + SECRET + '"}'
        'state.json' | 'binds to nothing' | '{"version": 1, "attempts": "' + SECRET + '"}'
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
