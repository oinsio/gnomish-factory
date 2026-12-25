package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.StateFileFault;
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.app.port.git.UnsupportedStateFileVersionException;
import com.github.oinsio.gnomish.domain.branch.BranchTipFacts;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.branch.EnvelopeStatus;
import com.github.oinsio.gnomish.domain.branch.TipRelation;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.Objects;
import java.util.Optional;

/**
 * Turns one {@link BranchTipSource} into the {@link BranchTipFacts} the classifier decides on: this
 * is where the {@code task.json} / {@code state.json} wire format is read, and it is the last place
 * that format is interpreted — everything above works in shapes (design D3). The envelopes are read
 * at the task's registered commit, and only when the tip stands at or above it: a branch whose
 * register is missing or not an ancestor of the tip is classified by that relation alone, so no
 * content the factory never registered is parsed (design D13 of tighten-spec-contract).
 *
 * <p>Reading never throws on content (NFR-R2): a version the build does not support becomes {@link
 * EnvelopeStatus.UnsupportedVersion} carrying both versions, and anything else that fails to parse
 * or bind becomes {@link EnvelopeStatus.Unreadable} carrying the detail alone of a {@link
 * StateFileFault}, whose file the classifier names, or the failure's own message for any other
 * failure. Only
 * environment unavailability reaches the caller, and it does so out of the source before any
 * parsing happens — how a git invocation's outcome is classified as absence versus infrastructure
 * is the tip source's own concern.
 *
 * <p>The content fact is the task run, built through the parse a resume uses: {@link
 * StateJsonMapper#fromDto} and {@link TaskJsonMapper#fromDto}, then {@link TaskRecord#run}
 * (design D19 of model-task-run-aggregate; crash-consistency item 14). So a document that reads as
 * JSON and fails the mapping to the domain, an unknown word in a round record for one, is an
 * unreadable envelope: a resume could not load that branch either. The run is built only when both
 * envelopes are parsed; a {@code task.json} with no {@code state.json} carries none, and the
 * classifier names that tip.
 *
 * <p>Implements FR1, FR3, FR13, FR15, NFR-R2 of harden-task-branch-contract; FR11 of
 * make-checkpoint-gate-durable; FR13, NFR-S2 of tighten-spec-contract; FR3, FR4, FR15, FR16, G8 of
 * model-task-run-aggregate.
 */
public final class BranchTipFactsReader {

    private static final String TASK_JSON_PATH = EnvelopePaths.TASK_JSON_PATH;
    private static final String STATE_JSON_PATH = EnvelopePaths.STATE_JSON_PATH;

    /**
     * Reads every fact the classification needs from one branch.
     *
     * @param source the medium to read the branch through; never null
     * @return the facts, always complete and never a thrown content failure
     */
    public BranchTipFacts read(BranchTipSource source) {
        TipRelation relation = source.tipRelation();
        if (!readsAtRegister(relation)) {
            return factsFrom(Optional.empty(), Optional.empty(), false, relation);
        }
        Optional<UntrustedText> taskJson = source.readAtRegister(TASK_JSON_PATH);
        Optional<UntrustedText> stateJson = source.readAtRegister(STATE_JSON_PATH);
        return factsFrom(taskJson, stateJson, source.registeredCleanup(), relation);
    }

    /**
     * Whether the tip stands at or above its registered commit — the only relations under which
     * the registered commit's envelope is read at all.
     *
     * @param relation the tip's relation to the register
     * @return {@code true} for {@link TipRelation.AtRegister} and {@link TipRelation.AboveRegister}
     */
    static boolean readsAtRegister(TipRelation relation) {
        return relation instanceof TipRelation.AtRegister || relation instanceof TipRelation.AboveRegister;
    }

    /**
     * Turns envelope texts already read at the registered commit into facts, so a caller that also
     * needs the raw texts (e.g. {@link TipEnvelopeReader}) reads {@code task.json} / {@code
     * state.json} exactly once instead of once here and once more for itself.
     *
     * @param taskJson the registered commit's {@code task.json} text, or empty when absent
     * @param stateJson the registered commit's {@code state.json} text, or empty when absent
     * @param registeredCleanup whether the registered commit is the cleanup commit
     * @param relation the tip's relation to the registered commit
     * @return the facts, always complete and never a thrown content failure
     */
    BranchTipFacts factsFrom(
            Optional<UntrustedText> taskJson,
            Optional<UntrustedText> stateJson,
            boolean registeredCleanup,
            TipRelation relation) {
        Optional<TaskRecord> task = Optional.empty();
        Optional<TaskState> state = Optional.empty();

        EnvelopeStatus taskEnvelope;
        try {
            task = taskJson.map(TaskJsonMapper::readDto).map(TaskJsonMapper::fromDto);
            taskEnvelope = statusOf(taskJson.isPresent());
        } catch (RuntimeException e) {
            taskEnvelope = faultOf(e);
        }

        EnvelopeStatus stateEnvelope;
        try {
            // Mapped to the domain inside the guard: a document the mapper refuses (a blank stage
            // name, an unrecorded visit, an unknown word) makes the envelope unreadable rather than
            // a throw (NFR-R2; design D19 of model-task-run-aggregate).
            state = stateJson.map(StateJsonMapper::readDto).map(StateJsonMapper::fromDto);
            stateEnvelope = statusOf(stateJson.isPresent());
        } catch (RuntimeException e) {
            stateEnvelope = faultOf(e);
        }

        Optional<TaskState> recordedState = state;
        Optional<TaskRun> run = task.flatMap(record -> recordedState.map(record::run));
        // The one fact read where no run can be built: an outcome in a task.json that has no
        // state.json beside it (design D19 as amended 2026-12-20 of model-task-run-aggregate).
        boolean taskRecordsOutcome = task.map(TaskRecord::outcome).isPresent();
        return new BranchTipFacts(taskEnvelope, stateEnvelope, run, taskRecordsOutcome, registeredCleanup, relation);
    }

    private static EnvelopeStatus statusOf(boolean present) {
        return present ? new EnvelopeStatus.Parsed() : new EnvelopeStatus.Absent();
    }

    /**
     * Classifies a read failure: the version gate's own refusal keeps both versions so the
     * diagnosis can name them (FR15), a {@link StateFileFault} (a document that does not parse, does
     * not bind or breaks a content rule) is an unreadable envelope carrying its detail without the
     * file name, since the classifier names the file (UX2 of model-task-run-aggregate), and every
     * other failure is an unreadable envelope carrying its own message.
     *
     * <p>Shared with {@link DeliveredBranchReader}, which reads the files of the {@code Completed}
     * commit behind a delivered tip, so a file is diagnosed in the same words wherever it is met
     * (design D3 as amended 2026-12-20 of model-task-run-aggregate).
     */
    static EnvelopeStatus faultOf(RuntimeException failure) {
        if (failure instanceof UnsupportedStateFileVersionException version) {
            return new EnvelopeStatus.UnsupportedVersion(version.foundVersion(), version.supportedVersion());
        }
        if (failure instanceof StateFileFault fault) {
            return new EnvelopeStatus.Unreadable(fault.detail());
        }
        return new EnvelopeStatus.Unreadable(Objects.requireNonNullElse(failure.getMessage(), failure.toString()));
    }
}
