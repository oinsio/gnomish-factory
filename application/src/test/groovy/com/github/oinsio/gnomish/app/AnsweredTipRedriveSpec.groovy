package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.RecordedDecision
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.tracker.HumanReply
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification

/**
 * FR12 of harden-task-branch-contract; FR8, NFR-R1 of add-decision-arbiter (design D12 step 5): a
 * picked-up tip with no outcome settles, before any round, the acknowledge of a human decision the
 * tracker still reports pending and the advisory note of an arbiter's decision; a tip with an outcome
 * or no decision is asked nothing.
 */
class AnsweredTipRedriveSpec extends Specification {

    static final TaskRef REF = new TaskRef('PROJ-1')
    static final Instant AT = Instant.parse('2026-12-07T09:00:00Z')
    static final String COMMIT = '0123456789abcdef0123456789abcdef01234567'
    static final DecisionsSection ARBITER =
    new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:]), 'rules.md', 3, DecisionScope.TASK)
    static final Decision ARBITERS = new Decision('keep it', 'build', ARBITER.executor().registryName(), AT, DecisionScope.TASK)
    static final Decision HUMANS = new Decision('go ahead', 'build', 'tracker', AT, DecisionScope.TASK)

    Tracker tracker = Mock()
    TaskStoreGit store = Mock()

    private TakeOrder order() {
        def stage = new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
        'instructions.md', [], new AutonomyLimits(1), AdvancementMode.AUTO, false, ARBITER)
        TrackerTaskFixtures.orderFor(REF, tracker, new InstanceId('gnomish', 'ab12cd'),
                new PipelineDefinition('1', new AutonomyLimits(1), [stage]))
    }

    private static ResumeBootstrap tip(List<Decision> decisions, RecordedOutcome outcome = null) {
        new ResumeBootstrap('PROJ-1', new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), decisions),
                outcome, null, Path.of('/tmp/unused'), new BranchAdoption.AlreadyLocal('PROJ-1'), 'base-commit', false, BasePin.UNPINNED)
    }

    // NFR-R1, D12 step 5: an Answered tip with the arbiter's decision last re-posts its note from the clone's branch read;
    // the tip's visit a decision opened (D4 of model-task-run-aggregate; the live decision commit records it from task 6.4)
    def "NFR-R1: an Answered tip with the arbiter's decision last re-posts its advisory note"() {
        given:
        tracker.collectDecisions(REF) >> []

        when:
        AnsweredTipRedrive.settle(order(), store, tip([ARBITERS]), StartStates.at('build').decided())

        then:
        1 * store.lastDecision(Path.of('/tmp/gnomish-clone'), 'PROJ-1') >> Optional.of(new RecordedDecision(ARBITERS, 1, COMMIT))
        1 * tracker.postNote(REF, { it.contains(COMMIT) })
        0 * tracker.acknowledgeDecision(*_)
    }

    // FR12: a human decision the tracker still reports pending is acknowledged again, and no note is owed
    def "FR12: a human decision still pending on the tracker is acknowledged, and no advisory note is posted"() {
        given:
        tracker.collectDecisions(REF) >> [
            new HumanReply('go ahead', AT)
        ]

        when:
        AnsweredTipRedrive.settle(order(), store, tip([HUMANS]), StartStates.at('build'))

        then:
        1 * tracker.acknowledgeDecision(REF, _)
        0 * tracker.postNote(*_)
        0 * store.lastDecision(*_)
    }

    // FR12, NFR-R1: a tip with an outcome, or with no decision, owes neither and asks the tracker nothing
    def "NFR-R1: a tip with #label owes nothing and reads nothing"() {
        when:
        AnsweredTipRedrive.settle(order(), store, branch, StartStates.at('build'))

        then:
        0 * tracker._
        0 * store._

        where:
        label | branch
        'an outcome' | tip([ARBITERS], new RecordedOutcome.Paused('build'))
        'no decision' | tip([])
    }
}
