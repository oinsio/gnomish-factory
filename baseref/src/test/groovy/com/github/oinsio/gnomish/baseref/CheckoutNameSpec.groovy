package com.github.oinsio.gnomish.baseref

import spock.lang.Specification

/**
 * FR12 of fix-torn-pair-read (design D11): {@code HEAD} names what a clone has checked out and never a
 * branch or a tag. The grammar of a ref name lets the word through, so the rule stands beside it.
 */
class CheckoutNameSpec extends Specification {

    def "FR12: HEAD is the name of a checkout, although it is a well-formed ref name"() {
        expect:
        CheckoutName.matches('HEAD')
        CheckoutName.violation('HEAD').get().startsWith("must not be 'HEAD', which names the checkout of a clone")
        RefNameSyntax.refNameViolation('HEAD').empty
    }

    // Exactly the one word: a ref store tells these names from HEAD, and origin may hold a base of each.
    def "FR12: #name is not the name of a checkout"() {
        expect:
        !CheckoutName.matches(name)
        CheckoutName.violation(name).empty

        where:
        name << [
            'main',
            'head',
            'HEADS',
            'release/HEAD',
            'HEAD/1'
        ]
    }
}
