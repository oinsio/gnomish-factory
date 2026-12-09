package com.github.oinsio.gnomish.app.condition

import com.github.oinsio.gnomish.app.port.run.ProviderHold
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import java.time.Instant
import java.time.ZoneId
import spock.lang.Specification

/**
 * The render spec of the texts a human reads about a provider hold (UX1–UX4, NFR-O2 of
 * add-subscription-limit-gate), each rendered by {@link ProviderHoldTexts} alone: the condition
 * task's title and text, the note on a stopped task, and the hold's part of {@code take}'s line.
 * The operator's zone is fixed and not UTC, so every reset time shows both readings.
 */
class ProviderHoldTextsSpec extends Specification {

    private static final Instant RESET = Instant.parse('2027-01-15T08:00:00Z')
    private static final String RESET_READ = '2027-01-15 11:00:00 Europe/Moscow (2027-01-15 08:00:00 UTC)'
    private static final ConditionKey KEY = new ConditionKey('claude', 'team-a')

    private final ProviderHoldTexts texts = new ProviderHoldTexts(new ProviderHoldLine(ZoneId.of('Europe/Moscow')))

    private static ProviderHold hold(Instant resetsAt, ModelScope scope = ModelScope.ALL,
            InfrastructureReason reason = InfrastructureReason.QUOTA) {
        new ProviderHold('claude', reason, resetsAt, scope)
    }

    // UX1: the title names the executor, the account, the limit (reason and models) and the reset time
    def "UX1: the condition task's title names the executor, the account, the limit and #when"() {
        expect:
        texts.condition(KEY, hold(resetsAt, scope), 0).title() == title

        where:
        when | resetsAt | scope || title
        'the reset time in both zones' | RESET | new ModelScope(['opus']) ||
        "Provider hold: executor 'claude', account 'team-a', quota on the models [opus], until " + RESET_READ
        'that a human ends a hold with no time' | null | ModelScope.ALL ||
                "Provider hold: executor 'claude', account 'team-a', quota on every model, until a human closes it"
    }

    // UX1, UX2, FR12, D10, D20: the text states the hold, when it ends by itself, that closing every
    // open condition task of the account and models — duplicates included — is the whole action, and
    // the setting that names the account
    def "UX1, UX2: the condition task's text says how the hold ends and which setting names the account"() {
        expect:
        texts.condition(KEY, hold(RESET), 1).text() ==
                "The factory recorded a provider hold: account 'team-a': executor 'claude' reported a provider hold" +
                " (quota) until $RESET_READ on every model.\n\n" +
                'Until its time, no factory of this account starts a round it covers; after its time, the first' +
                ' round it covers decides: a completed round closes it, and the same hold met again replaces its' +
                ' time and adds a strike.\n\n' +
                'Strikes: 1 (holds met again after the reset time, with no success between; at 3 the condition' +
                ' calls a human and holds until it is closed).\n\n' +
                "To end the hold now, close every open condition task of executor 'claude', account 'team-a' on" +
                ' every model: two factories may each have recorded one, and the hold lasts while any of them is' +
                ' open. Closing them is the whole action: every factory of the account resumes on its next' +
                ' read.\n\n' +
                "The account is the operator's setting factory.provider-accounts.claude ('default' when unset);" +
                ' a factory on another account is not held. This is a condition task, not a task: no factory' +
                ' claims it.'
    }

    def "UX1: a hold with no reset time says a human ends it"() {
        when:
        def text = texts.condition(KEY, hold(null, ModelScope.ALL, InfrastructureReason.CREDIT), 0).text()

        then:
        text.startsWith("The factory recorded a provider hold: account 'team-a': executor 'claude' reported a" +
                ' provider hold (credit) with no reset time on every model.\n\n' +
                'It names no reset time, so it holds until a human closes it.\n\nStrikes: 0')
    }

    // NFR-O2, UX3: a note, not a park — what holds the task, until when, how it ends, no decision asked
    // Scenario: lifecycle/provider-conditions / A stopped task carries a note
    def "NFR-O2, UX3: the note names the executor, the account, the limit and #when"() {
        expect:
        texts.note(KEY, hold(resetsAt, new ModelScope(['opus']))) == note

        where:
        when | resetsAt || note
        'the reset time' | RESET ||
                "Held by a provider condition: account 'team-a': executor 'claude' reported a provider hold (quota)" +
                " until $RESET_READ on the models [opus]. The task is back in Ready and needs no decision; it is taken" +
                " again after the hold's time, or earlier when a human closes every open condition task of executor" +
                " 'claude', account 'team-a' on the models [opus]."
        'no time' | null ||
                "Held by a provider condition: account 'team-a': executor 'claude' reported a provider hold (quota)" +
                ' with no reset time on the models [opus]. The task is back in Ready and needs no decision; it is' +
                " taken again when a human closes every open condition task of executor 'claude', account 'team-a'" +
                ' on the models [opus].'
    }

    // FR14, UX4: take's line names the account and the reset time in the operator's zone and in UTC
    def "FR14, UX4: the take line of a hold the executor reported names the account and the reset time"() {
        expect:
        texts.takeLine(KEY, new ProviderHoldRefusal('claude', InfrastructureReason.QUOTA, RESET, new ModelScope(['opus']))) ==
        "account 'team-a': executor 'claude' reported a provider hold (quota) until $RESET_READ" +
        ' on the models [opus]; the round is not recorded and no stage attempt is burned'
    }

    // FR14, FR10, UX4: a hold with no time names its reason and says a human ends it
    // Scenario: tracker/tracker-take / A hold without a time says so
    def "FR14, UX4: the take line of a hold with no time says a human closes its condition task"() {
        expect:
        texts.takeLine(KEY, new ProviderHoldRefusal('claude', InfrastructureReason.CREDIT, null, ModelScope.ALL)) ==
                "account 'team-a': executor 'claude' reported a provider hold (credit) with no reset time on every" +
                ' model; the round is not recorded and no stage attempt is burned; the hold ends when a human' +
                " closes its condition task (every open condition task of executor 'claude', account 'team-a' on" +
                ' every model)'
    }

    // D7, D18, UX4: a round a recorded condition refused names that condition task
    def "UX4: the take line of a round a condition refused names the condition task"() {
        expect:
        texts.takeLine(KEY, ProviderHoldRefusal.byCondition(hold(RESET), 'condition-7')) ==
                "the provider condition condition-7 holds the round: account 'team-a': executor 'claude' reported a" +
                " provider hold (quota) until $RESET_READ on every model; the round is not started"
    }
}
