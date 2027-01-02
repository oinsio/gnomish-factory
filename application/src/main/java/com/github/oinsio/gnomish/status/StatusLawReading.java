package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * The reading of a task's law that a {@link StatusReport} is built against (design D16, D21 of
 * add-signal-transitions). The record says what happened to the task. The law says which limits
 * count and where an approval leads, and the law of a returned task moves, so a report states which
 * law it was read against, or that none was read.
 *
 * <p>The caller reads the law and hands the reading in as a value: the report performs no read, and
 * no caller hands it a missing definition without saying why.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions.
 */
public sealed interface StatusLawReading {

    /**
     * The law of the run that reports: the definition its engine ran with. It names no commit.
     *
     * @param definition the run's pipeline; never null
     */
    record OfRun(PipelineDefinition definition) implements StatusLawReading {}

    /**
     * The law read at one commit, for a reader that runs no engine ({@code gnomish status}).
     *
     * @param definition the pipeline read at {@code commit}; never null
     * @param commit the law commit, shown beside the limits; never null
     */
    record AtCommit(PipelineDefinition definition, ObjectId commit) implements StatusLawReading {}

    /**
     * The law was not read, so every limit and the stage an approval leads to are unknown.
     *
     * @param reason why it was not read. It may quote git or a configuration error, so it is carried
     *     as untrusted text, and every render shows it as one line; never null
     */
    record NotRead(UntrustedText reason) implements StatusLawReading {}
}
