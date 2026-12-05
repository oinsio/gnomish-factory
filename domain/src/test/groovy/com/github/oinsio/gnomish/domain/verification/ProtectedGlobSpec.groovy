package com.github.oinsio.gnomish.domain.verification

import spock.lang.Specification

/**
 * ProtectedGlob: the factory's one glob grammar (FR2 of harden-verification-integrity; design D8,
 * {@code ProtectedPathMatcher} row as amended 2026-12-04). {@code parse} answers a value or a
 * refusal with its reason; the refusal of a reserved character names the character.
 */
class ProtectedGlobSpec extends Specification {

    private static final String PATH_FORM =
    "a protected glob must be a normalized relative path with no absolute prefix and no '.'/'..' segments"

    // FR2: every form the grammar admits reads, and keeps its text
    def "FR2: the glob '#text' is read by the grammar"() {
        when:
        def parsed = ProtectedGlob.parse(text)

        then:
        parsed instanceof ProtectedGlob.Parsed.Accepted
        (parsed as ProtectedGlob.Parsed.Accepted).glob().text() == text

        where:
        text << [
            'gradlew',
            'src/test',
            'src/test/**',
            '**',
            '**/*.snap',
            'src/**/x',
            'a/**/b/**/c',
            'src/*.java',
            '*',
            'Foo?.java',
            '*/verify/**',
            'dir with space/a b',
            '.gnomish-task/**',
            'ünï/çødé'
        ]
    }

    // FR2: the path form is the shared lexical rule, refused with its one reason
    def "FR2: the glob '#text' is refused by its path form"() {
        expect:
        ProtectedGlob.parse(text) == new ProtectedGlob.Parsed.Refused(PATH_FORM)

        where:
        text << [
            '',
            '  ',
            '/etc/**',
            '../secrets/**',
            'src/../build',
            './gradlew',
            'src/test/..'
        ]
    }

    // FR2: segments are non-empty: a doubled or trailing separator is refused
    def "FR2: the glob '#text' has an empty segment and is refused"() {
        expect:
        ProtectedGlob.parse(text) == new ProtectedGlob.Parsed.Refused(
                "an empty segment is refused; segments are separated by a single '/'")

        where:
        text << [
            'src//test',
            'src/test/',
            'a/b//'
        ]
    }

    // FR2: every reserved character is refused, the refusal naming it, wherever it stands
    def "FR2: the reserved character '#character' in '#text' is refused and named"() {
        expect:
        ProtectedGlob.parse(text) == new ProtectedGlob.Parsed.Refused(
                "'${character}' is reserved in a protected glob; name such a file with '?' in its place".toString())

        where:
        text | character
        'src/[test/**' | '['
        'src/test]/**' | ']'
        '{a,b}/x' | '{'
        'a/b}' | '}'
        'a\\b' | '\\'
        'src/x/[ab]' | '['
        'a*b/c{' | '{'
    }

    // FR2: a double star must be a whole segment
    def "FR2: '**' joined to other text in '#text' is refused, naming the segment"() {
        expect:
        ProtectedGlob.parse(text) == new ProtectedGlob.Parsed.Refused(
                "'**' joined to other text in segment '${segment}' is reserved; '**' must be a whole segment".toString())

        where:
        text | segment
        '**.java' | '**.java'
        'src/a**' | 'a**'
        'src/**x/y' | '**x'
        '***' | '***'
        'a/**/b**c' | 'b**c'
    }

    // FR2: a reserved character is reported before a joined double star in the same segment
    def "FR2: the first refusal in a segment is the reserved character"() {
        expect:
        ProtectedGlob.parse('a**[') == new ProtectedGlob.Parsed.Refused(
                "'[' is reserved in a protected glob; name such a file with '?' in its place")
    }

    // FR2: two globs are one value exactly when their text is one, case included
    def "FR2: globs are equal by text, exactly"() {
        given:
        def glob = accepted('src/Test/**')

        expect:
        glob == accepted('src/Test/**')
        glob.hashCode() == 'src/Test/**'.hashCode()
        glob != accepted('src/test/**')
        !glob.equals('src/Test/**')
        !glob.equals(null)
        glob.toString() == 'src/Test/**'
    }

    private static ProtectedGlob accepted(String text) {
        (ProtectedGlob.parse(text) as ProtectedGlob.Parsed.Accepted).glob()
    }
}
