package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.DecisionCapReached;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Maps a decision request's spent cap ({@link DecisionCapReached}) to and from {@code task.json}'s
 * {@link EscalationReportDto.CapReached} for {@link TaskEscalationMapper}: the cap names the decisions
 * it counts by their <em>numbers</em> — positions in the same document's {@code decisions[]}, counted
 * from one, the identity a decision already has (design D8 of add-decision-arbiter) — and never copies
 * the records (design D17 as amended at task 7.1b). The records themselves are mapped once, by the
 * document's own decision list, so a decision's {@code supersedes} link reads the same in the cap as in
 * the list.
 *
 * <p>On the way out a decided record is found in the decision list the same document writes by value
 * equality, as an ordered subsequence: the cap lists the stage's arbiter decisions in the list's own
 * order ({@link DecisionCapReached#of}), so each record is looked for after the previous record's match,
 * and two equal records take two numbers. The list is the tip's, which holds every decision the engine
 * holds: a decision reaches the engine's context only after its commit ({@code DecisionTransition}
 * records the decision before it adds it to the context). A record the list does not hold is therefore
 * unreachable; should one appear, it has no number and is left out, as on the way in, without a log
 * line: failing the write would abort the park to protect one history line, and the document's
 * decision list still carries every record.
 *
 * <p>On the way in a number is resolved against the list the document reader has already mapped; a
 * number that names no record — below one or past the list — is left out, as an unknown scope reads
 * as {@code task}.
 *
 * <p>Implements NFR-O1, UX2, NFR-C1 of add-decision-arbiter.
 */
final class SpentCapMapper {

    private SpentCapMapper() {}

    /**
     * The spent cap as the document carries it, or none for a request whose cap was not spent.
     *
     * @param cap the spent cap, or null
     * @param decisions the decision list the same document writes, in order; never null
     * @return the cap with its decisions as numbers, or null
     */
    static EscalationReportDto.@Nullable CapReached toDto(@Nullable DecisionCapReached cap, List<Decision> decisions) {
        return cap == null
                ? null
                : new EscalationReportDto.CapReached(cap.maxDecisions(), numbers(cap.decided(), decisions));
    }

    /**
     * The spent cap the document names, or none for a document that names none.
     *
     * @param dto the cap as read, or null
     * @param decisions the document's decision list as already read; never null
     * @return the cap with the records its numbers name, or null
     */
    static @Nullable DecisionCapReached fromDto(
            EscalationReportDto.@Nullable CapReached dto, List<Decision> decisions) {
        return dto == null ? null : new DecisionCapReached(dto.maxDecisions(), records(dto.decided(), decisions));
    }

    private static List<Integer> numbers(List<Decision> decided, List<Decision> decisions) {
        List<Integer> numbers = new ArrayList<>();
        int from = 0;
        for (Decision record : decided) {
            int at = indexFrom(decisions, record, from);
            if (at >= 0) {
                numbers.add(at + 1);
                from = at + 1;
            }
        }
        return numbers;
    }

    private static int indexFrom(List<Decision> decisions, Decision record, int from) {
        for (int index = from; index < decisions.size(); index++) {
            if (decisions.get(index).equals(record)) {
                return index;
            }
        }
        return -1;
    }

    private static List<Decision> records(List<Integer> numbers, List<Decision> decisions) {
        return numbers.stream()
                .filter(number -> number >= 1 && number <= decisions.size())
                .map(number -> decisions.get(number - 1))
                .toList();
    }
}
