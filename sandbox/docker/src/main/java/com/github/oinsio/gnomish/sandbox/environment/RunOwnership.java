package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.app.port.tracker.InstanceId;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Whose a run's Docker objects are (design D14 as amended, D18 of harden-verification-integrity):
 * the ownership mode, the project identity, the process's one instance id, the task and its tenure
 * book. One value per run, built where the run's container support is built and handed whole to
 * {@link ContainerEnvironmentFactory#forTask}; every creation command of the run takes its {@link
 * BoxStamp} from {@link #stampFor}, at the moment it creates.
 *
 * <p>The book is read at each creation, not once, so the book stays the epoch's one owner: a box
 * created after a re-claim carries the new tenure's epoch. A {@code tracked} creation for a task
 * whose book holds no epoch is refused before any object exists — no legitimate caller reaches that
 * state (the claimless delivered cleanup creates no box), so the refusal is a wiring defect made
 * loud instead of an object no sweep could judge. A {@code manual} run reads no book.
 *
 * <p>A box created for one value — a round's token — takes the run's ownership {@linkplain #serving
 * serving} that value, so the box, its guard, its seed helper and a probe asked for it carry it as
 * their descriptive served label (design D14 as amended); no decision reads it.
 *
 * <p>Implements FR11 of harden-verification-integrity.
 */
public final class RunOwnership {

    private final OwnershipMode mode;
    private final String projectId;
    private final InstanceId instance;
    private final String taskId;
    private final ClaimEpochSource epochs;
    private final @Nullable String served;

    private RunOwnership(
            OwnershipMode mode,
            String projectId,
            InstanceId instance,
            String taskId,
            ClaimEpochSource epochs,
            @Nullable String served) {
        if (projectId.isBlank()) {
            throw new IllegalArgumentException("projectId must not be blank");
        }
        this.mode = mode;
        this.projectId = projectId;
        this.instance = instance;
        this.taskId = taskId;
        this.epochs = epochs;
        this.served = served;
    }

    /**
     * The ownership of one run.
     *
     * @param mode {@code tracked} for {@code take}/{@code serve}, {@code manual} for {@code gnomish
     *     run}; never null
     * @param projectId the project identity stamped on every object of the run; never blank
     * @param instance this process's one instance id, the one its claims are issued under; never null
     * @param taskId the tracker's original task id the tenure book is keyed by; never null
     * @param epochs the run's tenure book, read at each {@code tracked} creation; never null
     * @return the run's ownership
     */
    public static RunOwnership of(
            OwnershipMode mode, String projectId, InstanceId instance, String taskId, ClaimEpochSource epochs) {
        return new RunOwnership(mode, projectId, instance, taskId, epochs, null);
    }

    /**
     * This run's ownership for the objects of one box created for {@code commit} — a round's token,
     * or the attempt commit a judge or verification box is created at (design D11, D14 as amended of
     * harden-verification-integrity): every stamp it gives carries the
     * value as the served label.
     *
     * @param commit the commit id the box serves, as git prints it; never blank
     */
    RunOwnership serving(String commit) {
        return new RunOwnership(mode, projectId, instance, taskId, epochs, commit);
    }

    /** The tracker's task id the run's tenure book is keyed by, for a failure that names the task. */
    String taskId() {
        return taskId;
    }

    /** The ownership mode every object of the run is stamped with. */
    OwnershipMode mode() {
        return mode;
    }

    /**
     * Every existing box of {@code environmentKey} in this run's project, whoever created it — what
     * a run keeps at its end and disposes before it starts over ({@code --discard-work}, the
     * delivered cleanup). The run holds the task, so nobody else may run a box of it (design D20 of
     * harden-verification-integrity): a box an earlier, dead run of the task left running — a park
     * killed after its push, before its keep — is stopped by the next keep, its recovery owner.
     */
    StampSelector boxesOf(String environmentKey) {
        return new StampSelector(environmentKey, projectId);
    }

    /**
     * The boxes of {@code environmentKey} in this run's project that the present tenure did not
     * create — what a resume salvages and disposes (design D20 of harden-verification-integrity).
     * The present tenure is this process's instance and, for a {@code tracked} run, the epoch the
     * tenure book holds now; a {@code manual} run has no epoch, so its tenure is the process.
     */
    StampSelector boxesBefore(String environmentKey) {
        List<String> tenure = new ArrayList<>(List.of(FactoryDockerLabels.instanceLabelAssignment(instance)));
        if (mode == OwnershipMode.TRACKED) {
            epochs.epochFor(taskId).ifPresent(epoch -> tenure.add(FactoryDockerLabels.epochLabelAssignment(epoch)));
        }
        return boxesOf(environmentKey).except(tenure);
    }

    /**
     * The stamp of one object about to be created for {@code box} in {@code role}: the box's own
     * objects take the box's role, its guard, seed helper and probe their own. A {@code tracked}
     * stamp reads the tenure book now.
     *
     * @throws IllegalStateException for a {@code tracked} run whose task holds no epoch in the book
     */
    BoxStamp stampFor(BoxName box, ObjectRole role) {
        String key = box.environmentKey();
        if (mode == OwnershipMode.MANUAL) {
            return BoxStamp.manual(key, projectId, role, instance).serving(served);
        }
        ClaimEpoch epoch = epochs.epochFor(taskId)
                .orElseThrow(() -> new IllegalStateException("refusing to create a tracked " + role.label()
                        + " object for task " + taskId + ": this instance holds no claim epoch for it"));
        return BoxStamp.tracked(key, projectId, role, instance, epoch).serving(served);
    }
}
