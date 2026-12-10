package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern
import spock.lang.Specification

/**
 * Design D13 of add-subscription-limit-gate, the single-owner row "The round's answer file, from the
 * factory's side": the agent adapter writes a file into a round's environment only through {@code
 * RoundAnswerFile}, the one factory-side writer of a round's answer file, which the round's close in
 * {@code ProgramStageExecutor} and the schema-enforced reply in {@code RoundJudgement} both call. The
 * one other {@code putFile(} of the module is listed with its reason. A second writer would let a round
 * close verifiable with an answer document of its own making, so the next one fails this gate rather
 * than passing quietly. The scan reads code with comments stripped and is asserted to reach the module
 * and every listed file.
 *
 * <p>FR17, NFR-R3 of add-subscription-limit-gate.
 */
class RoundAnswerOwnerSpec extends Specification {

    private static final String AGENT = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/'

    /** The owner, the one factory-side writer of a round's answer file. */
    private static final String OWNER = AGENT + 'RoundAnswerFile.java'

    /** The files that may call {@code putFile(}, each with the reason it may. */
    private static final Map<String, String> WRITERS = [
        (OWNER): 'the one factory-side writer of a round\'s answer file',
        (AGENT + 'runner/IsolationArgv.java'):
        'the isolation settings file of an agent round, under the round\'s scratch area: no answer file',
    ]

    /** The answer file's consumers, which call the owner rather than the environment. */
    private static final List<String> CALLERS = [
        AGENT + 'program/ProgramStageExecutor.java',
        AGENT + 'runner/RoundJudgement.java',
    ]

    /** The scan reaches at least this many sources of the module, so a moved tree fails the gate. */
    private static final int KNOWN_MODULE_SOURCES = 100

    /** A call of the environment's write, or a method reference to it, which hands the write elsewhere. */
    private static final Pattern PUT_FILE = ~/\bputFile\s*\(|::\s*putFile\b/

    private static final Pattern OWNER_CALL = ~/\bRoundAnswerFile\s*\.\s*put\s*\(/

    private static Map<String, String> module() {
        RepoSourceTree.productionSources().findAll {
            it.name.endsWith('.java') && RepoSourceTree.relative(it).startsWith(AGENT)
        }.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    // FR17, D13: the scan is asserted to reach the module, every listed writer and every caller
    def "the scan reaches the agent adapter's sources, every listed writer and both callers"() {
        when:
        def scanned = module()

        then:
        scanned.size() > KNOWN_MODULE_SOURCES
        scanned.keySet().containsAll(WRITERS.keySet())
        scanned.keySet().containsAll(CALLERS)
    }

    // FR17, D13: putFile( appears in the owner and the listed settings writer only, and each still calls it
    def "a file is put into a round's environment only by the answer file's owner and the listed settings writer"() {
        when:
        def writing = module().findAll { path, code ->
            PUT_FILE.matcher(code).find()
        }.keySet()

        then:
        writing == WRITERS.keySet()
    }

    // FR17, D13: both consumers take the write from the owner
    def "the round's close and the schema-enforced reply both write through the owner"() {
        when:
        def calling = module().findAll { path, code ->
            OWNER_CALL.matcher(code).find()
        }.keySet()

        then:
        calling == CALLERS as Set
    }

    // The detectors are the gate
    def "the detector: #shape"() {
        expect:
        PUT_FILE.matcher(code).find() == writes

        where:
        shape | code || writes
        'a direct write' | 'environment.putFile(path, bytes);' || true
        'a spaced call' | 'env.putFile (p, b)' || true
        'a longer name' | 'environment.putFiles(path)' || false
        'a method reference' | 'environment::putFile' || true
        'a read' | 'environment.readFile(path, cap)' || false
    }
}
