package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.verification.ChangeKind
import com.github.oinsio.gnomish.domain.verification.ProtectedChange
import com.github.oinsio.gnomish.domain.verification.ProtectedChanges
import com.github.oinsio.gnomish.domain.verification.ProtectedGlob
import spock.lang.Specification

/**
 * FR4, NFR-O1 of harden-verification-integrity (design D3): the domain's protected changes in the wire
 * form a {@code verdict} request carries them. The two change-kind vocabularies are a declared pair with
 * no shared classpath; every kind of either side has exactly one counterpart of the same name on the
 * other, and the wire token the contract writes reads back as that kind (testing.md, "Every wire
 * vocabulary has a round-trip spec").
 */
class ProtectedChangesWireSpec extends Specification {

    static ProtectedGlob glob(String text) {
        (ProtectedGlob.parse(text) as ProtectedGlob.Parsed.Accepted).glob()
    }

    def "FR4: the domain's #kind is the contract's kind of the same name, and its token reads back as it"() {
        when:
        def wire = ProtectedChangesWire.kind(kind)

        then:
        wire.name() == kind.name()
        com.github.oinsio.gnomish.executorcontract.ChangeKind.fromWire(wire.wire()) == Optional.of(wire)

        where:
        kind << ChangeKind.values()
    }

    def "FR4: every kind on the wire has a domain counterpart, so neither side holds a kind the other lacks"() {
        expect:
        ChangeKind.values().collect { ProtectedChangesWire.kind(it) } as Set ==
        com.github.oinsio.gnomish.executorcontract.ChangeKind.values() as Set
    }

    def "FR4: each protected change becomes one entry, in order, with the glob's text"() {
        given:
        def changes = new ProtectedChanges([
            new ProtectedChange('config/t.yaml', glob('config/**'), ChangeKind.MODIFIED),
            new ProtectedChange('gradlew', glob('gradlew'), ChangeKind.DELETED)
        ])

        expect:
        ProtectedChangesWire.of(changes) == [
            new com.github.oinsio.gnomish.executorcontract.ProtectedChange('config/t.yaml', 'config/**',
            com.github.oinsio.gnomish.executorcontract.ChangeKind.MODIFIED),
            new com.github.oinsio.gnomish.executorcontract.ProtectedChange('gradlew', 'gradlew',
            com.github.oinsio.gnomish.executorcontract.ChangeKind.DELETED)
        ]
        ProtectedChangesWire.of(new ProtectedChanges([])) == []
    }
}
