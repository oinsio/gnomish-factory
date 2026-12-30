package com.github.oinsio.gnomish.domain.engine

import spock.lang.Specification

/**
 * FR13 of add-signal-transitions (design D10 as amended during task 8.1): the fingerprint of a finding.
 * It is the same exactly when the rule, the artifact and the symbol are, a finding with no rule has
 * none, and its value is pinned here, since a recorded fingerprint is compared with a later one.
 */
class FindingFingerprintSpec extends Specification {

    // The values were computed outside this code: SHA-256 of the version 1 as four bytes, then of each
    //     text its length in UTF-8 bytes as four bytes and the bytes, an absent text as the length -1.
    def "FR13: the fingerprint of #what is pinned, so a changed computation needs a new version number"() {
        expect:
        fingerprint(rule, artifact, symbol).value() == value

        where:
        what | rule | artifact | symbol || value
        'a rule with a place' | 'missing-null-check' | 'src/Foo.java' | 'Foo.load' || '7926e60bbdb5163f032b65c5a0c746a489d13497b6fcc14ddff044fcd9bdc203'
        'a rule alone' | 'no-changelog' | null | null || '1e612a1a917f742426c65660a3fd098c00875dfc53d0ea9eeadb26e34f151e73'
        'texts beyond ASCII' | 'правило' | 'src/Файл.java' | null || 'b869888b53d9ef4c6397f6a47920aabf75b91e6ff0dbab57b7c4f4e9df03c938'
    }

    def "FR13: a finding whose rule is #what has no fingerprint"() {
        expect:
        FindingFingerprint.of(Optional.ofNullable(rule), Optional.of('src/Foo.java'), Optional.of('Foo.load')) == Optional.empty()

        where:
        what | rule
        'absent' | null
        'empty' | ''
        'blank' | ' \t'
    }

    def "FR13: a blank artifact or symbol counts as an absent one"() {
        expect:
        fingerprint('r', blank, 'Foo.load') == fingerprint('r', null, 'Foo.load')
        fingerprint('r', 'src/Foo.java', blank) == fingerprint('r', 'src/Foo.java', null)

        where:
        blank << ['', ' \t']
    }

    def "FR13: findings that differ in #what have two fingerprints"() {
        when:
        def prints = [one, other].collect {
            fingerprint(it[0], it[1], it[2])
        }

        then:
        prints[0] != prints[1]
        prints[0].value() != prints[1].value()

        where:
        what | one | other
        'the rule' | ['r1', 'a', 's'] | ['r2', 'a', 's']
        'the artifact' | ['r', 'a', 's'] | ['r', 'b', 's']
        'the symbol' | ['r', 'a', 'Foo.load'] | ['r', 'a', 'Bar.load']
        'where the rule ends and the artifact starts' | ['a', 'bc', null] | ['ab', 'c', null]
        'where the artifact ends and the symbol starts' | ['r', 'ab', 'c'] | ['r', 'a', 'bc']
        'which of two texts is absent' | ['r', 'x', null] | ['r', null, 'x']
        'an artifact that is the root directory and none' | ['r', '.', null] | ['r', null, null]
        'the part of a compound rule after its slash' | ['CA5350/md5', 'a', 's'] | ['CA5350/sha1', 'a', 's']
        'the case of a letter' | ['r', 'src/Foo.java', 's'] | ['r', 'src/foo.java', 's']
    }

    def "FR13: the artifact #written is compared as #read"() {
        expect:
        fingerprint('r', written, null) == fingerprint('r', read, null)

        where:
        written | read
        './src/Foo.java' | 'src/Foo.java'
        'src/./Foo.java' | 'src/Foo.java'
        '././src/././Foo.java' | 'src/Foo.java'
        'src/.' | 'src/'
        '/./src' | '/src'
        'file:///a/./b' | 'file:///a/b'
    }

    def "FR13: the artifact #written is not compared as #other"() {
        expect:
        fingerprint('r', written, null) != fingerprint('r', other, null)

        where:
        written | other
        'src/../Foo.java' | 'Foo.java'
        '../Foo.java' | 'Foo.java'
        'src/Foo.java/..' | 'src/'
        '.gitignore' | 'gitignore'
        'a/.b' | 'a/b'
        'a./b' | 'a/b'
        'a/b.' | 'a/b'
        'a/.../b' | 'a/b'
        'src/%2E/Foo.java' | 'src/Foo.java'
        'src/My%20Foo.java' | 'src/My Foo.java'
        'src//Foo.java' | 'src/Foo.java'
        'src\\Foo.java' | 'src/Foo.java'
    }

    def "FR13: dots of a rule and of a symbol are left as written"() {
        expect:
        fingerprint('./r', null, null) != fingerprint('r', null, null)
        fingerprint('r', null, './s') != fingerprint('r', null, 's')
    }

    def "FR14: two fingerprints of the same finding are one value"() {
        given:
        def one = fingerprint('r', 'src/Foo.java', 's')
        def same = fingerprint('r', './src/Foo.java', 's')

        expect:
        !one.is(same)
        one == same
        one.hashCode() == same.hashCode()
        one.hashCode() != fingerprint('r', 'src/Bar.java', 's').hashCode()
        ([one, same] as Set).size() == 1
        !one.equals(one.value())

        and: 'it prints as its value, which holds nothing of the finding\'s texts'
        one.toString() == one.value()
        one.value() ==~ /[0-9a-f]{64}/
    }

    def "FR13: a recorded value reads back as the fingerprint it was written from"() {
        given:
        def written = fingerprint('r', 'src/Foo.java', 's')

        expect:
        FindingFingerprint.recorded(written.value()) == written
    }

    def "FR13: a recorded value that is #what is refused, and the refusal does not repeat it"() {
        when:
        FindingFingerprint.recorded(value)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'a fingerprint is 64 lower-case hexadecimal digits'

        where:
        what | value
        'empty' | ''
        'one digit short' | 'a' * 63
        'one digit long' | 'a' * 65
        'in upper case' | 'A' * 64
        'no hexadecimal number' | 'g' * 64
        'followed by a line break' | 'a' * 64 + '\n'
    }

    private static FindingFingerprint fingerprint(String rule, String artifact, String symbol) {
        FindingFingerprint.of(Optional.ofNullable(rule), Optional.ofNullable(artifact), Optional.ofNullable(symbol)).orElseThrow()
    }
}
