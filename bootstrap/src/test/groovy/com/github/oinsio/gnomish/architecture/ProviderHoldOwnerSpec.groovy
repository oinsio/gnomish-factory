package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern
import spock.lang.Specification

/**
 * Design D3 of add-subscription-limit-gate, the single-owner row "The contract-to-engine result
 * mapping": a provider hold leaves a round as the run's refusal through one owner. The two hold
 * reasons of the contract, {@code quota} and {@code credit}, are spelled only where the hold is
 * produced or read as the contract — the reasons' declaration, the dialect that reports them, the
 * result reading that keeps their facts, the mapping's hold raise that turns them into the refusal,
 * the fold's one reading of a recorded condition's reason token (design D10: an unknown token reads as
 * a quota) — and in the conformance kit's quota-hold case, which judges a candidate executor's wire
 * answer rather than a run's. The round gate spells none: it takes the reason typed from the fold. The
 * refusal's public constructor is called by that raise alone, which only the mapping's failure path
 * calls — and, for a round no executor was asked about, the refusal is built by its own factory of a
 * recorded condition, {@code ProviderHoldRefusal.byCondition}, which only the round gate calls (design
 * D7, D18). A reader that tested the reason a second time would classify a hold by a road of its own,
 * so the next such reader fails this gate rather than passing quietly.
 *
 * <p>FR4, FR8 of add-subscription-limit-gate.
 */
class ProviderHoldOwnerSpec extends Specification {

    private static final String CONTRACT = 'executor-contract/src/main/java/com/github/oinsio/gnomish/executorcontract/'

    private static final String PROGRAM = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/program/'

    /** The contract-to-engine mapping, whose failure mapping is the one caller of the hold's raise. */
    private static final String MAPPING = PROGRAM + 'ProgramResultMapping.java'

    /** The hold's raise, which the mapping calls before it maps a failure. */
    private static final String HOLD = PROGRAM + 'ProviderHoldMapping.java'

    /** The refusal itself, whose factory of a recorded condition builds the round gate's refusal. */
    private static final String REFUSAL = 'application/src/main/java/com/github/oinsio/gnomish/app/port/run/ProviderHoldRefusal.java'

    /** The round gate, the one caller of the refusal's factory of a recorded condition (D7, D18). */
    private static final String GATE = 'application/src/main/java/com/github/oinsio/gnomish/app/condition/ProviderRoundGate.java'

    /** The files that may spell a hold reason, each with the reason it may. */
    private static final Map<String, String> SPELLERS = [
        (CONTRACT + 'InfrastructureReason.java'): 'the wire vocabulary declares the two reasons',
        (CONTRACT + 'ProviderHoldReading.java'): 'the result reading keeps a hold\'s time and scope beside its reason only',
        ('adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/claude/ClaudeRoundStatus.java'):
        'the dialect reports the hold its provider answered',
        (HOLD): 'the mapping\'s hold raise turns the two reasons into the refusal',
        ('bootstrap/src/main/java/com/github/oinsio/gnomish/app/conformance/QuotaHoldCase.java'):
        'the conformance kit judges a candidate\'s wire answer under the hold settings; it reads no run\'s result',
        ('application/src/main/java/com/github/oinsio/gnomish/app/condition/ConditionFold.java'):
        'the fold reads a recorded condition\'s reason token into the vocabulary once, a quota when the'
        + ' record names none it knows (D10); it reads no executor\'s result',
    ]

    private static final Pattern QUALIFIED = ~/\bInfrastructureReason\s*\.\s*(QUOTA|CREDIT)\b/

    private static final Pattern BARE = ~/\b(QUOTA|CREDIT)\b/

    private static final Pattern NAMES_VOCABULARY = ~/\bInfrastructureReason\b/

    private static final Pattern RAISE = ~/\bnew\s+ProviderHoldRefusal\s*\(/

    private static final Pattern RAISE_CALL = ~/\bProviderHoldMapping\s*\.\s*refuse\s*\(/

    private static final Pattern CONDITION_CALL = ~/\bProviderHoldRefusal\s*\.\s*byCondition\s*\(/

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
    def "quota and credit are spelled only by the declaration, the dialect, the reading, the mapping, the kit and the fold"() {
        when:
        def spelling = production().findAll { path, code ->
            spellsHold(code, path.startsWith(CONTRACT))
        }.keySet()

        then:
        spelling == SPELLERS.keySet()
        !spelling.contains(GATE)
    }

    // FR4, D3, D7: the refusal's public constructor has one caller, the mapping's hold raise, and its
    // factory of a recorded condition one, the round gate; the refusal's own file builds through its
    // private constructor only
    def "the provider-hold refusal is constructed by the hold raise and its own factory, called by the mapping and the round gate alone"() {
        when:
        def sources = production()
        def raising = sources.findAll { path, code ->
            RAISE.matcher(code).find()
        }.keySet()
        def publicRaising = sources.findAll { path, code ->
            path != REFUSAL && RAISE.matcher(code).find()
        }.keySet()
        def calling = sources.findAll { path, code ->
            RAISE_CALL.matcher(code).find()
        }.keySet()
        def refusingByCondition = sources.findAll { path, code ->
            CONDITION_CALL.matcher(code).find()
        }.keySet()

        then:
        raising == [HOLD, REFUSAL] as Set
        publicRaising == [HOLD] as Set
        calling == [MAPPING] as Set
        refusingByCondition == [GATE] as Set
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
