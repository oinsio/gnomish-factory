package com.github.oinsio.gnomish.app.port.check

import com.github.oinsio.gnomish.executorcontract.Executor
import spock.lang.Specification

/**
 * FR3, FR11 of migrate-verify-to-executor-contract (design D11 as amended 2026-11-14): a bound check
 * names its executor, the executor's adoption role when it takes one, and the release of the environment it was bound in; an executor bound in no
 * environment of its own releases nothing and reads no denial, and no required member may be missing
 * (FR14 of fix-egress-denial-channel, design D14: every binding names its read of a try's denials).
 */
class BoundCheckSpec extends Specification {

    def "FR11: an unboxed executor is bound with a release that does nothing"() {
        given:
        def executor = Stub(Executor)

        when:
        def bound = BoundCheck.unboxed(executor)
        bound.release().run()

        then:
        bound.executor().is(executor)
        bound.adoption() == null
        bound.denials().read() == []
        noExceptionThrown()
    }

    def "FR14: the read of an executor bound in no guarded environment answers no denial"() {
        expect:
        TryDenials.NONE.read() == []
    }

    def "FR11: a bound check refuses a missing #member"() {
        when:
        new BoundCheck(executor, null, release, denials)

        then:
        def refused = thrown(NullPointerException)
        refused.message == member

        where:
        member | executor | release | denials
        'executor' | null | ({ -> } as Runnable) | TryDenials.NONE
        'release' | ([:] as Executor) | null | TryDenials.NONE
        'denials' | ([:] as Executor) | ({ -> } as Runnable) | null
    }
}
