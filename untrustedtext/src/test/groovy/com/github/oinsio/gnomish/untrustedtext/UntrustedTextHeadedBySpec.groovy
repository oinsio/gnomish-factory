package com.github.oinsio.gnomish.untrustedtext

import spock.lang.Specification

/**
 * FR11 of add-decision-arbiter (design D13): a failure's reason is opened with its infrastructure
 * reason's token ("environment: …"). The head is the factory's own words, but the text after it is
 * whatever the reason carried, so the carrier keeps that text's family: a transformation of carried
 * text returns the carrier, as {@link UntrustedText#cappedTo} does, and no text leaves it.
 */
class UntrustedTextHeadedBySpec extends Specification {

    def "the head is written before the text, which keeps its #provenance family"() {
        when:
        def headed = carrier.headedBy('no-result: ')

        then:
        headed.raw() == 'no-result: exited 3\nboom'
        headed.provenance() == provenance
        carrier.raw() == 'exited 3\nboom'

        where:
        carrier | provenance
        UntrustedText.subprocess('exited 3\nboom') | Provenance.SUBPROCESS
        UntrustedText.manifest('exited 3\nboom') | Provenance.MANIFEST
        UntrustedText.factory('exited 3\nboom') | Provenance.FACTORY
    }
}
