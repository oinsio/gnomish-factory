package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.GitOperatorAdmission
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.tracker.FixedTrackerAdapterFactory
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.testfixtures.logging.AllowsUnexpectedLogEvents
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR22 of harden-verification-integrity (design D27), through the real {@code take} on a real bare
 * origin: an operator pushes a commit onto the branch of a task parked for a human and runs {@code
 * gnomish admit}; the factory's admission commit closes the range, the pair is pushed, and the next
 * pickup resumes the task over it instead of parking it. Beside a {@code take} of the same task, the
 * admission and the pickup meet only at the pair's compare-and-swap: one lands, and the other acts
 * on the pair it reads again.
 */
class InMemoryTakeAdmissionSpec extends Specification implements TwoInstanceTakeFixture, OperatorPushFixture {

    private static final TaskRef REF = new TaskRef('PROJ-1')
    private static final String BRANCH = 'gnomish/PROJ-1'
    private static final String REGISTER = 'refs/gnomish-factory/PROJ-1'
    private static final String ADMITTED = 'gnomish: task admitted'

    @TempDir
    Path tempDir

    private InMemoryTracker inMemory
    private InMemoryTrackerHarness harness
    private ScriptedConsoleIO console = new ScriptedConsoleIO()

    def setup() {
        inMemory = new InMemoryTracker()
        harness = new InMemoryTrackerHarness(inMemory)
        harness.seed(REF, new TaskSnapshot('PROJ-1', UntrustedText.tracker('Add widgets'), UntrustedText.tracker('please add widgets')),
                new TrackerTaskState.Ready(), AbortFacts.none())
        tracker = inMemory
        trackerFactory = new FixedTrackerAdapterFactory({ inMemory })
        writeTwoInstanceProjectFixture()
    }

    private Path origin() {
        tempDir.resolve('origin.git')
    }

    private int take(String instanceName) {
        runExitCode(newCommand(instanceName), takeArgs('take', 'PROJ-1', "--dir=$projectDir"))
    }

    /** {@code gnomish admit --dir <clone> PROJ-1}, through the command and its production write half. */
    private void admit() {
        new AdmitCommand(TaskGitFixture.realClaimless(), new GitOperatorAdmission(new GitProcessRunner(), new VirtualClock()),
                RegisteredCloneFixture.scope(registeredClone), console)
                .run(new DefaultApplicationArguments('admit', "--dir=${projectDir}".toString(), 'PROJ-1'))
    }

    /** Instance A escalates on its one attempt and parks: the task waits for a human. */
    private String parked() {
        assert take('instance-a') == 10
        gitOutput(projectDir, 'rev-parse', REGISTER)
    }

    /** The thread entries a pickup wrote after its own claim. */
    private List<String> lastPickup() {
        def entries = harness.threadAsStrings(REF)
        entries.subList(entries.findLastIndexOf {
            it.startsWith('CLAIM:')
        }, entries.size())
    }

    /** The admission commits on the task branch, newest first. */
    private List<String> admissions() {
        gitOutput(projectDir, 'log', '--format=%H %s', BRANCH).readLines()
                .findAll { it.endsWith(ADMITTED) }*.split(' ')*.getAt(0)
    }

    // Scenario: git/git-task-persistence / An admitted range passes the next resume
    @AllowsUnexpectedLogEvents(reason = 'the resumed round escalates again through the take path, whose lines other specs pin')
    def "FR22: an admitted range is closed by the factory's commit, and the next pickup resumes over it"() {
        given: 'a parked task, and an operator commit pushed onto its branch at origin'
        def register = parked()
        def foreign = pushedByOperator(tempDir, origin(), BRANCH)

        when: 'the operator admits it'
        admit()

        then: "the tip is the factory's commit on the tip it found, its trailer the range, the pair at origin"
        def admission = gitOutput(projectDir, 'rev-parse', BRANCH)
        console.printed == [
            "admitted task PROJ-1: the range ${register}..${foreign} is closed by the factory's commit"
            + " ${admission}, written to the branch and the register together; origin holds the pair\n".toString()
        ]
        gitOutput(projectDir, 'rev-list', '--parents', '-n', '1', admission) == "${admission} ${foreign}"
        gitOutput(projectDir, 'log', '-1', '--format=%(trailers:key=Gnomish-Admitted-Range,valueonly)', admission) ==
                "${register}..${foreign}"
        gitOutput(origin(), 'rev-parse', BRANCH) == admission
        gitOutput(origin(), 'rev-parse', REGISTER) == admission

        when: 'the task is returned to work and an instance claims it'
        harness.returnToReady(REF)
        def exit = take('instance-b')

        then: 'the resume proceeds: a round runs over the admission, and no quarantine park is written'
        exit == 10
        lastPickup().every { !it.contains('a foreign range') }
        gitExitCode(projectDir, 'merge-base', '--is-ancestor', admission, BRANCH) == 0
        gitOutput(projectDir, 'rev-parse', BRANCH) != admission
        admissions() == [admission]
    }

    // FR22 (design D27, across processes): an admission beside a take of the same task. The
    //     admission's ref transaction is the one lock they share; whichever reads the pair after the
    //     other's write acts on what it reads — the take parks the range it still sees, or resumes
    //     over the admission it finds.
    // Scenario: git/git-task-persistence / A sound task is not quarantined by a concurrent closing commit
    @AllowsUnexpectedLogEvents(reason = 'the race decides whether the take parks or resumes; both paths are pinned elsewhere')
    def "FR22: an admission beside a take of the same task: one lands, the other acts on the pair it reads again (run #run)"() {
        given: 'a parked task with a foreign range the clone already holds, returned to work'
        def register = parked()
        def foreign = pushedByOperator(tempDir, origin(), BRANCH)
        harness.returnToReady(REF)
        assert take('instance-b') == 13
        harness.returnToReady(REF)
        assert gitOutput(projectDir, 'rev-parse', BRANCH) == foreign

        when: 'the admission and a take start together, on two threads'
        def start = new CountDownLatch(1)
        def pool = Executors.newFixedThreadPool(2)
        def admitted = pool.submit({
            start.await(); admit(); 0
        } as Callable<Integer>)
        def taken = pool.submit({
            start.await(); take('instance-c')
        } as Callable<Integer>)
        start.countDown()
        def takeExit = taken.get(5, TimeUnit.MINUTES)
        def admitFailure = null
        try {
            admitted.get(5, TimeUnit.MINUTES)
        } catch (java.util.concurrent.ExecutionException e) {
            admitFailure = e.cause
        }
        pool.shutdown()

        then: 'the admission landed once, on the range it found'
        admitFailure == null || (admitFailure instanceof AdmissionStoppedException
                && (admitFailure as AdmissionStoppedException).exitCode() == AdmissionStoppedException.UNDELIVERED)
        def landed = admissions()
        landed.size() == 1
        gitOutput(projectDir, 'rev-parse', "${landed[0]}^") == foreign
        gitOutput(projectDir, 'log', '-1', '--format=%(trailers:key=Gnomish-Admitted-Range,valueonly)', landed[0]) ==
                "${register}..${foreign}"

        and: 'the take parked the range its gate read before the admission, or resumed over the admission'
        takeExit in [10, 13]
        takeExit == 13
                ? lastPickup()[1].contains('a foreign range') && gitOutput(projectDir, 'rev-parse', BRANCH) == landed[0]
                : gitExitCode(projectDir, 'merge-base', '--is-ancestor', landed[0], BRANCH) == 0
                && gitOutput(projectDir, 'rev-parse', BRANCH) != landed[0]

        where:
        run << [1, 2]
    }
}
