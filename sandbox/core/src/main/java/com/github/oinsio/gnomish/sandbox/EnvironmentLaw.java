package com.github.oinsio.gnomish.sandbox;

/**
 * The run's law as a role a consumer that materializes an environment takes (design D8 as amended
 * 2026-12-02 and 2026-12-04 of harden-verification-integrity): the one operation "seal this run's
 * law into this environment". Every production site that materializes an environment a round or a
 * check runs in calls it right after its {@code materialize}; the environment then hands {@link
 * LawDir#VARIABLE} to each of its children.
 *
 * <p>A consumer receives the run's law as an argument of the call that may create an environment,
 * or as a field of an object the run builds once its law is opened — never as a value set after
 * construction, so no environment of a run can be built without it.
 *
 * <p>Implements FR1, NFR-S1 of harden-verification-integrity.
 */
@FunctionalInterface
public interface EnvironmentLaw {

    /**
     * Seals the run's law tree into {@code environment}.
     *
     * @param environment a materialized environment; never null
     * @return the sealed law directory inside it; never null
     */
    LawDir seal(TaskExecutionEnvironment environment);
}
