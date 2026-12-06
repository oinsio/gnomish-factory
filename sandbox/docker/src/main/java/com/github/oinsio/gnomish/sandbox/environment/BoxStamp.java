package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.port.tracker.InstanceId;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The stamp one factory Docker object carries from its creation (design D14 as amended of
 * harden-verification-integrity; ADR 0021, "The stamp says whose it is"): the {@link
 * ObjectOwnership} it extends — the mode and the project identity — beside the environment key of
 * the box it belongs to and the three decision fields role, creating instance and claim epoch.
 * {@link FactoryDockerLabels#ownershipLabelArgs} takes a stamp and nothing else, so no object can be
 * created without one.
 *
 * <p>Three forms, and no other: a {@code tracked} stamp, which cannot be built without the
 * tenure's epoch; a {@code manual} stamp, which has no epoch by its mode; and the stamp of a probe
 * asked for no task, role {@link ObjectRole#PROBE} and the instance only. The first two are built
 * by {@link RunOwnership#stampFor} alone, which reads the epoch at each creation; the third by
 * {@link #readinessProbe}. Every value is an identifier — the sanitized key, a mode word, the
 * project identity, a role word, the instance id, a counter — never a path, a host name or a
 * credential (NFR-S1 of add-serve-sandbox-lifecycle).
 *
 * <p>Beside the decision fields a stamp may carry a descriptive served value — the round token a
 * round box was created for, on the box, its guard, its seed helper and a probe asked for it (task
 * 4.1); the verification, judge and {@code program} boxes' attempt commit arrives with task 4.2. No
 * decision reads it; it saves an operator the lookup of a kept box's round.
 *
 * <p>Implements FR11 of harden-verification-integrity.
 */
public final class BoxStamp {

    private final String environmentKey;
    private final ObjectOwnership ownership;
    private final ObjectRole role;
    private final InstanceId instance;
    private final @Nullable ClaimEpoch epoch;
    private final @Nullable String served;

    private BoxStamp(
            String environmentKey,
            ObjectOwnership ownership,
            ObjectRole role,
            InstanceId instance,
            @Nullable ClaimEpoch epoch,
            @Nullable String served) {
        // The key is a BoxName's environment key or the readiness probe's fixed one: never blank.
        if (!role.stampable()) {
            throw new IllegalArgumentException("the unrecognized role is never stamped");
        }
        this.environmentKey = environmentKey;
        this.ownership = ownership;
        this.role = role;
        this.instance = instance;
        this.epoch = epoch;
        this.served = served;
    }

    /** A {@code tracked} object's stamp: the epoch of the tenure it was created under is required. */
    static BoxStamp tracked(
            String environmentKey, String projectId, ObjectRole role, InstanceId instance, ClaimEpoch epoch) {
        return new BoxStamp(
                environmentKey, new ObjectOwnership(OwnershipMode.TRACKED, projectId), role, instance, epoch, null);
    }

    /** A {@code manual} object's stamp ({@code gnomish run}): role and instance, no epoch by its mode. */
    static BoxStamp manual(String environmentKey, String projectId, ObjectRole role, InstanceId instance) {
        return new BoxStamp(
                environmentKey, new ObjectOwnership(OwnershipMode.MANUAL, projectId), role, instance, null, null);
    }

    /**
     * The stamp of the readiness probe, the one probe asked for no task (design D14 as amended):
     * role {@link ObjectRole#PROBE} and the creating instance, no epoch, under the {@code tracked}
     * mode of the daemon that asks and the fixed key {@link DockerImageReadiness#HELPER_KEY}, so the
     * sweep scoped to the project recognizes a probe a killed process left behind.
     *
     * @param projectId the project identity every box of the daemon's clone carries; never blank
     * @param instance this process's one instance id; never null
     */
    public static BoxStamp readinessProbe(String projectId, InstanceId instance) {
        return new BoxStamp(
                DockerImageReadiness.HELPER_KEY,
                new ObjectOwnership(OwnershipMode.TRACKED, projectId),
                ObjectRole.PROBE,
                instance,
                null,
                null);
    }

    /**
     * This stamp with {@code value} as its served label, or unchanged for none. The salvage helper
     * carries none: it is stamped through the run's own ownership, which serves nothing (design D14
     * as amended).
     */
    BoxStamp serving(@Nullable String value) {
        if (value == null) {
            return this;
        }
        return new BoxStamp(environmentKey, ownership, role, instance, epoch, value);
    }

    /** The environment key the task label carries: the key of the box the object belongs to. */
    String environmentKey() {
        return environmentKey;
    }

    /** The mode and the project identity. */
    ObjectOwnership ownership() {
        return ownership;
    }

    /** The object's role. */
    ObjectRole role() {
        return role;
    }

    /** The creating process's instance. */
    InstanceId instance() {
        return instance;
    }

    /** The epoch of the tenure a {@code tracked} object was created under; empty for the other forms. */
    Optional<ClaimEpoch> epoch() {
        return Optional.ofNullable(epoch);
    }

    /** What the object's box was created for (descriptive); empty when it was created for no value. */
    Optional<String> serves() {
        return Optional.ofNullable(served);
    }
}
