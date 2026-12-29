package com.github.oinsio.gnomish.app.take;

import com.github.oinsio.gnomish.app.port.git.RecordedDecision;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.DecisionScope;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.status.ReportPlane;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import org.jspecify.annotations.Nullable;

/**
 * The one renderer of the advisory note an arbiter's decision is announced by (design D9, D8 as amended
 * 2026-12-07 of add-decision-arbiter): the decision's number, its author, its stage and scope, the
 * question it answers, the decision commit that recorded it, the chosen option with the arbiter's
 * rationale, and the line a human replies with to overrule it — {@code Supersedes: #<n>} — with the
 * veto it starts: park the task and reply, the existing escalation flow, no new tracker state.
 *
 * <p>Every value read off the branch document is display data: it leaves its carrier through the
 * tracker comment plane's exits ({@link ReportPlane#COMMENT}) — a list item's value on one line
 * ({@link ReportPlane#field}), the decision's body as a labeled fenced block ({@link
 * ReportPlane#block}) — so the arbiter's text
 * — model output shaped by the working copy — can neither forge a line of the note, nor ping a
 * team, nor reference an issue. The factory's own lines are published as they stand. The number
 * and the commit are the factory's: a count and an object id the git read produced.
 *
 * <p>Implements FR8, NFR-S2, UX3 of add-decision-arbiter.
 */
public final class AdvisoryNoteText {

    private static final ReportPlane PLANE = ReportPlane.COMMENT;

    private AdvisoryNoteText() {}

    /**
     * Renders the note of {@code recorded}.
     *
     * @param recorded the decision as the branch records it, its number and its decision commit;
     *     never null
     * @return the note's finished text; never blank
     */
    public static String of(RecordedDecision recorded) {
        Decision decision = recorded.decision();
        String number = "#" + recorded.number();
        var note = new StringBuilder()
                .append("**Advisory decision ")
                .append(number)
                .append("** — decided by the arbiter; ")
                .append(consequence(decision))
                .append(".\n\n")
                .append("- Author: ")
                .append(field(decision.author()))
                .append("\n- Stage: ")
                .append(field(decision.stage()))
                .append("\n- Scope: ")
                .append(scope(decision.scope()))
                .append("\n- Decision commit: `")
                .append(recorded.decisionCommit())
                .append("`\n");
        if (decision.answers() != null) {
            note.append("- Question: ")
                    .append(PLANE.field(decision.answers().question()))
                    .append('\n');
        }
        return note.append("\nThe decision and its rationale:\n\n")
                .append(PLANE.block(UntrustedText.branchDocument(decision.body())))
                .append("\n\nTo overrule it, park the task and reply with this as the reply's first line,")
                .append(" followed by your decision:\n\n")
                .append("```text\nSupersedes: ")
                .append(number)
                .append("\n```\n")
                .toString();
    }

    /**
     * What follows the decision: the stage continues, or, for an option of the pipeline's law, the
     * signal it gives. Whether the task moved or a limit refused the move is not said here: the park
     * comment of a refused one says it (FR9 of add-signal-transitions).
     */
    private static String consequence(Decision decision) {
        Signal signal = decision.signal();
        return signal == null
                ? "the stage continues without waiting"
                : "it gives the signal " + field(signal.name()) + " of the pipeline's law";
    }

    private static String field(@Nullable String value) {
        return value == null ? "(none)" : PLANE.field(UntrustedText.branchDocument(value));
    }

    private static String scope(DecisionScope scope) {
        return switch (scope) {
            case TASK -> "task (every later round of the task)";
            case STAGE -> "stage (the rounds of its stage only)";
        };
    }
}
