package com.github.oinsio.gnomish.app.port.git

import spock.lang.Specification

/**
 * FR12 of fix-torn-pair-read (design D11): {@link BaseRefKind} is the one owner of the full ref name
 * of a base, which every reader of a base ref asks git for in place of the short name.
 */
class BaseRefKindRefNameSpec extends Specification {

    def "FR12: the full ref name of a #kind base"() {
        expect:
        kind.fullRefName('release/1.18') == Optional.ofNullable(refName)

        where:
        kind | refName
        BaseRefKind.BRANCH | 'refs/heads/release/1.18'
        BaseRefKind.TAG | 'refs/tags/release/1.18'
        BaseRefKind.COMMIT | null
    }
}
