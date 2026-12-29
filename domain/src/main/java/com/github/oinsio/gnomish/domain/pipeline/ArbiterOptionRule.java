package com.github.oinsio.gnomish.domain.pipeline;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The pure rule over what a stage's transition rules offer its arbiter (design D8 of
 * add-signal-transitions, as amended during task 7.2). Two mistakes are refused at load, because the
 * law would otherwise hold a transition that can not fire, or a choice that means two transitions:
 *
 * <ul>
 *   <li>a rule whose {@code by} lists {@code arbiter} on a stage with no {@code decisions:} section,
 *       where no arbiter is ever consulted, located at {@code on.<signal>.by};</li>
 *   <li>a rule whose {@code option} text an earlier rule of the same stage already declares, located at
 *       {@code on.<signal>.option} of the later rule. Two texts are the same when their console forms
 *       are equal: that is the form an arbiter's choice is compared in ({@code ConsultOptions}).</li>
 * </ul>
 *
 * <p>That an option is declared exactly when {@code by} lists {@code arbiter} is the loader's structural
 * check, so a rule without one is passed by here.
 *
 * <p>Errors come in the order given: stages, then the rules of a stage in declaration order. Nothing is
 * thrown.
 *
 * <p>Implements FR1, FR9, UX1 of add-signal-transitions.
 */
final class ArbiterOptionRule {

    private ArbiterOptionRule() {}

    /**
     * The refused rules of {@code stages}.
     *
     * @param stages every stage of the pipeline, side stages included ({@link PipelineStages#all})
     * @return every located error; immutable, possibly empty
     */
    static List<ConfigError> validate(List<StageDefinition> stages) {
        List<ConfigError> errors = new ArrayList<>();
        for (StageDefinition stage : stages) {
            Map<String, Signal> offeredBy = new HashMap<>();
            for (TransitionRule rule : stage.transitionRules()) {
                if (stage.decisions() == null && rule.sources().contains(SignalSource.ARBITER)) {
                    errors.add(noArbiter(stage, rule.signal()));
                }
                String option = rule.option();
                if (option != null) {
                    Signal first =
                            offeredBy.putIfAbsent(UntrustedText.manifest(option).forConsole(), rule.signal());
                    if (first != null) {
                        errors.add(sameOption(stage, rule.signal(), first));
                    }
                }
            }
        }
        return List.copyOf(errors);
    }

    private static ConfigError noArbiter(StageDefinition stage, Signal signal) {
        return error(
                stage,
                "on.%s.by".formatted(signal.name()),
                ("rule '%s' lists 'arbiter' under 'by', but the stage declares no 'decisions' section, so no arbiter"
                                + " is consulted there; declare 'decisions', or remove 'arbiter' from 'by' together"
                                + " with the rule's 'option'")
                        .formatted(signal.name()));
    }

    private static ConfigError sameOption(StageDefinition stage, Signal signal, Signal first) {
        return error(
                stage,
                "on.%s.option".formatted(signal.name()),
                ("rule '%s' declares the same 'option' text as rule '%s', so a choice of it would give two signals;"
                                + " give each rule of the stage an option text of its own")
                        .formatted(signal.name(), first.name()));
    }

    private static ConfigError error(StageDefinition stage, String where, String message) {
        return new ConfigError("stages/%s/stage.yaml".formatted(stage.name()), where, message);
    }
}
