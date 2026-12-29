package com.github.oinsio.gnomish.app.take;

import com.github.oinsio.gnomish.app.port.git.RecordedDecision;
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.HumanAuthor;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The advisory note of an arbiter's decision, posted on the claimed task through {@link
 * Tracker#postNote} (design D9 of add-decision-arbiter), and its one recovery owner (D12 step 5).
 *
 * <p>The note is the external effect of the decision commit, its durable intent (crash-consistency
 * item 7). On the live path the consult's decision log posts it right after the decision commit,
 * before the next round. A kill between the two freezes an {@code Answered} tip — the decision
 * appended, a visit opened {@code decided} with no round, no outcome — whose last decision an arbiter wrote;
 * the pickup of such a tip re-posts the note before the next round ({@link #repostIfOwed}). Both
 * paths build the note from one read of the branch, {@link TaskStoreGit#lastDecision}: the decision,
 * its number and the commit that appended it, so the re-posted note names the same decision commit
 * (item 14). The tracker port has no read of notes to probe, so the re-drive is at-least-once: a kill
 * after the note and before the next round's commit posts it once more, naming the same commit, so
 * a reader sees one decision. Once a round of the visit is recorded the tip is no longer {@code
 * Answered}, and nothing is re-posted.
 *
 * <p>The note never blocks the work: a branch read that fails, or a tracker that refuses the note,
 * is one WARN ({@link OperatorEvent#ADVISORY_NOTE_NOT_POSTED}) naming the task and, when the branch
 * was read, the decision's number; the run goes on, and the decision stays on the branch, where {@code gnomish status} shows it (D9
 * as amended 2026-12-07, point (a)).
 *
 * <p>Implements FR8, NFR-R1, UX3 of add-decision-arbiter; FR3 of model-task-run-aggregate.
 */
public final class TrackerAdvisoryNote implements AdvisoryNote {

    private static final Logger log = LoggerFactory.getLogger(TrackerAdvisoryNote.class);

    private final Tracker tracker;
    private final TaskRef ref;
    private final TaskStoreGit store;
    private final Path cloneDir;

    /**
     * @param tracker the tracker the task was claimed through; never null
     * @param ref the claimed task's identity; never null
     * @param store the task store the branch's last decision is read through; never null
     * @param cloneDir the factory clone the task branch and its register live in; never null
     */
    public TrackerAdvisoryNote(Tracker tracker, TaskRef ref, TaskStoreGit store, Path cloneDir) {
        this.tracker = tracker;
        this.ref = ref;
        this.store = store;
        this.cloneDir = cloneDir;
    }

    @Override
    public void post(String taskId) {
        RuntimeException failure = null;
        String decision = "(its number unread)";
        try {
            Optional<RecordedDecision> last = store.lastDecision(cloneDir, taskId);
            if (last.isPresent()) {
                decision = "#" + last.get().number();
                tracker.postNote(ref, AdvisoryNoteText.of(last.get()));
                return;
            }
        } catch (RuntimeException e) {
            failure = e;
        }
        log.warn(
                OperatorEvent.ADVISORY_NOTE_NOT_POSTED.head()
                        + "the advisory note of task {}'s decision {} was not posted; the work continues and"
                        + " the decision stays on the task branch (gnomish status shows it)",
                taskId,
                decision,
                failure);
    }

    /**
     * The pickup's re-drive of a note a kill may have lost (D12 step 5): posts the note when the
     * loaded tip records no outcome, nothing ran since its last decision, and an arbiter wrote its last decision ({@link HumanAuthor#arbiterWrote}); does nothing
     * otherwise. Nothing ran since when a decision opened the tip's visit and no round of the visit ran
     * ({@link TaskState#decisionOpenedVisitWithNoRound}, design D4 of model-task-run-aggregate), or when
     * a limit refused the signal the decision gave and the park is not recorded yet ({@link
     * TaskState#refusedTransition}, FR9 of add-signal-transitions). A refused signal of a round is
     * recorded there too, and it says the opposite: a round ran since the decision. The opening is read from the visit record, never inferred from the decisions, so a
     * bare return after an older arbiter decision owes no note, and neither does a state that records
     * no visit. The empty-decisions guard only protects the read of the last decision. Authorship
     * is read from the record alone, never from the current law, so a human's decision is never
     * announced as an arbiter's, and an arbiter renamed or removed since its decision still has its
     * note re-posted (D9 as amended 2026-12-07).
     *
     * @param taskId the tracker's original taskId; never null
     * @param context the task context the tip records, its decisions included; never null
     * @param state the state the tip records; never null
     * @param outcome the outcome the tip records, or {@code null} when it records none
     */
    public void repostIfOwed(String taskId, TaskContext context, TaskState state, @Nullable RecordedOutcome outcome) {
        List<Decision> decisions = context.decisions();
        boolean nothingRanSince = state.decisionOpenedVisitWithNoRound()
                || state.refusedTransition()
                        .filter(refused -> refused.reason().source().givenByDecision())
                        .isPresent();
        if (outcome != null || !nothingRanSince || decisions.isEmpty()) {
            return;
        }
        if (HumanAuthor.arbiterWrote(decisions.getLast())) {
            post(taskId);
        }
    }
}
