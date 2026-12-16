package com.github.oinsio.gnomish.status

import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.canonicalRounds
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.smallRounds

import com.github.oinsio.gnomish.domain.engine.UsageFold
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import java.lang.reflect.Modifier
import spock.lang.Specification

/**
 * FR10 of fix-untruthful-operator-reports, FR18 of define-executor-contract (design D8 as amended
 * 2026-12-16, D11 row {@code RecordedUsage}): the one check of a task's recorded rounds against the
 * totals it records. Rounds that fold to the totals answer {@code Agreed}, carrying both; rounds
 * that fold to anything else answer {@code Disagreeing}, carrying the fold and the recorded totals;
 * and no {@code Agreed} can be made but by the check.
 */
class RecordedUsageSpec extends Specification {

    def "FR18: rounds that fold to the recorded totals are agreed, carrying the rounds and the totals"() {
        given:
        def rounds = canonicalRounds()
        def totals = UsageFold.foldAll(rounds)

        when:
        def usage = RecordedUsage.of(rounds, totals)

        then:
        usage instanceof RecordedUsage.Agreed
        (usage as RecordedUsage.Agreed).rounds() == rounds
        (usage as RecordedUsage.Agreed).totals() == totals
    }

    def "FR18: no rounds against empty totals are agreed"() {
        expect:
        (RecordedUsage.of([], UsageSnapshot.EMPTY) as RecordedUsage.Agreed).rounds() == []
    }

    def "FR18: rounds that fold to other totals disagree, carrying the fold and the recorded totals (#name)"() {
        given:
        def rounds = canonicalRounds()

        when:
        def usage = RecordedUsage.of(rounds, recorded)

        then:
        usage == new RecordedUsage.Disagreeing(UsageFold.foldAll(rounds), recorded)

        where:
        name | recorded
        'a round fewer' | UsageFold.foldAll(canonicalRounds().take(2))
        'other rounds entirely' | UsageFold.foldAll(smallRounds())
        'nothing recorded' | UsageSnapshot.EMPTY
    }

    def "FR18: a round list changed after the check does not change the agreed rounds"() {
        given:
        def rounds = new ArrayList(canonicalRounds())
        def usage = RecordedUsage.of(rounds, UsageFold.foldAll(rounds)) as RecordedUsage.Agreed

        when:
        rounds.clear()

        then:
        usage.rounds() == canonicalRounds()
    }

    def "D11: an agreed usage has no constructor but the check's own"() {
        expect:
        RecordedUsage.Agreed.declaredConstructors.every {
            Modifier.isPrivate(it.modifiers)
        }
        Modifier.isFinal(RecordedUsage.Agreed.modifiers)
        RecordedUsage.permittedSubclasses as List == [
            RecordedUsage.Agreed,
            RecordedUsage.Disagreeing
        ]
    }
}
