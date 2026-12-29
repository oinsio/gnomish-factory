package com.github.oinsio.gnomish.adapter.git;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonDto;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson;
import com.github.oinsio.gnomish.app.port.LifecycleRefusal;
import com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException;
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.RunCommand;
import com.github.oinsio.gnomish.domain.engine.RunRefusal;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one place both task repositories write a lifecycle event through (FR14, G7, design D17 of
 * model-task-run-aggregate): {@link GitTaskRepository} and {@link GitObjectsTaskRepository} each
 * read the two documents at the registered commit by their medium's own mechanism and hand them
 * here; this class builds the task run from them, asks {@link TaskRun#handle} what the event
 * changes, and answers with what the medium lands. It holds no rule of what an event changes: the
 * run decides, and this class maps the answer. One instance serves one write: it is built from the
 * task, the two documents and the command ({@link #of}), and holds the run it read and the
 * command's event, so its methods take only what varies.
 *
 * <ul>
 *   <li>{@link RunChange.Applied}: {@link Decided.LandState}, the {@code task.json} and {@code
 *       state.json} to commit, or {@link Decided.LandOutcome}, the {@code task.json} alone of an
 *       outcome event. The facts of the task's birth and the interrupted-round denials come from
 *       the document read; every other field from the run.
 *   <li>{@link RunChange.Unchanged}, {@link RunChange.StillAsked} and {@link RunChange.Mismatched}:
 *       nothing to land.
 *   <li>{@link RunChange.Refused}: thrown before anything is written, as the exception {@link
 *       LifecycleRefusal#of} names; an approval away from its gate writes its catalogued WARN
 *       first.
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

    private final String taskId;
    private final CommittedTaskJson committed;
    private final TaskRecord read;
    private final TaskRun run;
    private final RunCommand command;
    private final TaskLifecycleEvent event;

    private LifecycleWrite(
            String taskId, CommittedTaskJson committed, TaskRecord read, TaskState state, RunCommand command) {
        this.taskId = taskId;
        this.committed = committed;
        this.read = read;
        this.run = read.run(state);
        this.command = command;
        this.event = eventOf(command);
    }

    /** What a medium does with the answer of the run. */
    sealed interface Decided {

        /** The answer of the run, which {@code TaskRepository.apply} returns; never refused. */
        RunChange change();

        /** One commit to land: {@link LandOutcome} or {@link LandState}. */
        sealed interface Land extends Decided {

            @Override
            RunChange.Applied change();
        }

        /**
         * One commit of an outcome event, which lands {@code task.json} alone, as the outcome record
         * always has: the run's state is the one it read, and no consumed request is removed.
         *
         * @param change the {@link RunChange.Applied} answer
         * @param taskDocument the serialized {@code task.json} to commit, a String the write composed
         *     itself (named apart from the tip read's {@code taskJson} carrier, so the bare accessor
         *     name stays evidence for the untrusted-text sink scan)
         */
        record LandOutcome(RunChange.Applied change, String taskDocument) implements Land {}

        /**
         * One commit of an event that clears an outcome or approves a gate: {@code task.json} and
         * {@code state.json}, with the removal of the consumed requests under {@code decisions/}.
         *
         * @param change the {@link RunChange.Applied} answer
         * @param taskDocument the serialized {@code task.json} to commit, as {@link
         *     LandOutcome#taskDocument}
         * @param state the {@code state.json} to commit beside it
         */
        record LandState(RunChange.Applied change, String taskDocument, TaskState state) implements Land {}

        /**
         * Nothing to land.
         *
         * @param change the {@link RunChange.Unchanged}, {@link RunChange.StillAsked} or {@link
         *     RunChange.Mismatched} answer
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
     * The write of {@code command} on the run the registered commit records.
     *
     * @param taskId the task; for the refusal and the failure labels
     * @param committed the {@code task.json} read at the registered commit
     * @param state the {@code state.json} read at the same commit
     * @param command the lifecycle event
     * @return the write, which holds the run it read and the command's event ({@link #eventOf})
     */
    static LifecycleWrite of(String taskId, CommittedTaskJson committed, TaskState state, RunCommand command) {
        return new LifecycleWrite(taskId, committed, TaskJsonMapper.fromDto(committed.dto()), state, command);
    }

    /**
     * Decides the command on the run read.
     *
     * @return what the medium lands, or that it lands nothing
     * @throws ResumedWriteRefusedException when the run refuses a return or an arbiter's decision
     * @throws com.github.oinsio.gnomish.app.port.CheckpointApprovalRefusedException when the run is
     *     not at the gate the approval names
     */
    Decided decide() {
        return switch (run.handle(command)) {
            case RunChange.Applied applied -> landing(applied);
            case RunChange.Unchanged unchanged -> unchanged(unchanged);
            case RunChange.StillAsked asked -> new Decided.Keep(asked);
            case RunChange.Mismatched mismatched -> new Decided.Keep(mismatched);
            case RunChange.Refused(var refusal) -> throw refusal(refusal);
        };
    }

    /**
     * Writes the INFO line of a landed event, after its commit (NFR-O1 of
     * make-checkpoint-gate-durable): the approval's, with a reply or with none, and the bare
     * return's, as their port methods wrote them; the other events write none of their own.
     *
     * @param landed the answer whose commit landed
     */
    void logLanded(RunChange.Applied landed) {
        TaskRun after = landed.run();
        switch (command) {
            case RunCommand.Approve approve -> CheckpointApprovalCheck.approved(taskId, approve.gate(), after.state());
            case RunCommand.ReturnWithoutReply ignored ->
                ResumedWriteCheck.resumed(taskId, Objects.requireNonNull(run.outcome()), after.state());
            case RunCommand.ReturnWithReply ignored -> {
                // At a gate the decision commit is the approval as well, so it writes the approval's
                // line. Elsewhere it has no line of its own.
                if (run.state().position() instanceof Position.AwaitingApproval gate) {
                    CheckpointApprovalCheck.approved(taskId, gate, after.state());
                }
            }
            case RunCommand.ArbiterDecided ignored -> {
                // As the decision commit above.
            }
            case RunCommand.End ignored -> {
                // The outcome record has no line of its own; the commit's anchor names it.
            }
        }
    }

    private Decided landing(RunChange.Applied applied) {
        TaskRun after = applied.run();
        String json = serialize(TaskJsonMapper.toDto(read, after));
        if (command instanceof RunCommand.End) {
            // The outcome record's guard against git's "nothing to commit" (design D8 of
            // make-run-headless; crash-consistency item 8): a document the tip already carries
            // byte for byte lands nothing, whatever the run's equality saw.
            if (committed.carries(json)) {
                return unchanged(new RunChange.Unchanged(run));
            }
            return new Decided.LandOutcome(applied, json);
        }
        return new Decided.LandState(applied, json, after.state());
    }

    private Decided unchanged(RunChange.Unchanged unchanged) {
        log.debug("outcome record for task {} is a no-op: the tip already carries it, event={}", taskId, event);
        return new Decided.Keep(unchanged);
    }

    /**
     * The refusal of the command, thrown as the exception {@link LifecycleRefusal#of} names (design
     * D23 of model-task-run-aggregate). A refused approval writes its catalogued WARN first: the
     * run refuses an approval only as away from its gate ({@link RunRefusal#NOT_AT_GATE}).
     */
    private RuntimeException refusal(RunRefusal refusal) {
        if (command instanceof RunCommand.Approve approve) {
            CheckpointApprovalCheck.refusedLine(
                    taskId, approve.gate(), run.state().position());
        }
        return LifecycleRefusal.of(taskId, run, refusal, command);
    }

    private String serialize(TaskJsonDto dto) {
        try {
            return TaskStateJson.mapper().writeValueAsString(dto);
        } catch (JsonProcessingException e) {
            throw new GitTaskRepositoryException(taskId, event, "serializing task.json", e);
        }
    }
}
