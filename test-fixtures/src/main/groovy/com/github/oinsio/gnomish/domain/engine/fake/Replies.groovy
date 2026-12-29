package com.github.oinsio.gnomish.domain.engine.fake

import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionBuilder
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.UnhonouredLine
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition

/**
 * A human's return of a task with a reply, for a spec that states the decision as data. Production
 * hands the task run the answer of the one decision builder, {@code DecisionBuilder.answering}; a
 * spec whose subject is the reply's text calls that builder itself.
 */
final class Replies {

    private Replies() {}

    /** A return whose reply opened with no line the decision left out. */
    static RunCommand.ReturnWithReply returned(Decision decision, PipelineDefinition definition) {
        new RunCommand.ReturnWithReply(new DecisionBuilder.Answer(decision, Optional.empty()), definition)
    }

    /** A return whose reply opened with {@code line}, a directive the decision does not carry. */
    static RunCommand.ReturnWithReply returned(Decision decision, UnhonouredLine line, PipelineDefinition definition) {
        new RunCommand.ReturnWithReply(new DecisionBuilder.Answer(decision, Optional.of(line)), definition)
    }
}
