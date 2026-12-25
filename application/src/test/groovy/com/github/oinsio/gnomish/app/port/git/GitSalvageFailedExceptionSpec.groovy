package com.github.oinsio.gnomish.app.port.git

import spock.lang.Specification

/** UX2 of fix-torn-pair-read: a salvage that could not read its pair says why in its message. */
class GitSalvageFailedExceptionSpec extends Specification {

    def "UX2: the failure of an unread pair prints the git command, its exit and its words"() {
        given:
        def unread = new BranchTipUnavailableException('refs/heads/gnomish/T-1', 'show-ref', 128, 'fatal: bad config line 3')

        when:
        def failure = GitSalvageFailedException.unread('T-1', 'git show-ref refs/heads/gnomish/T-1', unread)

        then:
        failure.message == 'failed to salvage uncommitted leftovers for taskId "T-1" (git show-ref refs/heads/gnomish/T-1): task branch read: ' + unread.message
        failure.message.contains('git show-ref exited 128')
        failure.message.contains('fatal: bad config line 3')
        failure.cause.is(unread)
    }
}
