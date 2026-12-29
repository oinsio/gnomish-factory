package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.adapter.tracker.FixedTrackerAdapterFactory
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.branch.BranchShapeDiagnosis
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The world of the specs of the move from release 0.1.0 (FR13, NFR-R2, UX2 of
 * model-task-run-aggregate): one task in the in-memory tracker, ready; a project whose one stage
 * fails its one attempt; a real bare origin; the {@code take} of a fresh factory instance per
 * pickup; and {@code status} and {@code usage} over the registered clone, as an operator runs
 * them. The branches of version 1 come from {@link VersionOneBranchFixture}.
 */
abstract class VersionOneBranchSpecBase extends Specification implements TwoInstanceTakeFixture, VersionOneBranchFixture {

    protected static final TaskRef REF = new TaskRef('PROJ-1')

    /** The diagnosis, as the one renderer writes it. */
    protected static final String DIAGNOSIS = BranchShapeDiagnosis.phrase(new BranchShape.UnsupportedVersion('task.json', 1, 2))

    @TempDir
    Path tempDir

    InMemoryTracker inMemory
    InMemoryTrackerHarness harness

    def setup() {
        inMemory = new InMemoryTracker()
        harness = new InMemoryTrackerHarness(inMemory)
        harness.seed(REF, new TaskSnapshot('PROJ-1', UntrustedText.tracker('Add widgets'), UntrustedText.tracker('please add widgets')),
                new TrackerTaskState.Ready(), AbortFacts.none())
        tracker = inMemory
        trackerFactory = new FixedTrackerAdapterFactory({ inMemory })
        writeTwoInstanceProjectFixture()
    }

    int take(String instanceName) {
        runExitCode(newCommand(instanceName), takeArgs('take', 'PROJ-1', "--dir=$projectDir"))
    }

    /** The thread entries, each cut to its kind and its first line. */
    List<String> thread() {
        harness.threadAsStrings(REF).collect { it.readLines().first() }
    }

    /** Both refs in the clone and at origin: what a commit or a push would move. */
    Map<String, String> refs() {
        Path origin = tempDir.resolve('origin.git')
        [tip: gitOutput(projectDir, 'rev-parse', BRANCH), register: gitOutput(projectDir, 'rev-parse', REGISTER),
            originTip: gitOutput(origin, 'rev-parse', BRANCH), originRegister: gitOutput(origin, 'rev-parse', REGISTER)]
    }

    /** {@code gnomish status} or {@code gnomish usage} over the registered clone: what it printed, and its exit code. */
    Map<String, Object> inspect(String command, String... rest) {
        def console = new ScriptedConsoleIO()
        def args = new DefaultApplicationArguments(([
            command,
            "--dir=${projectDir}".toString()
        ] + (rest as List)) as String[])
        def scope = RegisteredCloneFixture.scope(registeredClone)
        try {
            command == 'status'
                    ? new StatusCommand(TaskGitFixture.realClaimless(), scope, console, TrackerValidatorStub.plainSource()).run(args)
                    : new UsageCommand(TaskGitFixture.realClaimless(), scope, console, new VirtualClock()).run(args)
            [printed: console.printed.join(''), exit: 0, failure: null]
        } catch (RuntimeException failure) {
            [printed: console.printed.join(''), exit: new RunExitCodeMapper().getExitCode(failure), failure: failure]
        }
    }
}
