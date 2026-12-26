package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern
import spock.lang.Specification

/**
 * Design D7 of fix-untruthful-operator-reports (as amended), D11 row 3: {@code EscalationKind} in
 * {@code :domain} is the one owner of the seven escalation kinds' words, and the status document's and
 * the state file's mappers and DTOs take the word from it. A scan of every module's production Java,
 * comments stripped, for the seven words as string literals: the owner spells all seven; the four words
 * only the escalation uses appear nowhere else; the three words other vocabularies share (the
 * attempt result, the round's stop, the check verdict) appear outside the owner only in the
 * allowlisted files of those vocabularies, each asserted to still spell one of them. The attempt
 * result is spelled by its owner alone, {@code AttemptRecord} (design D15; held by {@code
 * AttemptResultOwnerSpec}). The four escalation files are not on the list, so a literal left in one
 * fails here.
 *
 * <p>What the scan cannot see — a new escalation literal inside a listed file, or a DTO annotated
 * with another kind's constant — is held by the identity features of {@code StatusEscalationKindSpec}
 * and {@code TaskEscalationMapperSpec}.
 *
 * <p>FR8 of fix-untruthful-operator-reports; FR7 of add-signal-transitions (the seventh kind).
 */
class EscalationKindOwnerSpec extends Specification {

    private static final String OWNER =
    'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/EscalationKind.java'

    private static final List<String> ESCALATION_ONLY = [
        'attemptsExhausted',
        'pipelineMismatch',
        'cannotExecute',
        'transitionStopped'
    ]

    private static final List<String> SHARED = [
        'decisionNeeded',
        'cannotVerify',
        'budgetExhausted'
    ]

    private static final String STATE = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/state/'
    private static final String STATUS = 'application/src/main/java/com/github/oinsio/gnomish/status/json/'

    /** The files that spell a shared word for a vocabulary other than the escalation's, with that vocabulary. */
    private static final Map<String, String> OTHER_VOCABULARIES = [
        ('domain/src/main/java/com/github/oinsio/gnomish/domain/engine/AttemptRecord.java') : 'the attempt result, its owner (D15)',
        (STATE + 'StateStopDto.java') : 'the round stop',
        (STATE + 'StateStopMapper.java') : 'the round stop',
        (STATUS + 'StopDto.java') : 'the round stop',
        (STATE + 'StateCheckMapper.java') : 'the check verdict',
        (STATUS + 'AttemptMapper.java') : 'the round stop and the check verdict',
        ('application/src/main/java/com/github/oinsio/gnomish/usage/json/UsageReportJsonMapper.java'): 'the check verdict',
    ]

    private static Pattern literal(String word) {
        Pattern.compile('"' + Pattern.quote(word) + '"')
    }

    private static Map<String, String> scan() {
        def sources = RepoSourceTree.productionSources { it.endsWith('.java') }
        assert sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES: 'the scan reached the build'
        sources.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    private static List<String> spelling(Map<String, String> code, String word) {
        code.findAll { path, text ->
            literal(word).matcher(text).find()
        }.keySet().sort()
    }

    def "the owner is reached and spells all seven words"() {
        given:
        def code = scan()

        expect:
        code.containsKey(OWNER)
        (ESCALATION_ONLY + SHARED).every {
            literal(it).matcher(code[OWNER]).find()
        }
    }

    def "#word is spelled in the owner alone"() {
        expect:
        spelling(scan(), word) == [OWNER]

        where:
        word << ESCALATION_ONLY
    }

    def "#word is spelled outside the owner only in the files of the other vocabularies"() {
        when:
        def outside = spelling(scan(), word) - OWNER

        then: 'a new speller joins the list with its vocabulary, and an escalation file stays off it'
        OTHER_VOCABULARIES.keySet().containsAll(outside)

        where:
        word << SHARED
    }

    // A moved or renamed file fails here instead of leaving a stale entry that widens the gate
    def "#file is reached and still spells a shared word (#vocabulary)"() {
        given:
        def code = scan()

        expect:
        code.containsKey(file)
        SHARED.any { literal(it).matcher(code[file]).find() }

        where:
        file << OTHER_VOCABULARIES.keySet().toList()
        vocabulary << OTHER_VOCABULARIES.values().toList()
    }

    // The detector is the gate: a literal is found, a comment and a longer word are not
    def "the detector: #shape"() {
        expect:
        literal('cannotVerify').matcher(RepoSourceTree.codeOnly(code)).find() == detected

        where:
        shape | code || detected
        'a literal' | 'x("cannotVerify");' || true
        'a comment' | '// "cannotVerify"\nx();' || false
        'a javadoc' | '/** {@code "cannotVerify"} */\nx();' || false
        'a longer word' | 'x("cannotVerifyNow");' || false
    }
}
