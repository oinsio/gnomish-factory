package com.github.oinsio.gnomish.domain.pipeline;

import java.util.ArrayList;
import java.util.List;

/**
 * The pure rule that a stage's transition rule whose {@code by} lists {@code stage} needs an executor
 * that can give a signal (design D24 of add-signal-transitions). It judges the one executor type whose
 * answer is fixed by the factory and is a refusal: {@code command} resolves to the {@link
 * BuiltInExecutors#COMMAND} built-in, whose statement {@link BuiltInExecutors#COMMAND_GIVES_SIGNALS} its
 * describe also maps. Such a rule could never fire. A rule for the arbiter or a human needs nothing of
 * the stage's executor.
 *
 * <p>The other types have their own judge, so no mistake gives two errors:
 *
 * <ul>
 *   <li>{@code agent-cli} resolves to {@link BuiltInExecutors#CLAUDE}, whose describe declares that it
 *       gives signals ({@code ExecutorRegistryEntrySpec} pins it);</li>
 *   <li>{@code program} is judged by the describe preflight, where its describe is known ({@code
 *       DescribeAgreement} in {@code :application});</li>
 *   <li>{@code api} resolves to no executor at all, and {@link ApiExecutorRule} refuses the stage.</li>
 * </ul>
 *
 * <p>Each offending rule is one {@link ConfigError}, located at {@code on.<signal>.by} of the stage's
 * manifest and naming the built-in: stages in the order given, the rules of a stage in declaration
 * order. Nothing is thrown.
 *
 * <p>Implements FR1, FR5, UX1 of add-signal-transitions.
 */
final class StageSignalExecutorRule {

    private StageSignalExecutorRule() {}

    /**
     * The refused rules of {@code stages}.
     *
     * @param stages every stage of the pipeline, side stages included ({@link PipelineStages#all})
     * @return every located error; immutable, possibly empty
     */
    static List<ConfigError> validate(List<StageDefinition> stages) {
        return validate(stages, BuiltInExecutors.COMMAND_GIVES_SIGNALS);
    }

    /**
     * The refused rules, decided by the built-in's statement.
     *
     * @param stages every stage of the pipeline
     * @param commandGivesSignals whether the {@code command} built-in can give a signal
     * @return every located error; immutable, possibly empty
     */
    static List<ConfigError> validate(List<StageDefinition> stages, boolean commandGivesSignals) {
        List<ConfigError> errors = new ArrayList<>();
        for (StageDefinition stage : stages) {
            if (stage.executor().type() == ExecutorType.COMMAND && !commandGivesSignals) {
                for (Signal signal : StageSignals.of(stage, SignalSource.STAGE)) {
                    errors.add(refusal(stage, signal));
                }
            }
        }
        return List.copyOf(errors);
    }

    private static ConfigError refusal(StageDefinition stage, Signal signal) {
        return new ConfigError(
                "stages/%s/stage.yaml".formatted(stage.name()),
                "on.%s.by".formatted(signal.name()),
                ("rule '%s' lists 'stage' under 'by', but executor type 'command' resolves to the built-in executor"
                                + " '%s', which gives no signal; give the stage an executor that can (type agent-cli,"
                                + " or a program whose describe lists 'signals'), or remove 'stage' from 'by'")
                        .formatted(signal.name(), BuiltInExecutors.COMMAND));
    }
}
