package com.github.oinsio.gnomish.app.take;

/**
 * The announcement of an arbiter's decision (design D9 of add-decision-arbiter): once the decision
 * commit is durable, one attributed note on the task names the decision, its number, its author, its
 * scope, its rationale and the commit, and the work goes on without waiting for anyone. A role
 * interface of the module that owns the take path, so the consult's decision log can announce through
 * it and specs can fake it.
 *
 * <p>Implements FR8 of add-decision-arbiter.
 */
public interface AdvisoryNote {

    /**
     * The announcement of a run with no tracker — {@code gnomish run} — where there is no task to
     * post on: nothing is announced, and the decision is seen where the run's operator sees every
     * decision, on the branch through {@code gnomish status}. A Local Default of this module.
     */
    AdvisoryNote NONE = taskId -> {};

    /**
     * Announces the last decision {@code taskId}'s branch records. Never throws and never blocks the
     * run on the tracker: a note that cannot be posted is the implementation's to report.
     *
     * @param taskId the tracker's original taskId; never null
     */
    void post(String taskId);
}
