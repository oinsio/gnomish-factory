package com.github.oinsio.gnomish.sandbox

import java.nio.charset.StandardCharsets
import spock.lang.Specification

/**
 * FR1, NFR-C1 of harden-verification-integrity: the tree a seal writes, and the directory it hands
 * back. A tree holds relative name paths only, copies its bytes in and out, and lists its paths in
 * order; a law directory is absolute and names its one variable.
 */
class SealedTreeSpec extends Specification {

    def "FR1: a tree lists its paths in order and hands out copies of its bytes"() {
        given:
        byte[] bytes = 'one'.getBytes(StandardCharsets.UTF_8)
        def tree = SealedTree.of(['b/two': 'two'.bytes, 'a': bytes])

        when: 'the caller changes its own array, and then the copy it was handed'
        bytes[0] = (byte) 'X'
        tree.content('a')[0] = (byte) 'Y'

        then:
        tree.paths() as List == ['a', 'b/two']
        tree.content('a') == 'one'.bytes
    }

    def "FR1: the paths a caller is handed are its own copy"() {
        given:
        def tree = SealedTree.of(['a': new byte[0]])

        when:
        tree.paths().add('planted')

        then:
        tree.paths() as List == ['a']
    }

    def "a tree holds no file it was not given"() {
        when:
        SealedTree.of([:]).content('a')

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("'a'")
    }

    def "FR1: a path that is no relative name sequence is refused (#label)"() {
        when:
        SealedTree.of([(path): new byte[0]])

        then:
        def e = thrown(IllegalArgumentException)
        e.message.startsWith('not a relative tree path')

        where:
        label | path
        'empty' | ''
        'absolute' | '/etc/passwd'
        'a line break' | 'a\nb'
        'a NUL' | 'a\u0000b'
        'a leading line break' | '\na'
        'a leading NUL' | '\u0000a'
        'a parent segment' | 'a/../b'
        'a dot segment' | './a'
        'an empty segment' | 'a//b'
        'a trailing slash' | 'a/'
    }

    def "FR1: a path that is also another path's directory is refused"() {
        when:
        SealedTree.of(['verify': 'x'.bytes, 'verify/run.sh': 'y'.bytes])

        then:
        def e = thrown(IllegalArgumentException)
        e.message == "a tree path is also a directory of the tree: 'verify'"
    }

    def "FR1: a path sharing only a prefix with another is no directory of it"() {
        expect:
        SealedTree.of(['verify': 'x'.bytes, 'verify-more/run.sh': 'y'.bytes]).paths().size() == 2
    }

    def "NFR-S1: a law directory is an absolute path, named by its one variable"() {
        expect:
        new LawDir('/gnomish/scratch/law').environment() == [GNOMISH_LAW_DIR: '/gnomish/scratch/law']
        LawDir.VARIABLE == 'GNOMISH_LAW_DIR'

        when:
        new LawDir('scratch/law')

        then:
        thrown(IllegalArgumentException)
    }
}
