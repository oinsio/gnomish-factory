package com.github.oinsio.gnomish.domain.pipeline;

/**
 * An artifact a stage consumes, modeled as one of two sealed variants (design
 * D5) so validators and the future engine can switch exhaustively: an
 * {@link Internal} input produced by another stage, or a {@link Source}
 * input that has no producing stage. Both are inert data — resolving an
 * internal reference to an output produced on the paths to its stage is
 * {@link ArtifactGraphRule}'s concern (design D4 of add-signal-transitions),
 * reported as a located {@link ConfigError}, never a constructor exception.
 *
 * <p>Implements FR4 of load-pipeline-config; FR4 of add-signal-transitions (an internal input's
 * {@code optional} flag).
 */
public sealed interface ArtifactInput {

    /**
     * An input produced by another stage of the pipeline, referenced by the
     * stable {@code id} of that stage's {@link ArtifactOutput}. The reference is
     * carried unresolved: a dangling reference, a self-reference and a required
     * input with no producer on some path are {@link ArtifactGraphRule}'s.
     *
     * <p>Implements FR4 of load-pipeline-config.
     *
     * @param producerOutputId the {@link ArtifactOutput#id()} of an output
     *     declared by another stage (resolution validated by
     *     {@link ArtifactGraphRule}, not here)
     * @param optional whether the input declares {@code optional: true}: a required input
     *     ({@code false}) needs a producer on every path to its stage, an optional one does not
     *     (FR4 of add-signal-transitions; the path walk is the graph rule's concern, not here)
     */
    record Internal(String producerOutputId, boolean optional) implements ArtifactInput {

        /** A required input, as every input declared before {@code optional:} existed. */
        public Internal(String producerOutputId) {
            this(producerOutputId, false);
        }
    }

    /**
     * An input with no producing stage: it arrives with the task's working copy
     * (e.g. the project source tree) rather than from an earlier stage, so the
     * DAG validator requires no producer for it (FR4). A field-less marker —
     * the delta spec demands only the declaration that no producer exists.
     *
     * <p>Implements FR4 of load-pipeline-config.
     */
    record Source() implements ArtifactInput {}
}
