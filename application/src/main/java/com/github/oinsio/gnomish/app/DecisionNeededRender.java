package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.engine.ConsultOption;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.DecisionCapReached;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.RecordedConsult;
import com.github.oinsio.gnomish.status.ReportPlane;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The render of a {@link EscalationReport.DecisionNeeded} — the arm of {@link
 * TerminalOutcomeRender#renderEscalation} for a question the gnome asked — in two parts, so the park
 * comment can fit them as two parts of one composition ({@link EscalationParkComment}): the
 * <b>head</b>, the question, its options and what the stage's arbiter made of it, and the
 * <b>history</b>, the arbiter's decisions in the stage when its decision cap was spent. The escalation
 * render is the head followed by the history, so every plane reads one text.
 *
 * <p>The head names one of four cases, each in its own words (UX2 of add-decision-arbiter): no
 * arbiter configured for the stage; the arbiter consulted and could not decide, with its analysis;
 * the arbiter could not be consulted, with the failure; and the decision cap exhausted, so it was not
 * consulted again. The case is read from the report alone — its recorded consults and its spent cap
 * — which the live path and the recovery build from the asking round's record through one function
 * ({@code StopEscalation}, design D12 as amended 2026-12-07), so a re-raised park reads the same.
 *
 * <p>Every text it quotes is untrusted and leaves through the {@code plane}: the question, the
 * options and the arbiter's reason as model or tool output ({@link ReportPlane#render}, {@link
 * ReportPlane#block}), and the arbiter's name and a decision's text as branch-document values read
 * back from the task branch ({@link ReportPlane#field}), each kept on the line the factory opened.
 *
 * <p>The status text carries the case alone ({@link #caseSentence}): the same four cases in the same
 * words, without the arbiter's analysis or failure and without the history, under the status's
 * escalation line (design D17 of add-decision-arbiter, as amended at task 7.1a) — read from the task
 * record's last escalation, which keeps the consults and the spent cap the park reported.
 *
 * <p>Implements FR6, NFR-O1, UX2 of add-decision-arbiter; FR9 of add-manual-run.
 */
public final class DecisionNeededRender {

    private static final String HUMAN_DECIDES = "; a human decides.";

    private DecisionNeededRender() {}

    /**
     * The question, its options and the arbiter's part in the escalation.
     *
     * @param asked the escalation; never null
     * @param plane the human plane the render is bound for; never null
     * @return the head, without a trailing line break; never blank
     */
    static String head(EscalationReport.DecisionNeeded asked, ReportPlane plane) {
        return "The gnome asked:\n" + plane.render(asked.question()) + "\nOptions:\n"
                + asked.options().gnome().stream().map(plane::render).collect(Collectors.joining("\n"))
                + lawOptions(asked.options().law(), plane) + "\n\n" + arbiter(asked, plane);
    }

    /**
     * The options the pipeline's law offered the arbiter, one line each with the signal the option
     * gives, under a line that says whose they are; nothing when the law added none (FR9, UX3 of
     * add-signal-transitions).
     */
    private static String lawOptions(List<ConsultOption.Law> options, ReportPlane plane) {
        if (options.isEmpty()) {
            return "";
        }
        return "\nOptions the pipeline's law offered the arbiter beside them:"
                + options.stream()
                        .map(option -> "\n- " + plane.field(option.wording()) + " (signal "
                                + plane.field(UntrustedText.branchDocument(
                                        option.signal().name())) + ")")
                        .collect(Collectors.joining());
    }

    /**
     * The consult history of a spent cap: the arbiter's decisions in the stage, one line each, opened
     * by a line break; empty for every escalation whose cap was not spent.
     *
     * @param asked the escalation; never null
     * @param plane the human plane the render is bound for; never null
     * @return the history, or the empty string; never null
     */
    static String history(EscalationReport.DecisionNeeded asked, ReportPlane plane) {
        DecisionCapReached cap = asked.capReached();
        if (cap == null) {
            return "";
        }
        if (cap.decided().isEmpty()) {
            return "\nConsult history: no decision of the arbiter is recorded in this stage;"
                    + " a consult that could not decide is counted, not listed.";
        }
        return "\nConsult history, the arbiter's decisions in this stage:"
                + cap.decided().stream().map(d -> entry(d, plane)).collect(Collectors.joining());
    }

    /**
     * The history's short form, for a publication that lists the task's decisions beside it: the
     * count, and where the decisions are read whole. Empty when there is no history.
     *
     * @param asked the escalation; never null
     * @return the short form, or the empty string; never null
     */
    static String historyShort(EscalationReport.DecisionNeeded asked) {
        DecisionCapReached cap = asked.capReached();
        if (cap == null || cap.decided().isEmpty()) {
            return history(asked, ReportPlane.COMMENT);
        }
        return "\nConsult history: " + cap.decided().size() + " decisions of the arbiter in this stage, not"
                + " repeated here; the Decisions list and `gnomish status` carry every decision.";
    }

    /**
     * Which of the four cases parked the request, in the head's words, without the arbiter's analysis,
     * its failure or the consult history: one line per recorded consult, or the no-arbiter or cap
     * sentence — what the status text prints under its escalation line (D17 as amended at task 7.1a).
     *
     * @param asked the escalation, as the task record keeps it; never null
     * @param plane the human plane the status is bound for; never null
     * @return the case, one sentence per line, without a trailing line break; never blank
     */
    public static String caseSentence(EscalationReport.DecisionNeeded asked, ReportPlane plane) {
        return caseOf(asked, consult -> subject(consult, plane) + caseEnd(consult));
    }

    /**
     * How a consult's case line ends: a decided consult's line states what the arbiter did and no
     * more, since a human decides only the case the arbiter did not (D17 as amended at task 7.1b).
     */
    private static String caseEnd(RecordedConsult consult) {
        return consult.outcome() instanceof RecordedConsult.Decided ? "." : HUMAN_DECIDES;
    }

    private static String arbiter(EscalationReport.DecisionNeeded asked, ReportPlane plane) {
        return caseOf(asked, consult -> consult(consult, plane));
    }

    private static String caseOf(EscalationReport.DecisionNeeded asked, Function<RecordedConsult, String> consultLine) {
        DecisionCapReached cap = asked.capReached();
        if (cap != null) {
            return "Decision cap exhausted: the stage's arbiter was consulted " + cap.maxDecisions()
                    + " times, its maxDecisions, and was not consulted again" + HUMAN_DECIDES;
        }
        if (asked.consults().isEmpty()) {
            return "No arbiter was configured for this stage when the question was asked" + HUMAN_DECIDES;
        }
        return asked.consults().stream().map(consultLine).collect(Collectors.joining("\n"));
    }

    private static String consult(RecordedConsult consult, ReportPlane plane) {
        String subject = subject(consult, plane);
        return switch (consult.outcome()) {
            case RecordedConsult.CannotDecide cannot -> subject + ". Its analysis:\n" + plane.block(cannot.reason());
            case RecordedConsult.CannotConsult failed -> subject + ":\n" + plane.block(failed.reason());
            case RecordedConsult.Decided decided ->
                name(consult, plane) + " chose:\n"
                        + plane.block(decided.chosen().wording());
        };
    }

    /** The arbiter that answered, its name a branch-document value leaving through the plane. */
    private static String name(RecordedConsult consult, ReportPlane plane) {
        return "The arbiter " + plane.field(UntrustedText.branchDocument(consult.author()));
    }

    /** What the arbiter did, naming it: the words the head and the status case share. */
    private static String subject(RecordedConsult consult, ReportPlane plane) {
        String arbiter = name(consult, plane);
        return switch (consult.outcome()) {
            case RecordedConsult.CannotDecide ignored -> arbiter + " was consulted and could not decide";
            case RecordedConsult.CannotConsult ignored -> arbiter + " could not be consulted";
            case RecordedConsult.Decided ignored -> arbiter + " chose an option";
        };
    }

    private static String entry(Decision decision, ReportPlane plane) {
        String author =
                decision.author() == null ? "" : " by " + plane.field(UntrustedText.branchDocument(decision.author()));
        String at = decision.time() == null ? "" : " at " + decision.time();
        return "\n  -" + author + at + ": " + plane.field(UntrustedText.branchDocument(decision.body()));
    }
}
