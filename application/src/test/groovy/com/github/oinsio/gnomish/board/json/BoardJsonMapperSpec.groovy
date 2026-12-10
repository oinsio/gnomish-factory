package com.github.oinsio.gnomish.board.json

import com.github.oinsio.gnomish.app.FeedProviderConditions
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimVersion
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.OpenTask
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.BackoffPolicy
import com.github.oinsio.gnomish.board.BoardModel
import com.github.oinsio.gnomish.board.EligibilityInputs
import com.github.oinsio.gnomish.board.EligibilityReason
import com.github.oinsio.gnomish.board.ReadyRow
import com.github.oinsio.gnomish.board.ReadySummary
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * Verifies {@link BoardJsonMapper} against the board JSON contract (v1, spec.md
 * "Dual text and JSON rendering of one model"): version/generatedAt presence,
 * eligible vs. each ineligible reason's JSON shape, Working rows with/without a
 * claim version, and AwaitingHuman park reasons.
 *
 * FR6, NFR-O1: JSON contract v1, self-describing eligibility and claim facts.
 * FR14 of supervise-daemon-loops-and-embed-dashboard: {@code wipLimit} and
 * {@code openFrontCount} are read from the model, never passed beside it (D13).
 */
class BoardJsonMapperSpec extends Specification {

    private static final Instant NOW = Instant.parse('2026-08-05T09:00:00Z')
    private static final Duration BASE = BackoffPolicy.DEFAULT_BASE
    private static final Duration CAP = BackoffPolicy.DEFAULT_CAP
    /** The WIP limit every model here is judged against, unless a feature states its own. */
    private static final int WIP_LIMIT = 3

    def mapper = new BoardJsonMapper()

    private static ReadyTask readyTask(String id, AbortFacts abortFacts, boolean returned, boolean finished) {
        new ReadyTask(new TaskRef(id), abortFacts, returned, finished, UntrustedText.tracker("title for ${id}"))
    }

    private static BoardModel boardOf(List<ReadyTask> ready, List<OpenTask> open, boolean truncated) {
        BoardModel.build(ready, open, truncated, NOW, new EligibilityInputs(BASE, CAP, open.size(), WIP_LIMIT, FeedProviderConditions.emptyView()))
    }

    // Scenario: observability/tracker-board / Truncated window is honest
    // Scenario: observability/tracker-board / JSON is versioned and self-describing
    def "top-level document carries version 1, generatedAt, and truncated"() {
        given:
        def model = boardOf([], [], true)

        when:
        def dto = mapper.toDto(model)

        then:
        dto.version() == 1
        dto.generatedAt() == NOW.toString()
        dto.truncated()
    }

    def "an eligible Ready row renders eligible true with no reason or deadline"() {
        given:
        def ready = [
            readyTask('github:o/r#1', AbortFacts.none(), false, false)
        ]
        def model = boardOf(ready, [], false)

        when:
        def row = mapper.toDto(model).ready().rows()[0]

        then:
        row.id() == 'github:o/r#1'
        row.title() == 'title for github:o/r#1'
        !row.returned()
        row.eligibility() == new EligibilityDto(true, null, null, null)
    }

    // Scenario: observability/tracker-board / JSON is versioned and self-describing
    // Scenario: observability/tracker-board / JSON needs no factory configuration to interpret
    def "an in-backoff Ready row renders the materialized deadline"() {
        given:
        def facts = new AbortFacts(1, NOW - Duration.ofMinutes(1))
        def deadline = facts.lastAbortAt() + BackoffPolicy.delay(1, BASE, CAP)
        def ready = [
            readyTask('github:o/r#2', facts, false, false)
        ]
        def model = boardOf(ready, [], false)

        when:
        def eligibility = mapper.toDto(model).ready().rows()[0].eligibility()

        then:
        eligibility == new EligibilityDto(false, 'inBackoff', deadline.toString(), null)
    }

    def "a finished Ready row renders reason finished with no deadline"() {
        given:
        def ready = [
            readyTask('github:o/r#3', AbortFacts.none(), false, true)
        ]
        def model = boardOf(ready, [], false)

        when:
        def eligibility = mapper.toDto(model).ready().rows()[0].eligibility()

        then:
        eligibility == new EligibilityDto(false, 'finished', null, null)
    }

