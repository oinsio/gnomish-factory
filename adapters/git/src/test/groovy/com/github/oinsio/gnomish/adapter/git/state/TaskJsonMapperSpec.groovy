package com.github.oinsio.gnomish.adapter.git.state

import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.app.port.git.UnsupportedStateFileVersionException
import com.github.oinsio.gnomish.app.port.tracker.fake.TrackerFixtureText
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.Provenance
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * Verifies {@link TaskJsonMapper} against the {@code task.json} v1 contract:
 * mapping FROM domain objects (TaskContext, Decision, RecordedOutcome, EscalationReport)
 * through the DTO tree and back, covering every sealed-type branch (all 4
 * RecordedOutcome kinds, all 7 EscalationReport kinds), plus null outcome/lastEscalation.
 * A task's birth goes through {@code birth}, which maps no outcome; every document that carries
 * one goes through {@code toDto(TaskRecord, TaskRun)} (design D17 of model-task-run-aggregate).
 *
 * FR3, FR4: task.json v1 contract, DTOs and mappers.
 */
class TaskJsonMapperSpec extends Specification {

    def someContext = new TaskContext(
    "task-1", UntrustedText.tracker("Fix flaky test"), UntrustedText.tracker("body text"),
    [
        new Decision("patch in place", "plan", "operator", Instant.parse("2026-07-16T14:21:30Z"), DecisionScope.TASK)
    ])
    def createdAt = Instant.parse("2026-07-18T09:00:00Z")
    def baseCommit = "abc123"

    // Scenario: git/git-task-persistence / task.json carries the task context and the outcome
    // FR4 of model-task-run-aggregate (D3): the version the mapper writes is the one it gates by, 2
    def "toDto maps taskId, title, body, createdAt, baseCommit, version=2"() {
        when:
        def dto = TaskJsonMapper.birth(new TaskRecord(someContext, baseCommit, createdAt, null, null, false, BasePin.UNPINNED, []))

        then:
        dto.version() == 2
        dto.taskId() == "task-1"
        dto.title() == "Fix flaky test"
        dto.body() == "body text"
        dto.createdAt() == "2026-07-18T09:00:00Z"
        dto.baseCommit() == "abc123"
    }

    def "toDto maps decisions in order with author, stage, at"() {
        when:
        def dto = TaskJsonMapper.birth(new TaskRecord(someContext, baseCommit, createdAt, null, null, false, BasePin.UNPINNED, []))

        then:
        dto.decisions() == [
            new TaskDecisionDto("patch in place", "operator", "plan", "2026-07-16T14:21:30Z", null, null, null, null, null, null)
        ]
    }

    def "toDto maps a decision with null author/stage/at"() {
        given:
        def context = new TaskContext("task-1", UntrustedText.tracker("t"), UntrustedText.tracker("b"), [
            new Decision("just a note", null, null, null, DecisionScope.TASK)
        ])

        when:
        def dto = TaskJsonMapper.birth(new TaskRecord(context, baseCommit, createdAt, null, null, false, BasePin.UNPINNED, []))

        then:
        dto.decisions() == [
            new TaskDecisionDto("just a note", null, null, null, null, null, null, null, null, null)
        ]
    }

    // M7 of model-task-run-aggregate (design D12, D17): a birth maps no outcome, so the record's own
    //     outcome, last escalation and mark are not read, whatever the record carries
    def "birth writes no outcome, no last escalation and no mark, even from a record that carries them"() {
        given:
        def denial = Denial.unidentified(new Finding('egress denied: paste.example.com:443', null, null))
        def pin = new BasePin('release/1.18', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT)
        def carried = new TaskRecord(someContext, baseCommit, createdAt, new RecordedOutcome.Completed(),
                new EscalationReport.AttemptsExhausted(3), true, pin, [denial])

        when:
        def dto = TaskJsonMapper.birth(carried)

        then:
        dto.outcome() == null
        dto.lastEscalation() == null
        dto.trackerWritePending() == null

        and: 'everything else is the record'
        TaskJsonMapper.fromDto(dto) == new TaskRecord(someContext, baseCommit, createdAt, null, null, false, pin, [denial])
    }

