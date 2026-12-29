package com.github.oinsio.gnomish.executorcontract

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.exc.ValueInstantiationException
import com.fasterxml.jackson.databind.node.ObjectNode
import spock.lang.Specification

/**
 * FR5, NFR-S1 of add-signal-transitions (design D23): a {@code transform} request names the signals
 * its stage may give as the optional role input {@code roleInputs.signals}. The field is additive: an
 * empty list is not written, and a request without it reads as one with an empty list, so an executor
 * built before it reads the request unchanged.
 */
class SignalsRequestSpec extends Specification {

    static final List<String> NAMES = ['needs-revision', 'approved']

    private static ObjectNode written(List<String> signals) {
        WireJson.valueToTree(WireSamples.request(Role.TRANSFORM, RoleInputs.transform('Review it.', signals))) as ObjectNode
    }

    private static ObjectNode inputs(JsonNode request) {
        request.get('roleInputs') as ObjectNode
    }

    def "FR5: a transform request writes its signals in order, passes its schema and reads them back"() {
        given:
        def written = written(NAMES)

        expect:
        inputs(written).get('signals').toString() == '["needs-revision","approved"]'
        WireSchemas.judge(WireDocument.REQUEST, written.toString()) == []
        WireJson.treeToValue(written, ExecutorRequest).roleInputs().signals() == NAMES
    }

    // Scenario: executor/wire-contract / A request without the field reads as no signals
    def "FR5: a request without signals, or with a null for them, reads as an empty list"() {
        given:
        def absent = written(NAMES)
        inputs(absent).remove('signals')
        def nulled = written(NAMES)
        inputs(nulled).putNull('signals')

        expect:
        WireJson.treeToValue(absent, ExecutorRequest).roleInputs() == RoleInputs.transform('Review it.', [])
        WireJson.treeToValue(nulled, ExecutorRequest).roleInputs() == RoleInputs.transform('Review it.', [])
    }

    def "FR5: an empty list is not written, so the request is byte-identical to one without the field"() {
        expect:
        WireJson.writeValueAsString(WireSamples.request(Role.TRANSFORM, RoleInputs.transform('Review it.', []))) ==
        '{"role":"transform","workspace":{"path":"/workspace"},"policy":{"kind":"readOnly"},' +
        '"roleInputs":{"instructions":"Review it."},"settings":{"model":"m"},"bounds":{},"feedback":[]}'
    }

    def "NFR-S1: a blank signal name is refused by the value and by the schema"() {
        when:
        def blank = written(NAMES)
        inputs(blank).putArray('signals').add('')

        then:
        WireSchemas.judge(WireDocument.REQUEST, blank.toString()) != []

        when:
        WireJson.treeToValue(blank, ExecutorRequest)

        then:
        def refusal = thrown(ValueInstantiationException)
        refusal.message.contains('roleInputs.signals[] must not be blank')
    }

    def "FR5: the role inputs keep their own copy of the list"() {
        given:
        def names = ['approved']
        def inputs = RoleInputs.transform('Review it.', names)

        when:
        names << 'needs-revision'

        then:
        inputs.signals() == ['approved']
    }

    def "FR5: the field asks nothing of another role: a verdict request carrying it is read, not refused"() {
        given:
        def verdict = WireJson.valueToTree(WireSamples.request(Role.VERDICT, RoleInputs.verdict('criteria'))) as ObjectNode
        inputs(verdict).putArray('signals').add('approved')

        expect:
        WireSchemas.judge(WireDocument.REQUEST, verdict.toString()) == []
        WireJson.treeToValue(verdict, ExecutorRequest).role() == Role.VERDICT
    }
}
