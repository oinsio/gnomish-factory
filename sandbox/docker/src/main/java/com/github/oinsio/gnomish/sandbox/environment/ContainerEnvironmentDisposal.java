package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.serve.TaskEnvironmentDisposal;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The container realization of {@link TaskEnvironmentDisposal} (factory-serve
 * delta, FR11, NFR-R2): removes a box's container, guard, volume and network by their names —
 * the box's {@link BoxName} in hand, or each box of a sanitized environment key found by its stamp
 * through {@link KeptBoxes} (design D12 of harden-verification-integrity) — the
 * container counterpart to {@code WorktreeEnvironmentDisposal}, so the serve
 * cleaner disposes container environments through the same seam it disposes host
 * worktrees through, with no live environment handle in hand.
 *
 * <p>The one owner of "is the box gone" (design D22 of model-task-run-aggregate): every removal of a
 * box answers a {@link Disposal}, judged by what the runtime lists for the box after the four
 * removals ({@link KeptBoxes#remaining}), never by their exit codes. Each removal stays best-effort,
 * so an object already gone, or a runtime that is down, stops no other step and throws nothing; a
 * repeated or racing disposal of a box that is gone therefore answers {@link Disposal.Gone}. The
 * INFO line {@code disposed} is written for that answer only. {@code BoxDisposalOwnerSpec} keeps the
 * removal commands of a box in this file.
 *
 * <p>Implements FR11, NFR-R2 of add-sandbox-core; FR9 of harden-verification-integrity; FR21, G10 of
 * model-task-run-aggregate.
 */
record ContainerEnvironmentDisposal(DockerCli docker) implements TaskEnvironmentDisposal, KeyDisposal {

    private static final Logger log = LoggerFactory.getLogger(ContainerEnvironmentDisposal.class);

    /**
     * @param docker the docker subprocess seam; never null
     */
    ContainerEnvironmentDisposal {}

    /**
     * Removes the objects of the box {@code name} by their names, then reads what the runtime still
     * lists for it. The sweep's removal of a key ({@link #disposeEach}) and {@link #disposeReporting}
     * answer through it.
     *
     * @param name the name of the box, minted at its creation; never null
     * @return {@link Disposal.Gone} when the runtime lists no object of the box afterwards, otherwise
     *     the objects still there; the caller reports a {@link Disposal.Left} on its own plane
     */
    Disposal dispose(BoxName name) {
        String key = name.environmentKey();
        bestEffort(key, "remove container", DockerCommands.removeContainer(FactoryDockerLabels.containerName(name)));
        // The guard goes before the network: a network with a live endpoint cannot be removed (FR7).
        bestEffort(key, "remove guard", GuardCommands.removeGuard(name));
        bestEffort(key, "remove volume", DockerCommands.removeVolume(FactoryDockerLabels.volumeName(name)));
        bestEffort(key, "remove network", DockerCommands.removeNetwork(FactoryDockerLabels.networkName(name)));
        List<String> left = new KeptBoxes(docker).remaining(name);
        if (!left.isEmpty()) {
            return new Disposal.Left(left);
        }
        // FR2 of harden-logging-observability: the disposal anchor, closing the lifecycle the
        // creation anchor opened, written only when the box is gone (D22).
        log.info("container environment {} disposed", key);
        return Disposal.GONE;
    }

    /**
     * Removes the box {@code name} and reports what it left in one coded warning naming the task key
     * and the objects (FR21): the disposal of the environment's own box ({@code
     * ContainerTaskExecutionEnvironment.dispose}) and of a kept box ({@link KeptBox#dispose}), whose
     * answer no caller reads further. One site, so the two callers share one code.
     *
     * @param name the name of the box, minted at its creation; never null
     */
    void disposeReporting(BoxName name) {
        if (dispose(name) instanceof Disposal.Left left) {
            log.warn(
                    OperatorEvent.BOX_DISPOSAL_LEFT_OBJECTS.head()
                            + "the disposal of a box of task {} left {} in place; the sweep removes"
                            + " what is left at its retention age",
                    name.taskKey(),
                    String.join(", ", left.objects()));
        }
    }

    /**
     * Removes every box of the environment key, each found by its stamp and removed by its own
     * names ({@link KeptBoxes#find} over the key alone) — the sweep holds a key, never a
     * box's name (design D12 of harden-verification-integrity). A box found with only a volume or a
     * network left (a remnant) is removed the same way.
     *
     * <p>The sweep's own removal (design D17 of fix-egress-denial-channel): its guards were read just
     * before, by {@code SweptGuardRead}, so each box is removed by its name here, not as a {@link
     * KeptBox} — whose disposal is the resume's settlement alone ({@link KeptBoxSettlement}, design
     * D16; {@code GuardLogReadOwnerSpec}).
     */
    @Override
    public List<Disposal> disposeEach(String environmentKey) {
        return new KeptBoxes(docker)
                .find(new StampSelector(environmentKey, null)).stream()
                        .map(box -> dispose(box.name()))
                        .toList();
    }

    /** The port's form of {@link #disposeEach}: the serve seam takes no answer (design D22). */
    @Override
    public void dispose(String environmentKey) {
        disposeEach(environmentKey);
    }

    /**
     * Runs one teardown step, swallowing its failure per the best-effort contract — but never
     * silently: FR5 of harden-logging-observability requires a degraded result to leave a trace an
     * operator can attribute. The line names both the step and the environment key, because "a
     * dispose step failed" without either is unactionable when a sweep is disposing many
     * environments at once. DEBUG, not WARN: a racing or repeated disposal for the same key is the
     * expected case, and what the steps left is judged afterwards from the runtime's listing (D22).
     */
    private void bestEffort(String environmentKey, String step, List<String> argv) {
        try {
            docker.run(argv);
        } catch (RuntimeException e) {
            log.debug("best-effort dispose step '{}' failed for environment {}", step, environmentKey, e);
        }
    }
}