    def "toDto renders outcome and lastEscalation as null when both absent"() {
        when:
        def dto = TaskJsonMapper.birth(new TaskRecord(someContext, baseCommit, createdAt, null, null, false, BasePin.UNPINNED, []))

        then:
        dto.outcome() == null
        dto.lastEscalation() == null
    }

    def "toDto renders outcome completed"() {
        given:
        def outcome = new RecordedOutcome.Completed()

        when:
        def dto = documentOf(outcome, null)

        then:
        dto.outcome() == new TaskOutcomeDto.Completed("completed")
    }

    def "toDto renders outcome paused with passedStage"() {
        given:
        def outcome = new RecordedOutcome.Paused("implement")

        when:
        def dto = documentOf(outcome, null)

        then:
        dto.outcome() == new TaskOutcomeDto.Paused("paused", "implement")
    }

    def "toDto renders outcome escalated with nested report"() {
        given:
        def outcome = new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(3))

        when:
        def dto = documentOf(outcome, null)

        then:
        dto.outcome() == new TaskOutcomeDto.Escalated(
                "escalated", new EscalationReportDto.AttemptsExhausted("attemptsExhausted", 3))
    }

    def "toDto renders outcome aborted with failedAt and cause"() {
        given:
        def failedAt = new AttemptKey("task-1", "implement", 2)
        def outcome = new RecordedOutcome.Aborted(failedAt.toString(), UntrustedText.subprocess("disk full"))

        when:
        def dto = documentOf(outcome, null)

        then:
        dto.outcome() == new TaskOutcomeDto.Aborted("aborted", failedAt.toString(), "disk full")
    }

    def "toDto renders lastEscalation independently of outcome"() {
        given:
        def lastEscalation = new EscalationReport.DecisionNeeded(UntrustedText.agent("Refactor or patch?"), ConsultOptions.ofGnome([
            UntrustedText.agent("refactor"),
            UntrustedText.agent("patch")
        ]))

        when:
        def dto = documentOf(null, lastEscalation)

        then:
        dto.outcome() == null
        dto.lastEscalation() ==
                new EscalationReportDto.DecisionNeeded("decisionNeeded", "Refactor or patch?", ["refactor", "patch"], null, [], null)
    }

    def "toDto maps every EscalationReport kind"() {
        expect:
        documentOf(null, report).lastEscalation() == expected

        where:
        report | expected
        new EscalationReport.AttemptsExhausted(3) | new EscalationReportDto.AttemptsExhausted("attemptsExhausted", 3)
        new EscalationReport.DecisionNeeded(UntrustedText.agent("Q?"), ConsultOptions.ofGnome([
            UntrustedText.agent("a"),
            UntrustedText.agent("b")
        ])) | new EscalationReportDto.DecisionNeeded("decisionNeeded", "Q?", ["a", "b"], null, [], null)
        new EscalationReport.CannotVerify(new CheckRef(0, UntrustedText.manifest("command:./gradlew test")), UntrustedText.subprocess("timeout"), UntrustedText.subprocess("detail")) | new EscalationReportDto.CannotVerify("cannotVerify", "command:./gradlew test", "timeout", "detail")
        new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument("removed-stage"))) | new EscalationReportDto.PipelineMismatch("pipelineMismatch", "removed-stage", null, null)
        new EscalationReport.CannotExecute(UntrustedText.subprocess("adapter crashed"), []) | new EscalationReportDto.CannotExecute("cannotExecute", "adapter crashed", [])
        new EscalationReport.BudgetExhausted(UntrustedText.agent("token bound 1000")) | new EscalationReportDto.BudgetExhausted("budgetExhausted", "token bound 1000")
        new EscalationReport.TransitionStopped(new RuleRef("review", new Signal("revise")), EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 2, [
            new StageVisit(3, VisitOpening.SIGNALLED, Optional.of(new EntryReason(new RuleRef("review", new Signal("revise")), SignalSource.HUMAN)), OptionalInt.of(2))
        ]) | new EscalationReportDto.TransitionStopped("transitionStopped", new EscalationReportDto.Rule("review", "revise"), "ruleLimit", 2, [
            new StateVisitDto(3, "signalled", new StateEntryReasonDto("review", "revise", "human"), 2, null)
        ], null)
    }

    def "round-trip: serialize then deserialize a full TaskJsonDto tree is equal"() {
        given:
        def mapper = TaskStateJson.mapper()
        def dto = new TaskJsonDto(
                1,
                "task-1",
                "Title",
                "Body",
                "2026-07-18T09:00:00Z",
                "abc123",
                [
                    new TaskDecisionDto("patch in place", "operator", "plan", "2026-07-16T14:21:30Z", null, null, null, null, null, null)
                ],
                new TaskOutcomeDto.Escalated(
                        "escalated",
                        new EscalationReportDto.CannotVerify("cannotVerify", "external:ci", "timeout", "poll exceeded")),
                new EscalationReportDto.DecisionNeeded("decisionNeeded", "Refactor or patch?", ["refactor", "patch"], null, [], null),
                null, null, null, null, [])

        when:
        def json = mapper.writeValueAsString(dto)
        def roundTripped = mapper.readValue(json, TaskJsonDto)

        then:
        roundTripped == dto
    }

    def "round-trip: null outcome and null lastEscalation survive serialize/deserialize"() {
        given:
        def mapper = TaskStateJson.mapper()
        def dto = new TaskJsonDto(2, "task-1", "Title", "Body", "2026-07-18T09:00:00Z", "abc123", [], null, null, null, null, null, null, [])

        when:
        def json = mapper.writeValueAsString(dto)
        def roundTripped = mapper.readValue(json, TaskJsonDto)

        then:
        roundTripped == dto
        json.contains('"outcome":null')
        json.contains('"lastEscalation":null')
    }

    // Scenario: git/git-task-persistence / task.json carries the task context and the outcome
    def "round-trip: every TaskOutcomeDto kind survives serialize/deserialize"() {
        given:
        def mapper = TaskStateJson.mapper()
        def dto = new TaskJsonDto(2, "task-1", "Title", "Body", "2026-07-18T09:00:00Z", "abc123", [], outcome, null, null, null, null, null, [])

        when:
        def json = mapper.writeValueAsString(dto)
        def roundTripped = mapper.readValue(json, TaskJsonDto)

        then:
        roundTripped.outcome() == outcome

        where:
        outcome << [
            new TaskOutcomeDto.Completed("completed"),
            new TaskOutcomeDto.Paused("paused", "implement"),
            new TaskOutcomeDto.Escalated("escalated", new EscalationReportDto.AttemptsExhausted("attemptsExhausted", 3)),
            new TaskOutcomeDto.Aborted("aborted", "AttemptKey[taskId=task-1, stage=implement, attempt=2]", "disk full")
        ]
    }

    def "round-trip: every EscalationReportDto kind survives serialize/deserialize as lastEscalation"() {
        given:
        def mapper = TaskStateJson.mapper()
        def dto = new TaskJsonDto(2, "task-1", "Title", "Body", "2026-07-18T09:00:00Z", "abc123", [], null, escalation, null, null, null, null, [])

        when:
        def json = mapper.writeValueAsString(dto)
        def roundTripped = mapper.readValue(json, TaskJsonDto)

        then:
        roundTripped.lastEscalation() == escalation

        where:
        escalation << [
            new EscalationReportDto.AttemptsExhausted("attemptsExhausted", 3),
            new EscalationReportDto.DecisionNeeded("decisionNeeded", "Q?", ["a", "b"], null, [], null),
            new EscalationReportDto.CannotVerify("cannotVerify", "command:./gradlew test", "timeout", "detail"),
            new EscalationReportDto.PipelineMismatch("pipelineMismatch", "removed-stage", null, null),
            new EscalationReportDto.BudgetExhausted("budgetExhausted", "token bound 1000"),
            new EscalationReportDto.CannotExecute("cannotExecute", "adapter crashed", []),
            new EscalationReportDto.CannotExecute("cannotExecute", "adapter crashed", [
                new StateDenialDto(
                        "egress denied: paste.example.com:443", "paste.example.com:443/upload", "kind=http method=POST", null)
            ])
        ]
    }

    def "round-trip: unknown fields in the JSON are ignored on read"() {
        given:
        def mapper = TaskStateJson.mapper()
        def json = '''
        {
          "version": 2,
          "taskId": "task-1",
          "title": "Title",
          "body": "Body",
          "createdAt": "2026-07-18T09:00:00Z",
          "baseCommit": "abc123",
          "decisions": [],
          "outcome": null,
          "lastEscalation": null,
          "someFutureField": "ignored"
        }
        '''

        when:
        def dto = mapper.readValue(json, TaskJsonDto)

        then:
        dto.taskId() == "task-1"
        dto.version() == 2
    }

    def "readDto parses a version-2 document, tolerating unknown fields"() {
        given:
        def json = '''
        {
          "version": 2,
          "taskId": "task-1",
          "title": "Title",
          "body": "Body",
          "createdAt": "2026-07-18T09:00:00Z",
          "baseCommit": "abc123",
          "decisions": [],
          "outcome": null,
          "lastEscalation": null,
          "someFutureField": "ignored"
        }
        '''

        when:
        def dto = TaskJsonMapper.readDto(UntrustedText.branchDocument(json))

        then:
        dto.version() == 2
        dto.taskId() == "task-1"
    }

    // NFR-R2, FR1 of type-untrusted-text: the wire format did not change when the carrier
    //     arrived, so a task.json written before it existed — plain strings everywhere — still
    //     parses, and every free-text field the reader lifts out comes back a branch-document
    //     carrier rather than a plain string the rest of the factory could launder.
    def "a task.json written before the carrier existed reads into branch-document carriers"() {
        given: 'a document with no carrier anywhere in it, holding hostile text in every free field'
        def hostile = 'fatal: \u001B[2K refused'
        // JSON-escaped by the same mapper the writer uses, so the fixture is the document a
        // pre-carrier factory really wrote rather than one hand-escaped beside it.
        def quoted = TaskStateJson.mapper().writeValueAsString(hostile)
        def json = """
        {
          "version": 2,
          "taskId": "task-1",
          "title": ${quoted},
          "body": ${quoted},
          "createdAt": "2026-07-18T09:00:00Z",
          "baseCommit": "abc123",
          "decisions": [],
          "outcome": {"type": "aborted", "failedAt": "implement#0", "cause": ${quoted}},
          "lastEscalation": {"type": "cannotExecute", "cause": ${quoted}, "denials": []}
        }
        """

        when:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(json)))

        then: 'the text is carried, and tagged with the medium it was read from'
        content.context().title() == UntrustedText.branchDocument(hostile)
        content.context().title().provenance() == Provenance.BRANCH_DOCUMENT
        content.context().body().provenance() == Provenance.BRANCH_DOCUMENT

        and: 'including the two causes this task typed'
        (content.outcome() as RecordedOutcome.Aborted).cause() == UntrustedText.branchDocument(hostile)
        (content.outcome() as RecordedOutcome.Aborted).cause().provenance() == Provenance.BRANCH_DOCUMENT
        (content.lastEscalation() as EscalationReport.CannotExecute).cause().provenance() == Provenance.BRANCH_DOCUMENT

        and: 'byte for byte: the reader mints, it does not render'
        (content.outcome() as RecordedOutcome.Aborted).cause().forParsing() == hostile
    }

    // FR1, NFR-R2: the round trip this change owes — what the writer held and what the reader
    //     minted are one value, although the two carry different provenances (design D1, revised
    //     2026-09-17). The wire keeps the raw bytes; the writer is an exit, the reader a mint.
    def "a cause written to task.json equals the cause read back, and the wire keeps its bytes"() {
        given: 'an abort cause captured from a subprocess, with hostile bytes in it'
        def written = UntrustedText.subprocess('fatal: \u001B[2K refused\nCaused by: boom')
        def outcome = new RecordedOutcome.Aborted(new AttemptKey('task-1', 'implement', 0).toString(), written)

        when: 'it is serialized and read back the way the branch does it'
        def json = TaskStateJson.mapper().writeValueAsString(
                documentOf(outcome, null))
        def readBack = (TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(json)))
                .outcome() as RecordedOutcome.Aborted).cause()

        then: 'the two carriers are one value, under two provenances'
        readBack == written
        readBack.hashCode() == written.hashCode()
        readBack.provenance() == Provenance.BRANCH_DOCUMENT
        written.provenance() == Provenance.SUBPROCESS

        and: 'and every exit renders them identically'
        readBack.forLog() == written.forLog()
        readBack.forConsole() == written.forConsole()
        readBack.forComment() == written.forComment()
    }

    // FR4 of model-task-run-aggregate (D3): version 2 is the one version; the version of release
    //     0.1.0 and a later one are refused alike, before any binding is attempted
    def "readDto refuses version #version before attempting to bind the DTO shape"() {
        given:
        // shape is incompatible with TaskJsonDto to prove the version gate runs before any record binding
        def json = '{"version": ' + version + ', "somethingElseEntirely": true}'

        when:
        TaskJsonMapper.readDto(UntrustedText.branchDocument(json))

        then:
        def e = thrown(UnsupportedStateFileVersionException)
        e.message == "task.json: unsupported version ${version} (supported: 2)"
        e.fileName() == "task.json"
        e.foundVersion() == version
        e.supportedVersion() == 2

        where:
        version << [1, 3]
    }

    def "readDto refuses a document with no version field"() {
        given:
        def json = '{"taskId": "task-1"}'

        when:
        TaskJsonMapper.readDto(UntrustedText.branchDocument(json))

        then:
        def e = thrown(UnsupportedStateFileVersionException)
        e.message == "task.json: missing (supported: 2)"
        e.foundVersion() == -1
    }

    def "fromDto maps taskId, title, body, decisions, baseCommit, createdAt back to domain"() {
        given:
        def dto = TaskJsonMapper.birth(new TaskRecord(someContext, baseCommit, createdAt, null, null, false, BasePin.UNPINNED, []))

        when:
        def content = TaskJsonMapper.fromDto(dto)

        then:
        content.context() == someContext
        content.baseCommit() == baseCommit
        content.createdAt() == createdAt
        content.outcome() == null
        content.lastEscalation() == null
    }

    // FR2 of fix-denial-attribution-durability: the round that could not execute left no
    //     attempt record, so its egress denials ride the escalation itself — through the same
    //     finding shape a check's findings and an attempt's denials use.
    // Scenario: git/git-task-persistence / A parked task keeps the hung round's denial
    // Scenario: git/git-task-persistence / task.json carries the task context and the outcome
    def "toDto carries a CannotExecute escalation's denials under lastEscalation"() {
        given: 'an escalation for a round that recorded two egress denials'
        def escalation = new EscalationReport.CannotExecute(UntrustedText.subprocess("round timed out"), [
            Denial.unidentified(new Finding(
                    "egress denied: paste.example.com:443", "paste.example.com:443/upload", "kind=http method=POST")),
            Denial.unidentified(new Finding("egress denied: 10.0.0.5:22", null, null))
        ])

        when:
        def dto = documentOf(null, escalation)

        then: 'both denials are rendered in read order, in the state finding shape'
        (dto.lastEscalation() as EscalationReportDto.CannotExecute).denials() == [
            new StateDenialDto(
            "egress denied: paste.example.com:443", "paste.example.com:443/upload", "kind=http method=POST", null),
            new StateDenialDto("egress denied: 10.0.0.5:22", null, null, null)
        ]
    }

    // FR2 of fix-denial-attribution-durability: what the park wrote is what a resuming
    //     instance reads back — the escalation round-trips with its denials intact.
    def "fromDto reads a CannotExecute escalation's denials back into the domain report"() {
        given:
        def escalation = new EscalationReport.CannotExecute(UntrustedText.subprocess("round timed out"), [
            Denial.unidentified(new Finding(
                    "egress denied: paste.example.com:443", "paste.example.com:443/upload", "kind=http method=POST"))
        ])
        def dto = documentOf(null, escalation)

        when:
        def content = TaskJsonMapper.fromDto(dto)

        then:
        content.lastEscalation() == escalation
    }

    // FR2 of fix-denial-attribution-durability: the field is additive under contract v1 — a
    //     task.json written before it existed must keep parsing, with the denials read as empty.
    // Scenario: git/git-task-persistence / Pre-existing task files stay readable
    // Scenario: observability/status-report / An escalation without the denials field reads as empty
    def "readDto parses a cannotExecute escalation written before the denials field existed"() {
        given: 'a version-2 document whose escalation carries no denials field'
        def json = '''
        {
          "version": 2,
          "taskId": "task-1",
          "title": "Title",
          "body": "Body",
          "createdAt": "2026-07-18T09:00:00Z",
          "baseCommit": "abc123",
          "decisions": [],
          "outcome": null,
          "lastEscalation": { "type": "cannotExecute", "cause": "adapter crashed" }
        }
        '''

        when:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(json)))

        then: 'it parses, and the escalation reports no denials'
        content.lastEscalation() == new EscalationReport.CannotExecute(UntrustedText.subprocess("adapter crashed"), [])
    }

    // FR10, NFR-R2 of fix-egress-denial-channel: a task.json written before the read position was
    //     deleted still parses on resume, and nothing depends on the field
    // Scenario: git/git-task-persistence / A task file carrying a read position stays readable
    def "FR10: a task.json carrying a read position reads as the same file without it"() {
        given: 'a version-2 document carrying an escalation and the old read position, and the same without it'
        def body = '''
          "version": 2,
          "taskId": "task-1",
          "title": "Title",
          "body": "Body",
          "createdAt": "2026-07-18T09:00:00Z",
          "baseCommit": "abc123",
          "decisions": [],
          "outcome": null,
          "lastEscalation": { "type": "cannotExecute", "cause": "round timed out", "denials": [] }'''
        def with = '{' + body + ''',
          "egressCursor": { "source": "sha256:guard-container", "position": "2026-07-18T09:00:00.000000001Z" }
        }'''
        def without = '{' + body + '}'

        when:
        def read = TaskJsonMapper.readDto(UntrustedText.branchDocument(with))
        def plain = TaskJsonMapper.readDto(UntrustedText.branchDocument(without))

        then: 'it parses, and the document and the record are those of the file without the field'
        read == plain
        TaskJsonMapper.fromDto(read) == TaskJsonMapper.fromDto(plain)

        and: 'a rewrite of what was read drops the field'
        !TaskStateJson.mapper().writeValueAsString(read).contains('egressCursor')
    }

    // FR10 of add-claim-heartbeat, D8: the marker rewrite carries every other field
    def "withTrackerWritePending replaces only the marker"() {
        given:
        def dto = documentOf(null, new EscalationReport.CannotExecute(UntrustedText.subprocess("round timed out"), []), true)

        when:
        def cleared = dto.withTrackerWritePending(null)

        then:
        cleared.trackerWritePending() == null
        cleared == new TaskJsonDto(
                dto.version(),
                dto.taskId(),
                dto.title(),
                dto.body(),
                dto.createdAt(),
                dto.baseCommit(),
                dto.decisions(),
                dto.outcome(),
                dto.lastEscalation(),
                null,
                dto.baseRef(),
                dto.baseRule(),
                dto.baseKind(), [])
    }

    def "fromDto maps lastEscalation back to a domain EscalationReport"() {
        given:
        def lastEscalation = new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument("removed-stage")))
        def dto = documentOf(null, lastEscalation)

        when:
        def content = TaskJsonMapper.fromDto(dto)

        then:
        content.lastEscalation() == lastEscalation
    }

    def "fromDto maps outcome back onto its RecordedOutcome for every kind"() {
        given:
        def dto = documentOf(outcome, null)

        when:
        def content = TaskJsonMapper.fromDto(dto)

        then:
        content.outcome() == expectedOutcome

        where:
        outcome | expectedOutcome
        new RecordedOutcome.Completed() | new RecordedOutcome.Completed()
        new RecordedOutcome.Paused("implement") | new RecordedOutcome.Paused("implement")
        new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(3)) | new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(3))
        new RecordedOutcome.Aborted(new AttemptKey("task-1", "implement", 2).toString(), UntrustedText.subprocess("disk full")) | new RecordedOutcome.Aborted(new AttemptKey("task-1", "implement", 2).toString(), UntrustedText.branchDocument("disk full"))
    }

    /** A lifecycle write's document: the record read at birth, and the run the event left. */
    private TaskJsonDto documentOf(RecordedOutcome outcome, EscalationReport lastEscalation, boolean owed = false) {
        TaskJsonMapper.toDto(new TaskRecord(someContext, baseCommit, createdAt, null, null, false, BasePin.UNPINNED, []),
        new TaskRun(someContext, someState(), outcome, lastEscalation, owed))
    }

    private static TaskState someState() {
        return StartStates.at('implement')
    }

    // FR7 of fix-denial-attribution-durability: the escalation path carries identities exactly
    //     like the attempt path, so a resume merges a re-read of a drained round's denials too
    // Scenario: git/git-task-persistence / An escalation denial carries its identity when known
    // Scenario: sandbox/sandbox-egress / The identity stays out of status.json and the text render
    def "FR7: an escalation denial's identity survives the task.json round-trip"() {
        given: 'a drained denial the guard stamped'
        def escalation = new EscalationReport.CannotExecute(UntrustedText.subprocess("round timed out"), [
            new Denial(
                    new Finding("egress denied: paste.example.com:443", "paste.example.com:443", "kind=connect"),
                    new DenialIdentity('0123456789abcdef0123456789abcdef', '5'))
        ])

        when:
        def dto = documentOf(null, escalation)
        def json = TaskStateJson.mapper().writeValueAsString(dto)

        then: 'the identity rides the denial entry'
        json.contains('"identity":{"source":"0123456789abcdef0123456789abcdef","at":"5"}')

        and: 'and rebuilds identical'
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(json))).lastEscalation() == escalation
    }

    // FR7: "unknown, keep" — a denial entry written before identities existed still parses
    // Scenario: git/git-task-persistence / An escalation denial carries its identity when known
    def "FR7: an escalation denial written before identities existed reads as unidentified"() {
        given:
        def json = '''
        {
          "version": 2,
          "taskId": "task-1",
          "title": "Title",
          "body": "Body",
          "createdAt": "2026-07-18T09:00:00Z",
          "baseCommit": "abc123",
          "decisions": [],
          "outcome": null,
          "lastEscalation": {
            "type": "cannotExecute",
            "cause": "adapter crashed",
            "denials": [{ "message": "egress denied: paste.example.com:443" }]
          }
        }
        '''

        when:
        def escalation = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(json))).lastEscalation()

        then:
        (escalation as EscalationReport.CannotExecute).denials()*.identity() == [null]
    }

    // FR14 of model-task-run-aggregate (design D17): a lifecycle write's document is the run the
    //     event left, over the birth facts and the interrupted-round denials of the document it read
    def "toDto of a run takes the birth facts and the denials from the record read and every other field from the run, #label"() {
        given:
        def denial = new Denial(new Finding('egress denied: paste.example.com:443', null, null),
                new DenialIdentity('0123456789abcdef0123456789abcdef', '7'))
        def read = new TaskRecord(new TaskContext('task-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), []), baseCommit,
        createdAt, new RecordedOutcome.Completed(), null, false, pin, [denial])
        def run = new TaskRun(someContext, StartStates.at('plan'), outcome, last, owed)

        when:
        def back = TaskJsonMapper.fromDto(TaskJsonMapper.toDto(read, run))

        then:
        back == new TaskRecord(someContext, baseCommit, createdAt, outcome, last, owed, pin, [denial])
        back.run(StartStates.at('plan')) == run

        where:
        label | pin | outcome | last | owed
        'pinned, owed' | new BasePin('release/1.18', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT) | new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(3)) | new EscalationReport.AttemptsExhausted(3) | true
        'unpinned' | BasePin.UNPINNED | null | null | false
        'paused' | BasePin.UNPINNED | new RecordedOutcome.Paused('plan') | new EscalationReport.AttemptsExhausted(2) | true
        'completed' | BasePin.UNPINNED | new RecordedOutcome.Completed() | null | true
        'aborted' | BasePin.UNPINNED | new RecordedOutcome.Aborted('task-1/plan/0', UntrustedText.subprocess('boom')) | null | false
    }
}
