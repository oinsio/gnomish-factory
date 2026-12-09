package com.github.oinsio.gnomish.app.take

import static com.github.oinsio.gnomish.app.ReadyTaskFixtures.fresh
import static com.github.oinsio.gnomish.app.ReadyTaskFixtures.returned

import com.github.oinsio.gnomish.app.FeedProviderConditions
import com.github.oinsio.gnomish.app.condition.ProviderConditionView
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask
import com.github.oinsio.gnomish.app.serve.ZoneDrawRandom
import java.time.Duration
import java.time.Instant
import java.time.InstantSource
import spock.lang.Specification

/**
 * The head-zone pick of {@link FeedPolicy#selectClaimCandidates} (FR9, D4 of add-factory-serve),
 * drawn inside the group that leads (FR19, D21 of add-subscription-limit-gate): among the first
 * K = 5 returned candidates while any is eligible, among the first K fresh ones otherwise. Every
 * feature runs once per draw of the zone through {@link ZoneDrawRandom} — never one fixed answer,
 * never repeated trials of a real {@link Random} — and asserts the width the pick asked for.
 *
 * <p>Implements FR19, M3, M4 of add-subscription-limit-gate; FR9 of add-factory-serve.
 */
class FeedPolicyHeadZoneSpec extends Specification {

    private static final Instant NOW = Instant.parse('2026-07-31T10:00:00Z')
    private static final int WIP_LIMIT = 10
    private static final ProviderConditionView NO_CONDITIONS = FeedProviderConditions.none(InstantSource.fixed(NOW)).read()

    private static List<String> select(List<ReadyTask> tasks, Random random, int openFronts = 0) {
        def selection = new FeedSelection(Duration.ofMinutes(2), Duration.ofHours(1), WIP_LIMIT, random)
        FeedPolicy.selectClaimCandidates(tasks, selection, NO_CONDITIONS, NOW, openFronts)*.ref()*.id()
    }

    // Scenario: serve/factory-serve / A returned task leads whatever the draw
    def "FR19: one returned task among five fresh leads for draw #draw with #openFronts open fronts"() {
        given: 'the returned task sits behind two fresh ones in queue order'
        def random = new ZoneDrawRandom(draw)
        def tasks = [
            fresh('F1'),
            fresh('F2'),
            returned('R1'),
            fresh('F3'),
            fresh('F4'),
            fresh('F5')
        ]

        when:
        def candidates = select(tasks, random, openFronts)

        then: 'the pick was drawn over the returned group alone, and the fresh tasks the WIP gate admits follow in order'
        random.bounds == [1]
        candidates == ['R1'] + admittedFresh

        where:
        [draw, openFronts] << [
            (0..<FeedPolicy.HEAD_ZONE_K),
            [0, WIP_LIMIT]
        ].combinations()
        admittedFresh = openFronts <WIP_LIMIT ? ['F1', 'F2', 'F3', 'F4', 'F5'] : []
    }

    // Scenario: serve/factory-serve / Several returned tasks are drawn among themselves
    def "FR19: three returned tasks are drawn among themselves for draw #draw, every fresh task after them"() {
        given:
        def random = new ZoneDrawRandom(draw)
        def tasks = [
            fresh('F1'),
            returned('R1'),
            fresh('F2'),
            returned('R2'),
            fresh('F3'),
            fresh('F4'),
            returned('R3'),
            fresh('F5')
        ]
        def returnedIds = ['R1', 'R2', 'R3']

        when:
        def candidates = select(tasks, random)

        then: 'the drawn returned task leads, the other two follow in order, then the fresh ones'
        random.bounds == [3]
        candidates == [returnedIds[draw % 3]] + (returnedIds - returnedIds[draw % 3]) + ['F1', 'F2', 'F3', 'F4', 'F5']

        where:
        draw << (0..<FeedPolicy.HEAD_ZONE_K)
    }

    // Scenario: serve/factory-serve / Fresh tasks are drawn when nothing is returned
    def "FR9: with nothing returned the pick draws fresh task #draw among the first K and keeps the rest in order"() {
        given: 'seven fresh tasks, more than K = 5'
        def random = new ZoneDrawRandom(draw)
        def ids = (1..7).collect { "F$it".toString() }

        when:
        def candidates = select(ids.collect { fresh(it) }, random)

        then: 'the zone is K wide, the drawn task leads, and the others keep their queue order'
        random.bounds == [FeedPolicy.HEAD_ZONE_K]
        candidates == [ids[draw]] + (ids - ids[draw])

        where:
        draw << (0..<FeedPolicy.HEAD_ZONE_K)
    }

    // FR9, D4: a group narrower than K is the whole zone
    def "FR9: a fresh group of three is drawn over its three entries, draw #draw"() {
        given:
        def random = new ZoneDrawRandom(draw)
        def ids = ['F1', 'F2', 'F3']

        when:
        def candidates = select(ids.collect { fresh(it) }, random)

        then:
        random.bounds == [3]
        candidates == [ids[draw]] + (ids - ids[draw])

        where:
        draw << (0..<3)
    }

    // FR6, FR19: the WIP gate leaves no fresh group to draw from; nothing eligible draws nothing
    def "the pick draws nothing when the WIP gate drops every fresh task and nothing is returned"() {
        given:
        def random = new ZoneDrawRandom(0)

        expect:
        select([fresh('F1'), fresh('F2')], random, WIP_LIMIT) == []
        random.bounds == []
    }

    // Edge case: all tasks returned - all eligible regardless of the WIP state, drawn among themselves
    def "all tasks returned are all eligible at the WIP limit, draw #draw"() {
        given:
        def random = new ZoneDrawRandom(draw)
        def ids = ['R1', 'R2', 'R3']

        when:
        def candidates = select(ids.collect { returned(it) }, random, WIP_LIMIT)

        then:
        random.bounds == [3]
        candidates == [ids[draw]] + (ids - ids[draw])

        where:
        draw << (0..<3)
    }
}
