package com.github.oinsio.gnomish.board

import com.github.oinsio.gnomish.app.FeedProviderConditions
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimVersion
import com.github.oinsio.gnomish.app.port.tracker.OpenTask
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.BackoffPolicy
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * BoardModel: the board's single immutable model, built from exactly one
 * listReady result and one listOpen result, three columns preserving
 * adapter list order (design D5). Implements FR2-FR5, NFR-P1 of
 * add-board-command; FR12, FR14 of supervise-daemon-loops-and-embed-dashboard
 * (the model carries its WIP limit and derives its open-front count, D13).
 */
class BoardModelSpec extends Specification {

    private static final Instant GENERATED_AT = Instant.parse('2026-08-05T09:00:00Z')

    /** A limit no scenario here reaches, so every fresh row stays eligible. */
    private static final int WIP_LIMIT = 10

    private static BoardModel build(List<ReadyTask> ready, List<OpenTask> open, boolean truncated) {
        BoardModel.build(ready, open, truncated, GENERATED_AT,
                new EligibilityInputs(BackoffPolicy.DEFAULT_BASE, BackoffPolicy.DEFAULT_CAP, open.size(), WIP_LIMIT, FeedProviderConditions.emptyView()))
    }

    private static ReadyTask ready(String id, boolean returned = false) {
        new ReadyTask(new TaskRef(id), AbortFacts.none(), returned, false, UntrustedText.tracker("title-$id"))
    }

    private static OpenTask working(String id, String holder, ClaimVersion version = null) {
        new OpenTask(new TaskRef(id), new TrackerTaskState.Working(holder), version, UntrustedText.tracker("title-$id"))
    }

    private static OpenTask awaitingHuman(String id, ParkReason reason) {
        new OpenTask(new TaskRef(id), new TrackerTaskState.AwaitingHuman(reason), null, UntrustedText.tracker("title-$id"))
    }

    // FR2, FR3: a model is built from a listReady result and a listOpen result, with the queued count reflecting the ready window
    def "builds a model from ready and open results with a queued count matching the ready window"() {
        given: 'two ready tasks and no open tasks'
        def readyTasks = [
            ready('github:o/r#1'),
            ready('github:o/r#2')
        ]

        when: 'the model is built'
        def model = build(readyTasks, [], false)

        then: 'the Ready column carries both rows and the summary counts the fetched window'
        model.readyRows().size() == 2
        model.summary() == new ReadySummary(2, 2, 0, 0, 0, 0)
        model.workingRows().isEmpty()
        model.awaitingHumanRows().isEmpty()
    }

    // FR2: the Ready column preserves listReady's original order
    def "preserves the ready list's order in the Ready column"() {
        given: 'ready tasks in a specific order'
        def readyTasks = [
            ready('github:o/r#3'),
            ready('github:o/r#1'),
            ready('github:o/r#2')
        ]

        when: 'the model is built'
        def model = build(readyTasks, [], false)

        then: 'the row order matches the input order exactly'
        model.readyRows()*.ref()*.id() == [
            'github:o/r#3',
            'github:o/r#1',
            'github:o/r#2'
        ]
    }

    // FR4: the Working column preserves listOpen's original order, routing only Working entries
    // Scenario: observability/tracker-board / The column invents no holder
    def "preserves the open list's order in the Working column and routes only Working entries"() {
        given: 'an open list mixing Working and AwaitingHuman entries in a specific order'
        def openTasks = [
            working('github:o/r#5', 'factory-b'),
            awaitingHuman('github:o/r#4', ParkReason.ESCALATION),
            working('github:o/r#1', 'factory-a')
        ]

        when: 'the model is built'
        def model = build([], openTasks, false)

        then: 'the Working column contains only Working entries, in listOpen order'
        model.workingRows()*.ref()*.id() == [
            'github:o/r#5',
            'github:o/r#1'
        ]
        model.workingRows()*.holder() == ['factory-b', 'factory-a']
    }

    // FR5: the AwaitingHuman column preserves listOpen's original order, routing only AwaitingHuman entries
    def "preserves the open list's order in the AwaitingHuman column and routes only AwaitingHuman entries"() {
        given: 'an open list mixing Working and AwaitingHuman entries in a specific order'
        def openTasks = [
            awaitingHuman('github:o/r#7', ParkReason.CHECKPOINT),
            working('github:o/r#2', 'factory-a'),
            awaitingHuman('github:o/r#3', ParkReason.INFRA)
        ]

        when: 'the model is built'
        def model = build([], openTasks, false)

        then: 'the AwaitingHuman column contains only AwaitingHuman entries, in listOpen order, with reasons'
        model.awaitingHumanRows()*.ref()*.id() == [
            'github:o/r#7',
            'github:o/r#3'
        ]
        model.awaitingHumanRows()*.reason() == [
            ParkReason.CHECKPOINT,
            ParkReason.INFRA
        ]
    }

