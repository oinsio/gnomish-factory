package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.Decision;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The one composition owner of a tracker publication that grows with the task (design D16 of
 * add-decision-arbiter): the finish and checkpoint report ({@link TrackerReport}) and the escalation
 * park and re-park comment. The publication is a list of named parts in display order; a part either
 * never shortens here (the task's head lines, the question and its options, the return path, a
 * trailer) or offers a short form at the steps of one drop order ({@link Shortening}). The whole is
 * fitted to the comment budget by walking the drop order: at each step every part that shortens
 * there takes what the other parts leave of the budget, and the walk stops at the first step after
 * which the whole fits. Room the last step freed beyond its need goes back to the parts the earlier
 * steps shortened, so a part loses only what the parts after it in the drop order could not give.
 *
 * <p>A part that never shortens is only ever cut by the tracker port's backstop, the second owner of
 * the budget (the comment budget backstop at the composition root): should the fixed parts alone be
 * over it, the publication still leaves within it, cut there head and tail.
 *
 * <p>Nothing is joined to a fitted publication afterwards: the delivery note of an escalation or
 * checkpoint park, known once its fence has run, is a part of its own after the return path, which
 * never shortens ({@link #fitted(List, String)}; design D16 as amended 2026-12-07) — so the whole is
 * fitted to the budget itself, with no characters held back for a line most publications never
 * carry.
 *
 * <p>Implements FR8, NFR-R3, D16 of add-decision-arbiter.
 */
public final class TrackerCommentFit {

    /** The drop order: a step listed earlier shortens its parts before a later one is reached. */
    public enum Shortening {
        /** A finish report's role and model tables leave its usage for a line naming where it is read. */
        USAGE_BREAKDOWN,
        /** Then its stage table leaves too; the totals never do (FR12, D8 of fix-untruthful-operator-reports). */
        USAGE_STAGES,
        /** The round list collapses from its oldest round ({@code RoundListing#fitted}). */
        ROUNDS,
        /** The report's repeat of the newest decision keeps its head line only; the list still has it. */
        LAST_DECISION,
        /**
         * The escalation's consult history of a spent decision cap — the arbiter's decisions in the
         * stage, which the decision list of the same comment carries too — collapses to one line
         * naming their count and where they are read, before any record leaves the list.
         */
        CONSULT_HISTORY,
        /**
         * The decision list keeps its newest records under one line naming how many are not listed,
         * and only then is the newest one's long text cut head and tail ({@code DecisionListFit}).
         */
        DECISION_LIST
    }

    /** One part's text at one step: the longest form within {@code budget}, else its shortest. */
    @FunctionalInterface
    public interface ShortForm {
        /**
         * The part's text, never null, at {@code step} within {@code budget}: the characters the other
         * parts leave this one, which may be zero or negative.
         */
        String within(Shortening step, int budget);
    }

    /**
     * One named part of a publication.
     *
     * @param steps the steps at which the part shortens; empty for a part the fit never shortens
     * @param form the part's forms
     */
    public record Part(Set<Shortening> steps, ShortForm form) {

        /** A part the fit never shortens. */
        public static Part fixed(String text) {
            return new Part(Set.of(), (step, budget) -> text);
        }

        /** A part that shortens at {@code steps}. */
        public static Part shortening(Set<Shortening> steps, ShortForm form) {
            return new Part(Set.copyOf(steps), form);
        }

        /** A part that is {@code full} while the budget holds it, else {@code shortForm}, at {@code step}. */
        public static Part collapsing(Shortening step, String full, String shortForm) {
            return collapsing(List.of(step), List.of(full, shortForm));
        }

        /** At the n-th of {@code steps}: the first of {@code forms} 0 to n+1 the budget holds, else form n+1. */
        public static Part collapsing(List<Shortening> steps, List<String> forms) {
            return new Part(Set.copyOf(steps), (at, budget) -> {
                List<String> allowed = forms.subList(0, steps.indexOf(at) + 2);
                return allowed.stream()
                        .filter(form -> form.length() <= budget)
                        .findFirst()
                        .orElse(allowed.getLast());
            });
        }

        String full() {
            return form.within(Shortening.ROUNDS, Integer.MAX_VALUE);
        }
    }

    private TrackerCommentFit() {}

    /** The publication of {@code parts}, never null, in their display order, fitted to the comment budget. */
    public static String fitted(List<Part> parts) {
        return fittedTo(parts, TrackerCommentLimit.BUDGET_CHARS);
    }

    /**
     * The publication of {@code parts} with a park's delivery note as its last part, a line of its
     * own that never shortens, fitted to the comment budget. An empty note adds no part, and no blank
     * line.
     *
     * @param parts the named parts in display order, the return path last; never null
     * @param note the park's delivery note, or an empty string; never null
     * @return the publication; never null
     */
    public static String fitted(List<Part> parts, String note) {
        if (note.isEmpty()) {
            return fitted(parts);
        }
        List<Part> withNote = new ArrayList<>(parts);
        withNote.add(Part.fixed("\n" + note));
        return fitted(withNote);
    }

    /** {@link #fitted} at {@code budget}, for the specs of the drop order. */
    static String fittedTo(List<Part> parts, int budget) {
        List<String> forms = new ArrayList<>(parts.stream().map(Part::full).toList());
        int reached = 0;
        while (reached < STEPS.size() && length(forms) > budget) {
            shorten(parts, forms, STEPS.get(reached), budget);
            reached++;
        }
        // A later step may free more room than it needed: what is left goes back to the parts an
        // earlier step shortened, the latest step first, each part only ever growing within it.
        for (int step = reached - 2; step >= 0; step--) {
            regrow(parts, forms, STEPS.get(step), budget);
        }
        return String.join("", forms);
    }

    private static final List<Shortening> STEPS = List.of(Shortening.values());

    /** Every part of {@code step} takes what the other parts leave of {@code budget}. */
    private static void shorten(List<Part> parts, List<String> forms, Shortening step, int budget) {
        for (int index = 0; index < parts.size(); index++) {
            Part part = parts.get(index);
            if (part.steps().contains(step)) {
                int others = length(forms) - forms.get(index).length();
                forms.set(index, part.form().within(step, budget - others));
            }
        }
    }

    /**
     * Every part of {@code step} is asked again with the room the others leave, and takes the form it
     * gives when that form fits the room: the longest form within it, so a part only grows here.
     */
    private static void regrow(List<Part> parts, List<String> forms, Shortening step, int budget) {
        for (int index = 0; index < parts.size(); index++) {
            Part part = parts.get(index);
            if (part.steps().contains(step)) {
                int room = budget - (length(forms) - forms.get(index).length());
                String form = part.form().within(step, room);
                if (form.length() <= room) {
                    forms.set(index, form);
                }
            }
        }
    }

    private static int length(List<String> forms) {
        return forms.stream().mapToInt(String::length).sum();
    }

    /**
     * The decision list as a part (FR8): the {@code Decisions:} block of {@link DecisionLines},
     * shortened at {@link Shortening#DECISION_LIST} by {@code DecisionListFit}. A task with no
     * decision has no part text at all, {@code after} included.
     *
     * @param decisions the task's full decision list, in order; never null
     * @param plane the plane the publication is bound for; never null
     * @param after the separator that follows the block in the publication; never null
     * @return the part; never null
     */
    public static Part decisionList(List<Decision> decisions, ReportPlane plane, String after) {
        return Part.shortening(Set.of(Shortening.DECISION_LIST), (step, budget) -> {
            String block = DecisionListFit.within(decisions, plane, budget - after.length());
            return block.isEmpty() ? "" : block + after;
        });
    }
}
