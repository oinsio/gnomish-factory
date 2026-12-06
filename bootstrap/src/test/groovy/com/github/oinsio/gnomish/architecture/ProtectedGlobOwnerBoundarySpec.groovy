package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.ModuleBuildFile
import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * FR2 of harden-verification-integrity (design D8, {@code ProtectedPathMatcher} row as amended
 * 2026-12-04): the factory owns its glob grammar. {@code ProtectedGlob} in {@code domain/verification}
 * reads a glob and {@code ProtectedPathMatcher} matches with it; no production file reaches for the
 * JDK's file-system glob instead, whose dialect missed paths a law author expects protected
 * ({@code **}/{@code *.java} against a root-level file, {@code src/**}/{@code x} against
 * {@code src/x}, {@code src/test} against what lies beneath it) and depends on the default file
 * system of the machine the factory runs on.
 *
 * <p><b>The shapes.</b> The type name {@code PathMatcher} as a whole word (so the owner's
 * {@code ProtectedPathMatcher} is not one), a {@code getPathMatcher(} call, and a string literal
 * opening with the JDK's {@code glob:} syntax prefix. There is no exemption.
 *
 * <p>The whole production tree is scanned, {@code build-logic} and {@code :test-fixtures}
 * included, comments stripped; the scan is asserted to reach every module {@code settings.gradle}
 * includes that holds production Java, so a mis-rooted scan fails instead of passing vacuously.
 */
class ProtectedGlobOwnerBoundarySpec extends Specification {

    /** A mis-read {@code settings.gradle} would make the reach check pass over no module. */
    static final int KNOWN_MODULES_WITH_JAVA = 20

    /**
     * The one construction site of the law's matcher: the run's assembly, which hands it to both readers
     * (tasks 7.3, 7.4 of harden-verification-integrity).
     */
    static final String SELECTOR = 'bootstrap/src/main/java/com/github/oinsio/gnomish/app/ExecutorAdapterSelector.java'

    /** The one holder of the matcher beside its owner: the step from a listing to its protected changes. */
    static final String HOLDER = 'application/src/main/java/com/github/oinsio/gnomish/app/port/git/ProtectedAttemptChanges.java'

    static final String OWNER_PACKAGE = 'domain/src/main/java/com/github/oinsio/gnomish/domain/verification/'

    static final String SHAPES = /\bPathMatcher\b|\bgetPathMatcher\s*\(|"glob:/

    // FR2, D8: no production file matches paths by the JDK's glob
    def "FR2: no production file spells PathMatcher, getPathMatcher( or a glob: pattern"() {
        given: 'every production source, comments stripped'
        def tree = productionCode()

        expect: 'the scan really reached the tree'
        tree.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES

        and: 'it reached every module that holds production Java, and the module list was read'
        modulesWithJava().size() >= KNOWN_MODULES_WITH_JAVA
        modulesWithJava().findAll { prefix ->
            !tree.keySet().any { it.startsWith(prefix) }
        } == []

        and: 'no file spells the JDK glob'
        offenders(tree) == []
    }

    // FR2: a planted matcher over the JDK glob is reported by the same verdict
    def "FR2: a planted source matching by the JDK glob is reported"() {
        given:
        def planted = '''
            final class PlantedMatcher {
                boolean protects(String glob, java.nio.file.Path path) {
                    return path.getFileSystem().getPathMatcher("glob:" + glob).matches(path);
                }
            }
        '''
        def path = 'adapters/src/main/java/com/github/oinsio/gnomish/adapter/check/PlantedMatcher.java'
        def tree = productionCode() + [(path): RepoSourceTree.stripComments(planted)]

        expect:
        offenders(tree) == [path]
    }

    // FR3, FR4, D3, D8 (tasks 7.3, 7.4): the law's matcher is built once per run, over the law model's
    //     ProtectedGlob values, at the run's assembly, which hands it to the diff-scope built-in and to the
    //     verdict request assembly alike
    def "FR3, FR4, D8: the law's matcher is constructed only at the run's assembly, from the law model's globs"() {
        given:
        def tree = productionCode()

        expect:
        tree.containsKey(SELECTOR)
        tree.findAll { path, code ->
            code =~ /new\s+ProtectedPathMatcher\s*\(/
        }.keySet().sort() == [SELECTOR]
        tree[SELECTOR] =~ /new\s+ProtectedPathMatcher\s*\(\s*definition\.protectedGlobs\(\)\s*\)/
    }

    // FR3, FR4, D3, D8 (task 7.4): outside its own package the matcher is named only where it is built and
    //     where it is held with the run's attempt changes, so every reader takes a listing to its protected
    //     changes through that holder's one step, and no reader matches on its own
    def "FR3, FR4, D8: no production file but the assembly and the attempt-changes holder names the matcher"() {
        given:
        def tree = productionCode()

        expect:
        tree.containsKey(HOLDER)
        tree.findAll { path, code ->
            !path.startsWith(OWNER_PACKAGE) && code =~ /\bProtectedPathMatcher\b/
        }.keySet().sort() == [HOLDER, SELECTOR].sort()
    }

    // The detector is the gate: every spelling of the JDK glob is found, the owner's name is not
    def "the detector: #shape"() {
        expect:
        spells(RepoSourceTree.stripComments(source)) == detected

        where:
        shape | source || detected
        'the JDK type' | 'java.nio.file.PathMatcher m = null;' || true
        'the imported type' | 'import java.nio.file.PathMatcher;' || true
        'the factory call' | 'var m = fs.getPathMatcher(pattern);' || true
        'the glob syntax prefix' | 'var p = "glob:" + glob;' || true
        'the regex prefix alone' | 'var p = "regex:" + glob;' || false
        'the owner\'s matcher' | 'var m = new ProtectedPathMatcher(globs);' || false
        'the owner\'s grammar' | 'var g = ProtectedGlob.parse(text);' || false
        'a mention in a comment' | '// java.nio.file.PathMatcher\nvar x = 1;' || false
    }

    /** Every production source by its relative path, comments stripped. */
    private static Map<String, String> productionCode() {
        RepoSourceTree.productionSources().collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    /** The {@code src/main/} prefix of every included module that holds production Java. */
    private static List<String> modulesWithJava() {
        ModuleBuildFile.includedProjects().collect {
            it.replaceFirst(/^:/, '').replace(':', '/') + '/src/main/'
        }
        .findAll { prefix ->
            RepoSourceTree.repoRoot().resolve(prefix + 'java').toFile().isDirectory()
        }
    }

    /** The files that spell the JDK glob. */
    private static List<String> offenders(Map<String, String> codeByPath) {
        codeByPath.findAll { path, code -> spells(code) }.keySet().sort()
    }

    private static boolean spells(String code) {
        code =~ SHAPES
    }
}
