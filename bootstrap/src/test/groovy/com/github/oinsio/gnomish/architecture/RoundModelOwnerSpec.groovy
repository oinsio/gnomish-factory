package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern
import spock.lang.Specification

/**
 * Design D18 of add-subscription-limit-gate, the single-owner row "The configured model of a round":
 * the {@code model} key of a settings map — {@code ExecutorSettings.MODEL_KEY} — is read in one place,
 * {@code RoundModel}, whose normalising side the Claude dialect reads the launch's model by and whose
 * kind side the round port judges a round by; so the model a condition is judged against is the model
 * the executor was sent, by construction. A write of the key (the settings factories, the agent stage
 * request) is no read and is not a hit. The scan reads code with comments stripped and is asserted to
 * reach every production source tree, the owner and both consumers.
 *
 * <p>FR8, FR10 of add-subscription-limit-gate.
 */
class RoundModelOwnerSpec extends Specification {

    private static final String OWNER = 'domain/src/main/java/com/github/oinsio/gnomish/domain/pipeline/RoundModel.java'

    /** The owner's consumers, each naming a model through it. */
    private static final List<String> CONSUMERS = [
        'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/claude/ClaudeDialect.java',
        'application/src/main/java/com/github/oinsio/gnomish/app/condition/ProviderRoundGate.java',
    ]

    /** A read of the key from a map: a get, a get-or-default, a removal or a presence query. */
    private static final Pattern KEY_READ =
    ~/\.\s*(get|getOrDefault|remove|containsKey)\s*\(\s*(ExecutorSettings\s*\.\s*)?MODEL_KEY\b/

    private static final Pattern OWNER_CALL = ~/\bRoundModel\s*\.\s*(of|ofStage|ofCheck|ofConsult)\s*\(/

    private static Map<String, String> production() {
        RepoSourceTree.productionSources().findAll {
            it.name.endsWith('.java')
        }.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    // D18: the scan is asserted to reach the tree, the owner and every consumer
    def "the scan reaches every production source tree, the owner and its consumers"() {
        when:
        def scanned = production()

        then:
        scanned.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        scanned.containsKey(OWNER)
        scanned.keySet().containsAll(CONSUMERS)
    }

    // D18: a read of ExecutorSettings.MODEL_KEY from a settings map appears in the owner only
    def "the model key of a settings map is read by the owner only"() {
        when:
        def reading = production().findAll { path, code ->
            KEY_READ.matcher(code).find()
        }.keySet()

        then:
        reading == [OWNER] as Set
    }

    // D18: the launch's model and the round port's model come from the owner
    def "the Claude dialect and the round port name a model through the owner"() {
        when:
        def calling = production().findAll { path, code ->
            OWNER_CALL.matcher(code).find()
        }.keySet()

        then:
        calling == CONSUMERS as Set
    }

    // The detector is the gate
    def "the detector: #shape"() {
        expect:
        KEY_READ.matcher(code).find() == reads

        where:
        shape | code || reads
        'a qualified read' | 'settings.get(ExecutorSettings.MODEL_KEY) instanceof String' || true
        'a static-import read' | 'settings.get(MODEL_KEY)' || true
        'a defaulted read' | 'settings.getOrDefault(ExecutorSettings.MODEL_KEY, "")' || true
        'a presence query' | 'settings.containsKey( MODEL_KEY )' || true
        'a write' | 'settings.put(ExecutorSettings.MODEL_KEY, block.model())' || false
        'a longer constant' | 'settings.get(MODEL_KEY_ALIAS)' || false
    }
}
