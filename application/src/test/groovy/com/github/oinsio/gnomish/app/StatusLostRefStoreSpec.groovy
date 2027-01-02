package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.SeededCloneFixture
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.gitobjects.RefTables
import java.nio.file.Path
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11, "A listing of such a store is empty"): {@code gnomish
 * status} on a real clone that holds a task and whose ref store lost its list of tables. Git lists no
 * branch there and exits 0. The command fails with the reason and never says that there are no tasks.
 */
class StatusLostRefStoreSpec extends Specification implements SeededCloneFixture {

    @TempDir
    Path tempDir

    def setup() {
        setupSeededClone()
        persistRound('PROJ-1', StartStates.at('implement'))
        assert gitOutput(cloneDir, 'rev-parse', '--show-ref-format') == 'reftable'
    }

    // Scenario: cli/task-inspection / A failed enumeration is an error, not an empty table
    def "FR12: status#option fails with git's condition in a clone that lost its list of ref tables"() {
        given:
        def console = new ScriptedConsoleIO()
        def args = new DefaultApplicationArguments(([
            'status',
            "--dir=${cloneDir}".toString()
        ] + option) as String[])
        RefTables.loseList(cloneDir.resolve('.git'))

        when:
        new StatusCommand(TaskGitFixture.realClaimless(), RegisteredCloneFixture.scope(registeredClone), console, TrackerValidatorStub.plainSource()).run(args)

        then: 'nothing is printed, "no tasks found" included'
        console.printed == []

        and: 'the failure names what was read and what git answered'
        def failure = thrown(BranchTipUnavailableException)
        failure.message.contains('could not read refs/heads/gnomish/* and refs/remotes/origin/gnomish/*: git show-ref exited 2')
        failure.message.contains('git listed no ref, but main-worktree/HEAD cannot be read either')
        new RunExitCodeMapper().getExitCode(failure) == 1

        where:
        option << [[], ['--json']]
    }
}
