package com.github.oinsio.gnomish.app.serve

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.condition.ConditionFixtures
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import java.time.Duration

/**
 * NFR-O1 of add-subscription-limit-gate, design D10, D11 (requirement "A hold is reported once per
 * instance"): a hold writes one WARN naming every condition that holds and every condition task
 * folded into it, repeats are DEBUG, a changed set of holding conditions is written again, a
 * roll-up is a WARN of its own code, and the end of the hold is one INFO.
 */
class FeedProviderHoldLogSpec extends FeedConditionLinesSpecBase {
    // Scenario: lifecycle/provider-conditions / A held feed writes one line
    def "NFR-O1: a condition in force across ten feed cycles writes one WARN naming it, and the cycles are DEBUG"() {
        given:
        def ref = record(scope: ModelScope.ALL)
        def feed = feed()

        when:
        def states = (1..10).collect { feed.step() }

        then:
        states.every { it == FeedState.IDLE_BLOCKED }
        def warns = lines(Level.WARN)
        warns.size() == 1
        warns[0].startsWith(OperatorEvent.PROVIDER_CONDITION_HOLDS.head() + 'held by a provider condition: ')
        warns[0].contains("account 'team-a': executor 'claude' reported a provider hold (quota) until"
                + ' 2026-12-09 16:00:00 Europe/Moscow (2026-12-09 13:00:00 UTC) on every model'
                + " (condition tasks ${ref.id()})")
        !warns[0].contains('called a human')
        lines(Level.INFO).isEmpty()
        lines(Level.DEBUG) == (2..10).collect {
            "still held by a provider condition (${it} feed reads)".toString()
        }
    }

    // D10: a duplicate two instances recorded is named with the rest, so the human closes it too; a
    // changed set of holding conditions is news and writes the line again.
    def "NFR-O1: the line names every condition task of the condition, and a new duplicate writes it again"() {
        given:
        def first = record(scope: ModelScope.ALL)
        def second = record(scope: ModelScope.ALL)
        def feed = feed()

        when:
        feed.step()
        feed.step()
        def third = record(scope: ModelScope.ALL)
        feed.step()

        then:
        def warns = lines(Level.WARN)
        warns.size() == 2
        warns[0].endsWith("(condition tasks ${first.id()}, ${second.id()}); no round a condition covers starts"
                + ' until it ends, and closing every condition task it names ends it now')
        warns[1].contains("(condition tasks ${first.id()}, ${second.id()}, ${third.id()})")
    }

    // Scenario: lifecycle/provider-conditions / The end of the hold writes one line
    def "NFR-O1: the closed condition writes one INFO that nothing holds the daemon, and nothing more"() {
        given:
        ready(3)
        def ref = record(scope: ModelScope.ALL)
        def feed = feed()
        feed.step()
        feed.step()

        when:
        tracker.closeCondition(ref)
        feed.step()
        feed.step()

        then:
        lines(Level.WARN).size() == 1
        lines(Level.INFO) == [
            'no provider condition holds this daemon any longer (held for PT1M over 2 feed reads)'
        ]
    }

    // A family condition holds the rounds on its models, not the claim (D7): the daemon is still told.
    def "NFR-O1: a family condition in force is named with its models, and one that has called a human says so"() {
        given:
        ready(3)
        def family = record(scope: new ModelScope(['opus']), resetsAt: null)
        tracker.callHumanOnCondition(family)

        when:
        def state = feed().step()

        then:
        state == FeedState.FILLING
        def warns = lines(Level.WARN)
        warns.size() == 1
        warns[0].contains("account 'team-a': executor 'claude' reported a provider hold (quota) with no reset time"
                + " on the models [opus], and has called a human: it holds until its condition tasks are closed"
                + " (condition tasks ${family.id()})")
    }

    // Scenario: lifecycle/provider-conditions / A hold that lasts is rolled up
    def "NFR-O1: a hold that lasts past the roll-up period is rolled up once at WARN with its count"() {
        given:
        record(scope: ModelScope.ALL, resetsAt: ConditionFixtures.NOW.plus(Duration.ofHours(5)))
        def feed = feed()

        when:
        (1..12).each { feed.step() }

        then:
        def warns = lines(Level.WARN)
        warns.size() == 2
        warns[0].startsWith(OperatorEvent.PROVIDER_CONDITION_HOLDS.head())
        warns[1].startsWith(OperatorEvent.PROVIDER_CONDITION_HOLDS_ROLLUP.head()
                + 'still held by a provider condition, 11 feed reads over PT5M: ')
        lines(Level.INFO).isEmpty()
    }
}
