package com.github.oinsio.gnomish.sandbox.environment;

import java.util.List;

/**
 * The sweep's removal of every box of an environment key, each box answering what it left (design
 * D22 of model-task-run-aggregate). {@link ContainerEnvironmentDisposal} is its one production
 * implementation; it is a role interface of this package so that the sweep's specs fake the
 * disposal, not the runtime ({@code process-invariants.md}, "a seam a spec fakes is a role
 * interface in the owning module").
 *
 * <p>Implements FR21 of model-task-run-aggregate.
 */
interface KeyDisposal {

    /**
     * Removes every box the key's stamp selects, each by its own names.
     *
     * @param environmentKey the task label's value of the boxes to remove; never blank
     * @return one answer per box found, in the order the runtime listed them; empty when no box of
     *     the key was found, which includes a listing the runtime could not answer
     */
    List<Disposal> disposeEach(String environmentKey);
}
