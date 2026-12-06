package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.adapter.agent.claude.ClaudeDialect
import com.github.oinsio.gnomish.adapter.agent.runner.FakeDialect
import com.github.oinsio.gnomish.executorcontract.Describe
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.util.function.Supplier
import spock.lang.Specification

/**
 * FR5, NFR-S2 of harden-verification-integrity (design D4; D8, the repo-policy isolation row): the
 * agent round runner is the one place a describe's repo-policy isolation is applied, through {@code
 * IsolationArgv}, and no flag has two owners. {@code --strict-mcp-config} stays the Claude policy
 * compilation's ({@code ClaudePolicyCompiler}, which renders it on every round), so the describe does
 * not declare it and the runner never appends it a second time.
 *
 * <p>The build is the first owner of the duty "no agent CLI runs against the working copy's policy
 * files" (D4 as amended 2026-12-05): every agent dialect the factory ships is listed in {@link
 * #DIALECTS} with a way to build its describe, and the describe declares a configuration-directory
 * variable or a policy-disabling flag. A new dialect fails the build until it is listed and declares
 * its isolation; the runner's refusal ({@code IsolationArgv.declaresNone}) is the backstop for a
 * describe the build did not see.
 *
 * <p>The whole production tree is scanned with comments stripped, so a mention in a javadoc is no
 * finding; the scan is asserted to reach the tree and both owners, so a moved file fails instead of
 * passing vacuously.
 */
class RepoPolicyIsolationOwnerSpec extends Specification {

    static final String AGENT_MAIN = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/'

    static final String POLICY_COMPILER = AGENT_MAIN + 'claude/ClaudePolicyCompiler.java'

    static final String RUNNER_ISOLATION = AGENT_MAIN + 'runner/IsolationArgv.java'

    /** Reads the declared flags only to refuse a control character in them, never to apply them. */
    static final String DESCRIBE_CHECK = 'application/src/main/java/com/github/oinsio/gnomish/app/describe/ProgramDescribe.java'

    static final String STRICT_MCP = /--strict-mcp-config/

    static final String ISOLATION_READ = /\.(configDirVariable|policyDisablingFlags)\s*\(\s*\)/

    /** A class declaring itself an agent dialect, alone or beside other interfaces. */
    static final String DIALECT_DECLARATION = /\bimplements\s[^{]*\bAgentDialect\b/

    /**
     * Every agent dialect the factory ships, by source path, with how a spec builds its describe: over
     * a run whose allowlist resolves nothing, as a run with no configured base URL does.
     */
    static final Map<String, Supplier<Describe>> DIALECTS = [
        (AGENT_MAIN + 'claude/ClaudeDialect.java'): {
            ClaudeDialect.of('claude', UntrustedText.subprocess('2.1.0'),
            ChildEnvAllowlist.of([], [], TestChildEnvironment.valuesOf([:]))).describe()
        } as Supplier<Describe>
    ]

    // D4, D8: the flag the policy compilation renders on every round is spelled by it alone
    def "D8: --strict-mcp-config is spelled in production by the policy compilation alone"() {
        given:
        def tree = productionCode()

        expect: 'the scan reached the tree and the owner'
        tree.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        tree.containsKey(POLICY_COMPILER)

        and:
        spellers(tree, STRICT_MCP) == [POLICY_COMPILER]
    }

    // FR5, D8: the describe's isolation fields are applied only by the runner's IsolationArgv; the
    //     describe preflight reads the flags to refuse a control character in them and applies nothing
    def "FR5, D8: only the runner's isolation and the describe's text check read the isolation fields"() {
        given:
        def tree = productionCode()

        expect:
        tree.containsKey(RUNNER_ISOLATION)
        spellers(tree, ISOLATION_READ) == [
            DESCRIBE_CHECK,
            RUNNER_ISOLATION
        ].sort()
    }

    // D8: a planted second owner of either is reported by the same verdict
    def "D8: a planted renderer of the flag and a planted reader of the variable are reported"() {
        given:
        def planted = '''
            final class PlantedIsolation {
                java.util.List<String> argv(Describe describe) {
                    return java.util.List.of("--strict-mcp-config", describe.configDirVariable());
                }
            }
        '''
        def path = AGENT_MAIN + 'runner/PlantedIsolation.java'
        def tree = productionCode() + [(path): RepoSourceTree.stripComments(planted)]

        expect:
        spellers(tree, STRICT_MCP) == [POLICY_COMPILER, path].sort()
        spellers(tree, ISOLATION_READ).contains(path)
    }

    // Scenario: verification/verification-hardening / Every shipped dialect declares its isolation
    // FR5, NFR-S2, D4: every production agent dialect is listed, and its describe declares a
    //     configuration-directory variable or a policy-disabling flag
    def "FR5, D4: every shipped agent dialect is listed and its describe declares its isolation"() {
        given:
        def tree = productionCode()

        expect: 'the scan reached the tree and every listed dialect'
        tree.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        DIALECTS.keySet().every { tree.containsKey(it) }

        and: 'the dialects production declares are exactly the listed ones'
        dialects(tree) == DIALECTS.keySet().sort()

        and: 'each listed describe declares a variable or a flag'
        undeclared(DIALECTS.collectEntries { path, describe ->
            [(path): describe.get()]
        }).isEmpty()
    }

    // FR5, D4: an unlisted dialect and a listed one declaring neither are each reported by the verdict
    //     the feature above takes, so the gate is shown to fire
    def "FR5, D4: a planted unlisted dialect and a planted describe declaring no isolation are reported"() {
        given:
        def planted = AGENT_MAIN + 'planted/PlantedDialect.java'
        def source = RepoSourceTree.stripComments('''
            public final class PlantedDialect implements java.io.Serializable, AgentDialect<String> {
            }
        ''')
        def tree = productionCode() + [(planted): source]
        def bare = new FakeDialect(configDirVariable: null, policyFlags: [])

        expect: 'the scan finds the planted dialect beside the listed ones'
        dialects(tree) == (DIALECTS.keySet() + planted).sort()
        dialects(tree) != DIALECTS.keySet().sort()

        and: 'a describe declaring neither is named; one declaring either is not'
        undeclared([
            (planted): bare.describe(),
            variable: new FakeDialect().describe(),
            flag: new FakeDialect(configDirVariable: null, policyFlags: ['--no-repo-policy']).describe()
        ]) == [planted]
    }

    /** The test fixtures are not shipped: their dialect is the runner's spec double, never a release's. */
    private static List<String> dialects(Map<String, String> tree) {
        spellers(tree.findAll { path, code ->
            !path.startsWith('test-fixtures/')
        }, DIALECT_DECLARATION)
    }

    /** The keys whose describe declares neither a configuration-directory variable nor a flag, sorted. */
    private static List<String> undeclared(Map<String, Describe> describes) {
        describes.findAll { key, describe ->
            describe.configDirVariable() == null && describe.policyDisablingFlags().isEmpty()
        }.keySet().sort()
    }

    /** Every production source by its relative path, comments stripped. */
    private static Map<String, String> productionCode() {
        RepoSourceTree.productionSources().collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    /** The files whose code matches {@code shape}, sorted. */
    private static List<String> spellers(Map<String, String> tree, String shape) {
        tree.findAll { path, code -> code =~ shape }.keySet().sort()
    }
}
