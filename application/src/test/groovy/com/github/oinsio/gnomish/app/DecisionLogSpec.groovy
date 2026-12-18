package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.TaskRepository
import com.github.oinsio.gnomish.app.take.AdvisoryNote
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import spock.lang.Specification

/**
 * FR5, FR8, NFR-R1 of add-decision-arbiter (design D7, D9, D12 steps 4 and 5): an arbiter's decision
 * is appended with its reset in one write, then announced — intent before effect — and a failing
 * append announces nothing.
 */
class DecisionLogSpec extends Specification {

    static final Decision DECISION = new Decision('keep it', 'build', 'claude@built-in', null, DecisionScope.TASK)
    static final TaskState RESET = StartStates.at('build')

    TaskRepository repository = Mock()
    AdvisoryNote note = Mock()

    // FR8, D12: the decision commit lands first, the note second, each once
    def "FR8: recording appends the decision with its reset, then posts the note"() {
        when:
        new DecisionLog(repository, note).record('PROJ-1', DECISION, RESET)

        then:
        1 * repository.appendDecision('PROJ-1', DECISION, RESET)

        then:
        1 * note.post('PROJ-1')
        0 * _
    }

    // NFR-R1: no note announces a decision no branch records
    def "NFR-R1: a failing append throws and posts no note"() {
        given:
        repository.appendDecision(*_) >> {
            throw new IllegalStateException('push failed')
        }

        when:
        new DecisionLog(repository, note).record('PROJ-1', DECISION, RESET)

        then:
        thrown(IllegalStateException)
        0 * note.post(_)
    }

    // FR8: a run with no tracker announces nothing
    def "FR8: the run's announcement posts nothing and does not throw"() {
        when:
        AdvisoryNote.NONE.post('PROJ-1')

        then:
        noExceptionThrown()
    }
}
