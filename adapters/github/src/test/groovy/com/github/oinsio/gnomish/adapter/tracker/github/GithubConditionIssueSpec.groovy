package com.github.oinsio.gnomish.adapter.tracker.github

import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.domain.engine.ModelScope
import java.time.Instant
import spock.lang.Specification

/**
 * A condition task on GitHub is an issue wearing the condition label (task 7.3, FR5, FR16, UX1, UX2
 * of add-subscription-limit-gate), observed on the issues themselves: the real {@link GithubTracker}
 * against the dynamic fixture of {@link GithubContractTracker}, whose registry is what a human sees
 * in GitHub.
 */
class GithubConditionIssueSpec extends Specification {

    private static final ConditionKey KEY = new ConditionKey('claude', 'default')
    private static final ConditionText TEXT = new ConditionText(
    'Provider hold: claude / default — quota until 2026-12-09 15:00 UTC', 'Close this issue to end the hold.')

    private GithubContractTracker github = new GithubContractTracker()

    def cleanup() {
        github.stop()
    }

    private static ConditionRecord record(Instant resetsAt, int strikes) {
        new ConditionRecord(KEY, 'quota', new ModelScope(['opus']), resetsAt, strikes,
        'instance-a', Instant.parse('2026-12-09T10:00:00Z'))
    }

    private FixtureIssue onlyIssue() {
        def all = github.allIssues()
        assert all.size() == 1
        all.first()
    }

    // Scenario: tracker/github-tracker / Recording creates one labelled issue
    def "FR5: recording against a repository with no condition issue creates one open labelled issue opening with the record"() {
        given:
        def written = record(Instant.parse('2026-12-09T15:00:00Z'), 0)

        when:
        def ref = github.adapter.recordCondition(null, written, TEXT)

        then: 'one open issue, under the condition label, titled by the caller, its body the record and then the text'
        def issue = onlyIssue()
        !issue.isClosed()
        issue.labels() == [
            GithubContractTracker.CONDITION_LABEL
        ]
        issue.title() == TEXT.title()
        issue.body() == GithubConditionRecord.render(written, TEXT.text())
        issue.body().startsWith('<!-- gnomish-condition {"executor":"claude","account":"default","reason":"quota"')

        and: 'its reference is the issue canonical id, and the listing reads the record back'
        ref.id() == GithubTaskId.build(github.wireMock.baseUrl(), 'acme', 'widgets', issue.number()).canonicalId()
        github.adapter.listConditions()*.reading() == [
            new ConditionReading.Written(written)
        ]
    }

    // Scenario: tracker/github-tracker / Updating rewrites the same issue
    def "FR5: recording an open condition again rewrites the same issue's record and title, creating none"() {
        given:
        def ref = github.adapter.recordCondition(null, record(Instant.parse('2026-12-09T15:00:00Z'), 0), TEXT)
        def later = record(Instant.parse('2026-12-09T20:00:00Z'), 1)
        def laterText = new ConditionText('Provider hold: claude / default — quota until 2026-12-09 20:00 UTC', 'Close it.')

        when:
        def updated = github.adapter.recordCondition(ref, later, laterText)

        then:
        updated == ref
        def issue = onlyIssue()
        issue.title() == laterText.title()
        issue.body() == GithubConditionRecord.render(later, 'Close it.')
        !issue.isClosed()
    }

    // Scenario: tracker/github-tracker / A record aimed at a closed issue opens a new issue
    // FR5, FR16, NFR-R2, D16: a human closed the issue after the caller listed it; the record lands
    //     in one new open issue under the condition label, and the closed one is not reopened
    def "FR5: recording over a closed condition issue opens one new labelled issue and leaves the closed one closed"() {
        given:
        def closed = github.adapter.recordCondition(null, record(null, 0), TEXT)
        github.conditionIssue(closed).close()
        def later = record(Instant.parse('2026-12-09T20:00:00Z'), 1)

        when:
        def written = github.adapter.recordCondition(closed, later, TEXT)

        then:
        written != closed
        github.conditionIssue(closed).isClosed()
        def open = github.allIssues().findAll { !it.isClosed() }
        open*.number() == [
            GithubTaskId.parse(written.id()).issueNumber()
        ]
        open.first().labels() == [
            GithubContractTracker.CONDITION_LABEL
        ]
        open.first().body() == GithubConditionRecord.render(later, TEXT.text())
        github.adapter.listConditions().collect {
            [it.ref(), it.reading()]
        } == [
            [
                written,
                new ConditionReading.Written(later)
            ]
        ]
    }

    // Scenario: tracker/github-tracker / A human closing the issue closes the condition
    def "UX2: a condition issue a human closed is not listed"() {
        given:
        def closed = github.adapter.recordCondition(null, record(null, 0), TEXT)
        def open = github.adapter.recordCondition(null, record(null, 0), TEXT)

        when: 'a human closes it in GitHub'
        github.conditionIssue(closed).close()

        then:
        github.adapter.listConditions()*.ref() == [open]
    }

    // Scenario: tracker/github-tracker / A called human is the needs-human label
    def "FR16: a called human is the needs-human label on the condition issue"() {
        given:
        def ref = github.adapter.recordCondition(null, record(null, 3), TEXT)

        when:
        github.adapter.callHumanOnCondition(ref)

        then:
        github.conditionIssue(ref).labels() == [
            GithubContractTracker.CONDITION_LABEL,
            FixtureSeeder.NEEDS_HUMAN_LABEL
        ]
        github.adapter.listConditions()*.calledHuman() == [true]
    }

    // NFR-S1: a body a human edited into anything else is listed under its reference as unreadable,
    //     and the other condition issues are still read
    def "NFR-S1: a condition issue whose body a human rewrote is listed as unreadable beside a readable one"() {
        given:
        def garbled = github.adapter.recordCondition(null, record(null, 0), TEXT)
        def intact = github.adapter.recordCondition(null, record(null, 1), TEXT)
        github.conditionIssue(garbled).body('I fixed the quota, please resume.')

        expect:
        github.adapter.listConditions().collectEntries {
            [(it.ref()): it.reading()]
        } == [
            (garbled): new ConditionReading.Unreadable(),
            (intact): new ConditionReading.Written(record(null, 1))]
    }

    // FR10: a factory close closes the issue; closing it again is answered closed and changes nothing
    def "FR10: closing a condition closes its issue, and closing it twice is a no-op"() {
        given:
        def ref = github.adapter.recordCondition(null, record(null, 0), TEXT)

        when:
        github.adapter.closeCondition(ref)
        github.adapter.closeCondition(ref)

        then:
        onlyIssue().isClosed()
        github.adapter.listConditions() == []
    }
}
