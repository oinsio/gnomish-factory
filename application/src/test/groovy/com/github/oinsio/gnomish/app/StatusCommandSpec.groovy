package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.GitTaskRepository
import com.github.oinsio.gnomish.adapter.git.SeededCloneFixture
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.port.console.ConsoleIO
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.app.port.git.BranchStateResult
import com.github.oinsio.gnomish.app.port.git.TaskListingFailedException
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.status.RecordedTaskReport
import com.github.oinsio.gnomish.status.json.StatusReportJsonMapper
import java.nio.file.Files
import java.nio.file.Path
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13, FR6 of add-git-workflow (task 5.3): {@code gnomish status --dir <clone> <task>} renders
 * text/JSON v1 from the branch state reader and shows the worktree path. Real git repos throughout
 * (matching {@code BranchStateReaderSpec}'s adapter-layer convention) — no stubbing of the reader.
 * The seeded-clone setup comes from {@link SeededCloneFixture} (test-fixtures, shared with the
 * git adapter's own usage-walker specs).
 */
class StatusCommandSpec extends Specification implements SeededCloneFixture, StdoutCaptureFixture {

    /** U+202E RIGHT-TO-LEFT OVERRIDE: neutralized by the console's human path, kept by the machine one. */
    private static final String BIDI_OVERRIDE = '\u202E'

    /** A tracker title as an attacker would write it: an OSC 52 clipboard sequence and a bidi override. */
    private static final String HOSTILE_TITLE = 'Fix \u001B]52;c;SGk=\u0007the ' + BIDI_OVERRIDE + 'thing'

    @TempDir
    Path tempDir

    def setup() {
        setupSeededClone()
    }

    private StatusCommand newCommand() {
        newCommand(registeredClone)
    }

    private StatusCommand newCommand(RegisteredClone clone) {
        new StatusCommand(TaskGitFixture.realClaimless(), RegisteredCloneFixture.scope(clone), liveConsole(), TrackerValidatorStub.plainSource())
    }

    private StatusCommand newCommand(ScriptedConsoleIO console) {
        new StatusCommand(TaskGitFixture.realClaimless(), RegisteredCloneFixture.scope(registeredClone), console, TrackerValidatorStub.plainSource())
    }

    // Scenario: cli/task-inspection / Status renders through the status-report contract
    def "FR13: text render of a found task prints the status block"() {
        given:
        persistRound('PROJ-1', StartStates.at('implement'))
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir, 'PROJ-1')

        when:
        def output = captureStdout { newCommand().run(args) }

        then:
        output.contains('Task: PROJ-1')
        output.contains('Fix the thing')
        output.contains('Stage: implement')
    }

    // Scenario: cli/task-inspection / Status renders through the status-report contract
    def "FR13: --json render of a found task prints the v1 JSON contract"() {
        given:
        persistRound('PROJ-2', StartStates.at('implement'))
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir, 'PROJ-2', '--json')

        when:
        def output = captureStdout { newCommand().run(args) }

        then:
        output.contains('"version" : 1')
        output.contains('"id" : "PROJ-2"')
    }

    // Scenario: git/git-task-persistence / The worktree path is shown to the operator
    def "FR6: the worktree path is shown for a found task"() {
        given:
        persistRound('PROJ-3', StartStates.at('implement'))
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir, 'PROJ-3')
        def expectedWorktree = worktreeFor('PROJ-3')

        when:
        def output = captureStdout { newCommand().run(args) }

        then:
        output.contains('Worktree: ' + expectedWorktree)
    }

    // Scenario: cli/task-inspection / Interrupted task reported honestly
    def "task-inspection: interrupted task (outcome null) is rendered honestly as in-progress"() {
        given: 'a task with a recorded round but no recordOutcome call — a crash mid-flight'
        persistRound('PROJ-4', StartStates.at('implement'))
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir, 'PROJ-4', '--json')

        when:
        def output = captureStdout { newCommand().run(args) }

        then: 'contract v1 renders a null outcome field, matching the nullable live fields'
        output.contains('"outcome" : null')
    }

    def "FR13, UX3: a task branch absent everywhere prints a plain not-found message and throws TaskNotFoundException, no stack trace"() {
        given:
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir, 'NO-SUCH-TASK')

        when:
        def output = captureStdoutExpectingThrow(TaskNotFoundException) {
            newCommand().run(args)
        }

        then:
        output.contains('task not found')
        output.contains('NO-SUCH-TASK')
    }

    // Scenario: cli/task-inspection / Deleted branch after merge
    def "FR13, UX3, D15: 'Deleted branch after merge' — a branch that existed and was deleted reports not-found the same as a never-existing task"() {
        given: 'a task branch created, its worktree removed, then the branch deleted — mirroring a merged-and-cleaned-up PR'
        persistRound('PROJ-7', StartStates.at('implement'))
        def worktree = worktreeFor('PROJ-7')
        runner.run(cloneDir, 'worktree', 'remove', '--force', worktree.toString())
        runner.run(cloneDir, 'branch', '-D', 'gnomish/PROJ-7')
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir, 'PROJ-7')

        when:
        def output = captureStdoutExpectingThrow(TaskNotFoundException) {
            newCommand().run(args)
        }

        then:
        output.contains('task not found: PROJ-7')
    }

    def "FR13: status without a <task> argument lists all tasks as a text table"() {
        given:
        persistRound('PROJ-5', StartStates.at('implement'))
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir)

        when:
        def output = captureStdout { newCommand().run(args) }

        then:
        output.contains('PROJ-5')
        output.contains('implement')
    }

    def "FR13: status without a <task> argument, --json lists all tasks as a JSON array"() {
        given:
        persistRound('PROJ-6', StartStates.at('implement'))
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir, '--json')

        when:
        def output = captureStdout { newCommand().run(args) }

        then:
        output.contains('"taskId" : "PROJ-6"')
    }

    def "FR13: status without a <task> argument prints 'no tasks found' when the clone has no gnomish/* branch"() {
        given:
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir)

        when:
        def output = captureStdout { newCommand().run(args) }

        then:
        noExceptionThrown()
        output.contains('no tasks found')
    }

    // FR13 of harden-logging-observability, "A failed enumeration is an error, not an empty table":
    // per-branch degradation stops at the branch — the listing itself failing is the command
    // failing, because "verified: no tasks" and "could not look" are opposite answers.
    // Scenario: cli/task-inspection / A failed enumeration is an error, not an empty table
    def "FR13: a failed enumeration fails the command instead of printing an empty table"() {
        given: 'a clone that is not a git repository, so the ref enumeration exits non-zero'
        def notARepo = Files.createDirectory(tempDir.resolve('not-a-repo'))
        def args = new DefaultApplicationArguments('status', '--dir=' + notARepo)
        def command = newCommand(RegisteredCloneFixture.unregistered(tempDir.resolve('home'), notARepo))

        when:
        def printed = captureStdout { command.run(args) }

        then: 'the command fails naming the git failure, and prints no table at all'
        def failure = thrown(TaskListingFailedException)
        failure.message.contains('could not enumerate')
        printed == null
    }

    // FR3, D9 of add-project-registry: the loader resolved --dir (and refuses an absent one for
    // status) before the context existed; the command reads the registered clone, never --dir
    def "FR3: status reads the registered clone, not the directory --dir names"() {
        given:
        persistRound('PROJ-8', StartStates.at('implement'))
        def elsewhere = Files.createDirectory(tempDir.resolve('elsewhere'))
        def args = new DefaultApplicationArguments('status', '--dir=' + elsewhere)

        when:
        def output = captureStdout { newCommand().run(args) }

        then:
        output.contains('PROJ-8')
    }

    // FR16, UX4 of harden-task-branch-contract: every legal shape renders calmly, and only the
    // three quarantine shapes refuse inspection — with a diagnosis, never a stack trace.
    // Scenario: cli/task-inspection / Delivered branch renders as delivered
    def "FR16: a delivered branch renders as delivered, not as a missing state file"() {
        given: 'a completed task whose cleanup commit stripped .gnomish-task/ from the tip'
        persistRound('DELIVERED-1', StartStates.at('implement'))
        def repository = new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
        repository.apply('DELIVERED-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
        repository.finishCleanup('DELIVERED-1')
        registerTip(cloneDir, 'DELIVERED-1')
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir, 'DELIVERED-1')

        when:
        def output = captureStdout { newCommand().run(args) }

        then:
        noExceptionThrown()
        output.contains('Task: DELIVERED-1')
        output.contains('Shape: Delivered')
        !output.contains('Diagnosis')
    }

    // Scenario: git/git-task-persistence / Unknown version refuses the inspection commands
    // Scenario: cli/task-inspection / Unknown state-file version refuses inspection
    def "FR16: an unknown state-file version refuses inspection with a diagnosis, no stack trace, nothing mutated"() {
        given: 'a task branch whose state.json declares version 1, the format of release 0.1.0'
        persistRound('VERSION-2', StartStates.at('implement'))
        def worktree = worktreeFor('VERSION-2')
        def stateFile = new File(worktree.toFile(), '.gnomish-task/state.json')
        stateFile.text = stateFile.text.replaceFirst(/"version"\s*:\s*2/, '"version":1')
        runner.run(worktree, 'add', '-A')
        runner.run(worktree, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'version 1')
        registerTip(cloneDir, 'VERSION-2')
        def tipBefore = runner.run(cloneDir, 'rev-parse', 'gnomish/VERSION-2').stdout().forParsing().trim()
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir, 'VERSION-2')

        when:
        def output = captureStdoutExpectingThrow(BranchShapeRefusedException) {
            newCommand().run(args)
        }

        then: 'the diagnosis names the file, the observed version and the supported one'
        output.contains('Shape: UnsupportedVersion')
        output.contains('state.json declaring version 1 where this factory supports 2')

        and: 'nothing was mutated — the branch tip is where it was'
        runner.run(cloneDir, 'rev-parse', 'gnomish/VERSION-2').stdout().forParsing().trim() == tipBefore
    }

    def "FR16: --json renders the refusing shape as JSON with its diagnosis"() {
        given:
        persistRound('VERSION-3', StartStates.at('implement'))
        def worktree = worktreeFor('VERSION-3')
        def stateFile = new File(worktree.toFile(), '.gnomish-task/state.json')
        stateFile.text = stateFile.text.replaceFirst(/"version"\s*:\s*2/, '"version":9')
        runner.run(worktree, 'add', '-A')
        runner.run(worktree, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'version 9')
        registerTip(cloneDir, 'VERSION-3')
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir, 'VERSION-3', '--json')

        when:
        def output = captureStdoutExpectingThrow(BranchShapeRefusedException) {
            newCommand().run(args)
        }

        then:
        output.contains('"shape" : "UnsupportedVersion"')
        output.contains('"taskId" : "VERSION-3"')
        output.contains('declaring version 9')
    }

    // Scenario: cli/task-inspection / One bad branch never kills the listing
    def "FR16, UX4: a mixed-shape clone lists one row per task, the bad branch included"() {
        given: 'one healthy task, one delivered task and one with a broken state file'
        persistRound('MIXED-OK', StartStates.at('implement'))
        persistRound('MIXED-DONE', StartStates.at('implement'))
        def repository = new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
        repository.apply('MIXED-DONE', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
        repository.finishCleanup('MIXED-DONE')
        registerTip(cloneDir, 'MIXED-DONE')
        persistRound('MIXED-BAD', StartStates.at('implement'))
        def broken = worktreeFor('MIXED-BAD')
        new File(broken.toFile(), '.gnomish-task/state.json').text = '{ not json'
        runner.run(broken, 'add', '-A')
        runner.run(broken, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'break')
        registerTip(cloneDir, 'MIXED-BAD')
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir)

        when:
        def output = captureStdout { newCommand().run(args) }

        then: 'the listing survives the bad branch and names every shape'
        noExceptionThrown()
        output.contains('MIXED-OK')
        output.contains('MIXED-DONE')
        output.contains('Delivered')
        output.contains('MIXED-BAD')
        output.contains('Corrupt')
    }

    // FR5, UX3 of harden-untrusted-text-sinks: `--json` is read by a parser, so every JSON surface
    // goes out on the console owner's machine path, byte for byte. These features assert the path
    // itself (ScriptedConsoleIO records the machine calls separately), because a human-path render
    // of well-formed JSON still looks like JSON — a site quietly switched to `print` would corrupt
    // the document only for the characters that make the corruption worth catching.
    // Scenario: cli/operator-console / JSON survives the console untouched
    def "FR5, UX3: the single-task --json document goes out on the machine path, byte for byte"() {
        given: 'a task whose tracker title carries an escape sequence and a bidirectional override'
        persistRound('MACHINE-1', StartStates.at('implement'), 'implement', 0, HOSTILE_TITLE)
        def found = (TaskGitFixture.realClaimless().branches().readState(cloneDir, 'MACHINE-1')
                as BranchStateResult.Found)
        def report = RecordedTaskReport.of(found.record(), found.state(),
                new StatusLawReader(TrackerValidatorStub.plainSource()).read(cloneDir, found.record()))
        def expected = new StatusReportJsonMapper().serialize(report) + ConsoleIO.LINE_END
        def console = new ScriptedConsoleIO()
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir, 'MACHINE-1', '--json')

        when:
        newCommand(console).run(args)

        then: 'exactly the mapper\'s own bytes, on the machine path'
        console.printedMachine == [expected]

        and: 'which still carries the override as itself — the human path would have named it instead'
        expected.contains(BIDI_OVERRIDE)
    }

    def "FR5, UX3: the list-mode --json array goes out on the machine path, byte for byte"() {
        given:
        persistRound('MACHINE-2', StartStates.at('implement'))
        def rows = TaskGitFixture.realClaimless().branches().list(cloneDir)
        def expected = new TaskListRenderer().renderJson(rows) + ConsoleIO.LINE_END
        def console = new ScriptedConsoleIO()
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir, '--json')

        when:
        newCommand(console).run(args)

        then:
        console.printedMachine == [expected]
    }

    def "FR5, UX3: the shape --json document goes out on the machine path, byte for byte"() {
        given: 'a branch whose state file declares an unsupported version, so the shape is the answer'
        persistRound('MACHINE-3', StartStates.at('implement'))
        def worktree = worktreeFor('MACHINE-3')
        def stateFile = new File(worktree.toFile(), '.gnomish-task/state.json')
        stateFile.text = stateFile.text.replaceFirst(/"version"\s*:\s*2/, '"version":9')
        runner.run(worktree, 'add', '-A')
        runner.run(worktree, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'version 9')
        registerTip(cloneDir, 'MACHINE-3')
        def shape = (TaskGitFixture.realClaimless().branches().readState(cloneDir, 'MACHINE-3')
                as BranchStateResult.Shaped).shape()
        def expected = new BranchShapeReportRenderer().renderJson('MACHINE-3', shape) + ConsoleIO.LINE_END
        def console = new ScriptedConsoleIO()
        def args = new DefaultApplicationArguments('status', '--dir=' + cloneDir, 'MACHINE-3', '--json')

        when:
        newCommand(console).run(args)

        then:
        thrown(BranchShapeRefusedException)
        console.printedMachine == [expected]
    }
}
