package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.TaskRepository;
import com.github.oinsio.gnomish.app.take.AdvisoryNote;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.TaskState;

/**
 * Where a run on a task branch records an arbiter's decision, and how it announces it (design D7, D9,
 * D12 of add-decision-arbiter): the decision commit through the task's one decision append, {@link
 * TaskRepository#appendDecision}, with the attempt-counter reset in the same write (step 4), then the
 * advisory note (step 5) — in that order, intent before effect, and both before the next round. The
 * {@code take} path announces on the claimed task ({@code TrackerAdvisoryNote}); a {@code run} has
 * no tracker and announces nothing ({@link AdvisoryNote#NONE}).
 *
 * <p>Implements FR5, FR8, NFR-R1 of add-decision-arbiter.
 *
 * @param repository the task's repository, the medium the run's rounds are committed to; never null
 * @param note the announcement of a recorded decision; never null
 */
public record DecisionLog(TaskRepository repository, AdvisoryNote note) {

    /**
     * Records {@code decision} with {@code reset} in one write, then announces it. A failing append
     * throws, and nothing is announced; the announcement itself never throws.
     *
     * @param taskId the task the decision belongs to; never blank
     * @param decision the arbiter's decision; never null
     * @param reset the state the answered stage continues from; never null
     */
    public void record(String taskId, Decision decision, TaskState reset) {
        repository.appendDecision(taskId, decision, reset);
        note.post(taskId);
    }
}
