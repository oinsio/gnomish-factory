package com.github.oinsio.gnomish.app.port.git

import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR2 of fix-untruthful-operator-reports (design D6): a failed lifecycle write is named by its
 * event's word, the word the commit subject and the anchor line carry, on both constructors.
 */
class GitTaskRepositoryExceptionSpec extends Specification {

    def "FR2: the failure with a detail names #event by its word"() {
        when:
        def failure = new GitTaskRepositoryException('T-1', event, 'git commit', UntrustedText.factory('no branch'))

        then:
        failure.message == "failed to record task ${word} for taskId \"T-1\" (git commit): no branch".toString()

        where:
        event | word
        TaskLifecycleEvent.WRITE_CONFIRMED | 'write-confirmed'
        TaskLifecycleEvent.CLEANUP | 'cleanup'
    }

    def "FR2: the failure with a cause names the event by its word and keeps the cause"() {
        given:
        def cause = new IllegalStateException('tip moved')

        when:
        def failure = new GitTaskRepositoryException('T-1', TaskLifecycleEvent.INTERRUPTED_DENIALS, 'building lifecycle commit', cause)

        then:
        failure.message == 'failed to record task interrupted-denials for taskId "T-1" (building lifecycle commit)'
        failure.cause.is(cause)
    }

    def "UX2 of fix-torn-pair-read: the failure of an unread pair prints the git command, its exit and its words"() {
        given:
        def unread = new BranchTipUnavailableException('refs/heads/gnomish/T-1', 'show-ref', 128, 'fatal: bad config line 3')

        when:
        def failure = GitTaskRepositoryException.unread('T-1', TaskLifecycleEvent.WRITE_CONFIRMED, 'locating task branch', unread)

        then:
        failure.message == 'failed to record task write-confirmed for taskId "T-1" (locating task branch): ' + unread.message
        failure.message.contains('git show-ref exited 128')
        failure.message.contains('fatal: bad config line 3')
        failure.cause.is(unread)
    }
}
