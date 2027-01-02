package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.TransitionReportFixtures.*

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.DeliveredBranchState
import com.github.oinsio.gnomish.app.port.git.DeliveredRecord
import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.git.UsageHistoryResult
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import spock.lang.Specification

/**
 * A pickup that posts a report its predecessor could not says of the transitions what the fresh exit
 * would have said: the recorded state carries the visit, the counts and the pending signal, and the
 * order carries the law (design D21 of add-signal-transitions). That the record itself round-trips is
 * {@code StateTransitionsWireSpec}'s.
 *
 * <p>Implements FR16 of add-signal-transitions (task 4.6).
 */
class TakeRecoveredReportTransitionsSpec extends Specification {

    private final gate = gated(taken(2))
    private final end = finished(taken(3))

    private final ResumeMechanics<ResumeBootstrap> mechanics = Stub(ResumeMechanics) {
        recordPark(_, _, _) >> new ParkDeliveryVerdict.Delivered()
    }

    private final TaskGit git = new TaskGit(
    Stub(TaskStoreGit) {
        usageHistory(_, _) >> new UsageHistoryResult.Found([], UsageSnapshot.EMPTY)
    },
    Stub(TaskBranchGit) {
        fenceParkDelivery(_, _) >> new ParkDeliveryVerdict.Delivered()
        readDelivered(_, _) >> {
            new DeliveredRecord.Read(new DeliveredBranchState(CONTEXT, end))
        }
    },
    Stub(TaskWorktreeGit), new ClaimEpochBook())

    /** What a pickup publishes over {@code branch}, through the real routes. */
    private String pickup(ResumeBootstrap branch) {
        mechanics.loadBranch(_, _) >> branch
        published { Tracker tracker ->
            new TakeLoadedBranchRoutes<ResumeBootstrap>(mechanics, new TakeDecisionResume<ResumeBootstrap>(mechanics),
            git, VirtualTimeRetries.terminalWrite()).route(order(tracker))
        }
    }

    private ResumeBootstrap atGate(RecordedOutcome outcome, boolean pending) {
        LoadedBranchFixtures.host(LoadedBranchFixtures.documents(outcome, null, gate, pending, CONTEXT))
    }

    def "FR16: a gate parked by a later pickup posts the report a fresh gate would: #label"() {
        when:
        def report = pickup(atGate(outcome, pending))

        then:
        report == checkpoint(gate)
        report.contains('  review/changes-needed: 2 of 5')
        report.contains('an approval leads to fix-code')

        where:
        label | outcome | pending
        'killed before the park was recorded' | null | false
        'killed before the park landed' | new RecordedOutcome.Paused('review') | true
    }

    def "FR16: a finish recovered from the delivered record posts the report a fresh finish would"() {
        when:
        def report = pickup(null)

        then:
        report == finish(end)
        report.contains('  lifetime: 3')
    }

    def "FR16: a finish recovered from an uncleaned branch posts the report a fresh finish would"() {
        given:
        def branch = LoadedBranchFixtures.host(
                LoadedBranchFixtures.documents(new RecordedOutcome.Completed(), null, end, true, CONTEXT))

        expect:
        published { Tracker tracker ->
            new TakeReconcileFinish(git).finishUncleaned(branch, end, {}, order(tracker), VirtualTimeRetries.terminalWrite())
        } == finish(end)
    }
}
