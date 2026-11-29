package com.github.oinsio.gnomish.sandbox.environment;

import java.util.regex.Pattern;

/**
 * The name every Docker object of one box is built from (design D12 of
 * harden-verification-integrity): the task key, the box's role and a suffix minted once, when the
 * box is created ({@link BoxNameCell#mint}). The four name functions of {@link FactoryDockerLabels}
 * take this value and nothing else, so no caller can compute the name of a box from a task: two
 * boxes created for one task, role and commit share no object name.
 *
 * <p>The role is one of the three roles a box has — the round box ({@link ObjectRole#MAIN_BOX}),
 * the judge box and the verification box. Its {@link #environmentKey()} is the key the task label
 * carries and the sweep classifies by ({@link ObjectRoleClassifier}), until the stamp of design
 * D14 carries the role in a label of its own.
 *
 * <p>Implements FR9 of harden-verification-integrity.
 *
 * @param taskKey the sanitized task key; never blank
 * @param role the box's role: main box, judge or verification; never null
 * @param suffix the suffix minted at the box's creation: lower-case letters and digits; never null
 */
record BoxName(String taskKey, ObjectRole role, String suffix) {

    /** What a minted suffix may hold: the characters Docker's object-name grammar admits everywhere. */
    static final Pattern SUFFIX = Pattern.compile("[a-z0-9]{1,16}");

    BoxName {
        if (taskKey.isBlank()) {
            throw new IllegalArgumentException("a box name needs a task key");
        }
        environmentKey(taskKey, role);
        if (!SUFFIX.matcher(suffix).matches()) {
            throw new IllegalArgumentException("not a box name suffix: '" + suffix + "'");
        }
    }

    /**
     * The key the task label of every object of a box of {@code role} carries: the task key for the
     * round box, with the judge's or the verification box's suffix otherwise.
     *
     * @throws IllegalArgumentException when {@code role} is not the role of a box
     */
    static String environmentKey(String taskKey, ObjectRole role) {
        return switch (role) {
            case MAIN_BOX -> taskKey;
            case JUDGE -> taskKey + ObjectRoleClassifier.JUDGE_SUFFIX;
            case VERIFICATION -> taskKey + ObjectRoleClassifier.VERIFICATION_SUFFIX;
            default -> throw new IllegalArgumentException("not the role of a box: " + role);
        };
    }

    /** This box's environment key: the value of its task label, and the key its log lines name. */
    String environmentKey() {
        return environmentKey(taskKey, role);
    }

    /** What every object name of this box ends with, after its kind's prefix. */
    String stem() {
        return environmentKey() + "-" + suffix;
    }
}
