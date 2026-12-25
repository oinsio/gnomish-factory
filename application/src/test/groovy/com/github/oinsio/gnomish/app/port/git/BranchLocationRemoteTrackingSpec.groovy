package com.github.oinsio.gnomish.app.port.git

import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR20 of harden-verification-integrity (design D24): a remote-tracking location says whether the
 * locate's own touchpoint fetch observed origin, so a reader that may only show a stale copy can
 * tell it from one a write path may act on.
 */
class BranchLocationRemoteTrackingSpec extends Specification {

    def "FR20: a tracking location is observed exactly when its fetch landed origin's tip — #origin"() {
        expect:
        new BranchLocation.RemoteTracking(read).observed() == observed

        where:
        origin | read | observed
        'observed' | new BranchLocation.OriginRead.Observed('a' * 40, Optional.of('b' * 40)) | true
        'observed without a register' | new BranchLocation.OriginRead.Observed('a' * 40, Optional.empty()) | true
        'unobserved' | new BranchLocation.OriginRead.Unobserved('refs/remotes/origin/gnomish/T-1', UntrustedText.factory('down')) | false
        'undelivered' | new BranchLocation.OriginRead.Undelivered('refs/remotes/origin/gnomish/T-1', UntrustedText.factory('bad object')) | false
    }
}
