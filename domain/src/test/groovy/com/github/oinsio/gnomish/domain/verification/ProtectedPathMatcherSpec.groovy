package com.github.oinsio.gnomish.domain.verification

import static com.github.oinsio.gnomish.domain.verification.ChangeKind.ADDED
import static com.github.oinsio.gnomish.domain.verification.ChangeKind.DELETED
import static com.github.oinsio.gnomish.domain.verification.ChangeKind.MODIFIED

import spock.lang.Specification

/**
 * ProtectedPathMatcher: the one matcher of the law's protected paths (FR2, FR3, FR4 of
 * harden-verification-integrity; design D8, {@code ProtectedPathMatcher} row as amended
 * 2026-12-04). A path is protected when a glob matches it or one of its ancestor directories; the
 * entry names the first declared glob that did, with the path's change kind.
 */
class ProtectedPathMatcherSpec extends Specification {

    // FR2: the grammar's match table — every rule, both levels of wildcard, exact comparison
    def "FR2: '#glob' #verdict '#path'"() {
        expect:
        protects(glob, path) == expected

        where:
        glob | path || expected
        // a literal glob: the path itself, exactly
        'gradlew' | 'gradlew' || true
        'gradlew' | 'gradlew.bat' || false
        'gradlew' | 'sub/gradlew' || false
        // exact case, no folding
        'src/Test' | 'src/test/a' || false
        'Gradlew' | 'gradlew' || false
        'gradlew' | 'GRADLEW' || false
        // ** stands for zero whole segments
        '**/*.snap' | 'a.snap' || true
        'src/**/x' | 'src/x' || true
        'src/**' | 'src' || true
        // ** stands for one and many whole segments
        '**/*.snap' | 'a/b.snap' || true
        '**/*.snap' | 'a/b/c/d.snap' || true
        'src/**/x' | 'src/a/x' || true
        'src/**/x' | 'src/a/b/c/x' || true
        'a/**/b/**/c' | 'a/b/c' || true
        'a/**/b/**/c' | 'a/1/2/b/3/c' || true
        'a/**/b/**/c' | 'a/c/b' || false
        '**' | 'anything/at/all' || true
        '**/x' | 'a/xx' || false
        // ** backtracks past a segment that matched early
        '**/b/c' | 'b/x/b/c' || true
        'src/**/x/y' | 'src/x/z/x/y' || true
        // * within a segment, zero or more characters, never crossing '/'
        'src/*.java' | 'src/Foo.java' || true
        'src/*.java' | 'src/.java' || true
        'src/*.java' | 'src/a/Foo.java' || false
        'src/*.java' | 'src/Foo.javax' || false
        '*' | 'top' || true
        '*a*b' | 'xaxxb' || true
        '*a*b' | 'xaxxbc' || false
        'a*' | 'b' || false
        '*x*' | 'abc' || false
        'Foo*Bar' | 'FooBar' || true
        'Foo*Bar' | 'FooXBaz' || false
        // ? exactly one character, never '/' and never none
        'Foo?.java' | 'Foo1.java' || true
        'Foo?.java' | 'Foo.java' || false
        'Foo?.java' | 'Foo12.java' || false
        'a?b' | 'a/b' || false
        '?' | 'é' || true
        '?' | '😀' || true
        '??' | '😀' || false
        // other characters stand for themselves
        'a.b' | 'axb' || false
        'dir with space/f' | 'dir with space/f' || true
        // the ancestor rule: a glob matching a directory protects what lies beneath it
        'src/test' | 'src/test/a/FooSpec.groovy' || true
        'src/test/**' | 'src/test/a/B.groovy' || true
        'src/*' | 'src/test/a/B.groovy' || true
        'src/test' | 'src/testing/a' || false
        'src/test/a' | 'src/test' || false
        '*/verify' | 'x/verify/run.sh' || true
        verdict = expected ? 'protects' : 'does not protect'
    }

    // Scenario: verification/sealed-assets / A double star stands for no directory too
    def "FR2: a double star stands for no directory, so a root-level file is a protected change"() {
        expect:
        matcher('**/*.snap').match([
            new ChangedPath('a.snap', MODIFIED)
        ]) ==
        new ProtectedChanges([
            new ProtectedChange('a.snap', glob('**/*.snap'), MODIFIED)
        ])
    }

    // Scenario: verification/sealed-assets / A glob naming a directory protects what lies beneath it
    def "FR2: a glob naming a directory protects a file beneath it"() {
        expect:
        matcher('src/test').match([
            new ChangedPath('src/test/a/FooSpec.groovy', MODIFIED)
        ]) ==
        new ProtectedChanges([
            new ProtectedChange('src/test/a/FooSpec.groovy', glob('src/test'), MODIFIED)
        ])
    }

    // Scenario: verification/sealed-assets / A single star stays inside one segment
    def "FR2: a single star stays inside one segment, so a file one directory down is no protected change"() {
        expect:
        matcher('src/*.java').match([
            new ChangedPath('src/a/Foo.java', MODIFIED)
        ]) == new ProtectedChanges([])
    }

    // FR3, FR4: each protected path in the order changed, with the first declared glob and its kind
    def "FR3: the entries keep the change order, name the first declared glob and carry the kind"() {
        given:
        def matcher = matcher('src/test/**', 'src/**', 'gradlew')

        when:
        def changes = matcher.match([
            new ChangedPath('README.md', MODIFIED),
            new ChangedPath('gradlew', DELETED),
            new ChangedPath('src/test/FooSpec.groovy', MODIFIED),
            new ChangedPath('src/main/Foo.java', ADDED),
        ])

        then:
        changes.entries() == [
            new ProtectedChange('gradlew', glob('gradlew'), DELETED),
            new ProtectedChange('src/test/FooSpec.groovy', glob('src/test/**'), MODIFIED),
            new ProtectedChange('src/main/Foo.java', glob('src/**'), ADDED),
        ]
    }

    // FR2: a law with no globs protects nothing, and no change protects nothing
    def "FR2: no globs or no changes give no protected changes"() {
        expect:
        new ProtectedPathMatcher([]).match([
            new ChangedPath('gradlew', MODIFIED)
        ]).entries() == []
        matcher('**').match([]).entries() == []
    }

    // FR2: the matcher and the list it returns are immutable copies
    def "FR2: the matcher copies its globs and the result its entries"() {
        given:
        def globs = [glob('gradlew')]
        def matcher = new ProtectedPathMatcher(globs)
        globs.clear()

        when:
        def changes = matcher.match([
            new ChangedPath('gradlew', MODIFIED)
        ])
        changes.entries().add(new ProtectedChange('x', glob('x'), ADDED))

        then:
        changes.entries().size() == 1
        thrown(UnsupportedOperationException)
    }

    // FR4 (design D2 as amended 2026-12-04, item 2): a law with no glob protects nothing, and says so
    def "FR4: a matcher declares no glob exactly when the law declares none"() {
        expect:
        matcher(*globs).declaresNone() == none

        where:
        globs || none
        [] || true
        ['gradlew'] || false
        ['src/test', '**/*.snap'] || false
    }

    private static boolean protects(String glob, String path) {
        !matcher(glob).match([
            new ChangedPath(path, MODIFIED)
        ]).entries().isEmpty()
    }

    private static ProtectedPathMatcher matcher(String... globs) {
        new ProtectedPathMatcher(globs.collect { glob(it) })
    }

    private static ProtectedGlob glob(String text) {
        (ProtectedGlob.parse(text) as ProtectedGlob.Parsed.Accepted).glob()
    }
}
