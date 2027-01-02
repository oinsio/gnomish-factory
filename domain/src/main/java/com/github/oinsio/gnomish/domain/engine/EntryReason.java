package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.SignalSource;

/**
 * Why the task stands at a stage a signal sent it to (glossary "Entry reason"; design D7, D13 of
 * add-signal-transitions): the rule the transition followed, which names the stage the task came
 * from and the signal, and the source that gave the signal. The reason lives as long as the position: the {@link StageVisit}
 * opened {@link VisitOpening#SIGNALLED} carries it, and every later visit a return or a decision opens
 * at the same stage keeps it.
 *
 * <p>Inert data. It says nothing about the findings a signal carried, because it also names the rule
 * of a transition that was refused or only looked up, where no findings are known. The findings stand
 * where they are known: on the visit the signal opened ({@link StageVisit#findings}), with the signal a
 * gate holds ({@link PendingSignal#findings}) and with a refused signal ({@link RefusedSignal#findings}).
 *
 * <p>Implements FR6, FR12 of add-signal-transitions.
 *
 * @param rule the rule the transition followed
 * @param source who gave the signal
 */
public record EntryReason(RuleRef rule, SignalSource source) {}
