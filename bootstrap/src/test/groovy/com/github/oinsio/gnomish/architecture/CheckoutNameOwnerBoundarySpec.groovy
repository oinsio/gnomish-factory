package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * FR12 of fix-torn-pair-read (design D11): the rule that {@code HEAD} names a clone's checkout and never a
 * branch or a tag has one owner, {@code CheckoutName} in {@code :baseref}. A second comparison with the
 * word is a second copy of the rule, and two copies drift: before the owner existed, the default branch
 * was held to the rule and the base a task names was not.
 *
 * <p>The scan looks for the comparison, not for the word. Many places give the word to git as a revision
 * to read, and that judges no name of a base.
 */
class CheckoutNameOwnerBoundarySpec extends Specification {

    /** Every file that may compare a value with the word, each with why. */
    private static final Map<String, String> COMPARERS = [
        'baseref/src/main/java/com/github/oinsio/gnomish/baseref/CheckoutName.java': 'the owner of the rule',
        'adapters/src/main/java/com/github/oinsio/gnomish/adapter/law/LawSources.java':
        'chooses how a law revision is read: the checkout through GitObjects.head, not through rev-parse',
    ]

    private static final String WORD = /(?:"HEAD"|\b(?:\w+\.)*(?:LOCAL_HEAD_REF|HEAD))/

    /** {@code WORD.equals(x)}, {@code x.equals(WORD)}, {@code Objects.equals} on either side, and a switch label. */
    private static final List<String> COMPARISONS = [
        /${WORD}\s*\.equals\w*\(/,
        /\.equals\w*\(\s*${WORD}\s*\)/,
        /\bequals\((?:\s*${WORD}\s*,|[^()]*,\s*${WORD}\s*\))/,
        /\bcase\s+${WORD}/,
    ]

    def "FR12: only the owner, and the named exemption, compare a value with the word HEAD"() {
        expect:
        RepoSourceTree.productionSources().with { sources ->
            assert sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
            sources.findAll {
                compares(RepoSourceTree.code(it))
            }.collect {
                RepoSourceTree.relative(it)
            }.toSet()
        } == COMPARERS.keySet()
    }

    // Over a clean tree a broken detector looks like a clean tree, so the detector is shown what it must find.
    def "the detector tells a comparison from a use of the word: #source"() {
        expect:
        compares(source) == detected

        where:
        source || detected
        'if ("HEAD".equals(ref)) {' || true
        'return ref.equals(BaseRefResolver.LOCAL_HEAD_REF);' || true
        'return GitObjects.HEAD.equals(revision) ? a : b;' || true
        'if (Objects.equals(ref, "HEAD")) {' || true
        'if (Objects.equals(HEAD, ref)) {' || true
        'if (ref.equalsIgnoreCase("HEAD")) {' || true
        'case "HEAD" -> refuse();' || true
        'runner.run(root, "reset", "--hard", "HEAD");' || false
        'return resolved(LOCAL_HEAD_REF, BaseRule.LOCAL_HEAD, "reason");' || false
        'if (name.equals(OVERHEAD)) {' || false
        'if (OVERHEAD.equals(name)) {' || false
    }

    private static boolean compares(String code) {
        COMPARISONS.any { code =~ it }
    }
}
