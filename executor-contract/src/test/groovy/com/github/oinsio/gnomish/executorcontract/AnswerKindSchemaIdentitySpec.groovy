package com.github.oinsio.gnomish.executorcontract

import spock.lang.Specification

/**
 * FR5, design D15 of add-signal-transitions: the answer kinds are spelled in {@link AnswerKind} and in
 * the published {@code executor-answer.schema.json}, which share no declaration, since the schema is a
 * resource an executor's author reads. This spec holds the two to one set of words, in one order.
 */
class AnswerKindSchemaIdentitySpec extends Specification {

    private static final List<String> WORDS = AnswerKind.values()*.wire()

    def "FR5, D15: the schema's enumeration of answer kinds is exactly the enum's words"() {
        expect:
        WireSchemas.document(WireDocument.ANSWER).at('/properties/kind/enum')*.asText() == WORDS
    }

    def "FR5, D15: the schema describes one shape and carries an example for every answer kind"() {
        given:
        def schema = WireSchemas.document(WireDocument.ANSWER)
        def shapes = schema.path('oneOf').collect {
            schema.at(it.path('$ref').asText().substring(1))
        }

        expect:
        shapes.collect { it.at('/properties/kind/const').asText() } == WORDS
        schema.path('examples').collect {
            it.path('kind').asText()
        }.toSet() == WORDS.toSet()
    }
}
