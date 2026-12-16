package com.github.oinsio.gnomish.app.serve

import com.github.oinsio.gnomish.ServeProperties
import com.github.oinsio.gnomish.adapter.git.FixtureGitConfig
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.serveobservability.OutcomeCounts
import com.github.oinsio.gnomish.serveobservability.RunSummaryAccumulator
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import org.slf4j.MDC
import spock.lang.Specification
import spock.lang.TempDir

/**
 * {@link TakeSlotRunner}'s feed of the drain run's {@link RunSummaryAccumulator} (FR15, D11 row 2 of
 * fix-untruthful-operator-reports): the slot hands the accumulator the summary of its result,
 * assembled as the ledger line's is, and a result with no summary feeds nothing. The result with no
 * summary is {@code InfrastructureUnavailable}: the fresh claim's base refresh cannot reach origin,
 * so the slot releases the claim before any engine run, and {@code TaskSummaryAssembler} maps the
 * result to no summary. A delivery feeds the accumulator, so the first feature is not vacuous.
 *
 * <p>Implements FR13 of add-serve-observability; FR15 of fix-untruthful-operator-reports.
 */
class TakeSlotRunnerRunSummarySpec extends Specification implements TakeSlotRunnerFixture {

    @TempDir
    Path tempDir

    Tracker tracker = Mock()
    DaemonConditions conditions = RemoteOutageGates.forServe(BaseRefGit.UNWIRED, Path.of('.'), new ServeProperties(0, null, null, null, null, null, null, null, null, null), new VirtualClock(), {}, { ignored -> }, { kind ->
        Optional.empty()
    })

    def setup() {
        writeSlotClone(tempDir)
    }

    def cleanup() {
        MDC.remove(MDC_KEY)
    }

    /** Runs {@code ref} through a fresh slot runner with {@code accumulator} and {@code report} attached. */
    private void runSlot(String ref, RunSummaryAccumulator accumulator, DrainReport report) {
        tracker.fetchTask(new TaskRef(ref)) >> workingTask(ref)
        def slotRunner = slotRunnerOver(tempDir, tracker, conditions)
        slotRunner.attachRunSummaryAccumulator(accumulator)
        slotRunner.attachDrainReport(report)
        slotRunner.run(new TaskRef(ref))
    }

    // FR15: a delivery's summary is counted. This fixture's pickup holder is not on the engine's
    //     listeners, so the pickup reads as having no engine run and adds no tokens; the tokens are
    //     pinned on the real drain by RunSummaryLedgerIdentitySpec.
    def "a delivered result feeds its summary into the run summary"() {
        given:
        def accumulator = new RunSummaryAccumulator()
        def report = new DrainReport()

        when:
        runSlot('PROJ-1', accumulator, report)

        then:
        report.entries()*.outcome.every {
            it.startsWith('delivered')
        }
        accumulator.counts() == new OutcomeCounts(1, 0, 0, 0)
    }

    // FR15: a result with no summary (a claim released on an unreachable origin) leaves the run summary as it was
    def "a result with no summary leaves the run summary unchanged"() {
        given: 'a run summary that already holds one delivery'
        def accumulator = new RunSummaryAccumulator()
        def report = new DrainReport()
        runSlot('PROJ-1', accumulator, report)
        def countsBefore = accumulator.counts()
        def tokensBefore = accumulator.pickupTokensByModel()

        and: 'an origin the next fresh claim cannot reach'
        FixtureGitConfig.setRemoteUrl(cloneDir, 'origin', tempDir.resolve('no-such-origin').toString())

        and: 'the slot runner\'s own lines watched, so a crash of the slot is seen'
        def logs = LogCaptureSupport.attach(TakeSlotRunner)

        when:
        runSlot('PROJ-2', accumulator, report)

        then: 'the slot ended InfrastructureUnavailable, a result with no summary'
        countsBefore == new OutcomeCounts(1, 0, 0, 0)
        report.entries().size() == 2
        report.entries()[1].outcome().startsWith('released (infrastructure unavailable)')

        and: 'the slot did not crash on the missing summary, and the run summary did not change'
        !logs.list.any {
            it.formattedMessage.startsWith(OperatorEvent.SLOT_CRASHED_UNCAUGHT.head())
        }
        accumulator.counts() == countsBefore
        accumulator.pickupTokensByModel() == tokensBefore

        cleanup:
        logs?.detach()
    }
}
