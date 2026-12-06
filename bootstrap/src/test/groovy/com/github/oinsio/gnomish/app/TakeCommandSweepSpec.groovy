package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.OpenTask
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTask
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.sandboxlifecycle.BoxOwnership
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepOwnership
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR6, NFR-O4 of add-serve-sandbox-lifecycle: {@code take}'s startup sweep pass — that it runs at
 * all (every other take spec wires {@link SandboxLifecyclePass#NONE}, so none of them can see it),
 * that it is handed this invocation's own project directory and its liveness verdict, and that a
 * pass which fails never fails the take.
 */
class TakeCommandSweepSpec extends Specification implements BareGitRepoFixture, TakeCommandFixture, ApplicationArgumentsFixture {

    private static final TaskRef REF = new TaskRef('github:acme/widgets#42')

    @TempDir
    Path tempDir

    Path projectDir
    RegisteredClone registeredClone
    Tracker tracker = Mock()
    List<OpenTask> openTasks = []

    def setup() {
        projectDir = initWorkingRepo(tempDir, 'project')
        Files.createDirectories(projectDir.resolve('.gnomish/stages/build'))
        Files.writeString(projectDir.resolve('.gnomish/pipeline.yaml'), 'stages:\n  - build\n')
        Files.writeString(projectDir.resolve('.gnomish/stages/build/instructions.md'), 'build it\n')
        Files.writeString(projectDir.resolve('.gnomish/stages/build/stage.yaml'), '''\
purpose: build it
executor:
  type: agent-cli
  model: model-x
instructions: stages/build/instructions.md
advancement: auto
''')
        Files.writeString(
                projectDir.resolve('.gnomish/config.yaml'),
                '''schemaVersion: "1"
autonomy:
  attemptLimit: 3
tracker:
  type: github
  github:
    api-url: https://api.github.com
    repo: acme/widgets
''')
        commitAll(projectDir)
        // FR5, FR13 of add-base-ref-resolution: a real take startup/fresh-claim resolves and
        // refreshes its base against a real 'origin' remote, never the clone's local HEAD.
        addOrigin(projectDir, tempDir)
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), projectDir)
        tracker.listOpen() >> { openTasks }
        // Finished -> Skipped: the shortest run that still passes through the sweep call site.
        tracker.fetchTask(_) >> new TrackerTask(
                REF, new TaskSnapshot('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body')), new TrackerTaskState.Finished(), AbortFacts.none(), false)
    }

    private TakeCommand newCommand(SandboxLifecyclePass pass) {
        newTakeCommand(
                testProperties(instanceName: 'gnomish-factory'), registeredClone, [github: fakeFactory(tracker)], { time ->
                    TakeCommandSeams.defaults(time, LiveConsoleIO.onStdout())
                }, pass)
    }

    // Scenario: tracker/tracker-take / A tracker error during the sweep skips the verdict
    def "the startup sweep pass runs once, for this invocation's own directory and ownership verdict"() {
        given:
        def calls = []
        SandboxLifecyclePass pass = { Path dir, SweepOwnership liveness ->
            calls << [dir, liveness]
            'sweep: 1 checked-alive'
        }

        when:
        newCommand(pass).run(args('take', 'github:acme/widgets#42', "--dir=$projectDir"))

        then:
        thrown(TakeExitCodeException)
        calls.size() == 1
        calls[0][0] == projectDir
        // FR12, D15 of harden-verification-integrity: the pass gets the one ownership owner, which
        // reads the tenure book and lists the tracker itself after the object listing; a failed
        // listing leaves each object that needs it skipped (BoxOwnershipRowsSpec, row 5).
        calls[0][1] instanceof BoxOwnership
    }

    // NFR-R1: a Docker outage aborts the pass; the take has not even claimed a task yet and must
    // not fail because project-wide hygiene could not run.
    // Scenario: tracker/tracker-take / A failing sweep never fails the take
    // Scenario: sandbox/sandbox-lifecycle / A skipped sweep blocks nothing and is retried on the next pass
    def "a failing sweep pass never fails the take"() {
        given:
        SandboxLifecyclePass pass = { Path dir, SweepOwnership liveness ->
            throw new IllegalStateException('docker daemon is unreachable')
        }

        when:
        newCommand(pass).run(args('take', 'github:acme/widgets#42', "--dir=$projectDir"))

        then:
        def ex = thrown(TakeExitCodeException)
        ex.exitCode() == 15
    }
}
