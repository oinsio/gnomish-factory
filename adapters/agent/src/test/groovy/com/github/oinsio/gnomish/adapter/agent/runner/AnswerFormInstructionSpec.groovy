package com.github.oinsio.gnomish.adapter.agent.runner

import spock.lang.Specification

/**
 * FR5 of add-signal-transitions (design D23): the file form tells the agent of a {@code transform}
 * round how to give a signal, and which names it may give, when the stage has any; for a stage with
 * none its words are the ones it had before signals existed.
 */
class AnswerFormInstructionSpec extends Specification {

    static final String ASKING = '=== Asking a human ===\n' +
    'If you need a human decision before you can proceed, write a JSON object of the form ' +
    '{"kind": "decision-request", "question": "...", "options": ["...", "..."]} to the path in the ' +
    '$GNOMISH_ANSWER_FILE environment variable and finish your turn. Leave that file untouched if ' +
    'you do not need to ask anything.\n'

    static final String GIVING = '\n=== Giving a signal ===\n' +
    'If your instructions ask you to say how this stage ended, write a JSON object of the form ' +
    '{"kind": "signal", "name": "..."} to that same path instead, with one of these names: ' +
    '"needs-revision", "approved". No other name is accepted. The object may also carry "findings", ' +
    'a SARIF 2.1.0 log. Each of its results has a "ruleId", which is a short identifier of the kind of ' +
    'defect, a "level", which is "error" for a defect that must be fixed and "warning" or "note" ' +
    'otherwise, and a "message" with its "text". Its "locations" hold one entry: the file is ' +
    '"physicalLocation"."artifactLocation"."uri", and the symbol is "fullyQualifiedName" of the first ' +
    'of its "logicalLocations". Give one kind of defect one rule identifier and keep it the same in ' +
    'every round; take it from your instructions when they name one. Write the file as its path from ' +
    'the repository root, with forward slashes, and the symbol as its full name, such as "Foo.load". ' +
    'Write a question or a signal, never both, and leave the file untouched when you need neither.\n'

    def "FR5: the file form of a stage with no signal keeps its instruction byte for byte"() {
        expect:
        new AnswerForm.AgentFile().instruction([]) == ASKING
    }

    def "FR5, FR13: the file form of a stage with signals names the signal answer, the allowed names and what a finding owes"() {
        expect:
        new AnswerForm.AgentFile().instruction(['needs-revision', 'approved']) == ASKING + GIVING
    }

    def "NFR-S1: a name is written as a JSON string, so its own characters cannot end it"() {
        expect:
        new AnswerForm.AgentFile().instruction(['a"b\nc']).contains('names: "a\\"b\\nc". No other')
    }

    def "FR5: a schema-enforced form says the dialect's own words for the round's signals"() {
        given:
        def words = { List<String> signals ->
            "Reply so: ${signals}.".toString()
        } as AnswerForm.ReplyInstruction

        expect:
        new AnswerForm.SchemaEnforced(words).instruction(['approved']) == 'Reply so: [approved].'
        new AnswerForm.SchemaEnforced(words).instruction([]) == 'Reply so: [].'
    }

    def "FR19: a schema-enforced form with blank words is refused"() {
        when:
        new AnswerForm.SchemaEnforced({ List<String> signals ->
            ' '
        } as AnswerForm.ReplyInstruction)

        then:
        thrown(IllegalArgumentException)
    }
}
