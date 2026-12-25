package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.gitobjects.GitObjectsException
import java.time.ZoneOffset

/**
 * FR12 of fix-torn-pair-read (design D11): the law of a manually resumed task comes from the branch
 * its pin names, or the resume is refused. A real clone and a real {@code run --resume}, from the
 * pin in {@code task.json} to the refusal the operator reads.
 */
class ManualResumePinnedLawSpec extends GitResumeSpecBase {

    private static final String TASK = 'PROJ-60'
    private static final String BASE = 'release/1.18'
    private static final String BASE_REF = 'refs/heads/release/1.18'

    def setup() {
        def pin = new BasePin(BASE, BaseRefKind.BRANCH, BaseRule.DESIGNATOR)
        repository().createTask(context(TASK), TaskStart.commit(cloneDir, 'HEAD'), pin, StartStates.at('build'))
        persistOneRound(TASK, StartStates.at('build'))
    }

    // Scenario: git/git-task-persistence / A tag does not stand in for the pinned branch of a task's law
    def "FR12: a tag called by the full name of a missing base branch gives the resume no law"() {
        given: 'the clone lacks the base branch, and a tag bears its full ref name'
        gitOutput(cloneDir, 'tag', BASE_REF, 'HEAD')
        assert gitOutput(cloneDir, 'rev-parse', '--verify', BASE_REF) == gitOutput(cloneDir, 'rev-parse', 'HEAD')

        when:
        resume()

        then: 'the base resolves to no commit, and the operator reads that as a usage error'
        def refused = thrown(UsageException)
        refused.message.contains("'${BASE_REF}' resolves to no commit")
        operatorLine(refused) == refused.message
        new RunExitCodeMapper().getExitCode(refused) == 2
    }

    def "FR12: a base branch that exists and cannot be read refuses the resume with git's reason"() {
        given: 'the base branch exists and names a branch that does not'
        gitOutput(cloneDir, 'symbolic-ref', BASE_REF, 'refs/heads/nowhere')

        when:
        resume()

        then: 'it is not reported as a base that resolves to no commit'
        def refused = thrown(GitObjectsException)
        refused.message.startsWith("could not read ${BASE_REF}: git show-ref exited 128: the ref exists and does not resolve. ")

        and: 'the command fails as a fault, with the reason on its own line'
        operatorLine(refused) == null
        new RunExitCodeMapper().getExitCode(refused) == 1
    }

    // A manual run without --base records its base as the word HEAD, with no kind.
    // Scenario: git/git-task-persistence / A tag named HEAD does not stand in for a missing checkout
    def "FR12: a tag called HEAD gives no law to the resume of a task pinned to a checkout whose branch is gone"() {
        given:
        def task = 'PROJ-61'
        repository().createTask(context(task), TaskStart.commit(cloneDir, 'HEAD'),
                new BasePin('HEAD', null, BaseRule.LOCAL_HEAD), StartStates.at('build'))
        persistOneRound(task, StartStates.at('build'))
        gitOutput(cloneDir, 'update-ref', 'refs/tags/HEAD', 'HEAD')
        gitOutput(cloneDir, 'update-ref', '-d', gitOutput(cloneDir, 'symbolic-ref', 'HEAD'))

        when:
        resume(task)

        then:
        def refused = thrown(UsageException)
        refused.message.contains("'HEAD' resolves to no commit")
        operatorLine(refused) == refused.message
        new RunExitCodeMapper().getExitCode(refused) == 2
    }

    private void resume(String task = TASK) {
        newResumeRunner(new ByteArrayInputStream(new byte[0]), System.out)
                .run(new RunOrder(cloneDir, null, pipeline(), false), task, null)
    }

    private static String operatorLine(Throwable failure) {
        RunExceptionReporting.calmLine(failure, new ProviderHoldLine(ZoneOffset.UTC), ProviderAccounts.gradedAtLoad([:]))
    }
}
