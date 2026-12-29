package com.github.oinsio.gnomish.adapter.tracker

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.app.LiveConsoleIO
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.RunKills
import com.github.oinsio.gnomish.app.TakeCommandSeams
import com.github.oinsio.gnomish.app.TakeCommands
import com.github.oinsio.gnomish.app.TaskGitFixture
import com.github.oinsio.gnomish.app.UsageCommand
import com.github.oinsio.gnomish.app.killpoint.TrackerReportRecordIdentitySpec
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.app.port.git.UsageHistoryResult
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.domain.engine.ExecutorRole
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.status.UsageMarkdownCells
import java.time.Duration
import java.time.Instant
import org.springframework.boot.DefaultApplicationArguments

/**
 * The world of {@link FinishUsageIdentitySpec}: one task of three stages on an in-memory tracker
 * and a real repository, delivered by fresh {@code take} pickups ({@link PickupUsageWorld}), each
 * on a graph time of its own ({@link TakeCommands#slotTime}), and read back by {@code gnomish usage
 * --markdown} ({@link UsageCommand}) over the same registered clone.
 *
 * <p>The first pickup stands at {@link TakeCommands#START}; its {@code build} round fails its check
 * and escalates. The human answers and returns the task, the build is fixed, and a second pickup ten
 * minutes later delivers the three stages. When the run is killed, that second pickup dies at its
 * tracker finish, after the completed outcome is recorded ({@link
 * TrackerReportRecordIdentitySpec.KilledAtFinish}); the reaper's port operation returns its dead
 * claim, and a third pickup an hour after the kill finishes the task.
 */
trait FinishUsageWorld implements PickupUsageWorld {

    static final Duration DELIVERY_LATER = Duration.ofMinutes(10)
    static final Duration RECOVERY_LATER = Duration.ofHours(1)

    /** The finish report the tracker received for the task, after a run killed at its finish or not. */
    String deliveredFinish(boolean killed) {
        seedReadyTask()
        stages(build: failing(1), test: passing(), ship: passing())
        assert takeAt('instance-a', TakeCommands.START) == 10
        replyAndReturn()
        fixTheBuild()
        def delivery = TakeCommands.START.plus(DELIVERY_LATER)
        if (killed) {
            killedAtFinish('instance-b', delivery)
            assert takeAt('instance-c', delivery.plus(RECOVERY_LATER)) == 0
        } else {
            assert takeAt('instance-b', delivery) == 0
        }
        def finishes = harness.thread(REF).findAll {
            it.kind() == CorrespondenceEntry.Kind.FINISH
        }
        assert finishes.size() == 1
        finishes.first().text()
    }

    /** What {@code gnomish usage --markdown} prints for the task, its elapsed time ending at {@code clock}. */
    String usageMarkdown(Instant clock) {
        def console = new ScriptedConsoleIO()
        new UsageCommand(TaskGitFixture.realClaimless(), RegisteredCloneFixture.scope(registeredClone), console, new VirtualClock(clock))
                .run(new DefaultApplicationArguments('usage', "--dir=$projectDir", '--markdown', REF.id()))
        assert console.printed.size() == 1
        console.printed.first()
    }

    /** One pickup by a freshly assembled instance whose graph stands at {@code at}; its exit code. */
    int takeAt(String instanceName, Instant at) {
        def properties = testProperties(instanceName: instanceName,
        agentCliBinary: FakeAgentSupport.propertiesFor('plain-round').agentCliBinary())
        def command = newTakeCommand(properties, registeredClone, [github: trackerFactory], { time ->
            TakeCommandSeams.defaults(time, LiveConsoleIO.onStdout())
        },
        SandboxLifecyclePass.NONE, TakeCommands.slotTime(at))
        runExitCode(command, takeArgs('take', REF.id(), "--dir=$projectDir"))
    }

    /** A pickup that dies at its tracker finish, and the reaper returning the claim it left behind. */
    private void killedAtFinish(String instanceName, Instant at) {
        trackerFactory = new FixedTrackerAdapterFactory({
            new TrackerReportRecordIdentitySpec.KilledAtFinish(inMemory)
        })
        try {
            takeAt(instanceName, at)
            assert false: 'the pickup was not killed at its tracker finish'
        } catch (RunKills.SimulatedKill ignored) {
            // The process died after the completed outcome was recorded, before the tracker write.
        }
        trackerFactory = new FixedTrackerAdapterFactory({ inMemory })
        def dead = inMemory.listOpen().find { it.ref() == REF }.facts().claim()
        assert dead != null: 'a killed pickup leaves its claim'
        inMemory.removeStaleClaim(REF, dead)
    }

    /**
     * The elapsed time a finish must state, from the rounds the task branch records and never from a
     * report's text: the delivery stands {@link #DELIVERY_LATER} after the first round, and its last
     * round then took the real time its fake agent and its checks were measured at, which a loaded
     * machine can carry past a whole second.
     */
    String recordedElapsed() {
        def history = TaskGitFixture.realClaimless().store().usageHistory(projectDir, REF.id()) as UsageHistoryResult.Found
        def last = history.rows().last().attempt()
        def agent = last.usage().findAll {
            it.role() == ExecutorRole.TRANSFORM && it.wallTime() != null
        }*.wallTime()
        def measured = (agent + last.checkResults()*.duration()).inject(Duration.ZERO) { sum, one ->
            sum.plus(one)
        }
        UsageMarkdownCells.duration(DELIVERY_LATER.plus(measured))
    }

    /** The usage section of a report: from its heading through its source line. */
    static String usageOf(String report) {
        def lines = report.readLines()
        int from = lines.indexOf('## Factory usage')
        int to = lines.findIndexOf { it.startsWith('Source: ') }
        assert from >= 0 && to> from: "no usage section in:\n$report"
        lines.subList(from, to + 1).join('\n')
    }

    /** The section with the elapsed figure taken out: the one figure whose end each caller chooses. */
    static String withoutElapsed(String usage) {
        usage.replaceFirst(/Elapsed from the first round: [^,]+,/, 'Elapsed from the first round: _,')
    }

    /** The rows of the section's tables, each split into its cells, headers and rules left out. */
    static List<List<String>> rows(String usage) {
        usage.readLines().findAll {
            it.startsWith('| ') && !it.startsWith('| Stage |') && !it.startsWith('| Role |') && !it.startsWith('| Model |')
        }
        .collect {
            it.split(/\|/)*.trim().findAll { cell ->
                !cell.isEmpty()
            }
        }
    }
}
