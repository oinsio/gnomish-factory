package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A box that already exists, reached only through its stamp (design D12 of
 * harden-verification-integrity; ADR 0021, "A box is never entered again"): it can be stopped, its
 * guard's denials read, its work salvaged and its objects disposed, and nothing else. It has no
 * {@code exec}, no file channel and no start, so no caller can run anything in a box it did not
 * create; a box to run in is only ever created ({@link ContainerTaskExecutionEnvironment#materialize}).
 * Its salvage runs in a {@link SalvageHelper} over its volume (design D20), never in the box.
 *
 * <p>Two ways to obtain one, and no constructor outside this class: {@link #find}, which lists the
 * objects whose labels a {@link StampSelector} names and groups them by the suffix their creation
 * minted — a container, a guard, a volume or a network alone is enough, so a remnant whose
 * container is gone is found too; and {@link #rejected}, the box an environment created a moment ago
 * and keeps because its self-check rejected it. {@code BoxReentryBoundarySpec} pins both.
 *
 * <p>Implements FR9, NFR-R4 of harden-verification-integrity.
 */
@UntrustedParser
public final class KeptBox {

    private static final Logger log = LoggerFactory.getLogger(KeptBox.class);

    private static final List<String> PREFIXES = List.of(
            FactoryDockerLabels.CONTAINER_PREFIX,
            FactoryDockerLabels.GUARD_PREFIX,
            FactoryDockerLabels.VOLUME_PREFIX,
            FactoryDockerLabels.NETWORK_PREFIX);

    private static final int CONTAINER = 1; // the box's objects found, one bit per kind that matters
    private static final int VOLUME = 2;

    private final DockerCli docker;
    private final BoxName name;
    private final int objects;

    private KeptBox(DockerCli docker, BoxName name, int objects) {
        this.docker = docker;
        this.name = name;
        this.objects = objects;
    }

    /**
     * The boxes whose objects carry the labels {@code selector} names, one per minted suffix, in the
     * order the runtime lists them. A selector that excepts a tenure ({@link
     * RunOwnership#boxesBefore}) leaves out every object its excepted selector also lists.
     * Best-effort: a listing the runtime refuses or cannot answer finds nothing of that kind, with a
     * trace naming the key.
     */
    static List<KeptBox> find(DockerCli docker, StampSelector selector) {
        String key = selector.environmentKey();
        Map<String, Integer> suffixes = new LinkedHashMap<>();
        for (ObjectKind kind : ObjectKind.values()) {
            List<String> names = new ArrayList<>(listed(docker, kind, selector));
            selector.excluded().ifPresent(present -> names.removeAll(listed(docker, kind, present)));
            for (String listed : names) {
                for (String prefix : PREFIXES) {
                    String head = prefix + key + "-";
                    String suffix = listed.startsWith(head) ? listed.substring(head.length()) : "";
                    if (BoxName.SUFFIX.matcher(suffix).matches()) {
                        suffixes.merge(suffix, objectOf(prefix), (a, b) -> a | b);
                    }
                }
            }
        }
        return suffixes.entrySet().stream()
                .map(e -> new KeptBox(docker, BoxName.of(key, e.getKey()), e.getValue()))
                .toList();
    }

    private static int objectOf(String prefix) {
        return prefix.equals(FactoryDockerLabels.CONTAINER_PREFIX)
                ? CONTAINER
                : prefix.equals(FactoryDockerLabels.VOLUME_PREFIX) ? VOLUME : 0;
    }

    /**
     * The box {@code name}, which the calling environment created and whose self-check rejected it:
     * kept for the operator to inspect (FR3 of polish-sandbox-forensics), never entered again.
     */
    static KeptBox rejected(DockerCli docker, BoxName name) {
        return new KeptBox(docker, name, CONTAINER | VOLUME);
    }

    /** The name this box's creation minted. */
    BoxName name() {
        return name;
    }

    /**
     * Stops the box's task container, retaining its volume and network (keep semantics, best-effort).
     *
     * @return whether the runtime accepted the stop; {@code false} for a box with no task container
     */
    boolean stop() {
        return (objects & CONTAINER) != 0 && new ContainerEnvironmentKeeper(docker).stopKeeping(name);
    }

    /** The runtime id of this box's guard as a denial source, or null when it cannot be read. */
    @Nullable
    String guardSource() {
        return GuardSourceIdentity.probe(docker, name);
    }

    /**
     * The denials the box's guard logged after {@code since} (or in its whole bounded tail), read
     * from the host with {@code docker logs}, so the box need not run (design D20).
     *
     * @param since the RFC-3339 position to read after, or null for the whole tail
     * @param source the guard's identity ({@link #guardSource}) stamping each denial, or null
     * @return the denials, or empty when the log could not be read (a guard gone among the causes)
     */
    Optional<List<Denial>> guardDenials(@Nullable String since, @Nullable String source) {
        DockerResult logs;
        try {
            logs = docker.run(GuardCommands.guardLogs(name, GuardDenialReads.LOG_TAIL_LINES, since));
        } catch (DockerUnavailableException e) {
            log.debug("kept guard log of {} is unreadable; no denials read", name.environmentKey(), e);
            return Optional.empty();
        }
        if (!logs.ok()) {
            log.debug(
                    "kept guard log of {} was refused; no denials read: {}",
                    name.environmentKey(),
                    logs.stderr().forLog());
            return Optional.empty();
        }
        // @UntrustedParser warrant (design D11): the guard's log becomes denial findings, whose lines
        //     reach a reader only as a Finding's capped fields, never as raw text.
        return Optional.of(GuardDenialLog.denials(
                name.environmentKey(), source, logs.stdout().forParsing()));
    }

    /**
     * Salvages the box's un-harvested work through a salvage helper over its volume, then disposes
     * the helper, and the box only when its content is on the branch — constructive before
     * destructive (design D20, D21); a box with no volume is only disposed. A box whose salvage did not
     * settle (superseded by the branch, or not read) is kept, stopped, for the next resume or until
     * its retention age. The caller stopped a container still running first. A salvage that throws —
     * the helper refused included — leaves the box as it is, with its work, for the next resume.
     *
     * @param helpers the creation of the helper, stamped by the present tenure; never null
     * @param work what runs in the helper: the salvage script and the harvest's fetch; never null
     */
    void salvage(SalvageHelpers helpers, KeptWorkSalvage work) {
        boolean settled = true;
        if ((objects & VOLUME) != 0) {
            SalvageHelper helper = helpers.over(name);
            try {
                settled = work.salvage(helper);
            } finally {
                helper.dispose();
            }
        }
        if (settled) {
            dispose();
        } else {
            log.info(
                    "kept box {} is kept: its salvage did not reach the branch",
                    FactoryDockerLabels.containerName(name));
        }
    }

    /** Removes the box's container, guard, volume and network by their names (best-effort, idempotent). */
    void dispose() {
        new ContainerEnvironmentDisposal(docker).dispose(name);
    }

    /**
     * @return the names of the objects of {@code kind} the selector names, each held to a factory
     *     prefix by the caller before it is read as a box's name; empty when the listing failed
     */
    private static List<String> listed(DockerCli docker, ObjectKind kind, StampSelector selector) {
        DockerResult answer;
        try {
            answer = docker.run(DockerLifecycleCommands.listStamped(kind, selector));
        } catch (RuntimeException e) {
            log.debug("could not list the {} objects of {}; none is reached", kind, selector.environmentKey(), e);
            return List.of();
        }
        if (!answer.ok()) {
            log.debug(
                    "the listing of the {} objects of {} was refused; none is reached: {}",
                    kind,
                    selector.environmentKey(),
                    answer.stderr().forLog());
            return List.of();
        }
        // @UntrustedParser warrant (design D11): the listing becomes box names, each held to a
        //     factory prefix and the minted-suffix grammar before it goes back to docker as an
        //     argument; none is shown to a reader.
        return answer.stdout().forParsing().lines().map(String::strip).toList();
    }
}
