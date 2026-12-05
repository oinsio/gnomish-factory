package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR10 of harden-verification-integrity (design D11): the keys {@code requiresFresh} of a stage's
 * {@code sandbox} block and {@code verifyIn} of a check are removed, and the loader names each — in
 * the spelling a manifest bound and in the kebab-case spelling the operator guide used — as a located
 * error saying it was removed, so a stale manifest fails at load instead of losing a property in
 * silence. Every other unknown key keeps the unknown-field message.
 */
class PipelineLoaderRemovedKeySpec extends Specification implements PipelineLoaderFixtureSupport {

    @TempDir
    Path root

    private static final String FRESH = 'every attempt runs in a box of its own'
    private static final String VERIFY_IN = "every check runs in a box of its own, never in the round's box"

    private LoadOutcome loadBuildWith(String from, String to) {
        writeValidTree()
        String manifest = buildManifest()
        assert manifest.contains(from)
        write('stages/build/stage.yaml', manifest.replace(from, to))
        loadTree()
    }

    // Scenario: pipeline/pipeline-config / A removed key is a located error
    def "FR10: a build manifest declaring '#key' #where is a located load error naming the key and its removal"() {
        when:
        def outcome = loadBuildWith(from, to)

        then: 'no pipeline loads, and the one error names the key, the manifest and the removal'
        outcome instanceof LoadOutcome.Invalid
        (outcome as LoadOutcome.Invalid).errors() == [
            new ConfigError('stages/build/stage.yaml', location,
            "key '${key}' was removed: ${reason}; delete it from the manifest".toString())
        ]

        where:
        key | where | from | to | location | reason
        'requiresFresh' | 'in its sandbox block' | '  model: cli-model\n' | '  model: cli-model\n  sandbox:\n    requiresFresh: true\n' | 'executor.sandbox.requiresFresh' | FRESH
        'requires-fresh' | 'in its sandbox block' | '  model: cli-model\n' | '  model: cli-model\n  sandbox:\n    requires-fresh: true\n' | 'executor.sandbox.requires-fresh' | FRESH
        'verifyIn' | 'on an external check' | '    checkId: ci\n' | '    checkId: ci\n    verifyIn: fresh-box\n' | 'verify[1].verifyIn' | VERIFY_IN
        'verify-in' | 'on a builtin check' | '    name: files_exist\n' | '    name: files_exist\n    verify-in: same-box\n' | 'verify[0].verify-in' | VERIFY_IN
    }

    // FR10: the removed keys are refused by name on every check form, the explicit executor form included
    def "FR10: '#key' on a #form check is the removed-key error"() {
        when:
        def outcome = loadBuildWith('''  - type: external
    checkId: ci
''', entry + "    ${key}: fresh-box\n")

        then:
        def errors = (outcome as LoadOutcome.Invalid).errors()
        errors*.where() == ["verify[1].${key}".toString()]
        errors[0].message().startsWith("key '${key}' was removed")

        where:
        form | key | entry
        'command' | 'verifyIn' | '  - type: command\n    command: make\n'
        'command' | 'verify-in' | '  - type: command\n    command: make\n'
        'executor:' | 'verifyIn' | '  - executor: acme\n    checkId: gate\n'
    }

    // FR10: only the removed keys get the removal's wording; any other unknown key keeps its message
    def "FR10: an unknown key that was never a field keeps the unknown-field message"() {
        when:
        def outcome = loadBuildWith('    checkId: ci\n', '    checkId: ci\n    freshness: always\n')

        then:
        (outcome as LoadOutcome.Invalid).errors()*.message() == ["unknown field 'freshness'"]
    }
}
