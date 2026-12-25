package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.domain.engine.AttemptKey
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
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR15 of fix-egress-denial-channel on the container medium: the round commit a sandboxed round's
 * persistence builds outside the box ({@link EnvironmentAttemptPersistence}), a check's pending
 * commit built from objects ({@link HostPendingCommit} over the factory clone) and a round's own
 * pending commit made in its running box ({@link InBoxPendingCommit}) each write the denials the
 * state holds, a check's under the check and an entry's under the entry, and the production reader
 * gives them back. Every writer renders {@code state.json} through the one mapper, so this is the
 * medium's half of the wire round-trip.
 */
class InBoxCheckDenialsPersistSpec extends Specification implements InBoxPendingRound {

    private static final Denial CHECK_DENIAL = new Denial(
    new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null),
    new DenialIdentity('0123456789abcdef0123456789abcdef', '4'))
    private static final Denial ROUND_DENIAL = Denial.unidentified(new Finding('egress denied: gnome.example:443', null, null))

    @TempDir
    Path tempDir

    private TaskState stateAt(String commit) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(gitOutput(cloneDir, 'show', commit + ':' + STATE))))
    }

    // Scenario: git/git-task-persistence / A check's denials persist with its result
    def "FR15: a sandboxed round's commit carries its check's denial under the check, and the attempt's own list keeps only the round's"() {
        given:
        setupPendingRound()
        def check = new CheckResult(new CheckRef(0, UntrustedText.factory('command:fetch')),
                new Verdict.Fail([
                    new Finding('red', null, null)
                ]), Duration.ofMillis(5), Severity.BLOCKING, [CHECK_DENIAL])
        def record = AttemptRecords.identified(TASK, 'implement', rounds.opened(), 1, AttemptRecord.Result.QUALITY_FAILURE,
                Instant.parse('2026-12-13T09:00:00Z'), [check], ExecutorUsage.none(), [ROUND_DENIAL], Stop.none())
        def state = StartStates.at('implement').recordQualityFailure(record, ExecutorVersions.none())

        when:
        persistence().persist(TASK, state, new ToolTrace(new AttemptKey(TASK, 'implement', 1), []))

        then:
        def recorded = stateAt(registered()).attempts().last()
        recorded.checkResults()*.denials() == [[CHECK_DENIAL]]
        recorded.denials() == [ROUND_DENIAL]
    }

    // Scenario: git/git-task-persistence / A pending poll keeps its requests' denials
    def "FR15: a check's pending commit, built outside the box, carries its entry's denial"() {
        given:
        setupPendingRound()
        def entry = new PendingPollRecord(new PendingSubject.Check(new CheckRef(0, UntrustedText.factory('executor:ci'))), 1,
                rounds.opened(), new PendingKey('run-1'), Instant.parse('2026-12-13T09:00:00Z'), [CHECK_DENIAL])

        when:
        persistence().persistPending(TASK, StartStates.at('implement').withPendingPolls([entry]))

        then:
        stateAt(registered()).pendingPolls() == [entry]
    }

    // Scenario: git/git-task-persistence / A pending poll keeps its requests' denials
    def "FR15: a round's own pending commit, made in its running box, carries its entry's denial"() {
        given:
        setupPendingRound(RoundClose.PENDING)
        def entry = new PendingPollRecord(PendingSubject.ROUND, 1, rounds.opened(), new PendingKey('job-7'),
                Instant.parse('2026-12-13T09:00:00Z'), [CHECK_DENIAL])

        when:
        persistence().persistPending(TASK, StartStates.at('implement').withPendingPolls([entry]))

        then:
        stateAt(registered()).pendingPolls() == [entry]
    }
}
