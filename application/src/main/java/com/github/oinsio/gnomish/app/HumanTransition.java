package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.TransitionEvents;
import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener;
import com.github.oinsio.gnomish.status.LoggingEventListener;

/**
 * The operator line of a transition a human's act took: a reply that names a signal, or the approval
 * of a gate that holds one (NFR-O1 of add-signal-transitions). A stage's signal at an {@code auto}
 * stage and an arbiter's are followed while the engine runs, which delivers the event to the run's
 * listeners. A human's act is one commit of a resume, landed before a run and its listeners are
 * assembled, so the resume announces the transition here, right after the commit landed. The act is
 * the human's, the signal need not be: an approval follows the signal the stage gave, and the line
 * names the stage as its source.
 *
 * <p>The event is derived from the landed state by its one owner, {@link TransitionEvents#taken}, and
 * the line is the one {@link LoggingEventListener} writes for every source: it is the only listener
 * of a run that acts on this event. A pickup of the commit applies no reply and no approval, so it announces nothing.
 *
 * <p>Both reply paths call it, the {@code run} path from {@link EscalationResume} and the {@code take}
 * path from {@link TakeDecisionResume}; every approval calls it from {@link CheckpointApproval}.
 *
 * <p>Implements FR10, FR11, NFR-O1 of add-signal-transitions.
 */
final class HumanTransition {

    private static final EngineEventListener OPERATOR_LOG = new LoggingEventListener();

    private HumanTransition() {}

    /**
     * Announces the transition {@code landed} took over {@code before}, if it took one.
     *
     * @param before the state the act was applied to; never null
     * @param landed the run the commit of the act recorded; never null
     */
    static void announce(TaskState before, TaskRun landed) {
        TransitionEvents.taken(landed.context().taskId(), before, landed.state())
                .ifPresent(OPERATOR_LOG::onEvent);
    }
}
