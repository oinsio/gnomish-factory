package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import java.nio.file.Files

/**
 * FR12 of fix-torn-pair-read (design D11): a task whose pin is the checkout of the clone a manual run
 * started in, in a clone with an {@code origin}. A claimed take of it is parked, and the command the
 * refusal names continues the same branch from the clone's checkout. Real git, the real claim choke
 * point and the git a serve slot is handed.
 */
class CheckoutPinnedTaskSpec extends UnreadableRefSpecBase {

    private static final String TASK = 'PROJ-1'
    private static final String CHECKOUT_LAW = 'CHECKOUT LAW: the clone holds this commit and origin does not.'

    def "FR12: a claimed take parks a task pinned to a clone's checkout, and run --resume goes on from the checkout"() {
        given:
        String comment = null
        repository().createTask(context(TASK), TaskStart.commit(cloneDir, 'HEAD'),
                new BasePin('HEAD', null, BaseRule.LOCAL_HEAD), StartStates.at('build'))
        persistOneRound(TASK, StartStates.at('build'))

        and: 'origin holds a tag called HEAD'
        def origin = tempDir.resolve('origin.git')
        gitOutput(origin, 'update-ref', 'refs/tags/HEAD', 'HEAD')

        and: 'the clone has moved on to a commit origin does not hold'
        commit(cloneDir, '.gnomish/instructions.md', CHECKOUT_LAW + '\n')

        when:
        def result = serveSlot().claimAndWork(resumeOrder(pipeline(), TASK))

        then: 'the task waits for a human, with the report in the tracker'
        1 * tracker.park(REF, ParkReason.INFRA, _ as String) >> { TaskRef ref, ParkReason reason, String report ->
            comment = report
        }
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.INFRA

        and: 'the comment says why, and closes with the one way on, named once'
        comment.contains('task was started from the commit its clone had checked out')
        comment.count('gnomish run --dir=<clone> --resume=<task>') == 1

        and: 'this pin cannot be re-pointed, and a returned task is refused again, so neither is advised'
        !comment.contains('re-point')
        !comment.contains('return the task to work')

        and: 'no attempt is counted, the claim is not released as an outage, and the feed goes on'
        0 * tracker.recordAbort(*_)
        0 * tracker.release(_)
        !conditions.remote().isOpen()

        when: 'the operator runs the command the report names'
        def prompts = tempDir.resolve('plain-round.log')
        def assembly = newAssembly(new ByteArrayInputStream(new byte[0]), System.out,
                testProperties(agentCliBinary: FakeAgentSupport.binaryCapturingStdin('plain-round', prompts)))
        new GitResumeRunner(assembly, TaskGitFixture.real(), registeredClone, 'taskId')
                .run(new RunOrder(cloneDir, null, pipeline(), false), TASK, null)

        then: 'the round ran under the law of the commit the clone has checked out'
        Files.readString(prompts).contains(CHECKOUT_LAW)

        and: 'the task is finished on its own branch'
        gitOutput(cloneDir, 'log', '--format=%s', "gnomish/${TASK}").contains('gnomish: task completed')
    }
}
