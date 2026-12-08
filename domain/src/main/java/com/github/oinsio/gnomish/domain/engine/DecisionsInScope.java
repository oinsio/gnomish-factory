package com.github.oinsio.gnomish.domain.engine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The decisions a prompt of one stage is briefed with: the one answer to "which of the task's
 * decisions apply to stage S" (design D8 of add-decision-arbiter, both amendments of 2026-12-07).
 * Every prompt that renders decisions — the stage round's, a judge check's, a consult's — takes this
 * value, and the briefing's renderer accepts nothing else, so no prompt can render the raw list.
 *
 * <p>Two rules, each applied to the task's full chronological list:
 *
 * <ul>
 *   <li><b>Supersede.</b> A record whose number (its position in the full list, counted from one) a
 *       later record's {@code supersedes} names is excluded, whatever either record's scope: the
 *       number is read against the whole list, never against a filtered one. The branch document's
 *       one reader already drops a {@code supersedes} naming no earlier record, so every number here
 *       names one.
 *   <li><b>Scope.</b> A {@link DecisionScope#TASK} record is kept in every stage; a {@link
 *       DecisionScope#STAGE} record only in the stage its {@code stage} field names. Every such
 *       record names one: {@link Decision} refuses a stage scope without a stage, and the branch
 *       document's reader reads that hand-edited pair as task (D8 as amended 2026-12-07), so this
 *       rule has no case for it.
 * </ul>
 *
 * <p>Which records are superseded has one owner, {@link #supersededBy}: this class excludes by it,
 * and the text render of {@code gnomish status} marks a superseded record by it and computes
 * nothing of its own (design D8 as amended 2026-12-07, task 5.4a, of add-decision-arbiter).
 *
 * <p>The kept records stay in their chronological order and are carried verbatim: this class
 * decides which records a prompt carries, never what they say (design D6 of add-stage-engine).
 *
 * <p>A final class, not a record, so its only way in is {@link #of}: a public canonical constructor
 * would let a caller wrap an unfiltered list.
 *
 * <p>Implements FR9 of add-decision-arbiter; FR7 of add-stage-engine.
 */
public final class DecisionsInScope {

    private final List<Decision> records;

    private DecisionsInScope(List<Decision> records) {
        this.records = List.copyOf(records);
    }

    /**
     * The decisions of {@code context} a prompt of {@code stage} is briefed with.
     *
     * @param context the task's context, whose full decision list the numbers count in; never null
     * @param stage the name of the stage whose round, check or consult the prompt is for; never null
     * @return the kept records in chronological order; never null, possibly empty
     */
    public static DecisionsInScope of(TaskContext context, String stage) {
        List<Decision> all = context.decisions();
        Map<Integer, Integer> superseded = supersededBy(all);
        List<Decision> kept = new ArrayList<>();
        for (int index = 0; index < all.size(); index++) {
            Decision decision = all.get(index);
            if (!superseded.containsKey(index + 1) && reaches(decision, stage)) {
                kept.add(decision);
            }
        }
        return new DecisionsInScope(kept);
    }

    /**
     * The superseded records of a task's full decision list: the one answer to "which record
     * overrules which", for the prompts' choice ({@link #of}) and the status text alike (design D8 as
     * amended 2026-12-07 of add-decision-arbiter).
     *
     * @param all the task's full decision list, in order; never null
     * @return each superseded record's number (its position in {@code all}, counted from one) mapped
     *     to the number of the first later record that names it; never null, possibly empty
     */
    public static Map<Integer, Integer> supersededBy(List<Decision> all) {
        Map<Integer, Integer> superseded = new HashMap<>();
        for (int index = 0; index < all.size(); index++) {
            Integer number = all.get(index).supersedes();
            if (number != null) {
                superseded.putIfAbsent(number, index + 1);
            }
        }
        return Map.copyOf(superseded);
    }

    private static boolean reaches(Decision decision, String stage) {
        return switch (decision.scope()) {
            case TASK -> true;
            case STAGE -> stage.equals(decision.stage());
        };
    }

    /**
     * The kept records.
     *
     * @return the records in chronological order; unmodifiable, possibly empty
     */
    public List<Decision> records() {
        return records;
    }
}
