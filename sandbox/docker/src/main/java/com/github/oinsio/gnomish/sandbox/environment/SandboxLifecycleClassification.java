package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.app.sandboxlifecycle.StampedObject;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.time.Duration;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * One listed object's classification, derived from its own labels (`
 * execution-environment` delta, "Role recovered from the object itself") — never from a live-task
 * snapshot: its environment key (the {@code TASK_LABEL} value verbatim, which for a fresh
 * judge/verification environment already carries the {@code -j}/{@code -v} suffix), the base
 * task key that suffix resolves to, its {@link ObjectRole}, its {@link OwnershipMode}, and the
 * instance and claim epoch of its stamp (design D14 of harden-verification-integrity).
 *
 * @param environmentKey this object's own environment key; never blank
 * @param baseTaskKey the base task key the ownership verdict matches the tenure book and the
 *     listing by; never blank
 * @param role the classified lifecycle role; never null
 * @param mode the classified ownership mode; never null
 * @param instance the instance label's value, or null when the object carries none
 * @param epoch the epoch label's claim epoch, or null when the object carries none readable
 */
record SandboxLifecycleClassification(
        String environmentKey,
        String baseTaskKey,
        ObjectRole role,
        OwnershipMode mode,
        @Nullable String instance,
        @Nullable ClaimEpoch epoch) {

    /**
     * Classifies a listed object, or returns null when it cannot be.
     *
     * @param object the listed object; never null
     * @return the classification, or null when the object carries no {@code TASK_LABEL} — a
     *     degenerate object this evaluator cannot meaningfully classify, silently skipped
     */
    // PIT JVMTI redefinition limit (testing.md, "Per-method exemptions"): mutating this static method
    // of a record crashes PIT's minion with RUN_ERROR on JDK 17+ (hcoles/pitest#1285 — the
    // RedefineClasses restriction on the Record/NestHost attributes), observed for its null-return and
    // label-check mutants once the record gained its stamp components; a broken minion, not a coverage
    // gap. Fully covered by SandboxLifecycleClassificationSpec and every sweep spec that lists objects.
    @DoNotMutate
    static @Nullable SandboxLifecycleClassification of(ListedDockerObject object) {
        Map<String, String> labels = object.labels();
        String environmentKey = labels.get(FactoryDockerLabels.TASK_LABEL);
        if (environmentKey == null || environmentKey.isBlank()) {
            return null;
        }
        ObjectRole role = ObjectRoleClassifier.classify(labels);
        String baseTaskKey = ObjectRoleClassifier.baseTaskKey(environmentKey);
        OwnershipMode mode = ObjectOwnershipClassifier.classify(labels);
        return new SandboxLifecycleClassification(
                environmentKey,
                baseTaskKey,
                role,
                mode,
                labels.get(FactoryDockerLabels.INSTANCE_LABEL),
                FactoryDockerLabels.epochOf(labels));
    }

    /**
     * What the ownership verdict reads of this object: its task, whether it is a probe, its stamp,
     * and its age at the pass (design D15 of harden-verification-integrity).
     *
     * @param age the object's age as the runtime reports it; never null
     */
    StampedObject stamped(Duration age) {
        return new StampedObject(baseTaskKey, role.probe(), instance, epoch, age);
    }
}
