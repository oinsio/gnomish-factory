package com.github.oinsio.gnomish.executorcontract

import com.fasterxml.jackson.databind.node.ObjectNode
import spock.lang.Specification

/**
 * FR4, NFR-O1 of harden-verification-integrity (design D3): a {@code verdict} request names the
 * protected paths the attempt changed as the optional role input {@code roleInputs.protectedChanges},
 * one entry per path with its glob and change kind. The field is additive: an empty list is not
 * written, and a request without it reads as one with an empty list, so an executor built before it
 * reads the request unchanged; an entry the contract cannot read is refused, never dropped.
 */
class ProtectedChangesRequestSpec extends Specification {

    static final ProtectedChange EDITED = new ProtectedChange('config/thresholds.yaml', 'config/**', ChangeKind.MODIFIED)

    def "FR4: a verdict request writes each protected change as its path, its glob and its change kind, and reads it back"() {
        given:
        def request = WireSamples.request(Role.VERDICT, RoleInputs.verdict('criteria', [EDITED]))

        when:
        def written = WireJson.valueToTree(request)

        then:
        written.path('roleInputs').path('protectedChanges').toString() ==
                '[{"path":"config/thresholds.yaml","glob":"config/**","kind":"modified"}]'
        WireSchemas.judge(WireDocument.REQUEST, written.toString()) == []
        WireJson.treeToValue(written, ExecutorRequest) == request
    }

    // Scenario: executor/wire-contract / An absent protected-change list reads as empty
    def "FR4: a verdict request without protectedChanges reads without error, its list empty"() {
        given:
        def written = WireJson.valueToTree(WireSamples.request(Role.VERDICT, RoleInputs.verdict('criteria', [EDITED]))) as ObjectNode
        (written.get('roleInputs') as ObjectNode).remove('protectedChanges')

        when:
        def read = WireJson.treeToValue(written, ExecutorRequest)

        then:
        read.roleInputs().protectedChanges() == []
        read.roleInputs() == RoleInputs.verdict('criteria')
    }

    def "FR4: an empty list is not written, and a null one reads as empty"() {
        given:
        def request = WireSamples.request(Role.VERDICT, RoleInputs.verdict('criteria', []))
        def written = WireJson.valueToTree(request) as ObjectNode

        expect:
        !written.path('roleInputs').has('protectedChanges')
        request.roleInputs() == RoleInputs.verdict('criteria')

        when:
        (written.get('roleInputs') as ObjectNode).putNull('protectedChanges')

        then:
        WireJson.treeToValue(written, ExecutorRequest).roleInputs().protectedChanges() == []
    }

    def "NFR-R3: an entry with #defect is refused by the reader and by the schema"() {
        given:
        def written = WireJson.valueToTree(WireSamples.request(Role.VERDICT, RoleInputs.verdict('criteria', [EDITED]))) as ObjectNode
        def entry = written.get('roleInputs').get('protectedChanges').get(0) as ObjectNode
        edit(entry)

        when:
        WireJson.treeToValue(written, ExecutorRequest)

        then:
        thrown(Exception)
        WireSchemas.judge(WireDocument.REQUEST, written.toString()) != []

        where:
        defect | edit
        'an unknown change kind' | { ObjectNode e -> e.put('kind', 'renamed') }
        'no change kind' | { ObjectNode e -> e.remove('kind') }
        'a blank path' | { ObjectNode e -> e.put('path', '') }
        'no glob' | { ObjectNode e -> e.remove('glob') }
    }

    def "FR4: the role inputs keep their own copy of the list"() {
        given:
        def changes = [EDITED]
        def inputs = RoleInputs.verdict('criteria', changes)

        when:
        changes << EDITED

        then:
        inputs.protectedChanges() == [EDITED]
    }
}
