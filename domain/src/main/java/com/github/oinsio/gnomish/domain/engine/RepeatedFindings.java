package com.github.oinsio.gnomish.domain.engine;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Which blocking findings of a rule's firing its earlier firings carried too, without a gap (design D10
 * of add-signal-transitions): the reading behind the no-progress exit, asked by {@link
 * Advancement#positionOn} only.
 *
 * <p>The series is derived from the transitions since the last human act, each a visit with the
 * findings of the firing that opened it, so nothing is counted or stored, and a human act that resets
 * the counts resets the series. Firings of other rules in between are passed over. A firing with no
 * findings, such as one a decision gave, carries no fingerprint and so ends every series.
 *
 * <p>Implements FR14 of add-signal-transitions.
 */
final class RepeatedFindings {

    private RepeatedFindings() {}

    /**
     * The findings of the firing in hand whose fingerprint is blocking in each of the last {@code
     * firings} firings of {@code rule}, the one in hand included.
     *
     * @param counts the transitions since the last human act; never null
     * @param rule the rule that fires; never null
     * @param inHand the findings of the firing in hand; never null, empty when it carries none
     * @param firings the length of the series, at least one
     * @return the results that carry such a fingerprint, in the order given; empty when there is none, or
     *     when the rule fired fewer times
     */
    static List<VerdictAnswer.Result> of(
            TransitionCounts counts, RuleRef rule, List<VerdictAnswer.Result> inHand, int firings) {
        var earlier = counts.sinceHumanAct().stream()
                .filter(taken -> Objects.requireNonNull(taken.reason()).rule().equals(rule))
                .toList();
        int first = earlier.size() - (firings - 1);
        if (first < 0) {
            return List.of();
        }
        var repeated = blocking(inHand);
        for (StageVisit firing : earlier.subList(first, earlier.size())) {
            repeated.retainAll(blocking(firing.findings()));
        }
        return inHand.stream()
                .filter(result ->
                        result.fingerprint().filter(repeated::contains).isPresent())
                .toList();
    }

    /** The fingerprints one firing carries at level {@code error}, each once; a finding with none takes no part. */
    private static Set<FindingFingerprint> blocking(List<VerdictAnswer.Result> findings) {
        var blocking = new HashSet<FindingFingerprint>();
        for (VerdictAnswer.Result result : findings) {
            if (result.level() == ResultLevel.ERROR) {
                result.fingerprint().ifPresent(blocking::add);
            }
        }
        return blocking;
    }
}
