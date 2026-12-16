package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern
import spock.lang.Specification

/**
 * Design D15 of fix-untruthful-operator-reports, D11 row 6: {@code AttemptRecord.Result} in
 * {@code :domain} is the one owner of the attempt result's words, and the state file, the status
 * document, the usage report, the usage text and the attempt line take the word from its {@code
 * wire()}. A scan of every module's production Java, comments stripped:
 *
 * <ul>
 *   <li>the literal {@code "qualityFailure"} appears in {@code AttemptRecord.java} alone. It is the
 *       gated word because no other vocabulary and no other text uses it: {@code passed} is also a
 *       key of a judge's reply, and the other three are escalation kinds, held by
 *       {@code EscalationKindOwnerSpec}'s list;
 *   <li>a {@code case QUALITY_FAILURE} arm appears only in {@code StatusLineFormatter.java}, the one
 *       exemption (the spaced label of the status text, a sentence for a human), asserted reached.
 *       This holds a sixth hand-written mapping in any words.
 * </ul>
 *
 * <p>Test sources are not scanned: specs spell the words on purpose.
 *
 * <p>FR3 of fix-untruthful-operator-reports.
 */
class AttemptResultOwnerSpec extends Specification {

    private static final String OWNER =
    'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/AttemptRecord.java'

    /** The status text's spaced label: a sentence for a human, which no document carries and no reader parses. */
    private static final String EXEMPTION =
    'application/src/main/java/com/github/oinsio/gnomish/status/StatusLineFormatter.java'

    private static final Pattern WORD = Pattern.compile(/"qualityFailure"/)

    private static final Pattern ARM = Pattern.compile(/\bcase\s+(?:AttemptRecord\.Result\.)?QUALITY_FAILURE\b/)

    private static Map<String, String> scan() {
        def sources = RepoSourceTree.productionSources { it.endsWith('.java') }
        assert sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES: 'the scan reached the build'
        sources.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    private static List<String> matching(Map<String, String> code, Pattern pattern) {
        code.findAll { path, text ->
            pattern.matcher(text).find()
        }.keySet().sort()
    }

    def "the owner is reached and spells the word qualityFailure, which no other production file does"() {
        given:
        def code = scan()

        expect:
        code.containsKey(OWNER)
        matching(code, WORD) == [OWNER]
    }

    def "a case QUALITY_FAILURE arm is written only in the listed exemption, which is reached"() {
        given:
        def code = scan()

        expect: 'a sixth hand-written mapping fails here, in any words'
        code.containsKey(EXEMPTION)
        matching(code, ARM) == [EXEMPTION]
    }

    // The detectors are the gate: a literal and an arm are found, a comment and a longer name are not
    def "the detector: #shape"() {
        expect:
        pattern.matcher(RepoSourceTree.codeOnly(code)).find() == detected

        where:
        shape | pattern | code || detected
        'a word literal' | WORD | 'x("qualityFailure");' || true
        'a word in a comment' | WORD | '// "qualityFailure"\nx();' || false
        'a longer word' | WORD | 'x("qualityFailureNow");' || false
        'an arm' | ARM | 'case QUALITY_FAILURE -> "q";' || true
        'a qualified arm' | ARM | 'case AttemptRecord.Result.QUALITY_FAILURE:' || true
        'an arm in a javadoc' | ARM | '/** case QUALITY_FAILURE */\nx();' || false
        'a longer constant' | ARM | 'case QUALITY_FAILURE_X -> 1;' || false
    }
}
