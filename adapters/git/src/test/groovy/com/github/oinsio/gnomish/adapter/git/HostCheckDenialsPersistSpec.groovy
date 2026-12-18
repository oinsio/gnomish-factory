package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.PendingPollRecord
import com.github.oinsio.gnomish.domain.engine.PendingSubject
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR15 of fix-egress-denial-channel on the host medium: the round commit ({@link
 * GitAttemptPersistence}), a check's pending commit ({@link HostPendingCommit}) and the lifecycle
 * rewrites of {@code state.json} that carry a recorded state forward (the host {@code TaskLifecycleStore}'s
 * decision append and resume) each keep the denials the state holds, a check's under the check and
 * an entry's under the entry, as the production reader of the recorded state gives them back.
 */
class HostCheckDenialsPersistSpec extends Specification implements HostSnapshotRound {

    private static final Denial CHECK_DENIAL = new Denial(
    new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null),
    new DenialIdentity('0123456789abcdef0123456789abcdef', '4'))
    private static final Denial ROUND_DENIAL = Denial.unidentified(new Finding('egress denied: gnome.example:443', null, null))

    @TempDir
    Path tempDir

    def setup() {
        setupHostRound()
        runRound(completed()) { gnomeWorks() }
    }

    private TaskState recorded() {
        store.readRecordedState(worktree(), TASK).orElseThrow()
    }

    /** The round's close with one check refused a destination, and a denial of the round's own. */
    private void persistRoundWithCheckDenial() {
        def check = new CheckResult(new CheckRef(0, UntrustedText.factory('command:fetch')),
                new Verdict.Fail([
                    new Finding('red', null, null)
                ]), Duration.ofMillis(5), Severity.BLOCKING, [CHECK_DENIAL])
        def record = AttemptRecords.identified(TASK, 'implement', cell.opened(), ROUND, AttemptRecord.Result.QUALITY_FAILURE,
                Instant.parse('2026-12-13T09:00:00Z'), [check], ExecutorUsage.none(), [ROUND_DENIAL], Stop.none())
        persistence().persist(TASK, recorded().recordQualityFailure(record, ExecutorVersions.none()),
                new ToolTrace(new AttemptKey(TASK, 'implement', ROUND), []))
    }

    // Scenario: git/git-task-persistence / A check's denials persist with its result
    def "FR15: the host round commit carries its check's denial under the check, and the attempt's own list keeps only the round's"() {
        when:
        persistRoundWithCheckDenial()

        then:
        def round = recorded().attempts().last()
        round.checkResults()*.denials() == [[CHECK_DENIAL]]
        round.denials() == [ROUND_DENIAL]
    }

    // Scenario: git/git-task-persistence / A pending poll keeps its requests' denials
    def "FR15: the host pending commit carries its entry's denial, and the recorded state gives it back"() {
        given:
        def entry = new PendingPollRecord(new PendingSubject.Check(new CheckRef(0, UntrustedText.factory('executor:ci'))), ROUND,
                cell.opened(), new PendingKey('run-1'), Instant.parse('2026-12-13T09:00:00Z'), [CHECK_DENIAL])

        when:
        persistence().persistPending(TASK, recorded().withPendingPolls([entry]))

        then:
        recorded().pendingPolls() == [entry]
    }

    // FR15: a lifecycle rewrite renders state.json from the state it is handed, which the caller
    //     read from the tip; whatever attempts that state keeps, the rewrite keeps their checks'
    //     denials (a stage reset drops the stage's attempts, the denials with them, by the domain)
    def "FR15: a host #transition handed a recorded state whose check carries a denial keeps it"() {
        given:
        persistRoundWithCheckDenial()
        def tipState = recorded()
        def repository = store.taskRepository(registeredClone)
        if (parked) {
            repository.recordOutcome(TASK, new TaskOutcome.Paused(tipState, FinalContextFixture.ANY, 'implement'), TrackerWrite.OWED)
        }

        when:
        write(repository, tipState)

        then:
        recorded().attempts().last().checkResults()*.denials() == [[CHECK_DENIAL]]
        recorded().attempts().last().denials() == [ROUND_DENIAL]

        where:
        transition | parked | write
        'decision append' | false | { TaskLifecycleStore r, TaskState s ->
            r.appendDecision(TASK, new Decision('proceed', 'implement', 'operator', null, DecisionScope.TASK), s)
        }
        'resume' | true | { TaskLifecycleStore r, TaskState s ->
            r.resumeFrom(TASK, s)
        }
    }
}
