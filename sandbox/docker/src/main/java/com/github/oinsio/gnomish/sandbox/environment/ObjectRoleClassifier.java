package com.github.oinsio.gnomish.sandbox.environment;

import java.util.Map;

/**
 * Reads a listed object's {@link ObjectRole} from its own {@link FactoryDockerLabels#ROLE_LABEL},
 * stamped at its creation (design D14 of harden-verification-integrity), and its base task key from
 * the environment key its {@code TASK_LABEL} carries — never from the object's name and never by
 * recomputing expected names from a live-task snapshot (`execution-environment` delta, "Role
 * recovered from the object itself"). An object with no role label, or with one this build does
 * not know, is {@link ObjectRole#UNRECOGNIZED}. The environment key is the label value verbatim
 * (which for a fresh judge/verification environment already carries the {@code -j}/{@code -v}
 * suffix, `sandbox-lifecycle` design D1); {@link #baseTaskKey} strips it so the caller can check
 * liveness against the task that owns it.
 *
 * <p>Implements FR4 of add-serve-sandbox-lifecycle; FR11 of harden-verification-integrity.
 */
final class ObjectRoleClassifier {

    /** The environment-key suffix of a judge box (also spelled into names by {@link BoxName}). */
    static final String JUDGE_SUFFIX = "-j";

    /** The environment-key suffix of a verification box (also spelled into names by {@link BoxName}). */
    static final String VERIFICATION_SUFFIX = "-v";

    private ObjectRoleClassifier() {}

    /**
     * Classifies the object's lifecycle role from its role label.
     *
     * @param labels the object's own Docker labels; never null
     * @return the role the label names, {@link ObjectRole#UNRECOGNIZED} without a readable one
     */
    static ObjectRole classify(Map<String, String> labels) {
        return ObjectRole.fromLabel(labels.get(FactoryDockerLabels.ROLE_LABEL));
    }

    /**
     * Strips a {@code -j}/{@code -v} suffix so a judge/verification environment's key resolves
     * to the base task the ownership verdict matches the tenure book and the listing by.
     *
     * @param environmentKey the object's own environment key (label value); never null
     * @return the base task key; never null
     */
    static String baseTaskKey(String environmentKey) {
        if (environmentKey.endsWith(JUDGE_SUFFIX)) {
            return environmentKey.substring(0, environmentKey.length() - JUDGE_SUFFIX.length());
        }
        if (environmentKey.endsWith(VERIFICATION_SUFFIX)) {
            return environmentKey.substring(0, environmentKey.length() - VERIFICATION_SUFFIX.length());
        }
        return environmentKey;
    }
}
