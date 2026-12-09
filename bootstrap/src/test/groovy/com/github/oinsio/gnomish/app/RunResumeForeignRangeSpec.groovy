package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.app.branch.BranchQuarantineException
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.TaskState
import java.nio.file.Files
import java.nio.file.Path
import java.time.ZoneOffset
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR23 of harden-verification-integrity (design D28 rule 2), on a real bare origin: {@code run
 * --resume} has no tracker to park a task in, so a foreign range met by the gate after its
 * reconcile ends the command with the diagnosis and an exit code of its own — before any
 * lifecycle commit, round or push, neither ref of the pair moved.
 */
class RunResumeForeignRangeSpec extends Specification implements OperatorPushFixture, AppAssemblyFixture {

    private static final String TASK = 'FOREIGN-1'
    private static final String BRANCH = 'gnomish/FOREIGN-1'
    private static final String REGISTER = 'refs/gnomish-factory/FOREIGN-1'

    @TempDir
    Path tempDir

    Path cloneDir
    Path origin
    RegisteredClone registeredClone

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'my-project')
        Files.createDirectories(cloneDir.resolve('.gnomish'))
        Files.writeString(cloneDir.resolve('.gnomish/instructions.md'), 'build it\n')
        commitAll(cloneDir)
        origin = initBareRepo(tempDir, 'origin.git')
        addRemote(cloneDir, 'origin', origin.toString())
        gitOutput(cloneDir, 'push', 'origin', 'HEAD:refs/heads/main')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
    }

    private RunAssembly assembly() {
        newAssembly(new ByteArrayInputStream(new byte[0]), new PrintStream(new ByteArrayOutputStream(), true, 'UTF-8'),
                FakeAgentSupport.propertiesFor('plain-round'))
    }

    // Scenario: lifecycle/task-branch-contract / A resume without a tracker refuses a foreign range
    def "FR23: run --resume over a foreign range at origin ends with the diagnosis and exit code 9, writing nothing"() {
        given: 'a run that escalated and parked on its branch, both refs at origin'
        def order = new RunOrder(cloneDir, null, ParkPipelines.escalating(), false)
        try {
            new GitModeRunner(assembly(), TaskGitFixture.real(), registeredClone, LiveConsoleIO.onStdout())
                    .run(order, context(TASK), TaskState.atStageStart('build'))
        } catch (RunParkedException ignored) {
            // the park this scenario starts from
        }
        def register = gitOutput(cloneDir, 'rev-parse', REGISTER)
        assert gitOutput(origin, 'rev-parse', REGISTER) == register

        and: 'an operator commit pushed onto it at origin'
        def foreign = pushedByOperator(tempDir, origin, BRANCH)

        when:
        new GitResumeRunner(assembly(), TaskGitFixture.real(), registeredClone, 'taskId').run(order, TASK, null)

        then: 'the command ends with the diagnosis, as its own line, under exit code 9'
        def refused = thrown(BranchQuarantineException)
        refused.shape() == new BranchShape.ForeignRange(register, foreign)
        RunExceptionReporting.calmLine(refused, new ProviderHoldLine(ZoneOffset.UTC), ProviderAccounts.gradedAtLoad([:])) == refused.message
        refused.message.contains('`gnomish admit <task>`')
        new RunExitCodeMapper().getExitCode(refused) == 9

        and: 'no lifecycle commit, no push: origin holds the operator tip over the unmoved register'
        gitOutput(origin, 'rev-parse', BRANCH) == foreign
        gitOutput(origin, 'rev-parse', REGISTER) == register
        gitOutput(cloneDir, 'rev-parse', REGISTER) == register
        gitOutput(cloneDir, 'rev-parse', BRANCH) == foreign
    }
}
