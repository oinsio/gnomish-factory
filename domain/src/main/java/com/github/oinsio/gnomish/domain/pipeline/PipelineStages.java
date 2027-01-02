package com.github.oinsio.gnomish.domain.pipeline;

import java.util.ArrayList;
import java.util.List;

/**
 * Every stage of a pipeline, for the checks that judge one stage at a time: a side stage is a
 * stage, run like any main-line stage once a transition rule enters it, so a check that holds
 * a main-line stage to a rule holds a side stage to the same rule (FR2 of add-signal-transitions).
 * The order of the main line ({@link PipelineDefinition#stages()}) stays the only order of
 * advancement; this list is only the set a per-stage check walks.
 *
 * <p>Kept outside the record: PIT cannot mutate some record methods (task 1.1 of
 * add-signal-transitions).
 *
 * <p>Implements FR2 of add-signal-transitions.
 */
public final class PipelineStages {

    private PipelineStages() {}

    /**
     * The main-line stages in {@code pipeline.yaml} order, then the side stages in {@code side}
     * order.
     *
     * @param model the pipeline definition
     * @return every stage of the definition; immutable
     */
    public static List<StageDefinition> all(PipelineDefinition model) {
        List<StageDefinition> all = new ArrayList<>(model.stages());
        all.addAll(model.sideStages());
        return List.copyOf(all);
    }
}