    // FR4: a Working row carries the holder and the claim version through unchanged, including a null (missing marker) version
    // Scenario: observability/tracker-board / The column invents no holder
    def "carries holder and claim version through on a Working row"() {
        given: 'a Working task with a live claim version'
        def version = new ClaimVersion('marker-1', Instant.parse('2026-08-05T08:30:00Z'), new ClaimEpoch(1))
        def openTasks = [
            working('github:o/r#1', 'factory-a', version)
        ]

        when: 'the model is built'
        def model = build([], openTasks, false)

        then: 'the row carries the holder and claim version'
        model.workingRows()[0].holder() == 'factory-a'
        model.workingRows()[0].claimVersion() == version

        when: 'a Working task carries no live claim marker'
        def modelMissingMarker = build([], [
            working('github:o/r#2', 'factory-b')
        ], false)

        then: 'the row carries a null claim version'
        modelMissingMarker.workingRows()[0].claimVersion() == null
    }

    // FR2: a ready row distinguishes returned from fresh tasks
    def "distinguishes returned from fresh ready tasks"() {
        given: 'one returned and one fresh ready task'
        def readyTasks = [
            ready('github:o/r#1', true),
            ready('github:o/r#2', false)
        ]

        when: 'the model is built'
        def model = build(readyTasks, [], false)

        then: 'the returned distinction is preserved per row'
        model.readyRows()[0].returned()
        !model.readyRows()[1].returned()
    }

    // FR12, FR14 of supervise-daemon-loops-and-embed-dashboard: the model keeps the very WIP limit
    // its rows' eligibility was judged against, and derives the open front from its own columns
    def "carries the WIP limit eligibility was judged by and counts the open front from its columns"() {
        given: 'one fresh ready task and an open front of two working and one awaiting task'
        def openTasks = [
            working('github:o/w#1', 'factory-a'),
            awaitingHuman('github:o/h#1', ParkReason.ESCALATION),
            working('github:o/w#2', 'factory-b')
        ]

        when: 'the model is built against a limit the open front reaches'
        def model = BoardModel.build([ready('github:o/r#1')], openTasks, false, GENERATED_AT,
        new EligibilityInputs(BackoffPolicy.DEFAULT_BASE, BackoffPolicy.DEFAULT_CAP, 3, 3, FeedProviderConditions.emptyView()))

        then: 'the row is WIP-held by exactly the limit the model carries'
        model.readyRows()[0].eligibilityReason() == new EligibilityReason.WipHeld()
        model.wipLimit() == 3

        and: 'the open-front count is the working plus the awaiting rows'
        model.openFrontCount() == 3
    }

    // FR12 of supervise-daemon-loops-and-embed-dashboard: the open front sums both columns, not one
    def "counts working and awaiting rows separately into the open front"() {
        when:
        def model = build([], [
            working('github:o/w#1', 'factory-a'),
            awaitingHuman('github:o/h#1', ParkReason.INFRA),
            awaitingHuman('github:o/h#2', ParkReason.CHECKPOINT)
        ], false)

        then:
        model.openFrontCount() == 3
        model.wipLimit() == WIP_LIMIT
    }

    // FR6, NFR-O1: truncated and generatedAt are passed through unchanged from the caller
    def "passes truncated and generatedAt through unchanged"() {
        when: 'a model is built with an explicit truncated flag and generation instant'
        def model = build([ready('github:o/r#1')], [], true)

        then: 'both fields reflect the caller-supplied values exactly'
        model.truncated()
        model.generatedAt() == GENERATED_AT
    }

    // NFR-P1: the model is built from exactly the two supplied lists, with no other data source
    def "builds an empty model from empty ready and open results"() {
        when: 'the model is built from empty inputs'
        def model = build([], [], false)

        then: 'all three columns are empty and the summary counts zero'
        model.readyRows().isEmpty()
        model.workingRows().isEmpty()
        model.awaitingHumanRows().isEmpty()
        model.summary() == new ReadySummary(0, 0, 0, 0, 0, 0)
    }

    // FR4, FR5: an OpenTask carrying a state listOpen must never return (Ready/Finished/Gone) is
    // rejected defensively rather than silently dropped (the switch's `default -> throw` guard).
    def "rejects a listOpen entry carrying an out-of-contract #state state"() {
        given: 'an open task in a state the listOpen contract forbids'
        def openTasks = [
            new OpenTask(new TaskRef('github:o/r#9'), state, null, UntrustedText.tracker('title'))
        ]

        when: 'the model is built'
        build([], openTasks, false)

        then: 'the build fails loudly, naming the offending ref and its state'
        def e = thrown(IllegalStateException)
        e.message.contains('listOpen contract violation')
        e.message.contains('github:o/r#9')

        where:
        state << [
            new TrackerTaskState.Ready(),
            new TrackerTaskState.Finished(),
            new TrackerTaskState.Gone()
        ]
    }

    // FR2-FR5: BoardModel rows are exposed as unmodifiable, defensively-copied lists
    def "exposes columns as unmodifiable"() {
        given: 'a built model'
        def model = build([ready('github:o/r#1')], [], false)

        when: 'a caller tries to mutate the exposed Ready column'
        model.readyRows().add(new ReadyRow(new TaskRef('github:o/r#2'), UntrustedText.tracker('x'), false, null))

        then: 'the mutation is rejected'
        thrown(UnsupportedOperationException)
    }
}
