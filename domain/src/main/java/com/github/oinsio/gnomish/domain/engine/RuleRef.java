package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.Signal;

/**
 * The name of one transition rule as the task run records it (glossary "Transition rule"; design
 * D6, D7 of add-signal-transitions): the stage that declares the rule and the signal it answers. A
 * stage declares at most one rule per signal (the manifest's {@code on:} is a map), so the pair
 * names the rule. The transition counts are kept per {@code RuleRef}, and a visit opened by a signal
 * names the rule it followed by one.
 *
 * <p>Inert data: that the law still holds the rule is judged where the rule is looked up, never here.
 *
 * <p>Implements FR6, FR7 of add-signal-transitions.
 *
 * @param stage the name of the stage that declares the rule
 * @param signal the signal the rule answers
 */
public record RuleRef(String stage, Signal signal) {}
