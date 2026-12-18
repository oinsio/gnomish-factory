package com.github.oinsio.gnomish.adapter.git;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonDto;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson;
import com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException;
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.RunRefusal;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one place both task repositories write a lifecycle event through (FR14, G7, design D17 of
 * model-task-run-aggregate): {@link GitTaskRepository} and {@link GitObjectsTaskRepository} each
 * read the two documents at the registered commit by their medium's own mechanism and hand them
 * here; this class builds the task run from them, asks {@link TaskRun#handle} what the event
 * changes, and answers with what the medium lands. It holds no rule of what an event changes: the
 * run decides, and this class maps the answer.
 *
 * <ul>
 *   <li>{@link RunChange.Applied}: the {@code task.json} and {@code state.json} to commit, under
 *       the event's {@link TaskLifecycleEvent}. The facts of the task's birth and the
 *       interrupted-round denials come from the document read; every other field from the run.
 *   <li>{@link RunChange.Unchanged} and {@link RunChange.StillAsked}: nothing to land.
 *   <li>{@link RunChange.Refused}: thrown as the refusal of the event before anything is written —
 *       {@link ResumedWriteRefusedException} for a return and an arbiter's decision, {@link
 *       com.github.oinsio.gnomish.app.port.CheckpointApprovalRefusedException} with its catalogued
 *       WARN for an approval.
 * </ul>
 *
 * <p>What stays with each medium is its own work: the range closing, the worktree or the tree
 * edits, the removal of consumed requests for the events that clear an outcome, the registered
 * {@code state.json} an aborted outcome carries on the object medium, and the compare-and-swap of
 * the ref transaction. An outcome event lands {@code task.json} alone, as the outcome record always
 * has: the run's state is the one it read.
 *
 * <p>Crash consistency: this class makes no durable step. Each event lands the one commit its
 * port method landed before D17, under the same event (design D17, "Crash consistency").
 *
 * <p>Implements FR14, G7 of model-task-run-aggregate.
 */
final class LifecycleWrite {

    private static final Logger log = LoggerFactory.getLogger(LifecycleWrite.class);

    private LifecycleWrite() {}

    /** What a medium does with the answer of the run. */
    sealed interface Decided {

        /** The answer of the run, which {@code TaskRepository.apply} returns; never refused. */
        RunChange change();

        /**
         * One commit to land.
         *
         * @param change the {@link RunChange.Applied} answer
         * @param before the run the write read, for the line of {@link #landed}
         * @param taskDocument the serialized {@code task.json} to commit, a String the write composed
         *     itself (named apart from the tip read's {@code taskJson} carrier, so the bare accessor
         *     name stays evidence for the untrusted-text sink scan)
         * @param state the {@code state.json} to commit beside it, with the removal of the consumed
         *     requests under {@code decisions/}; {@code null} for an outcome event, which lands
         *     {@code task.json} alone
         * @param event the commit's lifecycle event
         */
        record Land(
                RunChange.Applied change,
                TaskRun before,
                String taskDocument,
                @Nullable TaskState state,
                TaskLifecycleEvent event)
                implements Decided {}

        /**
         * Nothing to land.
         *
         * @param change the {@link RunChange.Unchanged} or {@link RunChange.StillAsked} answer
         */
        record Keep(RunChange change) implements Decided {}
    }

    /**
     * The lifecycle event a command's commit is stamped with, known before anything is read so a
     * failed read names it: {@code RESUMED} for the two returns and the arbiter's decision, {@code
     * APPROVED} for an approval, and the outcome's own event for an {@code End}.
     *
     * @param command the lifecycle event of the run; never null
     * @return the commit's event; never null
     */
    static TaskLifecycleEvent eventOf(RunCommand command) {
        return switch (command) {
            case RunCommand.ReturnWithReply ignored -> TaskLifecycleEvent.RESUMED;
            case RunCommand.ReturnWithoutReply ignored -> TaskLifecycleEvent.RESUMED;
            case RunCommand.ArbiterDecided ignored -> TaskLifecycleEvent.RESUMED;
            case RunCommand.Approve ignored -> TaskLifecycleEvent.APPROVED;
            case RunCommand.End end -> TaskOutcomeLifecycleEvent.of(end.outcome());
        };
    }

