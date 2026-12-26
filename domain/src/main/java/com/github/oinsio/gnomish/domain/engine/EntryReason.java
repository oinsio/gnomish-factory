package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.SignalSource;

/**
 * Why a visit opened by a signal runs its stage (glossary "Entry reason"; design D7, D13 of
 * add-signal-transitions): the rule the transition followed, which names the stage the task came
 * from and the signal, and the source that gave the signal. A {@link StageVisit} opened {@link
 * VisitOpening#SIGNALLED} carries one, and no other visit does.
 *
 * <p>Inert data. The findings a signal carries join it with the findings tasks of this change.
 *
 * <p>Implements FR6, FR12 of add-signal-transitions.
 *
 * @param rule the rule the transition followed
 * @param source who gave the signal
 */
public record EntryReason(RuleRef rule, SignalSource source) {}
