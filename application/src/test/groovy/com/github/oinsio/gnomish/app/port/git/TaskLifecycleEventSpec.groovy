package com.github.oinsio.gnomish.app.port.git

import spock.lang.Specification

/**
 * FR1, FR2 of fix-untruthful-operator-reports (design D6): every lifecycle event has one word, lower
 * case, the word its commit subject ends with, the anchor line names and a failure prints. Only a
 * literal here pins each word.
 */
class TaskLifecycleEventSpec extends Specification {

    def "FR2: #event.word() == #word"() {
        expect:
        event.word() == word

        where:
        event | word
        TaskLifecycleEvent.STARTED | 'started'
        TaskLifecycleEvent.RESUMED | 'resumed'
        TaskLifecycleEvent.APPROVED | 'approved'
        TaskLifecycleEvent.COMPLETED | 'completed'
        TaskLifecycleEvent.PAUSED | 'paused'
        TaskLifecycleEvent.ESCALATED | 'escalated'
        TaskLifecycleEvent.ABORTED | 'aborted'
        TaskLifecycleEvent.ADMITTED | 'admitted'
        TaskLifecycleEvent.CLEANUP | 'cleanup'
        TaskLifecycleEvent.WRITE_CONFIRMED | 'write-confirmed'
        TaskLifecycleEvent.INTERRUPTED_DENIALS | 'interrupted-denials'
    }

    def "FR1: no two events share a word"() {
        expect:
        TaskLifecycleEvent.values()*.word().toSet().size() == TaskLifecycleEvent.values().length
    }
}
