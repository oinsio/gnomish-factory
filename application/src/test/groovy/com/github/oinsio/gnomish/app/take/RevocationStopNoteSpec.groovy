package com.github.oinsio.gnomish.app.take

import com.github.oinsio.gnomish.app.port.git.RevocationLeftovers
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The one "work stopped" note of a revoked claim (FR15 of add-tracker-port): the fenced revocation
 * reason, then one sentence per fact of {@link RevocationLeftovers} — a salvage commit, leftovers
 * kept out over an interrupted verification (FR19 of migrate-verify-to-executor-contract), or a salvage the
 * gnome range rule refused (FR23 of harden-verification-integrity, design D28 rule 4).
 */
class RevocationStopNoteSpec extends Specification {

    def "FR15: the note heads the fenced revocation reason and names what became of the leftovers, #leftovers"() {
        when:
        def note = RevocationStopNote.of('claimed by other-instance', leftovers)

        then:
        note.startsWith('Work stopped:\n' + UntrustedText.tracker('claimed by other-instance').forComment() + '\n')
        note.endsWith(sentence)
        others.every { !note.contains(it) }

        where:
        leftovers || sentence | others
        new RevocationLeftovers.Salvaged() || 'salvage-committed and the branch left in place for whoever resumes this task.' | ['discarded', 'refused']
        new RevocationLeftovers.KeptOverVerification() || 'whoever resumes this task to verify the round again.' | [
            'salvage-committed',
            'refused',
            // the host's discard is best effort and the box keeps its leftovers, so neither is claimed
            'discarded'
        ]
        // FR8 of harden-verification-integrity (D13 as amended): the round box was stopped after its harvest.
        new RevocationLeftovers.StoppedAfterHarvest() || 'the box kept for whoever resumes this task.' | [
            'salvage-committed',
            'discarded',
            'refused'
        ]
    }

    // FR23 (design D28 rule 4, the revocation-stop exception): the third wording carries the
    //     violation's own sentence through the comment plane's inline exit, says nothing landed and
    //     the box was kept, and names who meets it next — never the "discarded" fact of the flag.
    def "FR23: a refused salvage's note quotes the violation inline, says nothing landed and the box was kept"() {
        given:
        def violation = UntrustedText.factory('commit c0ffee changed .gnomish-task/state.json @owner #12')

        when:
        def note = RevocationStopNote.of('claimed by other-instance', new RevocationLeftovers.Refused(violation))

        then:
        note.contains('\nThe salvage of the uncommitted work was refused — ' + violation.forCommentInline() + '. ')
        note.contains('Nothing landed: the branch and its factory register were left in place and the box was kept')
        note.endsWith('whoever resumes this task meets the same content and parks it for a human.')
        !note.contains('discarded')
        !note.contains('salvage-committed')

        and: 'the violation left its carrier through the inline exit: mentions and references are broken'
        !note.contains('@owner')
    }
}
