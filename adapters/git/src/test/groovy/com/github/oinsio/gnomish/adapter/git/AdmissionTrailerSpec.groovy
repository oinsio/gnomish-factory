package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading
import com.github.oinsio.gnomish.domain.branch.TipRelation
import spock.lang.Specification

/**
 * FR22 of harden-verification-integrity (design D27): the admission commit's trailer names the
 * registered commit the foreign range stood on and the tip it ended at, inside the message's trailer
 * block, so git reads it beside the claim-epoch trailer; a reading with no range above its register
 * takes no admission.
 */
class AdmissionTrailerSpec extends Specification {

    static final String REGISTER = 'a' * 40
    static final String TIP = 'b' * 40

    private static RegisterReading above() {
        new RegisterReading(TIP, Optional.of(new RegisteredCommit(REGISTER)), new TipRelation.AboveRegister(REGISTER, TIP))
    }

    def "FR22: the trailer opens a trailer block after a bare subject"() {
        expect:
        AdmissionTrailer.append('gnomish: task admitted', above()) ==
                "gnomish: task admitted\n\nGnomish-Admitted-Range: ${REGISTER}..${TIP}"
    }

    def "FR22: the trailer joins the trailer block a stamped message already has"() {
        expect:
        AdmissionTrailer.append('gnomish: task admitted\n\nGnomish-Claim-Epoch: 7', above()) ==
                "gnomish: task admitted\n\nGnomish-Claim-Epoch: 7\nGnomish-Admitted-Range: ${REGISTER}..${TIP}"
    }

    def "FR22: a reading with nothing above its register takes no admission"() {
        given:
        def reading = new RegisterReading(REGISTER, Optional.of(new RegisteredCommit(REGISTER)), new TipRelation.AtRegister())

        when:
        AdmissionTrailer.append('gnomish: task admitted', reading)

        then:
        def refused = thrown(IllegalStateException)
        refused.message.contains('an admission closes a range above the register')
    }
}
