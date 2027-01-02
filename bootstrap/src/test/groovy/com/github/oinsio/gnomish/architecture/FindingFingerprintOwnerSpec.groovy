package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D16 of add-signal-transitions, the single-owner row {@code FindingFingerprint}: a finding is
 * recognised by a fingerprint computed in one place from one reading of its texts. {@code
 * SarifResultReading} is the one caller of {@code FindingFingerprint.of}, whose constructor is private,
 * and no other class reads the texts it takes: a second reader could compute a fingerprint its own way,
 * and the two would never meet. A fingerprint read back from the record takes no text at all: {@code
 * StateSignalFindingMapper} is the one caller of {@code FindingFingerprint.recorded}, since any other
 * holder of a value could pass one that nothing computed.
 *
 * <p>The scan covers every production Java source outside {@code :test-fixtures}, whose findings are
 * built for specs, as {@code TransitionCountsOwnerBoundarySpec} does. It strips comments and asserts it
 * reached each file it names. FR13 of add-signal-transitions; implementation.md, items 2 to 4.
 */
class FindingFingerprintOwnerSpec extends Specification {

    private static final String READING =
    'application/src/main/java/com/github/oinsio/gnomish/app/port/check/SarifResultReading.java'

    private static final String STATE_MAPPER =
    'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/state/StateSignalFindingMapper.java'

    /** A call of the factory method, or a reference to it. */
    static final String FACTORY = /\bFindingFingerprint\s*(\.\s*of\s*\(|::\s*of\b)/

    /** A call of the reading of a recorded value, or a reference to it. */
    static final String RECORDED = /\bFindingFingerprint\s*(\.\s*recorded\s*\(|::\s*recorded\b)/

    /** The names of the rule and of the symbol, in SARIF and in the contract's result. */
    static final String TEXTS = /ruleId|fullyQualifiedName/

    /** The files outside the contract that name one of the texts, each with why. */
    static final Map<String, String> READERS = [
        (READING): 'the one caller of the factory method',
        'adapters/src/main/java/com/github/oinsio/gnomish/adapter/check/ShellResult.java':
        'relays a command\'s SARIF result into the answer unchanged, and reads nothing from the rule',
        'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/runner/AnswerForm.java':
        'tells the agent which fields to write; it reads no result',
    ]

    private static List<String> namers(String pattern) {
        def sources = RepoSourceTree.productionSources {
            it.endsWith('.java') && !it.startsWith('test-fixtures/')
        }
        assert sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.findAll {
            RepoSourceTree.code(it) =~ pattern
        }.collect {
            RepoSourceTree.relative(it)
        }.sort()
    }

    def "FR13, D16: SarifResultReading is the one caller of FindingFingerprint.of"() {
        expect:
        namers(FACTORY) == [READING]
        namers(/import\s+static\s+[\w.]*FindingFingerprint\s*\./) == []
    }

    def "FR13, D16: the state mapper is the one caller of FindingFingerprint.recorded"() {
        expect:
        namers(RECORDED) == [STATE_MAPPER]
    }

    def "FR13, D16: outside the executor contract only the reading takes the texts a fingerprint is made of"() {
        expect:
        namers(TEXTS).findAll {
            !it.startsWith('executor-contract/')
        } == READERS.keySet().sort()
    }

    def "the detector bites a seeded call and leaves a comment and an import alone: #source"() {
        expect:
        (RepoSourceTree.stripComments(source) =~ FACTORY).find() == found

        where:
        source | found
        'var f = FindingFingerprint.of(rule, uri, symbol);' | true
        'FindingFingerprint\n    .of(rule, uri, symbol)' | true
        'com.github.oinsio.gnomish.domain.engine.FindingFingerprint.of(r, u, s)' | true
        'FindingFingerprint::of' | true
        '// FindingFingerprint.of(rule, uri, symbol)' | false
        'import com.github.oinsio.gnomish.domain.engine.FindingFingerprint;' | false
        'Optional<FindingFingerprint> fingerprint' | false
    }

    def "the detector of the recorded reading bites a seeded call and nothing else: #source"() {
        expect:
        (RepoSourceTree.stripComments(source) =~ RECORDED).find() == found

        where:
        source | found
        'FindingFingerprint.recorded(value)' | true
        'FindingFingerprint\n    .recorded(value)' | true
        'map(FindingFingerprint::recorded)' | true
        '// FindingFingerprint.recorded(value)' | false
        'FindingFingerprint.of(rule, uri, symbol)' | false
        'TransitionCounts.recorded(visits, 2)' | false
    }
}
