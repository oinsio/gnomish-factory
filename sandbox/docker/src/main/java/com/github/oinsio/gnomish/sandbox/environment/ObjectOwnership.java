package com.github.oinsio.gnomish.sandbox.environment;

/**
 * The ownership half of every factory-created Docker object's stamp (design D5, FR2 of
 * add-serve-sandbox-lifecycle): the mode distinguishing claim-backed tasks from {@code gnomish run}
 * sessions, and the identity of the project this factory instance is scoped to (FR8). It is built
 * only inside {@link BoxStamp}, which extends it with the role, the creating instance and the claim
 * epoch (design D14 of harden-verification-integrity), so no creation call site carries an
 * ownership without the rest of its stamp.
 *
 * @param mode the ownership mode; never null
 * @param projectId the project identity every listing SHALL be scoped to; never blank
 */
record ObjectOwnership(OwnershipMode mode, String projectId) {

    ObjectOwnership {
        if (projectId.isBlank()) {
            throw new IllegalArgumentException("projectId must not be blank");
        }
    }
}
