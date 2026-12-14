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
 * The {@code decisions} entries of {@code task.json} carry the decision's scope (design D8 of
 * add-decision-arbiter, as amended 2026-12-07): every scope survives the write and the read, a scope
 * other than task is spelled by its wire token, a task-scoped entry carries no token and keeps the
 * bytes of the contract before the field, and an absent or unknown token reads as task, as does a
 * stage scope naming no stage (task 5.3a).
 *
 * <p>FR9 of add-decision-arbiter.
 */
class TaskJsonDecisionScopeSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-07T10:00:00Z')

    private static TaskJsonDto write(Decision decision) {
        def context = new TaskContext('task-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [decision])
        TaskJsonMapper.toDto(new TaskRecord(context, 'abc123', AT, null, null, false, BasePin.UNPINNED, []), null, null, false)
    }

    private static String entryJson(TaskJsonDto dto) {
        TaskStateJson.mapper().writeValueAsString(dto.decisions().first())
    }

    private static Decision readEntry(String entry) {
        def json = """{"version":1,"taskId":"task-1","title":"t","body":"b","createdAt":"2026-07-18T09:00:00Z",
                     "baseCommit":"abc123","decisions":[${entry}],"outcome":null,"lastEscalation":null}"""
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(json))).context().decisions().first()
    }

    // FR9, D8: no hand-listed subset — every scope survives task.json and reads back as itself
    def "FR9: a decision scoped #scope survives task.json"() {
        given:
        def decision = new Decision('keep it', 'implement', 'claude@built-in', AT, scope)

        when:
        def read = readEntry(entryJson(write(decision)))

        then:
        read == decision
        read.scope() == scope

        where:
        scope << DecisionScope.values()
    }

    // FR9, D8: the default is omitted, every other scope is spelled by its own wire token
    def "FR9: the entry spells a non-default scope by its wire token and omits the default"() {
        when:
        def dto = write(new Decision('keep it', 'implement', 'claude@built-in', AT, scope))

        then:
        dto.decisions().first().scope() == (scope == DecisionScope.DEFAULT ? null : scope.wire())
        entryJson(dto).contains('"scope"') == (scope != DecisionScope.DEFAULT)

        where:
        scope << DecisionScope.values()
    }

    // FR9, D8: a task-scoped entry keeps the four-field bytes of the contract before the field
    def "FR9: a task-scoped decision is written with the bytes of the contract before the scope"() {
        expect:
        entryJson(write(new Decision('patch in place', 'plan', 'operator', AT, DecisionScope.TASK))) ==
                '{"body":"patch in place","author":"operator","stage":"plan","at":"2026-12-07T10:00:00Z"}'
    }

    // FR9, D8: a document written before the field reads with scope task
    def "FR9: an entry with no scope reads as task"() {
        expect:
        readEntry('{"body":"b","author":"operator","stage":"plan","at":"2026-07-16T14:21:30Z"}').scope() == DecisionScope.TASK
    }

    // FR9, D8: a token this reader does not know reads as task — shown too widely before it is lost
    // Scenario: git/git-task-persistence / An unknown scope reads as task
    def "FR9: an entry whose scope token is unknown reads as task"() {
        when:
        def read = readEntry("""{"body":"b","author":"claude","stage":"plan","at":"2026-07-16T14:21:30Z","scope":"${token}"}""")

        then:
        read.scope() == DecisionScope.TASK
        read.body() == 'b'

        where:
        token << ['item', 'Stage', 'TASK', '']
    }

    // FR9, D8 (as amended 2026-12-07, task 5.3a): a stage scope naming no stage has no stage to render
    // in — it reads as task, shown too widely before it is lost
    // Scenario: git/git-task-persistence / A stage scope without a stage reads as task
    def "FR9: an entry scoped stage whose stage is #form reads as task"() {
        when:
        def read = readEntry("""{"body":"b","author":"claude",${stageField}"at":"2026-07-16T14:21:30Z","scope":"stage"}""")

        then:
        read.scope() == DecisionScope.TASK
        read.body() == 'b'
        read.stage() == stage

        where:
        form | stageField | stage
        'absent' | '' | null
        'null' | '"stage":null,' | null
        'empty' | '"stage":"",' | ''
        'blank' | '"stage":"  ",' | '  '
    }

    // FR9, D8: a stage scope naming its stage keeps it — the task reading is for the stage-less pair only
    def "FR9: an entry scoped stage that names its stage reads as stage"() {
        expect:
        readEntry('{"body":"b","author":"claude","stage":"plan","at":"2026-07-16T14:21:30Z","scope":"stage"}').scope() ==
                DecisionScope.STAGE
    }
}
