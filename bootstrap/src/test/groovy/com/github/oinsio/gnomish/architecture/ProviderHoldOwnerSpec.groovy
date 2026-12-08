package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern
import spock.lang.Specification

/**
 * Design D3 of add-subscription-limit-gate, the single-owner row "The contract-to-engine result
 * mapping": a provider hold leaves a round as the run's refusal through one owner. The two hold
 * reasons of the contract, {@code quota} and {@code credit}, are spelled only where the hold is
 * produced or read as the contract — the reasons' declaration, the dialect that reports them, the
 * result reading that keeps their facts, the mapping's hold raise that turns them into the refusal —
 * and in the conformance kit's quota-hold case, which judges a candidate executor's wire answer rather
 * than a run's. The refusal is constructed by that raise alone, which only the mapping's failure path
 * calls. A reader that tested the reason a second time would classify a hold by a road of its own, so
 * the next such reader fails this gate rather than passing quietly.
 *
 * <p>FR4 of add-subscription-limit-gate.
 */
class ProviderHoldOwnerSpec extends Specification {

    private static final String CONTRACT = 'executor-contract/src/main/java/com/github/oinsio/gnomish/executorcontract/'

    private static final String PROGRAM = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/program/'

    /** The contract-to-engine mapping, whose failure mapping is the one caller of the hold's raise. */
    private static final String MAPPING = PROGRAM + 'ProgramResultMapping.java'

    /** The hold's raise, which the mapping calls before it maps a failure. */
    private static final String HOLD = PROGRAM + 'ProviderHoldMapping.java'

    /** The files that may spell a hold reason, each with the reason it may. */
    private static final Map<String, String> SPELLERS = [
        (CONTRACT + 'InfrastructureReason.java'): 'the wire vocabulary declares the two reasons',
        (CONTRACT + 'ProviderHoldReading.java'): 'the result reading keeps a hold\'s time and scope beside its reason only',
        ('adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/claude/ClaudeRoundStatus.java'):
        'the dialect reports the hold its provider answered',
        (HOLD): 'the mapping\'s hold raise turns the two reasons into the refusal',
        ('bootstrap/src/main/java/com/github/oinsio/gnomish/app/conformance/QuotaHoldCase.java'):
        'the conformance kit judges a candidate\'s wire answer under the hold settings; it reads no run\'s result',
    ]

    private static final Pattern QUALIFIED = ~/\bInfrastructureReason\s*\.\s*(QUOTA|CREDIT)\b/

    private static final Pattern BARE = ~/\b(QUOTA|CREDIT)\b/

    private static final Pattern NAMES_VOCABULARY = ~/\bInfrastructureReason\b/

    private static final Pattern RAISE = ~/\bnew\s+ProviderHoldRefusal\s*\(/

    private static final Pattern RAISE_CALL = ~/\bProviderHoldMapping\s*\.\s*refuse\s*\(/

    /** Whether {@code code} spells a hold reason: qualified, or bare where the vocabulary is in scope. */
    static boolean spellsHold(String code, boolean inContractPackage) {
        QUALIFIED.matcher(code).find()
                || ((inContractPackage || NAMES_VOCABULARY.matcher(code).find()) && BARE.matcher(code).find())
    }

    private static Map<String, String> production() {
        RepoSourceTree.productionSources().findAll {
            it.name.endsWith('.java')
        }.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    // FR4, D3: the scan is asserted to reach the whole production tree and every listed speller
    def "the scan reaches every production source and every listed file"() {
        when:
        def scanned = production()

        then:
        scanned.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        scanned.keySet().containsAll(SPELLERS.keySet())
    }

    // FR4, D3: the two hold reasons are spelled only by the listed files, and each still spells one
    def "quota and credit are spelled only by the declaration, the dialect, the reading, the mapping and the kit"() {
        when:
        def spelling = production().findAll { path, code ->
            spellsHold(code, path.startsWith(CONTRACT))
        }.keySet()

        then:
        spelling == SPELLERS.keySet()
    }

    // FR4, D3: the refusal has one raise, and the mapping's failure path is its one caller
    def "the provider-hold refusal is constructed by the hold raise only, which the one mapping alone calls"() {
        when:
        def sources = production()
        def raising = sources.findAll { path, code ->
            RAISE.matcher(code).find()
        }.keySet()
        def calling = sources.findAll { path, code ->
            RAISE_CALL.matcher(code).find()
        }.keySet()

        then:
        raising == [HOLD] as Set
        calling == [MAPPING] as Set
    }

    // The detectors are the gate
    def "the detector: #shape"() {
        expect:
        spellsHold(code, inContract) == spells

        where:
        shape | code | inContract || spells
        'a qualified reason' | 'if (r == InfrastructureReason.QUOTA) {' | false || true
        'a qualified credit' | 'return InfrastructureReason . CREDIT;' | false || true
        'a case label over the vocabulary' | 'switch (InfrastructureReason r) { case CREDIT -> 1; }' | false || true
        'a static import' | 'import static x.InfrastructureReason.QUOTA;' | false || true
        'the declaration in the contract' | 'QUOTA("quota"),' | true || true
        'another vocabulary\'s word' | 'case QUOTA -> 1;' | false || false
        'a longer word' | 'KitCase.QUOTA_HOLD; InfrastructureReason r;' | false || false
        'another reason' | 'InfrastructureReason.ENVIRONMENT' | false || false
    }
}
