package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import spock.lang.Specification
import spock.lang.Unroll

/**
 * FR2 of add-git-workflow (design D14, proposal Q1): the machine-recognizable
 * commit-message scheme for service commits made by the git adapter — round,
 * task lifecycle event (cleanup included), salvage. A human/audit aid, not a parser's
 * input (D14); this spec only pins down the exact text.
 */
class ServiceCommitMessagesSpec extends Specification {

    @Unroll
    def "FR2: round(#stage, #round) == #expected"() {
        expect:
        ServiceCommitMessages.round(RoundStates.roundOf(new AttemptKey('T-1', stage, round))) == expected

        where:
        stage | round | expected
        'build' | 3 | 'gnomish: round build#3'
        'verify' | 1 | 'gnomish: round verify#1'
        'plan' | 12 | 'gnomish: round plan#12'
    }

    // FR1, FR2 of fix-untruthful-operator-reports (design D6): the three service writes keep their
    // subjects byte for byte under events of their own; only a literal here pins each text
    @Unroll
    def "FR2: subject(#event) == #expected and #event.word() == #word"() {
        expect:
        ServiceCommitMessages.subject(event) == expected
        event.word() == word

        where:
        event | expected | word
        TaskLifecycleEvent.STARTED | 'gnomish: task started' | 'started'
        TaskLifecycleEvent.RESUMED | 'gnomish: task resumed' | 'resumed'
        TaskLifecycleEvent.APPROVED | 'gnomish: task approved' | 'approved'
        TaskLifecycleEvent.COMPLETED | 'gnomish: task completed' | 'completed'
        TaskLifecycleEvent.PAUSED | 'gnomish: task paused' | 'paused'
        TaskLifecycleEvent.ESCALATED | 'gnomish: task escalated' | 'escalated'
        TaskLifecycleEvent.ABORTED | 'gnomish: task aborted' | 'aborted'
        TaskLifecycleEvent.ADMITTED | 'gnomish: task admitted' | 'admitted'
        TaskLifecycleEvent.CLEANUP | 'gnomish: cleanup' | 'cleanup'
        TaskLifecycleEvent.WRITE_CONFIRMED | 'gnomish: task write-confirmed' | 'write-confirmed'
        TaskLifecycleEvent.INTERRUPTED_DENIALS | 'gnomish: task interrupted-denials' | 'interrupted-denials'
    }

    // Scenario: git/git-task-persistence / No lifecycle event is left without a subject
    @Unroll
    def "FR1: #event has one subject, ending with its own word, that no other event shares"() {
        given:
        def subject = ServiceCommitMessages.subject(event)
        def others = TaskLifecycleEvent.values().findAll { it != event }

        expect:
        subject.startsWith('gnomish: ')
        subject.endsWith(' ' + event.word())
        others.every { ServiceCommitMessages.subject(it) != subject }
        others.every {
            it.word() != event.word()
        }

        where:
        event << TaskLifecycleEvent.values().toList()
    }

    def "FR2: salvage() is the fixed constant string, and no lifecycle event's subject"() {
        expect:
        ServiceCommitMessages.salvage() == 'gnomish: salvage'
        TaskLifecycleEvent.values().every {
            ServiceCommitMessages.subject(it) != ServiceCommitMessages.salvage()
        }
    }
}
