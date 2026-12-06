package com.github.oinsio.gnomish.adapter.tracker

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.OperatorPushFixture
import com.github.oinsio.gnomish.app.TwoInstanceTakeFixture
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.TakeQuarantinePark
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR23 of harden-verification-integrity (design D28 rules 1 and 2), on a real bare origin: an
 * operator pushes a commit onto the branch of a task parked for a human and returns the task
 * without an admission. The clone has not fetched the push, so the pickup's first read sees the
 * parked shape; the resume's reconcile adopts origin's line, the gate after it reads a foreign
 * range, and the task is parked for a human with the range and {@code gnomish admit} named — no
 * lifecycle commit, no round, no abort counted, neither ref of the pair moved at origin.
 */
class InMemoryTakeForeignRangeSpec extends Specification implements TwoInstanceTakeFixture, OperatorPushFixture {

    private static final TaskRef REF = new TaskRef('PROJ-1')
    private static final String BRANCH = 'gnomish/PROJ-1'
    private static final String REGISTER = 'refs/gnomish-factory/PROJ-1'

    @TempDir
    Path tempDir

    private InMemoryTracker inMemory
    private InMemoryTrackerHarness harness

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

    /** Instance A escalates on its one attempt and parks: the task waits for a human. */
    private String parked() {
        assert take('instance-a') == 10
        assert tracker.fetchTask(REF).state() instanceof TrackerTaskState.AwaitingHuman
        def register = gitOutput(projectDir, 'rev-parse', REGISTER)
        assert gitOutput(origin(), 'rev-parse', BRANCH) == register
        assert gitOutput(origin(), 'rev-parse', REGISTER) == register
        register
    }

    /** The pickup's footprint: the pair at origin and in the clone. */
    private Map<String, String> pair() {
        [originTip: gitOutput(origin(), 'rev-parse', BRANCH), originRegister: gitOutput(origin(), 'rev-parse', REGISTER),
            register: gitOutput(projectDir, 'rev-parse', REGISTER)]
    }

    /** The thread entries a pickup wrote after its own claim. */
    private List<String> lastPickup() {
        def entries = harness.threadAsStrings(REF)
        entries.subList(entries.findLastIndexOf {
            it.startsWith('CLAIM:')
        }, entries.size())
    }

    private void assertParkedOnce(String register, String foreign, AbortFacts before) {
        def entries = lastPickup()
        assert entries.size() == 2
        assert entries[1].startsWith('PARK:')
        assert entries[1].contains('a foreign range') && entries[1].contains(register) && entries[1].contains(foreign)
        assert entries[1].contains('gnomish admit PROJ-1')
        assert tracker.fetchTask(REF).state() instanceof TrackerTaskState.AwaitingHuman
        assert tracker.fetchTask(REF).abortFacts() == before
        assert pair() == [originTip: foreign, originRegister: register, register: register]
        assert gitOutput(projectDir, 'rev-parse', BRANCH) == foreign
    }

    // Scenario: lifecycle/task-branch-contract / A push the clone had not fetched is met after the reconcile
    // Scenario: lifecycle/task-branch-contract / An unadmitted range parks the pickup once
    def "FR23: an unadmitted push the clone had not fetched parks the pickup after its reconcile, writing nothing"() {
        given: 'a parked task, and an operator commit pushed onto its branch at origin'
        def register = parked()
        def foreign = pushedByOperator(tempDir, origin(), BRANCH)
        def before = tracker.fetchTask(REF).abortFacts()

        expect: 'the clone has not fetched it: its branch still stands at the register'
        gitOutput(projectDir, 'rev-parse', BRANCH) == register

        when: 'the task is returned without an admission, and an instance claims it'
        harness.returnToReady(REF)
        def logs = LogCaptureSupport.attach(TakeQuarantinePark, Level.ERROR)
        def exit = take('instance-b')
        logs.detach()

        then: 'the task is parked for a human (INFRA, exit 13), on the gate after the reconcile'
        exit == 13
        logs.list*.formattedMessage.every {
            it.startsWith(OperatorEvent.TASK_QUARANTINED.head())
        }
        logs.list.size() == 1

        and: 'no round, no lifecycle commit, no abort; the pair at origin is what the operator left'
        lastPickup().every { !it.startsWith('PROGRESS:') }
        assertParkedOnce(register, foreign, before)
    }

    // Scenario: lifecycle/task-branch-contract / A second pickup of the same range parks the same way
    def "FR23: a second pickup of the same range parks it the same way, the abort accounting untouched"() {
        given:
        def register = parked()
        def foreign = pushedByOperator(tempDir, origin(), BRANCH)
        def before = tracker.fetchTask(REF).abortFacts()
        harness.returnToReady(REF)
        def logs = LogCaptureSupport.attach(TakeQuarantinePark, Level.ERROR)
        assert take('instance-b') == 13
        def firstPark = lastPickup()[1]

        when: 'the task is returned again with the range still above the register'
        harness.returnToReady(REF)
        def exit = take('instance-c')
        logs.detach()

        then:
        exit == 13
        lastPickup()[1] == firstPark
        assertParkedOnce(register, foreign, before)
        logs.list.size() == 2
    }

    // FR23 (D28, kill windows of the pickup): classification -> park. A pickup that dies between
    //     the gate and the tracker's park leaves the branch as it was; the next pickup parks once.
    def "FR23: a pickup killed between the gate and the park leaves the next pickup to park once"() {
        given:
        def register = parked()
        def foreign = pushedByOperator(tempDir, origin(), BRANCH)
        def before = tracker.fetchTask(REF).abortFacts()
        harness.returnToReady(REF)

        when: 'the pickup reaches the gate, and its park never lands, as a killed process leaves it'
        def logs = LogCaptureSupport.attach(TakeQuarantinePark, Level.ERROR)
        trackerFactory = new FixedTrackerAdapterFactory({
            new ParkKilledTracker(inMemory)
        })
        take('instance-b')
        trackerFactory = new FixedTrackerAdapterFactory({ inMemory })

        then: 'nothing landed: the tracker holds no park, the branch and the register are as they were'
        !(tracker.fetchTask(REF).state() instanceof TrackerTaskState.AwaitingHuman)
        pair() == [originTip: foreign, originRegister: register, register: register]

        when: 'the stale claim is returned and the next instance picks the task up'
        harness.returnToReady(REF)
        def exit = take('instance-c')
        logs.detach()

        then: 'it parks once'
        exit == 13
        assertParkedOnce(register, foreign, before)
        harness.threadAsStrings(REF).count { it.startsWith('PARK:') } == 2
        logs.list*.formattedMessage.count {
            it.startsWith(OperatorEvent.QUARANTINE_PARK_FAILED.head())
        } == 1
    }

    /** A tracker whose park never lands — the kill window between the gate and the park. */
    static final class ParkKilledTracker implements Tracker {

        @Delegate(excludes = ['park'])
        private final Tracker delegate

        ParkKilledTracker(Tracker delegate) {
            this.delegate = delegate
        }

        @Override
        void park(TaskRef ref, ParkReason reason, String report) {
            throw new IllegalStateException('killed before the park landed')
        }
    }
}
