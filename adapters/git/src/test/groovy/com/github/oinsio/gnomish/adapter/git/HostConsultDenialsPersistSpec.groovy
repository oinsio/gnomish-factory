package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR20 of fix-egress-denial-channel (design D20) on the host medium: the asking round's commit
 * ({@link GitAttemptPersistence}) carries the consult's denials on the consult of the round's stop,
 * where the production reader of the recorded state gives them back, and the attempt's own denials
 * list keeps only the round's own.
 */
class HostConsultDenialsPersistSpec extends Specification implements HostSnapshotRound {

    static final Denial CONSULT_DENIAL = new Denial(
    new Finding('egress denied: pypi.org:443', 'pypi.org:443/simple', null),
    new DenialIdentity('0123456789abcdef0123456789abcdef', '2'))
    static final Denial ROUND_DENIAL = Denial.unidentified(new Finding('egress denied: gnome.example:443', null, null))
    static final RecordedConsult CONSULT = new RecordedConsult('claude@built-in', DecisionScope.TASK,
    Instant.parse('2026-12-13T09:01:00Z'), new RecordedConsult.CannotDecide(UntrustedText.agent('no rule covers it')),
    [CONSULT_DENIAL])

    @TempDir
    Path tempDir

    def setup() {
        setupHostRound()
        runRound(completed()) { gnomeWorks() }
    }

    /** The asking round as the transition records it: its stop carries the consult (D12 of add-decision-arbiter). */
    static AttemptRecord asking(String task, RoundToken token, int round) {
        def stop = new Stop.DecisionNeeded(UntrustedText.agent('Ship it?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ])).consulted(CONSULT)
        AttemptRecords.identified(task, 'implement', token, round, AttemptRecord.Result.DECISION_NEEDED,
                Instant.parse('2026-12-13T09:00:00Z'), [], ExecutorUsage.none(), [ROUND_DENIAL], stop)
    }

    // Scenario: git/git-task-persistence / A consult's denials persist with its record
    def "FR20: the host asking round's commit carries the consult's denial on its stop, and the attempt's own list keeps only the round's"() {
        given:
        def state = store.readRecordedState(worktree(), TASK).orElseThrow()
                .recordConsultedRound(asking(TASK, cell.opened(), ROUND), ExecutorVersions.none())

        when:
        persistence().persist(TASK, state, new ToolTrace(new AttemptKey(TASK, 'implement', ROUND), []))

        then:
        def round = store.readRecordedState(worktree(), TASK).orElseThrow().attempts().last()
        (round.stop() as Stop.DecisionNeeded).consult().denials() == [CONSULT_DENIAL]
        round.denials() == [ROUND_DENIAL]
    }
}
