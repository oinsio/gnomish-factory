package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.ObjectKind.CONTAINER
import static com.github.oinsio.gnomish.sandbox.environment.ObjectKind.VOLUME

import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepStamp
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * The verdict a pass emits names the stamp it judged (UX4 of harden-verification-integrity;
 * {@link SweepVerdictEmitter}): the instance and the claim epoch read off the object's own labels,
 * beside its role — this instance's, another instance's, a probe's with no epoch, and none for an
 * object created before the stamp. The log line and the ledger line render this one value.
 */
class SweepVerdictStampSpec extends SandboxLifecycleMatrixSpecBase {

    // Scenario: sandbox/sandbox-lifecycle / A sweep action names the stamp it judged
    def "UX4: the #what's verdict names its role and the stamp it was judged by"() {
        when:
        pass([object], ownership)

        then:
        verdicts.size() == 1
        verdicts[0].objectName() == object.name
        verdicts[0].role() == role
        verdicts[0].stamp() == stamp
        !verdicts[0].reason().isBlank()

        where:
        what | object | ownership | role | stamp
        'leftover round box' | stamped('gnomish-box-k1', CONTAINER, 'main', 'k1', up()) | OwnershipFixture.holding() |
                'main-box' | new SweepStamp(UntrustedText.subprocess(OwnershipFixture.THIS.value()), new ClaimEpoch(EPOCH))
        'guard of another instance' | others('gnomish-guard-k1', CONTAINER, 'guard', 'k1', up()) |
                OwnershipFixture.asOther([]) |
                'guard' | new SweepStamp(UntrustedText.subprocess(OwnershipFixture.OTHER.value()), new ClaimEpoch(EPOCH))
        'taskless probe' | probe('brave_curie', CONTAINER) | OwnershipFixture.holding() |
                'probe' | new SweepStamp(UntrustedText.subprocess(OwnershipFixture.THIS.value()), null)
        'unstamped volume' | unstamped('gnomish-vol-k1', VOLUME, 'main', 'k1', [:]) | OwnershipFixture.holding() |
        'main-box' | SweepStamp.NONE
    }
}
