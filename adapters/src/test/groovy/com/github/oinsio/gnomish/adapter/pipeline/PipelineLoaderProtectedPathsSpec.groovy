package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR2 of harden-verification-integrity: the law's top-level {@code protected:} globs and a stage's
 * {@code allows-protected} at load. A glob is validated by its text alone — read by the factory's
 * one glob grammar ({@code ProtectedGlob.parse}, design D8 as amended 2026-12-04), nothing that
 * lies in the law tree — and {@code allows-protected} under no globs is a located error naming the
 * stage.
 */
class PipelineLoaderProtectedPathsSpec extends Specification implements PipelineLoaderFixtureSupport {

    @TempDir
    Path root

    private static final String CONFIG = 'schemaVersion: "1"\nautonomy:\n  attemptLimit: 3\n'

    private LoadOutcome loadWith(String protectedSection, String buildExtra = '') {
        writeValidTree()
        write('config.yaml', CONFIG + protectedSection)
        if (buildExtra) {
            write('stages/build/stage.yaml', buildManifest() + buildExtra)
        }
        loadTree()
    }

    private static List<ConfigError> errorsOf(LoadOutcome outcome) {
        (outcome as LoadOutcome.Invalid).errors()
    }

    // FR2: the declared globs reach the model in order, and allows-protected reaches its stage
    def "FR2: the protected globs load in declaration order and allows-protected is carried per stage"() {
        when:
        def outcome = loadWith('protected:\n  - src/test/**\n  - gradlew\n  - "**/*.snap"\n',
                'allows-protected: true\n')

        then:
        def model = (outcome as LoadOutcome.Loaded).definition()
        model.protectedGlobs()*.text() == [
            'src/test/**',
            'gradlew',
            '**/*.snap'
        ]
        model.findStage('build').allowsProtected()
        !model.findStage('plan').allowsProtected()
    }

    // FR2: a law that declares nothing protects nothing, and no stage allows anything
    def "FR2: a law without protected: loads with no globs and no stage allowing protected changes"() {
        when:
        def outcome = loadWith('')

        then:
        def model = (outcome as LoadOutcome.Loaded).definition()
        model.protectedGlobs() == []
        model.stages().every { !it.allowsProtected() }
    }

    // Scenario: verification/sealed-assets / Traversal in a glob
    def "FR2: a glob that climbs out of the repository is a located error naming the glob"() {
        when:
        def outcome = loadWith('protected:\n  - src/test/**\n  - ../secrets/**\n')

        then: 'no pipeline loads, and the one error names the file, the entry and the glob'
        errorsOf(outcome) == [
            new ConfigError('config.yaml', 'protected[1]',
            "invalid protected glob '../secrets/**'; a protected glob must be a normalized relative path with no absolute prefix and no '.'/'..' segments")
        ]
    }

    // FR2: every lexical refusal names its glob at its index
    def "FR2: the glob '#glob' is refused by its text"() {
        when:
        def outcome = loadWith("protected:\n  - ${yaml}\n")

        then:
        def errors = errorsOf(outcome)
        errors*.file() == ['config.yaml']
        errors*.where() == ['protected[0]']
        errors[0].message() == "invalid protected glob '${glob}'; a protected glob must be a normalized relative path with no absolute prefix and no '.'/'..' segments"

        where:
        glob | yaml
        '/etc/**' | '/etc/**'
        'src/../build' | 'src/../build'
        './gradlew' | './gradlew'
        'src/test/..' | 'src/test/..'
        '' | '""'
        '  ' | '"  "'
        '' | ''
    }

    // Scenario: verification/sealed-assets / A glob outside the grammar is refused at load
    def "FR2: a glob the grammar refuses is a located error naming the glob and the reserved character"() {
        when:
        def outcome = loadWith('protected:\n  - gradlew\n  - "src/[test/**"\n')

        then: 'no pipeline loads, and the one error names the file, the entry, the glob and the character'
        errorsOf(outcome) == [
            new ConfigError('config.yaml', 'protected[1]',
            "invalid protected glob 'src/[test/**'; '[' is reserved in a protected glob; name such a file with '?' in its place")
        ]
    }

    // FR2: the grammar's refusals reach the loader with their reason, each at its own index
    def "FR2: the glob '#glob' is refused by the grammar with its reason"() {
        when:
        def outcome = loadWith("protected:\n  - \"${glob}\"\n")

        then:
        errorsOf(outcome) == [
            new ConfigError('config.yaml', 'protected[0]', "invalid protected glob '${glob}'; ${reason}".toString())
        ]

        where:
        glob | reason
        '{a,b}/x' | "'{' is reserved in a protected glob; name such a file with '?' in its place"
        'src/**.java' | "'**' joined to other text in segment '**.java' is reserved; '**' must be a whole segment"
        'src//test' | "an empty segment is refused; segments are separated by a single '/'"
    }

    // FR2: every refused glob of one law is reported in one pass, in declaration order
    def "FR2: a grammar refusal and a law-tree refusal are reported together, and no allows-protected error follows"() {
        when:
        def outcome = loadWith('protected:\n  - "a]"\n  - .gnomish/x\n', 'allows-protected: true\n')

        then:
        errorsOf(outcome)*.where() == [
            'protected[0]',
            'protected[1]'
        ]
    }

    // FR2: a glob in the law tree is redundant — the law directory already protects it
    def "FR2: the glob '#glob' lies in the law tree and is refused as redundant"() {
        when:
        def outcome = loadWith("protected:\n  - gradlew\n  - ${glob}\n")

        then:
        errorsOf(outcome) == [
            new ConfigError('config.yaml', 'protected[1]',
            "protected glob '${glob}' lies in the law tree .gnomish/, which the law directory already protects; remove it".toString())
        ]

        where:
        glob << [
            '.gnomish',
            '.gnomish/**',
            '.gnomish/verify/run-tests.sh'
        ]
    }

    // FR2: a glob that only resembles the law root, or reaches beyond it by a wildcard, is accepted
    def "FR2: the glob '#glob' is not in the law tree and loads"() {
        when:
        def outcome = loadWith("protected:\n  - \"${glob}\"\n")

        then:
        (outcome as LoadOutcome.Loaded).definition().protectedGlobs()*.text() == [glob]

        where:
        glob << [
            '**',
            '*/verify/**',
            'src/.gnomish/**',
            '.gnomish-task/**',
            '.gnomishx'
        ]
    }

    // Scenario: pipeline/pipeline-config / allows-protected without protected
    def "FR2: allows-protected on a stage of a law without protected: is a located error naming the stage"() {
        when:
        def outcome = loadWith(section, 'allows-protected: true\n')

        then: 'no pipeline loads, and the one error is located at the key of the stage manifest'
        errorsOf(outcome) == [
            new ConfigError('stages/build/stage.yaml', 'allows-protected',
            "stage 'build' declares allows-protected, but the law declares no protected: globs")
        ]

        where:
        section << ['', 'protected: []\n']
    }

    // FR2: allows-protected: false grants nothing, so it needs no protected: list
    def "FR2: allows-protected: false on a law without protected: loads"() {
        when:
        def outcome = loadWith('', 'allows-protected: false\n')

        then:
        !(outcome as LoadOutcome.Loaded).definition().findStage('build').allowsProtected()
    }
}
