package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.app.port.git.RecordedRounds
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageFold
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant

/** The task, the recorded rounds and the render shared by the specs of {@link TrackerReport}. */
final class TrackerReportFixtures {

    static final TaskContext CONTEXT = new TaskContext('T-1', UntrustedText.tracker('Fix it'),
    UntrustedText.tracker('body'), [
        new Decision('go on', 'build', 'alice', null, null, DecisionScope.TASK)
    ])

    private TrackerReportFixtures() {}

    /** A passed round of {@code stage} carrying one advisory check with twenty findings. */
    static AttemptRecord round(String stage, int number) {
        def check = new CheckResult(new CheckRef(0, UntrustedText.manifest('command:./lint')),
                new Verdict.Fail((1..20).collect {
                    new Finding("finding ${it} of round ${number}", 'A.java:1', null)
                }),
                Duration.ofMillis(5), Severity.ADVISORY, [])
        AttemptRecords.identified('T-1', stage, AttemptRecords.TOKEN, number, AttemptRecord.Result.PASSED, Instant.EPOCH,
                [check], ExecutorUsage.none(), [], Stop.none())
    }

    /** The state of a task at the pipeline's end whose record holds {@code totals}. */
    static TaskState atEnd(UsageSnapshot totals = UsageSnapshot.EMPTY) {
        StartStates.inFirstVisit(new Position.PipelineEnd(), 0, [], totals, ExecutorVersions.none())
    }

    /** The report of {@code context} over {@code rounds} at the pipeline's end, closed by {@code trailer}. */
    static String render(RecordedRounds rounds, String trailer = '\nBranch: gnomish/T-1',
            TaskContext context = CONTEXT) {
        TrackerReport.of(context, atEnd(), LawReadings.NOT_READ, rounds).render(trailer)
    }

    /** The finish report of {@link #CONTEXT} over {@code rounds} and their fold, at the pipeline's end. */
    static String finish(RecordedRounds rounds, String trailer = '\nBranch: gnomish/T-1') {
        TrackerReport.of(CONTEXT, atEnd(UsageFold.foldAll(rounds.rounds())), LawReadings.NOT_READ, rounds)
                .renderFinish(trailer)
    }
}