    /**
     * Decides {@code command} on the run the registered commit records.
     *
     * @param taskId the task; for the refusal and the failure labels
     * @param committed the {@code task.json} read at the registered commit
     * @param state the {@code state.json} read at the same commit
     * @param command the lifecycle event
     * @return what the medium lands, or that it lands nothing
     * @throws ResumedWriteRefusedException when the run refuses a return or an arbiter's decision
     * @throws com.github.oinsio.gnomish.app.port.CheckpointApprovalRefusedException when the run is
     *     not at the gate the approval names
     */
    static Decided decide(String taskId, CommittedTaskJson committed, TaskState state, RunCommand command) {
        TaskRecord read = TaskJsonMapper.fromDto(committed.dto());
        TaskRun run = read.run(state);
        TaskLifecycleEvent event = eventOf(command);
        return switch (run.handle(command)) {
            case RunChange.Applied applied -> landing(taskId, committed, read, run, applied, command, event);
            case RunChange.Unchanged unchanged -> unchanged(taskId, unchanged, event);
            case RunChange.StillAsked asked -> new Decided.Keep(asked);
            case RunChange.Refused(var refusal) -> throw refusal(taskId, run, refusal, command);
        };
    }

    /**
     * The INFO line of a landed event, after its commit (NFR-O1 of make-checkpoint-gate-durable):
     * the approval's and the bare return's, as their port methods wrote them; the other events
     * write none of their own.
     *
     * @param taskId the task
     * @param command the event that landed
     * @param land what landed
     */
    static void landed(String taskId, RunCommand command, Decided.Land land) {
        TaskRun after = land.change().run();
        switch (command) {
            case RunCommand.Approve approve -> CheckpointApprovalCheck.approved(taskId, approve.gate(), after.state());
            case RunCommand.ReturnWithoutReply ignored ->
                ResumedWriteCheck.resumed(
                        taskId, Objects.requireNonNull(land.before().outcome()), after.state());
            case RunCommand.ReturnWithReply ignored -> {
                // The decision commit has no line of its own, as appendDecision had none.
            }
            case RunCommand.ArbiterDecided ignored -> {
                // As the decision commit above.
            }
            case RunCommand.End ignored -> {
                // The outcome record has no line of its own; the commit's anchor names it.
            }
        }
    }

    private static Decided landing(
            String taskId,
            CommittedTaskJson committed,
            TaskRecord read,
            TaskRun before,
            RunChange.Applied applied,
            RunCommand command,
            TaskLifecycleEvent event) {
        TaskRun after = applied.run();
        String json = serialize(taskId, TaskJsonMapper.toDto(read, after), event);
        if (command instanceof RunCommand.End) {
            // The outcome record's guard against git's "nothing to commit" (design D8 of
            // make-run-headless; crash-consistency item 8): a document the tip already carries
            // byte for byte lands nothing, whatever the run's equality saw.
            if (committed.carries(json)) {
                return unchanged(taskId, new RunChange.Unchanged(before), event);
            }
            return new Decided.Land(applied, before, json, null, event);
        }
        return new Decided.Land(applied, before, json, after.state(), event);
    }

    private static Decided unchanged(String taskId, RunChange.Unchanged unchanged, TaskLifecycleEvent event) {
        log.debug("outcome record for task {} is a no-op: the tip already carries it, event={}", taskId, event);
        return new Decided.Keep(unchanged);
    }

    private static RuntimeException refusal(String taskId, TaskRun run, RunRefusal refusal, RunCommand command) {
        RecordedOutcome outcome = run.outcome();
        return switch (refusal) {
            case NO_OUTCOME -> new ResumedWriteRefusedException(taskId);
            case NOT_AN_ESCALATION, OUTCOME_RECORDED ->
                new ResumedWriteRefusedException(taskId, Objects.requireNonNull(outcome));
            case NOT_AT_GATE ->
                CheckpointApprovalCheck.refused(
                        taskId, gateOf(command), run.state().position());
        };
    }

    /** The gate an approval names: the one command the run refuses as away from its gate. */
    private static Position.AwaitingApproval gateOf(RunCommand command) {
        if (command instanceof RunCommand.Approve approve) {
            return approve.gate();
        }
        throw new IllegalStateException("only an approval is refused as away from its gate, not " + command);
    }

    private static String serialize(String taskId, TaskJsonDto dto, TaskLifecycleEvent event) {
        try {
            return TaskStateJson.mapper().writeValueAsString(dto);
        } catch (JsonProcessingException e) {
            throw new GitTaskRepositoryException(taskId, event, "serializing task.json", e);
        }
    }
}
