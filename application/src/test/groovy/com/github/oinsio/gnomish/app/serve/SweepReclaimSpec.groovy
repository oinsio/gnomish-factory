package com.github.oinsio.gnomish.app.serve

import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepOwnership
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR14 of harden-verification-integrity (design D17): a run's leftover reclaim is one pass of the
 * sweep over the run's clone, judged by the ownership the command handed it.
 */
class SweepReclaimSpec extends Specification {

    def "a reclaim runs one sweep pass over the run's clone with the command's ownership"() {
        given:
        def pass = Mock(SandboxLifecyclePass)
        def ownership = Mock(SweepOwnership)
        def clone = Path.of('/srv/clone')

        when:
        new SweepReclaim(pass, clone, ownership).reclaim()

        then:
        1 * pass.run(clone, ownership)
        0 * _
    }
}