    // Scenario: observability/tracker-board / JSON needs no factory configuration to interpret
    def "a WIP-held Ready row renders reason wipHeld, and openFrontCount/wipLimit are materialized"() {
        given:
        def ready = [
            readyTask('github:o/r#4', AbortFacts.none(), false, false)
        ]
        def open = [
            new OpenTask(new TaskRef('github:o/r#10'), new TrackerTaskState.Working('holder-a'), null, UntrustedText.tracker('working title'))
        ]
        def model = BoardModel.build(ready, open, false, NOW, new EligibilityInputs(BASE, CAP, 1, 1, FeedProviderConditions.emptyView()))

        when:
        def dto = mapper.toDto(model)

        then: 'both numbers are the model\'s: the limit eligibility used and the open front it observed'
        dto.ready().rows()[0].eligibility() == new EligibilityDto(false, 'wipHeld', null, null)
        dto.ready().openFrontCount() == model.openFrontCount()
        dto.ready().openFrontCount() == 1
        dto.ready().wipLimit() == model.wipLimit()
        dto.ready().wipLimit() == 1
    }

    def "ready summary counts are carried through from ReadySummary"() {
        given:
        def ready = [
            readyTask('github:o/r#5', AbortFacts.none(), false, false)
        ]
        def model = boardOf(ready, [], false)

        when:
        def readyDto = mapper.toDto(model).ready()

        then:
        readyDto.queuedCount() == 1
        readyDto.eligibleNowCount() == 1
        readyDto.inBackoffCount() == 0
        readyDto.finishedCount() == 0
        readyDto.wipHeldCount() == 0
    }

    def "a Working row with a live claim marker renders claimUpdatedAt as an ISO instant"() {
        given:
        def updatedAt = NOW - Duration.ofMinutes(3)
        def open = [
            new OpenTask(new TaskRef('github:o/r#20'), new TrackerTaskState.Working('holder-b'),
            new ClaimVersion('marker-1', updatedAt, new ClaimEpoch(1)), UntrustedText.tracker('working title'))
        ]
        def model = boardOf([], open, false)

        when:
        def row = mapper.toDto(model).working()[0]

        then:
        row.id() == 'github:o/r#20'
        row.holder() == 'holder-b'
        row.claimUpdatedAt() == updatedAt.toString()
    }

    // Scenario: observability/tracker-board / JSON needs no factory configuration to interpret
    def "a Working row with an absent claim marker renders claimUpdatedAt as explicit JSON null"() {
        given:
        def open = [
            new OpenTask(new TaskRef('github:o/r#21'), new TrackerTaskState.Working('holder-c'), null, UntrustedText.tracker('working title'))
        ]
        def model = boardOf([], open, false)

        when:
        def json = mapper.serialize(model)
        def row = mapper.toDto(model).working()[0]

        then:
        row.claimUpdatedAt() == null
        json.contains('"claimUpdatedAt" : null')
    }

    def "AwaitingHuman rows render lowercase park-reason labels"() {
        given:
        def open = [
            new OpenTask(new TaskRef('github:o/r#30'), new TrackerTaskState.AwaitingHuman(ParkReason.ESCALATION), null, UntrustedText.tracker('escalated title')),
            new OpenTask(new TaskRef('github:o/r#31'), new TrackerTaskState.AwaitingHuman(ParkReason.INFRA), null, UntrustedText.tracker('infra title')),
            new OpenTask(new TaskRef('github:o/r#32'), new TrackerTaskState.AwaitingHuman(ParkReason.CHECKPOINT), null, UntrustedText.tracker('checkpoint title'))
        ]
        def model = boardOf([], open, false)

        when:
        def rows = mapper.toDto(model).awaitingHuman()

        then:
        rows*.parkReason() == [
            'escalation',
            'infra',
            'checkpoint'
        ]
    }

    def "serialize produces pretty-printed JSON containing the version field"() {
        given:
        def model = boardOf([], [], false)

        when:
        def json = mapper.serialize(model)

        then:
        json.contains('"version" : 1')
        json.contains('"generatedAt" : "' + NOW + '"')
    }

    // FR9 of add-subscription-limit-gate: a held row materializes its reason, the condition that
    // holds it and that condition's reset instant (none when it holds until a human closes it)
    def "a held Ready row renders reason held with its condition and reset instant (#resetsAt)"() {
        given:
        def row = new ReadyRow(new TaskRef('github:o/r#1'), UntrustedText.tracker('t'), true, new EligibilityReason.Held(
                        new ConditionIdentity(new ConditionKey('claude', 'team-a'), new ModelScope(['opus'])), resetsAt))
        def model = new BoardModel([row], [], [], ReadySummary.tally([row]), WIP_LIMIT, false, NOW)

        when:
        def dto = new BoardJsonMapper().toDto(model)

        then:
        dto.ready().rows()[0].eligibility() ==
                new EligibilityDto(false, 'held', deadline, new HeldConditionDto('claude', 'team-a', ['opus']))
        dto.ready().heldCount() == 1

        where:
        resetsAt || deadline
        Instant.parse('2026-08-05T10:00:00Z') || '2026-08-05T10:00:00Z'
        null || null
    }
}
