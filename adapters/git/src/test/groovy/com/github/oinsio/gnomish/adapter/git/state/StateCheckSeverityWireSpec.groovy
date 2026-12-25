package com.github.oinsio.gnomish.adapter.git.state

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * The {@code state.json} check {@code severity} (FR6 of harden-verification-integrity, design D8):
 * every {@link Severity} constant survives the write and the read through the JSON document beside
 * every verdict kind, iterated over {@code values()} (testing.md, "Every wire vocabulary has a
 * round-trip spec"), so a resumed run reads back whether each recorded result gated the stage. A
 * document written before the field existed reads every check as {@code blocking}, the severity
 * every check had then; an unknown token makes the document unreadable rather than guessing.
 */
class StateCheckSeverityWireSpec extends Specification {

    private static final Instant STARTED_AT = Instant.parse('2026-12-05T09:00:00Z')

    private static final List<Verdict> VERDICTS = [
        new Verdict.Pass(null, []),
        new Verdict.Fail([
            new Finding('lint warning', 'A.java:1', null)
        ]),
        new Verdict.CannotVerify(UntrustedText.branchDocument('unreachable'), UntrustedText.branchDocument('503')),
    ]

    private static TaskState stateWith(List<CheckResult> checks) {
        def record = AttemptRecords.of(0, AttemptRecord.Result.PASSED, STARTED_AT, checks, ExecutorUsage.none(), [],
        Stop.none())
        new TaskState(new Position.AtStage('implement'), StageVisit.first(), 0, [record], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }

    private static String write(TaskState state) {
        TaskStateJson.mapper().writeValueAsString(StateJsonMapper.toDto(state))
    }

    private static TaskState read(String json) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(json)))
    }

    private static String documentWithCheckSeverity(String severityField) {
        """
        {
          "version": 2,
          "visit": {"number": 1, "openedBy": "started"},
          "position": {"type": "atStage", "stage": "implement"},
          "attemptsUsed": 0,
          "attempts": [{
            "taskId": "T-1",
            "stage": "implement",
            "roundToken": "0123456789abcdef0123456789abcdef01234567",
            "round": 0,
            "result": "passed",
            "startedAt": "2026-12-05T09:00:00Z",
            "checks": [{"ref": "command:lint", "verdict": "fail", "findings": [], "durationMillis": 3${severityField}}],
            "usage": [{"role": "transform", "executor": "claude", "provenance": "absent", "byTool": [], "byModel": {}}],
            "visit": 1
          }],
          "totals": {"byRole": {}, "cost": {"priced": 0, "unpricedTokens": {}, "complete": true}, "rounds": 0}
        }
        """
    }

    // FR6, D8: the severity of every recorded check result survives the state file, read back on a resume
    def "every severity round-trips through state.json beside every verdict kind: #severity"() {
        given:
        def checks = VERDICTS.withIndex().collect { verdict, i ->
            new CheckResult(new CheckRef(0, UntrustedText.branchDocument('command:check-' + i)), verdict,
            Duration.ofMillis(i), severity, [])
        }

        when:
        def json = write(stateWith(checks))
        def back = read(json).attempts()[0].checkResults()

        then: 'the token on the wire is the severity\'s own'
        StateJsonMapper.toDto(stateWith(checks)).attempts()[0].checks()*.severity() == [severity.wire()] * VERDICTS.size()

        and: 'the read-back results equal the written ones, severity included'
        back == checks

        where:
        severity << Severity.values()
    }

    // FR6: forward compatibility — a check recorded before severities existed was blocking
    def "a check written before the severity field existed reads as blocking"() {
        expect:
        read(documentWithCheckSeverity('')).attempts()[0].checkResults()[0].severity() == Severity.BLOCKING
    }

    // FR6: an unknown token is refused, not defaulted
    def "an unknown severity token makes the document unreadable"() {
        when:
        read(documentWithCheckSeverity(', "severity": "note"'))

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message.contains('note')
    }
}
