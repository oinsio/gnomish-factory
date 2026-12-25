package com.github.oinsio.gnomish.adapter.git.state

import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR16 of fix-egress-denial-channel (design D16): {@code task.json}'s interrupted-round denials —
 * the append that holds each entry once by its identity, the wire form (absent reads as empty, an
 * empty list is not written), the mapping through the task record, and the recorded identities a
 * kept guard's read merges against.
 */
class InterruptedRoundDenialsSpec extends Specification {

    private static final String SOURCE = '0123456789abcdef0123456789abcdef'
    private static final Denial FIRST = new Denial(
    new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null),
    new DenialIdentity(SOURCE, '3'))
    private static final Denial SECOND = new Denial(
    new Finding('egress denied: 203.0.113.9:443', null, 'CONNECT refused'), new DenialIdentity(SOURCE, '4'))
    private static final Denial UNIDENTIFIED = Denial.unidentified(new Finding('egress denied: gnome.example:443', null, null))
    private static final Instant CREATED = Instant.parse('2026-12-13T09:00:00Z')

    private static TaskRecord record(List<Denial> denials) {
        new TaskRecord(new TaskContext('T-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        'abc123', CREATED, null, null, false, BasePin.UNPINNED, denials)
    }

    private static TaskJsonDto document(List<Denial> denials) {
        TaskJsonMapper.birth(record(denials))
    }

    private static List<Denial> listOf(TaskJsonDto dto) {
        TaskJsonMapper.fromDto(dto).interruptedRoundDenials()
    }

    // FR16: the append adds what the list does not hold, after what it holds, with the identity
    def "FR16: an offer of new entries is appended after the held ones, with their identities"() {
        when:
        def appended = InterruptedRoundDenials.appended(document([FIRST]), [SECOND])

        then:
        listOf(appended.get()) == [FIRST, SECOND]
        appended.get().interruptedRoundDenials()*.identity() == [
            new DenialIdentityDto(SOURCE, '3'),
            new DenialIdentityDto(SOURCE, '4')
        ]
    }

    // FR16, NFR-R4: a second settlement of the same guard adds nothing
    // Scenario: git/git-task-persistence / An entry is held once
    def "FR16: a denial whose identity the list already holds leaves the list unchanged"() {
        expect: 'nothing to append, so no document to commit'
        InterruptedRoundDenials.appended(document([FIRST, SECOND]), offered).isEmpty()

        where:
        offered << [
            [FIRST],
            [SECOND, FIRST],
            [
                new Denial(new Finding('reworded', null, null), new DenialIdentity(SOURCE, '3'))
            ]
        ]
    }

    // FR16: an offer that repeats an identity holds it once; the new entries of a mixed offer are appended
    def "FR16: an offer repeating one identity appends it once, and a mixed offer only its new entries"() {
        expect:
        listOf(InterruptedRoundDenials.appended(document([]), [SECOND, SECOND]).get()) == [SECOND]
        listOf(InterruptedRoundDenials.appended(document([FIRST]), [FIRST, SECOND]).get()) == [FIRST, SECOND]
    }

    // FR16: "unknown, keep" — nothing can show an entry with no identity is already held
    def "FR16: an entry with no identity is kept on every offer"() {
        when:
        def once = InterruptedRoundDenials.appended(document([]), [UNIDENTIFIED]).get()
        def twice = InterruptedRoundDenials.appended(once, [UNIDENTIFIED]).get()

        then:
        listOf(twice) == [UNIDENTIFIED, UNIDENTIFIED]
    }

    // FR16: the append keeps every other field of the registered document as written
    def "FR16: the appended document differs from the registered one in the list alone"() {
        given:
        def registered = document([FIRST]).withTrackerWritePending(true)

        when:
        def appended = InterruptedRoundDenials.appended(registered, [SECOND]).get()

        then:
        appended.withInterruptedRoundDenials(registered.interruptedRoundDenials()) == registered
    }

    // FR16, NFR-R2: additive under contract v1
    // Scenario: git/git-task-persistence / A task file without the list stays readable
    def "FR16: a task.json with no interrupted-round denials field reads with an empty list"() {
        given:
        def json = '''{"version":2,"taskId":"T-1","title":"t","body":"b","createdAt":"2026-12-13T09:00:00Z",
          "baseCommit":"abc123","decisions":[],"outcome":null,"lastEscalation":null}'''

        when:
        def dto = TaskJsonMapper.readDto(UntrustedText.branchDocument(json))

        then:
        dto.interruptedRoundDenials() == []
        TaskJsonMapper.fromDto(dto) == record([])
    }

    // FR16: an empty list is not written, so a task with none keeps the document it had
    def "FR16: the list is written only when it holds an entry, and survives the document text"() {
        when:
        def empty = TaskStateJson.mapper().writeValueAsString(document([]))
        def held = TaskStateJson.mapper().writeValueAsString(document([FIRST, UNIDENTIFIED]))

        then:
        !empty.contains('interruptedRoundDenials')
        held.contains('"interruptedRoundDenials":[{"message":"egress denied: paste.example.com:443",' +
                '"location":"paste.example.com:443/upload","details":null,"identity":{"source":"' + SOURCE + '","at":"3"}}')
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(held))) == record([FIRST, UNIDENTIFIED])
    }

    // FR16, D16: a rewrite hands the record over whole, so the list is carried by type
    def "FR16: toDto carries the record's list, whatever the write decides"() {
        given: 'the run a lifecycle write left, which decides the mark and holds no list'
        def read = record([FIRST])
        def run = new TaskRun(read.context(), StartStates.at('implement'), null, null, true)

        when:
        def rewritten = TaskJsonMapper.toDto(read, run)

        then:
        listOf(rewritten) == [FIRST]
        rewritten.trackerWritePending()
    }

    // FR16: a guard read at the next settlement merges against the list, so it adds nothing
    def "FR16: the recorded identities include the interrupted-round denials"() {
        expect:
        RecordedDenialIdentities.of(null, document([FIRST, UNIDENTIFIED])) == [
            new DenialIdentity(SOURCE, '3')
        ] as Set
    }
}
