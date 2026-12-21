package com.github.oinsio.gnomish.adapter.git.state

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.PendingPollRecord
import com.github.oinsio.gnomish.domain.engine.PendingSubject
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * The denials of a check result and of a pending poll entry in {@code state.json} (FR15, NFR-R2 of
 * fix-egress-denial-channel; design D14): both lists go through {@link StateDenialMapper}, the one
 * denial shape of the state file, so they survive the document text with their identities; they are
 * written on every check and every entry, possibly empty, as an attempt's list is; and a document
 * written before them reads both as empty.
 */
class StateCheckDenialsWireSpec extends Specification {

    private static final Instant STARTED = Instant.parse('2026-12-13T09:00:00Z')
    private static final RoundToken TOKEN = RoundToken.of('0123456789abcdef0123456789abcdef01234567')

    private static final Denial IDENTIFIED = new Denial(
    new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null),
    new DenialIdentity('0123456789abcdef0123456789abcdef', '7'))
    private static final Denial UNIDENTIFIED = Denial.unidentified(
    new Finding('egress denied: 203.0.113.9:443', null, 'CONNECT refused'))
    private static final Denial ROUND_OWN = Denial.unidentified(new Finding('egress denied: gnome.example:443', null, null))

    private static CheckResult check(int index, Verdict verdict, List<Denial> denials) {
        new CheckResult(new CheckRef(0, UntrustedText.branchDocument('command:check-' + index)), verdict,
                Duration.ofMillis(index), Severity.BLOCKING, denials)
    }

    private static PendingPollRecord entry(String key, List<Denial> denials) {
        new PendingPollRecord(new PendingSubject.Check(new CheckRef(1, UntrustedText.branchDocument('executor:ci'))),
                0, TOKEN, new PendingKey(key), STARTED, denials)
    }

    private static TaskState stateWith(List<CheckResult> checks, List<Denial> roundDenials = []) {
        def record = AttemptRecords.of(0, AttemptRecord.Result.QUALITY_FAILURE, STARTED, checks, ExecutorUsage.none(),
                roundDenials, Stop.none())
        new TaskState(new Position.AtStage('verify'), StageVisit.first(), 1, [record], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }

    private static String write(TaskState state) {
        TaskStateJson.mapper().writeValueAsString(StateJsonMapper.toDto(state))
    }

    private static TaskState read(String json) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(json)))
    }

    // FR15: toDto -> JSON text -> fromDto is the identity for a check's denials, beside every verdict kind
    // Scenario: git/git-task-persistence / A check's denials persist with its result
    def "a check's denials survive the state.json write and read beside its #verdict.class.simpleName verdict"() {
        given:
        def checks = [
            check(0, verdict, [IDENTIFIED, UNIDENTIFIED]),
            check(1, verdict, [])
        ]
        def state = stateWith(checks, [ROUND_OWN])

        when:
        def back = read(write(state))

        then: 'each check reads back with its own denials, identities included'
        back == state
        back.attempts()[0].checkResults()*.denials() == [
            [IDENTIFIED, UNIDENTIFIED],
            []
        ]

        and: 'the attempt\'s own list holds the round\'s denial only'
        back.attempts()[0].denials() == [ROUND_OWN]

        where:
        verdict << [
            new Verdict.Pass(null, []),
            new Verdict.Fail([
                new Finding('red', 'A.java:1', null)
            ]),
            new Verdict.CannotVerify(UntrustedText.branchDocument('unreachable'), UntrustedText.branchDocument('503')),
        ]
    }

    // FR15, D14: the shape on the wire — the attempt denial shape under the check, never under the attempt
    def "a check's denials are written under the check in the attempt denial shape, and an empty list is written as []"() {
        when:
        def tree = TaskStateJson.mapper().readTree(write(stateWith([
            check(0, new Verdict.Fail([]), [IDENTIFIED]),
            check(1, new Verdict.Pass(null, []), [])
        ])))
        def attempt = tree.get('attempts').get(0)

        then:
        attempt.get('checks').get(0).get('denials').toString() ==
                '[{"message":"egress denied: paste.example.com:443","location":"paste.example.com:443/upload",' +
                '"details":null,"identity":{"source":"0123456789abcdef0123456789abcdef","at":"7"}}]'
        attempt.get('checks').get(1).get('denials').toString() == '[]'
        attempt.get('denials').toString() == '[]'
    }

    // FR15: a pending poll entry's denials survive the document text, with their identities
    // Scenario: git/git-task-persistence / A pending poll keeps its requests' denials
    def "a pending poll entry's denials survive the state.json write and read"() {
        given:
        def state = stateWith([]).withPendingPolls([
            entry('run-1', [IDENTIFIED, UNIDENTIFIED]),
            entry('run-2', [])
        ])

        when:
        def json = write(state)

        then:
        read(json) == state
        read(json).pendingPolls()*.denials() == [
            [IDENTIFIED, UNIDENTIFIED],
            []
        ]
        TaskStateJson.mapper().readTree(json).get('pendingPolls').get(1).get('denials').toString() == '[]'
    }

    // NFR-R2: a document written before the lists existed parses under contract v1, both lists empty
    // Scenario: git/git-task-persistence / A state file without check denials stays readable
    def "a state file whose check results and pending polls carry no denials field reads both lists as empty"() {
        given:
        def json = '''
        {
          "version": 2,
          "visit": {"number": 1, "openedBy": "started"},
          "position": {"type": "atStage", "stage": "verify"},
          "attemptsUsed": 1,
          "attempts": [{
            "taskId": "T-1",
            "stage": "verify",
            "roundToken": "0123456789abcdef0123456789abcdef01234567",
            "round": 0,
            "result": "qualityFailure",
            "startedAt": "2026-12-13T09:00:00Z",
            "checks": [{"ref": "command:lint", "verdict": "fail", "findings": [], "durationMillis": 3, "severity": "blocking"}],
            "usage": [{"role": "transform", "executor": "claude", "provenance": "absent", "byTool": [], "byModel": {}}],
            "visit": 1
          }],
          "pendingPolls": [{"subject": "check", "check": {"index": 1, "ref": "executor:ci"}, "attempt": 0,
            "token": "0123456789abcdef0123456789abcdef01234567", "key": "run-1", "since": "2026-12-13T09:00:00Z"}],
          "totals": {"byRole": {}, "cost": {"priced": 0, "unpricedTokens": {}, "complete": true}, "rounds": 0}
        }
        '''

        when:
        def state = read(json)

        then:
        state.attempts()[0].checkResults()*.denials() == [[]]
        state.pendingPolls()*.denials() == [[]]
        state.pendingPolls()*.key()*.value() == ['run-1']
    }
}
