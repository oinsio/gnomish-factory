package com.github.oinsio.gnomish.adapter.git

import spock.lang.Specification

/**
 * FR13 of tighten-spec-contract (design D13, amended 2026-10-13): one ref transaction as a value —
 * the {@code update-ref --stdin} script, every ref under {@code start} … {@code prepare}/{@code
 * commit}, the compare-and-swap only where an expected tip is given.
 *
 * <p>FR5 of fix-torn-pair-read (design D4): a transaction may also verify refs it does not move.
 */
class RefTransactionSpec extends Specification {

    def "FR13: the script moves every ref in order, between start and the two-phase close"() {
        given:
        def transaction = new RefTransaction([
            new RefTransaction.Update('refs/heads/gnomish/T-1', '1' * 40, '2' * 40),
            new RefTransaction.Update('refs/gnomish-factory/T-1', '1' * 40, null),
        ])

        expect:
        new String(transaction.script(), 'UTF-8') ==
                "start\nupdate refs/heads/gnomish/T-1 ${'1' * 40} ${'2' * 40}\nupdate refs/gnomish-factory/T-1 ${'1' * 40}\nprepare\ncommit\n"
        RefTransaction.ARGV == ['update-ref', '--stdin']
    }

    def "a transaction that moves nothing is refused, and its list is its own"() {
        when:
        new RefTransaction([])

        then:
        thrown(IllegalArgumentException)

        when:
        def updates = [
            new RefTransaction.Update('refs/heads/x', '1' * 40, null)
        ]
        def transaction = new RefTransaction(updates)
        updates.clear()

        then:
        transaction.updates().size() == 1
    }

    // FR13: the script is line-oriented, so a value that is not one ref or one object id could add
    //     a command of its own; an update refuses any such value before a script is built.
    def "FR13: an update whose #part is not well-formed is refused (#value)"() {
        when:
        new RefTransaction.Update(ref, commit, expected)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message.startsWith("the ${part} of a ref-transaction update")

        where:
        part | value | ref | commit | expected
        'new commit' | 'a command after a newline' | 'refs/heads/gnomish/T-1' | ('1' * 40) + '\ndelete refs/heads/main' | null
        'new commit' | 'not hex' | 'refs/heads/gnomish/T-1' | 'g' * 40 | null
        'new commit' | 'a short id' | 'refs/heads/gnomish/T-1' | '1' * 39 | null
        'expected tip' | 'a command after a newline' | 'refs/heads/gnomish/T-1' | '1' * 40 | ('2' * 40) + '\nupdate refs/x ' + ('3' * 40)
        'ref' | 'a space' | 'refs/heads/gnomish/T-1 refs/x' | '1' * 40 | null
        'ref' | 'a newline' | 'refs/heads/x\ndelete refs/y' | '1' * 40 | null
        'ref' | 'no refs/ prefix' | 'HEAD' | '1' * 40 | null
        'ref' | 'a tab' | 'refs/heads/x\ty' | '1' * 40 | null
        'ref' | 'a DEL' | 'refs/heads/x\u007fy' | '1' * 40 | null
        'ref' | 'nothing after refs/' | 'refs/' | '1' * 40 | null
    }

    def "FR13: SHA-256 ids, a deletion and an absent precondition are well-formed"() {
        expect:
        new RefTransaction.Update('refs/gnomish-factory/T-1', '1' * 64, '2' * 64).ref() == 'refs/gnomish-factory/T-1'
        RefTransaction.Update.deletion('refs/gnomish-factory/T-1', '2' * 40).newCommit() == '0' * 40
        new RefTransaction.Update('refs/heads/gnomish/T-1', '1' * 40, null).expectedTip() == null
    }

    def "FR5: a creation expects absence in the width of the repository's object ids (#width)"() {
        given:
        def commit = 'a' * width

        expect:
        RefTransaction.creation('refs/heads/x', commit) == new RefTransaction.Update('refs/heads/x', commit, '0' * width)
        RefTransaction.move(Optional.empty(), 'refs/heads/x', commit) == RefTransaction.creation('refs/heads/x', commit)
        RefTransaction.move(Optional.of('b' * width), 'refs/heads/x', commit) == new RefTransaction.Update('refs/heads/x', commit, 'b' * width)

        where:
        width << [40, 64]
    }

    // FR5: the refs a transaction only checks stand before the refs it moves.
    def "FR5: verifications of a named commit and of absence are written before the updates"() {
        given:
        def transaction = new RefTransaction([
            new RefTransaction.Update('refs/heads/gnomish/T-1', '1' * 40, '0' * 40)
        ], [
            new RefTransaction.Verification.Names('refs/gnomish-factory/T-1', '2' * 40),
            new RefTransaction.Verification.Absent('refs/gnomish-factory/T-2', '1' * 40),
        ])

        expect:
        new String(transaction.script(), 'UTF-8') == """\
            start
            verify refs/gnomish-factory/T-1 ${'2' * 40}
            verify refs/gnomish-factory/T-2 ${'0' * 40}
            update refs/heads/gnomish/T-1 ${'1' * 40} ${'0' * 40}
            prepare
            commit
            """.stripIndent()
    }

    // FR5: git refuses a zero id of the wrong width, so absence takes its width from an id of the
    //     same repository.
    def "FR5: absence is written in the width of the repository's object ids (#width)"() {
        given:
        def transaction = new RefTransaction([
            new RefTransaction.Update('refs/heads/x', 'a' * width, null)
        ], [
            new RefTransaction.Verification.Absent('refs/heads/y', 'a' * width)
        ])

        expect:
        new String(transaction.script(), 'UTF-8').readLines()[1] == "verify refs/heads/y ${'0' * width}"

        where:
        width << [40, 64]
    }

    def "FR5: a transaction of verifications alone is refused, and the verification list is its own"() {
        given:
        def verifications = [
            new RefTransaction.Verification.Names('refs/heads/y', '2' * 40)
        ]

        when:
        new RefTransaction([], verifications)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message == 'a ref transaction moves at least one ref'

        when:
        def transaction = new RefTransaction([
            new RefTransaction.Update('refs/heads/x', '1' * 40, null)
        ], verifications)
        verifications.clear()

        then:
        transaction.verifications().size() == 1
    }

    def "FR5: a verification of a commit whose #part is not well-formed is refused (#value)"() {
        when:
        new RefTransaction.Verification.Names(ref, commit)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message.startsWith("the ${part} of a ref-transaction verification")

        where:
        part | value | ref | commit
        'commit' | 'a command after a newline' | 'refs/heads/x' | ('1' * 40) + '\ndelete refs/heads/main'
        'commit' | 'a short id' | 'refs/heads/x' | '1' * 39
        'commit' | 'zeros, which mean absence' | 'refs/heads/x' | '0' * 40
        'commit' | 'zeros of SHA-256' | 'refs/heads/x' | '0' * 64
        'ref' | 'a newline' | 'refs/heads/x\ndelete refs/y' | '1' * 40
        'ref' | 'no refs/ prefix' | 'HEAD' | '1' * 40
    }

    def "FR5: a verification of absence whose #part is not well-formed is refused (#value)"() {
        when:
        new RefTransaction.Verification.Absent(ref, objectId)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message.startsWith("the ${part} of a ref-transaction verification")

        where:
        part | value | ref | objectId
        'object id' | 'a short id' | 'refs/heads/x' | '1' * 39
        'object id' | 'nothing' | 'refs/heads/x' | ''
        'ref' | 'a newline' | 'refs/heads/x\ndelete refs/y' | '1' * 40
        'ref' | 'no refs/ prefix' | 'HEAD' | '1' * 40
    }
}
