package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR20 of fix-egress-denial-channel (design D20) on the container medium: the asking round's commit a
 * sandboxed round's persistence builds outside the box ({@link EnvironmentAttemptPersistence})
 * carries the consult's denials on the consult of the round's stop, and the attempt's own denials list
 * keeps only the round's own. Every writer renders {@code state.json} through the one mapper, so this
 * is the medium's half of the wire round-trip.
 */
class InBoxConsultDenialsPersistSpec extends Specification implements InBoxPendingRound {

    @TempDir
    Path tempDir

    private TaskState stateAt(String commit) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(gitOutput(cloneDir, 'show', commit + ':' + STATE))))
    }

    // Scenario: git/git-task-persistence / A consult's denials persist with its record
    def "FR20: a sandboxed asking round's commit carries the consult's denial on its stop, and the attempt's own list keeps only the round's"() {
        given:
        setupPendingRound()
        def state = StartStates.at('implement')
                .recordConsultedRound(HostConsultDenialsPersistSpec.asking(TASK, rounds.opened(), 1), ExecutorVersions.none())

        when:
        persistence().persist(TASK, state, new ToolTrace(new AttemptKey(TASK, 'implement', 1), []))

        then:
        def round = stateAt(registered()).attempts().last()
        (round.stop() as Stop.DecisionNeeded).consult().denials() == [
            HostConsultDenialsPersistSpec.CONSULT_DENIAL
        ]
        round.denials() == [
            HostConsultDenialsPersistSpec.ROUND_DENIAL
        ]
    }
}
