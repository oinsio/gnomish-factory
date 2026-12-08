package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The {@code rulesFile} of a stage's {@code decisions:} section, loaded end to end through the real
 * {@link PipelineLoader} (FR1 of add-decision-arbiter): it is required, and it must resolve to a
 * regular file inside {@code .gnomish/} — a lexical climb or a symlink out is refused by the
 * referenced-file check's traversal guard before anything is read.
 */
class PipelineLoaderDecisionsRulesFileSpec extends Specification implements DecisionsFixtureSupport {

    @TempDir
    Path root

    Path getRoot() {
        root
    }

    def "FR1: a decisions section with no rulesFile is a located error"() {
        given:
        writeDecisions('''\
  executor:
    type: agent-cli
    model: m
''')

        expect:
        loadInvalid() == [
            new ConfigError(MANIFEST, 'decisions.rulesFile', "missing required field 'decisions.rulesFile'")
        ]
    }

    // Scenario: pipeline/pipeline-config / Escaping rulesFile rejected
    def "FR1: a rulesFile resolving outside .gnomish/ by #how is a located error, never read"() {
        given:
        writeDecisions("""\
  executor:
    type: agent-cli
    model: m
  rulesFile: ${ref}
""")
        Files.writeString(root.resolveSibling('outside-rules.md'), 'outside\n')
        Files.createSymbolicLink(root.resolve('stages/plan/linked-rules.md'), root.resolveSibling('outside-rules.md'))

        expect:
        loadInvalid() == [
            new ConfigError(MANIFEST, 'decisions.rulesFile',
            "referenced decision-rules file '${ref}' escapes the configuration root".toString())
        ]

        where:
        how | ref
        'a lexical climb' | '../outside-rules.md'
        'a symlink' | 'stages/plan/linked-rules.md'
    }

    def "FR1: a rulesFile that does not exist is a located error"() {
        given:
        writeDecisions('''\
  executor:
    type: agent-cli
    model: m
  rulesFile: stages/plan/missing-rules.md
''')

        expect:
        loadInvalid() == [
            new ConfigError(MANIFEST, 'decisions.rulesFile',
            "referenced decision-rules file 'stages/plan/missing-rules.md' does not exist")
        ]
    }
}
