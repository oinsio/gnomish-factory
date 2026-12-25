package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode

/**
 * FR12 of fix-torn-pair-read (design D11): a manual run without {@code --base} records the word
 * {@code HEAD} for the checkout of its clone, and neither the run nor its manual resume asks for a base
 * of origin. So the refusal of a base called {@code HEAD}, which stands at that door, never meets them.
 * One task goes through both commands, on real git, in a clone whose origin holds a branch and a tag
 * called {@code HEAD}.
 */
class ManualRunBaseRefreshSpec extends GitResumeSpecBase {

    private static final String TASK = 'PROJ-70'

    def "FR12: a manual run with --base=#base and its manual resume never ask for a base of origin"() {
        given:
        def origin = addOrigin(cloneDir, tempDir)
        def planted = gitOutput(origin, 'rev-parse', 'HEAD')
        gitOutput(origin, 'update-ref', 'refs/tags/HEAD', planted)
        gitOutput(origin, 'update-ref', 'refs/heads/HEAD', planted)
        def checkout = gitOutput(cloneDir, 'rev-parse', 'HEAD')
        assert planted != checkout

        and: 'the port every fetch of a base goes through'
        def baseRefs = Mock(BaseRefGit)
        def git = taskGit.withBaseRefs(baseRefs)
        def order = new RunOrder(cloneDir, base, pipeline(AdvancementMode.MANUAL), false)

        when: 'the run stops at its checkpoint'
        new GitModeRunner(
                newAssembly(new ByteArrayInputStream(new byte[0]), System.out, FakeAgentSupport.propertiesFor('plain-round')),
                git, registeredClone, LiveConsoleIO.onStdout())
                .run(order, context(TASK), StartStates.at('build'))

        then:
        def parked = thrown(RunParkedException)
        parked.outcome() instanceof TaskOutcome.Paused
        0 * baseRefs._

        and: 'the task is pinned to the word, with no kind, and started from the checkout'
        def record = taskGit.store().readRecordedTask(cloneDir, TASK).get().record()
        record.pin() == new BasePin('HEAD', null, rule)
        record.baseCommit() == checkout

        when: 'the operator resumes it by hand'
        newResumeRunner(new ByteArrayInputStream('y\n'.bytes), System.out, git).run(order, TASK, null)

        then: 'it finishes, and origin was again asked for no base'
        0 * baseRefs._
        gitOutput(cloneDir, 'log', '--format=%s', "gnomish/${TASK}").contains('gnomish: task completed')

        where:
        base | rule
        null | BaseRule.LOCAL_HEAD
        'HEAD' | BaseRule.EXPLICIT_ARGUMENT
    }
}
