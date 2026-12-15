package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Design D11 of fix-untruthful-operator-reports, first single-owner row: a lifecycle commit is named
 * by its {@link TaskLifecycleEvent} and by nothing else, so the anchor line ({@link LifecycleAnchor})
 * and the commit's subject ({@link ServiceCommitMessages#subject}) spell one word by construction.
 * Component specs pin each half; this spec asserts the identity end to end on the real medium
 * ({@code testing.md}, "Invariant specs across a flow"): every event written through the real
 * adapters into a real clone, on both media where the event exists on both, the one anchor line the
 * write logs naming the word the subject at the new tip ends with — and that word the event's own,
 * so a writer that names its commit by a borrowed event fails here even though its anchor and its
 * subject still agree.
 *
 * <p>{@link #WRITES} says how each event is written and on which media, by the methods of
 * {@link LifecycleEventWrites} that bring the branch to the write and make it; a feature asserts it covers
 * {@code TaskLifecycleEvent.values()}, so a new event fails here until it has a row. The denials
 * commit exists on the container medium only (design D6). The operator's admission is one writer for
 * both clone postures ({@link GitOperatorAdmission}, over the clone's objects) and runs on each.
 *
 * <p>FR1, FR2 of fix-untruthful-operator-reports.
 */
class LifecycleAnchorIdentitySpec extends Specification {

    static final List<String> BOTH = ['host', 'container']

    /** Event → the media it is written on, the state the write needs, the write ({@link LifecycleEventWrites}). */
    static final Map<TaskLifecycleEvent, List> WRITES = [
        (TaskLifecycleEvent.STARTED): [BOTH, 'nothing', 'create'],
        (TaskLifecycleEvent.RESUMED): [
            BOTH,
            'escalated',
            'appendDecision'
        ],
        (TaskLifecycleEvent.APPROVED): [
            BOTH,
            'paused',
            'approveCheckpoint'
        ],
        (TaskLifecycleEvent.COMPLETED): [BOTH, 'create', 'complete'],
        (TaskLifecycleEvent.PAUSED): [BOTH, 'createGated', 'pause'],
        (TaskLifecycleEvent.ESCALATED): [BOTH, 'create', 'escalate'],
        (TaskLifecycleEvent.ABORTED): [BOTH, 'create', 'abort'],
        (TaskLifecycleEvent.ADMITTED): [BOTH, 'foreignRange', 'admit'],
        (TaskLifecycleEvent.CLEANUP): [
            BOTH,
            'completed',
            'finishCleanup'
        ],
        (TaskLifecycleEvent.WRITE_CONFIRMED): [
            BOTH,
            'escalated',
            'confirmTerminalWrite'
        ],
        (TaskLifecycleEvent.INTERRUPTED_DENIALS): [
            ['container'],
            'escalated',
            'appendDenials'
        ],
    ]

    @TempDir
    Path tempDir

    // FR1: a new event fails here until the table says how it is written
    def "FR1: the table writes every lifecycle event"() {
        expect:
        WRITES.keySet() == TaskLifecycleEvent.values() as Set
    }

    // Scenario: observability/factory-logging / Every lifecycle event has one word on both planes
    def "FR1, FR2: #event on the #medium medium: the anchor's word is the subject's word, the event's own"() {
        given:
        def branch = new LifecycleEventWrites(tempDir, medium)
        branch."${WRITES[event][1]}"()
        def capture = LogCaptureSupport.attach(LifecycleAnchor)

        when:
        branch."${WRITES[event][2]}"()

        then: 'the write logs one anchor line'
        def anchors = capture.list*.formattedMessage.findAll {
            it.startsWith('task lifecycle commit written')
        }
        anchors.size() == 1

        and: "the anchor's word, the word the tip's subject ends with and the event's word are one"
        def subject = branch.tipSubject()
        def anchorWord = anchors[0].substring(anchors[0].indexOf('event=') + 'event='.length())
        anchorWord == subject.substring(subject.lastIndexOf(' ') + 1)
        anchorWord == event.word()

        cleanup:
        capture?.detach()

        where:
        [event, medium] << WRITES.collectMany { e, row ->
            row[0].collect {
                [e, it]
            }
        }
    }
}
