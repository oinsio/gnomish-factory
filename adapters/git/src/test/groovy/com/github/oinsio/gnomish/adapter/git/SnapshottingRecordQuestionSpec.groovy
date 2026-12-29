package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR8 of add-subscription-limit-gate, design D19: the host snapshot step relays the record question to
 * the chain below as it relays {@code execute}, and takes no snapshot for asking — the question has no
 * side effect.
 */
class SnapshottingRecordQuestionSpec extends Specification {

    def delegate = Mock(StageExecutor)

    def "D19: the host snapshot step answers the record question with the chain's answer (#answer)"() {
        given:
        def chain = new GitHostRounds(new GitProcessRunner(), new VirtualClock(), ClaimEpochSource.NONE).snapshotting(delegate, new CurrentRound())
        def request = new StageExecutor.Request(new TaskContext('T-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        new StageDefinition('build', 'p', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'm', [:]), 'i.md', [],
        new AutonomyLimits(3), AdvancementMode.AUTO), new FakeWorkspace(), 0, [], new EntryExplanation.NoReason())

        when:
        def asked = chain.answersFromRecord(request)

        then:
        1 * delegate.answersFromRecord(request) >> answer
        0 * delegate._
        asked == answer

        where:
        answer << [true, false]
    }
}
