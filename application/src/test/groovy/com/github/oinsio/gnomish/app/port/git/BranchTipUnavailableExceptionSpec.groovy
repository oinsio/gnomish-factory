package com.github.oinsio.gnomish.app.port.git

import spock.lang.Specification

/**
 * FR2, FR4 of fix-torn-pair-read: the refusal of a tip read says how the read ended as a value, so
 * a caller tells an interrupted read from one git answered without parsing the message. The message
 * names what was read and the command, and gives the ref no role and no place: it may be a base
 * branch or a tag, and the read may be of the clone or of origin (FR14, design D13).
 */
class BranchTipUnavailableExceptionSpec extends Specification {

    def "FR4, FR14: a read that was cut off names the ref and how it ended"() {
        given:
        def refusal = new BranchTipUnavailableException('refs/heads/gnomish/T-1', 'show-ref', 'INTERRUPTED')

        expect:
        refusal.cutOff() == Optional.of('INTERRUPTED')
        refusal.message == 'could not read refs/heads/gnomish/T-1: git show-ref did not run to its own' +
                ' exit (INTERRUPTED); aborting instead of reading its outcome as a fact about the tip'
    }

    def "FR4, FR14: a read that ran to its own exit was not cut off and carries git's words"() {
        given:
        def refusal = new BranchTipUnavailableException('refs/tags/v1.0', 'show-ref', 1, 'fatal: broken')

        expect:
        refusal.cutOff().isEmpty()
        refusal.message == 'could not read refs/tags/v1.0: git show-ref exited 1 without printing a full' +
                ' object id; refusing to record or compare it as a tip: fatal: broken'
    }

    // FR13, design D12: a reader that names the branch itself takes the reason without the ref
    def "FR13: the reason is the command, how it ended and git's words, without what could not be read"() {
        expect:
        refusal.reason() == reason

        where:
        refusal || reason
        new BranchTipUnavailableException('refs/heads/x', 'show-ref', 128, 'fatal: broken') || 'git show-ref exited 128 without printing a full object id: fatal: broken'
        new BranchTipUnavailableException('refs/heads/x', 'show-ref', 1, '') || 'git show-ref exited 1 without printing a full object id'
        new BranchTipUnavailableException('refs/heads/x', 'show-ref', 'TIMED_OUT') || 'git show-ref did not run to its own exit (TIMED_OUT)'
    }
}
