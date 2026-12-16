package com.github.oinsio.gnomish.app.take

import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import java.nio.file.Path

/**
 * The recorded-state read a failure arm takes its result's state from (design D14 of
 * fix-untruthful-operator-reports), over a task store whose {@code readRecordedState} this fixture
 * answers, and which writes each read's clone and task id into {@code reads}. The read over a real
 * repository is {@code RecordedStateReadSpec}.
 *
 * <p>Test fixture; not production code, never PIT-mutated.
 */
final class RecordedStateFixtures {

    private RecordedStateFixtures() {}

    /**
     * A state the branch records away from the pipeline's first stage, with two rounds: the shape an
     * invented stage-start state would have hidden.
     */
    static TaskState twoRoundsAtReview(String taskId) {
        RoundStates.recorded(taskId, 'review', 0)
                .recordUnburnedRound(RoundStates.roundOf(new AttemptKey(taskId, 'review', 1)), ExecutorVersions.none())
    }

    /** A read whose store answers {@code state} (none when null), logging each read into {@code reads}. */
    static RecordedStateRead answering(TaskState state, List<Object> reads = []) {
        new RecordedStateRead([readRecordedState: { Path clone, String taskId ->
                reads << [clone, taskId]
                Optional.ofNullable(state)
            }] as TaskStoreGit)
    }

    /** A read whose store throws {@code failure}. */
    static RecordedStateRead failing(RuntimeException failure) {
        new RecordedStateRead([readRecordedState: { Path clone, String taskId ->
                throw failure
            }] as TaskStoreGit)
    }
}
