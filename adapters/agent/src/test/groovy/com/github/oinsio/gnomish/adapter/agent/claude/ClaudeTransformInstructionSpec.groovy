package com.github.oinsio.gnomish.adapter.agent.claude

import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * What a Claude stage round is told about its final reply (FR5, FR13 of add-signal-transitions; design
 * D10, D23): how to give one of the request's signals and what a finding of it names. A round whose
 * request names no signal reads the words it read before signals existed.
 */
class ClaudeTransformInstructionSpec extends Specification {

    static final String ASKING = '''\
=== Asking a human ===
Your final structured reply says how the round ended. If you need a human decision before you can \
proceed, finish your turn with a final reply whose "outcome" is "decision_request", with your \
"question" and at least two "options" to choose from. Otherwise its "outcome" is "done", with an \
empty "question" and no "options".
'''

    static final String GIVING = '''
=== Giving a signal ===
If your instructions ask you to say how this stage ended, finish your turn with a final reply whose \
"outcome" is "signal", with exactly one of these names in "signal": "needs-revision", "approved". No \
other name is accepted. List what you found in "findings", or leave it empty. Each finding has a \
"rule", which is a short identifier of the kind of defect, a "level", which is "error" for a defect \
that must be fixed and "warning" or "note" otherwise, a "message" that says what is wrong, and the \
"file" and "symbol" it is in. Give one kind of defect one rule identifier and keep it the same in \
every round; take it from your instructions when they name one. Write the file as its path from the \
repository root, with forward slashes, and the symbol as its full name, such as "Foo.load". Leave \
"file" or "symbol" empty when a finding has none. A signal asks nothing: leave its "question" and \
"options" empty. In a reply with any other "outcome", leave "signal" and "findings" empty.
'''

    def "FR5, FR13: the instruction tells of signals, with exactly the names, when the stage has some and only then"() {
        given:
        def form = new ClaudeDialect('claude', UntrustedText.subprocess('2.1.0'), 'api.anthropic.com').answerForm(Role.TRANSFORM)

        expect:
        form.instruction([]) == ASKING
        form.instruction(['needs-revision', 'approved']) == ASKING + GIVING
    }
}
