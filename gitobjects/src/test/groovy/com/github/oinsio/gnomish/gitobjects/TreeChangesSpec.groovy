package com.github.oinsio.gnomish.gitobjects

import spock.lang.Specification

/**
 * FR3, FR4 of harden-verification-integrity: {@link TreeChanges} reads {@code diff-tree -z --raw
 * --numstat} output and refuses any record it cannot place, so a listing is whole or not at all.
 */
class TreeChangesSpec extends Specification {

    static final String A = 'a' * 40
    static final String B = 'b' * 40
    static final String Z = '0' * 40

    private static String raw(String status, String path) {
        ":100644 100644 ${A} ${B} ${status}\u0000${path}\u0000"
    }

    private static String numstat(String added, String removed, String path) {
        "${added}\t${removed}\t${path}\u0000"
    }

    def "FR3: empty output is no change"() {
        expect:
        TreeChanges.parse('') == []
    }

    def "FR3: each status maps to its kind, and the counts follow the raw list's order: #status"() {
        expect:
        TreeChanges.parse(raw(status, 'p') + numstat('4', '2', 'p')) == [
            new TreeChange('p', kind, 4, 2)
        ]

        where:
        status | kind
        'A' | TreeChange.Kind.ADDED
        'M' | TreeChange.Kind.MODIFIED
        'T' | TreeChange.Kind.MODIFIED
        'D' | TreeChange.Kind.DELETED
    }

    def "FR3: two paths keep git's order, and a binary dash counts zero"() {
        expect:
        TreeChanges.parse(raw('A', 'one') + raw('D', 'two') + numstat('-', '-', 'one') + numstat('0', '7', 'two')) == [
            new TreeChange('one', TreeChange.Kind.ADDED, 0, 0),
            new TreeChange('two', TreeChange.Kind.DELETED, 0, 7),
        ]
    }

    def "FR3: a path that starts with a colon is still a path, not a header"() {
        expect:
        TreeChanges.parse(raw('A', ':odd') + numstat('1', '0', ':odd')) == [
            new TreeChange(':odd', TreeChange.Kind.ADDED, 1, 0)
        ]
    }

    def "FR3: a record it cannot place is refused: #why"() {
        when:
        TreeChanges.parse(output)

        then:
        thrown(GitObjectsException)

        where:
        why | output
        'a raw header with no path' | ":100644 100644 ${A} ${B} M"
        'a malformed raw header' | ":100644 ${A} M\u0000p\u0000" + numstat('1', '1', 'p')
        'a rename status' | ":100644 100644 ${A} ${B} R100\u0000p\u0000" + numstat('1', '1', 'p')
        'an unknown status' | raw('X', 'p') + numstat('1', '1', 'p')
        'a numstat for another path' | raw('M', 'p') + numstat('1', '1', 'q')
        'a malformed numstat' | raw('M', 'p') + 'one\ttwo\tp\u0000'
        'a numstat with no raw record' | numstat('1', '1', 'p')
        'a raw record with no numstat' | raw('M', 'p') + raw('A', 'q') + numstat('1', '1', 'p')
        'raw records and no numstat at all' | raw('M', 'p')
        'a numstat past the raw list' | raw('M', 'p') + numstat('1', '1', 'p') + numstat('1', '1', 'p')
    }
}
