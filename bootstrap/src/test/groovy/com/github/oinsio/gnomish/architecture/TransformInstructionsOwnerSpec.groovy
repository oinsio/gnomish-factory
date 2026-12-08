package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D8 of add-decision-arbiter, as amended 2026-12-07, the single-owner row {@code
 * ExecutorPromptBuilder.build}: the instructions of a stage round's {@code transform} request are the
 * round prompt, and {@code ExecutorPromptBuilder} is their one producer for the built-in agent and a
 * {@code program} executor alike. Before the amendment a program's request was built from the control
 * file alone, so a program that asked a decision request was never shown the answer.
 *
 * <p>The scan keys on the one constructor of those instructions, {@code RoleInputs.transform(}, over
 * every production source, comments stripped: it is spelled by the two consumers, which hand it the
 * owner's prompt, and by the two exemptions, which build no round prompt — a {@code command}
 * executor's shell command, which reads no briefing and cannot ask, and the conformance kit's fixed
 * case text. Every allowlisted file is asserted reached, so a moved file fails instead of widening
 * the gate, and a static import of the factory method, which would hide a call from the scan, is
 * refused.
 *
 * <p>FR9, D8 of add-decision-arbiter; implementation.md, items 3 and 4.
 */
class TransformInstructionsOwnerSpec extends Specification {

    private static final String AGENT = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/'

    static final String TRANSFORM = /\bRoleInputs\s*\.\s*transform\s*\(/

    /** The consumers: each hands the constructor the owner's round prompt. */
    static final Map<String, String> CONSUMERS = [
        (AGENT + 'runner/AgentStageRounds.java'): 'the built-in agent\'s round, with its dialect\'s answer instruction',
        (AGENT + 'program/ProgramRequests.java'): 'a program executor\'s round, without an answer instruction',
    ]

    /** The exemptions of the single-owner row: neither builds a stage round's prompt. */
    static final Map<String, String> EXEMPTIONS = [
        (AGENT + 'command/CommandExecutorFactory.java'): 'a command executor\'s shell command, which reads no briefing and cannot ask',
        ('bootstrap/src/main/java/com/github/oinsio/gnomish/app/conformance/CaseJudgement.java'): 'the conformance kit\'s fixed case text',
    ]

    private static Map<String, String> productionCode() {
        def sources = RepoSourceTree.productionSources()
        assert sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    private static List<String> namers(Map<String, String> code, String pattern) {
        code.findAll { path, text -> text =~ pattern }.keySet().sort()
    }

    def "FR9, D8: RoleInputs.transform( is spelled by the two consumers and the two exemptions, each reached"() {
        expect:
        namers(productionCode(), TRANSFORM) == (CONSUMERS.keySet() + EXEMPTIONS.keySet()).sort()
    }

    def "FR9, D8: each consumer hands the constructor the owner's round prompt, never a control file"() {
        given:
        def code = productionCode()

        expect:
        CONSUMERS.keySet().every { path ->
            def text = code[path]
            text =~ /\bRoleInputs\s*\.\s*transform\s*\(\s*prompts\s*\.\s*build\s*\(/ && !(text =~ /\.controlFile\s*\(/)
        }
    }

    def "FR9, D8: no production source imports the transform constructor statically"() {
        expect:
        namers(productionCode(), /import\s+static\s+[\w.]*RoleInputs\s*\.\s*(transform|\*)\s*;/) == []
    }

    def "the detector bites a seeded call and leaves a commented one alone: #source"() {
        expect:
        (RepoSourceTree.stripComments(source) =~ TRANSFORM).find() == found

        where:
        source | found
        'RoleInputs.transform(law.controlFile(ref));' | true
        'RoleInputs . transform (text)' | true
        '// RoleInputs.transform(law.controlFile(ref));' | false
        '/** {@code RoleInputs.transform(text)} */ class X {}' | false
        'public static RoleInputs transform(String instructions) {' | false
    }
}
