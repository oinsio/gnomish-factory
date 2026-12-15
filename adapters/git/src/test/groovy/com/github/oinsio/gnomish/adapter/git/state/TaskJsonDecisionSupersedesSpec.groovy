package com.github.oinsio.gnomish.adapter.git.state

import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The {@code decisions} entries of {@code task.json} carry the number of the earlier record a decision
 * supersedes (design D8 of add-decision-arbiter, second amendment of 2026-12-07): its position in the
 * list counted from one. The number survives the write and the read, is omitted when the decision
 * supersedes none (the bytes of the contract before the field), and a number naming no earlier record
 * reads as absent.
 *
 * <p>FR9 of add-decision-arbiter.
 */
class TaskJsonDecisionSupersedesSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-07T10:00:00Z')

    private static TaskJsonDto write(List<Decision> decisions) {
        def context = new TaskContext('task-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), decisions)
        TaskJsonMapper.toDto(new TaskRecord(context, 'abc123', AT, null, null, false, BasePin.UNPINNED, []), null, null, false)
    }

    private static String entriesJson(TaskJsonDto dto) {
        dto.decisions().collect {
            TaskStateJson.mapper().writeValueAsString(it)
        }.join(',')
    }

    private static List<Decision> read(String entries) {
        def json = """{"version":1,"taskId":"task-1","title":"t","body":"b","createdAt":"2026-07-18T09:00:00Z",
                     "baseCommit":"abc123","decisions":[${entries}],"outcome":null,"lastEscalation":null}"""
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(json))).context().decisions()
    }

    private static Decision decision(String body, Integer supersedes) {
        new Decision(body, 'plan', 'tracker', AT, null, DecisionScope.TASK, supersedes)
    }

    private static String entry(String body, Object supersedes) {
        """{"body":"${body}","author":"tracker","stage":"plan","at":"2026-12-07T10:00:00Z","supersedes":${supersedes}}"""
    }

    private static String plainEntry(String body) {
        """{"body":"${body}","author":"tracker","stage":"plan","at":"2026-12-07T10:00:00Z"}"""
    }

    // FR9, D8: a supersede naming an earlier record survives task.json, the number spelled on its entry
    def "FR9: decision #position superseding record #number survives task.json"() {
        given:
        def decisions = (1..<position).collect {
            decision("d${it}", null)
        } + [decision('veto', number)]

        when:
        def dto = write(decisions)

        then:
        dto.decisions()*.supersedes() == [null] * (position - 1) + [number]
        read(entriesJson(dto)) == decisions

        where:
        position | number
        2 | 1
        3 | 1
        3 | 2
        5 | 4
    }

    // FR9, D8: an entry that supersedes nothing keeps the bytes of the contract before the field
    def "FR9: a decision superseding nothing is written with the bytes of the contract before the field"() {
        expect:
        entriesJson(write([
            decision('patch in place', null)
        ])) == plainEntry('patch in place')
    }

    // FR9, D8: a number naming no earlier record — itself, a later one, none at all — reads as absent
    def "FR9: record #position naming #number reads with no supersedes"() {
        given:
        def entries = (1..<position).collect {
            plainEntry("d${it}")
        } + [entry('veto', number)]

        when:
        def read = read(entries.join(','))

        then:
        read*.supersedes() == [null] * position
        read.last().body() == 'veto'

        where:
        position | number
        1 | 1
        2 | 2
        2 | 3
        3 | 7
        2 | 0
        2 | -1
    }

    // FR9, D8: a document written before scope and supersedes existed reads unchanged
    // Scenario: git/git-task-persistence / Old documents parse unchanged
    def "FR9: a task.json written before the change reads with scope task and no supersedes"() {
        given: 'entries of the contract before the two fields, one answering a decision request'
        def old = [
            plainEntry('first'),
            '{"body":"second","author":"operator","stage":"review","at":"2026-07-16T14:21:30Z",' +
            '"question":"which?","options":["a","b"]}',
            '{"body":"third","author":null,"stage":null,"at":null}'
        ].join(',')

        when:
        def read = read(old)

        then:
        read*.body() == ['first', 'second', 'third']
        read*.scope() == [DecisionScope.TASK] * 3
        read*.supersedes() == [null] * 3
        read[1].answers().question().raw() == 'which?'

        and: 'written back, the entries keep their bytes'
        entriesJson(write(read)) == old
    }
}
