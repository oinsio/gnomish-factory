package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Who the denial source <em>is</em>: the guard container's runtime id, which stamps every read
 * position (FR5 of fix-denial-report-attachment) and every denial identity (FR7 of
 * fix-denial-attribution-durability).
 *
 * <p>A class of its own because the answer is a decision, not a field: the id is probed from the
 * daemon, cached until the guard is recreated, and may legitimately be unavailable — and an
 * unavailable id is what makes a read commit no position and stamp no identity, so a later lease
 * re-reads rather than trusting a position it cannot attribute. Keeping that policy in one place
 * keeps {@link GuardDenialReads} about reading.
 *
 * <p>Best-effort throughout (NFR-R1): a daemon that will not answer costs cross-process
 * de-duplication, never the round's own findings.
 *
 * <p>This is the parser that makes the id a value rather than untrusted text: docker's stdout is
 * read through the parsing exit and held to {@link ContainerIdSyntax}, so what leaves here is inert
 * by shape — which is what lets {@code DenialCursor.source} stay a {@code String} that two leases
 * on two media can compare (design D11 of type-untrusted-text).
 */
@UntrustedParser
final class GuardSourceIdentity {

    private static final Logger log = LoggerFactory.getLogger(GuardSourceIdentity.class);

    private final DockerCli docker;
    private final BoxNameCell name;

    /**
     * The live container's runtime id, re-probed after {@link #recreated()}. Volatile: {@link
     * GuardDenialReads} calls {@link #current()} with no lock held (lock-scope.md — the probe is a
     * blocking docker call), so this field's own visibility is what publishes the cached answer
     * across callers rather than a monitor. A redundant probe from two racing callers is harmless —
     * the daemon's answer for one container id is idempotent — so no further coordination is owed.
     */
    private volatile @Nullable String sourceId;

    GuardSourceIdentity(DockerCli docker, BoxNameCell name) {
        this.docker = docker;
        this.name = name;
    }

    /** Invalidates the cached id: a recreated guard is a different denial source. */
    void recreated() {
        sourceId = null;
    }

    /**
     * The identity, probed at most once between recreations; null when it cannot be read
     * (best-effort, NFR-R1).
     *
     * @return the guard container's runtime id, or null when docker will not answer
     */
    @Nullable
    String current() {
        String cached = sourceId;
        if (cached != null) {
            return cached;
        }
        // Asked only once a materialize has named the box (GuardDenialReads reads nothing before).
        String probed = probe(docker, name.name());
        if (probed == null) {
            return null;
        }
        sourceId = probed;
        return sourceId;
    }

    /**
     * The runtime id of {@code box}'s guard container, probed now and cached nowhere — the one parse
     * of that answer, shared by the live guard above and the read of a kept box's guard ({@link
     * KeptBox#guardSource}). Null when docker will not answer or the answer is no id (best-effort,
     * NFR-R1).
     */
    static @Nullable String probe(DockerCli docker, BoxName box) {
        DockerResult probe;
        try {
            probe = docker.run(GuardCommands.inspectGuardId(box));
        } catch (DockerUnavailableException e) {
            // No source id means no committable cursor: the next lease replays every denial still
            // in this guard's log rather than reading its own slice (FR5). DEBUG — the round's
            // own findings are unaffected, only the cross-process de-duplication is.
            log.debug(
                    "egress guard id for {} is unreadable; this attempt commits no denial cursor",
                    box.environmentKey(),
                    e);
            return null;
        }
        // @UntrustedParser warrant (design D11): docker's answer becomes a container id held to
        //     ContainerIdSyntax — which is what makes the string inert enough to be logged, put in
        //     a finding and committed to a branch, and what lets a later lease compare it.
        Optional<String> id =
                probe.ok() ? ContainerIdSyntax.of(probe.stdout().forParsing().strip()) : Optional.empty();
        if (id.isEmpty()) {
            // throwable-not-subject: docker answered; the answer is simply not an id.
            log.debug(
                    "egress guard id for {} came back empty or malformed; this attempt commits no denial cursor",
                    box.environmentKey());
            return null;
        }
        return id.get();
    }
}
