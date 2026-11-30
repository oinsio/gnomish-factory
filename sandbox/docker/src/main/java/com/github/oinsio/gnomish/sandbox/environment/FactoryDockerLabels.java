package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.port.tracker.InstanceId;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The factory-owned labels and object names stamped on every Docker object the
 * container adapter creates (design D2, FR3, FR11): a network, a volume, and a
 * container per task. Every object carries {@link #FACTORY_LABEL}={@code true} so
 * the sweep-lifecycle policy ({@code SandboxLifecycleSweep}, FR4 of
 * add-serve-sandbox-lifecycle) can find factory objects by
 * label alone — the same "prune by ownership marker" discipline worktree pruning
 * already uses — plus {@link #TASK_LABEL}={@code <environmentKey>} so a single
 * task's three objects can be selected together. {@link #MODE_LABEL} and {@link
 * #PROJECT_LABEL} (design D5, FR2 of add-serve-sandbox-lifecycle) carry the
 * ownership mode and project identity the sweep-lifecycle policy classifies
 * objects by. {@link #ROLE_LABEL}, {@link #INSTANCE_LABEL} and {@link #EPOCH_LABEL} carry the
 * decision fields of the object's {@link BoxStamp} (design D14 of harden-verification-integrity);
 * {@link #SERVES_LABEL} its descriptive served value, the commit a box was created for.
 *
 * <p>Object names are built from a {@link BoxName} — the task key, the box's role and a suffix
 * minted once at the box's creation (design D12 of harden-verification-integrity) — so no caller
 * can compute the name of a box that exists. The key is already {@code TaskIdSanitizer}-clean and
 * the suffix lower-case letters and digits, so the names satisfy Docker's {@code
 * [a-zA-Z0-9][a-zA-Z0-9_.-]*} grammar.
 *
 * <p>Implements FR3, FR11 of add-sandbox-core; FR2 of add-serve-sandbox-lifecycle; FR9, FR11 of
 * harden-verification-integrity.
 */
final class FactoryDockerLabels {

    /** Present on every factory-created Docker object; the sole orphan-sweep filter. */
    static final String FACTORY_LABEL = "com.github.oinsio.gnomish.factory";

    /** Carries the environment key, so one task's objects can be selected together. */
    static final String TASK_LABEL = "com.github.oinsio.gnomish.task";

    /** Carries the ownership mode ({@code tracked} | {@code manual}, FR2 of add-serve-sandbox-lifecycle). */
    static final String MODE_LABEL = "com.github.oinsio.gnomish.mode";

    /** Carries the project identity the sweep scopes its listings to (FR8 of add-serve-sandbox-lifecycle). */
    static final String PROJECT_LABEL = "com.github.oinsio.gnomish.project";

    /** Carries the object's role (design D14 of harden-verification-integrity), read back by {@link ObjectRoleClassifier}. */
    static final String ROLE_LABEL = "com.github.oinsio.gnomish.role";

    /** Carries the creating process's instance id, the one its claims are issued under (design D14). */
    static final String INSTANCE_LABEL = "com.github.oinsio.gnomish.instance";

    /** Carries the claim epoch of the tenure a {@code tracked} object was created under (design D14). */
    static final String EPOCH_LABEL = "com.github.oinsio.gnomish.epoch";

    /** Carries what a box was created for — a round's token (design D14 as amended); descriptive. */
    static final String SERVES_LABEL = "com.github.oinsio.gnomish.serves";

    private static final String PREFIX = "gnomish";

    private FactoryDockerLabels() {}

    /** The task network's name (design D12 of harden-verification-integrity: a minted name, never a key). */
    static String networkName(BoxName name) {
        return NETWORK_PREFIX + name.stem();
    }

    /** The working-copy volume's name. */
    static String volumeName(BoxName name) {
        return VOLUME_PREFIX + name.stem();
    }

    /** The task container's name. */
    static String containerName(BoxName name) {
        return CONTAINER_PREFIX + name.stem();
    }

    /** The egress-guard container's name for this box (design D4, FR7 of add-sandbox-core). */
    static String guardName(BoxName name) {
        return GUARD_PREFIX + name.stem();
    }

    /**
     * The salvage helper's container name (design D20 of harden-verification-integrity): {@code name}
     * is minted for the helper's own creation, under the key of the kept box it reads, so it shares
     * no name with that box or with another helper.
     */
    static String salvageHelperName(BoxName name) {
        return SALVAGE_PREFIX + name.stem();
    }

    /** The prefix every salvage helper's container name carries (design D20 of harden-verification-integrity). */
    static final String SALVAGE_PREFIX = PREFIX + "-salvage-";

    /** The prefix every factory container name carries (design D12 of harden-verification-integrity). */
    static final String CONTAINER_PREFIX = PREFIX + "-box-";

    /** The prefix every factory guard container name carries (design D12 of harden-verification-integrity). */
    static final String GUARD_PREFIX = PREFIX + "-guard-";

    /** The prefix every factory volume name carries (design D12 of harden-verification-integrity). */
    static final String VOLUME_PREFIX = PREFIX + "-vol-";

    /** The prefix every factory network name carries (design D12 of harden-verification-integrity). */
    static final String NETWORK_PREFIX = PREFIX + "-net-";

    /** The {@code key=value} form docker's {@code --label} flag expects. */
    static String factoryLabelAssignment() {
        return FACTORY_LABEL + "=true";
    }

    /** The {@code key=value} form binding {@link #TASK_LABEL} to {@code environmentKey}. */
    static String taskLabelAssignment(String environmentKey) {
        return TASK_LABEL + "=" + environmentKey;
    }

    /** The {@code label=key} form docker's {@code --filter} flag expects to select all factory objects. */
    static String factoryLabelFilter() {
        return "label=" + FACTORY_LABEL;
    }

    /**
     * The {@code label=key=value} filter scoping a listing to one project (FR8 of
     * add-serve-sandbox-lifecycle): combined with {@link #factoryLabelFilter()}, docker ANDs
     * multiple {@code --filter label=} flags, so the pair selects only this project's factory
     * objects — another project's objects are excluded at listing, never merely skipped later.
     */
    static String projectLabelFilter(String projectId) {
        return "label=" + PROJECT_LABEL + "=" + projectId;
    }

    /** The {@code key=value} form binding {@link #MODE_LABEL} to {@code mode}. */
    static String modeLabelAssignment(OwnershipMode mode) {
        return MODE_LABEL + "=" + mode.label();
    }

    /** The {@code key=value} form binding {@link #PROJECT_LABEL} to {@code projectId}. */
    static String projectLabelAssignment(String projectId) {
        return PROJECT_LABEL + "=" + projectId;
    }

    /** The {@code key=value} form binding {@link #INSTANCE_LABEL} to {@code instance}. */
    static String instanceLabelAssignment(InstanceId instance) {
        return INSTANCE_LABEL + "=" + instance.value();
    }

    /**
     * The claim epoch an object's {@link #EPOCH_LABEL} names, read back by the sweep (design D14,
     * D15 of harden-verification-integrity), or null for an absent label or one that names no epoch
     * (not a non-negative decimal): an object whose epoch cannot be read is judged unstamped and left
     * to the retention age, never taken for another tenure's.
     *
     * @param labels the object's own labels; never null
     */
    static @Nullable ClaimEpoch epochOf(Map<String, String> labels) {
        String token = labels.get(EPOCH_LABEL);
        if (token == null) {
            return null;
        }
        try {
            return new ClaimEpoch(Long.parseLong(token));
        } catch (IllegalArgumentException unreadable) {
            // NumberFormatException is one; so is the negative token ClaimEpoch refuses.
            return null;
        }
    }

    /** The {@code key=value} form binding {@link #EPOCH_LABEL} to {@code epoch}. */
    static String epochLabelAssignment(ClaimEpoch epoch) {
        return EPOCH_LABEL + "=" + epoch.token();
    }

    /**
     * The {@code --label key=value} argv pairs of one object's whole stamp, which every creation
     * command splices in verbatim (FR2 of add-serve-sandbox-lifecycle; design D14 of
     * harden-verification-integrity): factory, task, mode, project, role and instance, and the claim
     * epoch and the served value when the stamp carries them. The single seam that makes a partially-labelled factory object
     * impossible by construction: it takes the stamp and nothing else, and no create command builds
     * its own label flags any other way.
     */
    static List<String> ownershipLabelArgs(BoxStamp stamp) {
        List<String> argv = new ArrayList<>(List.of(
                "--label",
                factoryLabelAssignment(),
                "--label",
                taskLabelAssignment(stamp.environmentKey()),
                "--label",
                modeLabelAssignment(stamp.ownership().mode()),
                "--label",
                projectLabelAssignment(stamp.ownership().projectId()),
                "--label",
                ROLE_LABEL + "=" + stamp.role().label(),
                "--label",
                instanceLabelAssignment(stamp.instance())));
        stamp.epoch().ifPresent(epoch -> argv.addAll(List.of("--label", epochLabelAssignment(epoch))));
        stamp.serves().ifPresent(served -> argv.addAll(List.of("--label", SERVES_LABEL + "=" + served)));
        return List.copyOf(argv);
    }
}
