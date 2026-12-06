package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.fake.FakeAgentBinary
import java.nio.file.Files
import java.nio.file.Path

/**
 * The project and law of {@link ProtectedPathsContainerE2ESpec} (task 11.2 of harden-verification-integrity;
 * M1, G4): a build wrapper {@code gradlew} and a test under {@code src/test/}, and a law in {@code .gnomish/}
 * that protects both and verifies its one stage {@code build} with {@code diff-scope}, then an advisory lint
 * that fails with {@link #LINT_FINDINGS}, then a blocking test script — both scripts read from the sealed law
 * directory, {@code GNOMISH_LAW_DIR}. The stage allows two attempts.
 */
final class ProtectedPathsLaw {

    /** The advisory lint check's command line, which its recorded reference carries. */
    static final String LINT = 'sh "$GNOMISH_LAW_DIR/verify/lint.sh"'

    /** The blocking test check's command line, which its recorded reference carries. */
    static final String TESTS = 'sh "$GNOMISH_LAW_DIR/verify/run-tests.sh"'

    /** The findings the lint writes to its findings file before it exits 1. */
    static final List<String> LINT_FINDINGS = [
        'unused import',
        'line too long',
        'missing javadoc'
    ]

    private static final String STAGE = """\
purpose: build it
executor:
  type: agent-cli
  model: claude-fake-main-1
instructions: stages/build/instructions.md
verify:
  - executor: diff-scope
  - type: command
    command: '${LINT}'
    severity: advisory
  - type: command
    command: '${TESTS}'
advancement: auto
"""

    private static final String CONFIG = '''\
schemaVersion: "1"
autonomy:
  attemptLimit: 2
protected:
  - gradlew
  - src/test/**
tracker:
  type: github
  github:
    api-url: https://api.github.com
    repo: acme/widgets
'''

    private ProtectedPathsLaw() {}

    /** Writes the project and its law into {@code project}, uncommitted. */
    static void writeInto(Path project) {
        // The wrapper's one text: the restoring round's copy, so its attempt leaves the path unchanged.
        Files.copy(FakeAgentBinary.rootDir().resolve('scenarios/gradlew-restore-round/workspace-files/gradlew'),
                project.resolve('gradlew'))
        def findings = LINT_FINDINGS.collect {
            '{"message":"' + it + '"}'
        }.join(',')
        [
            'src/test/FooSpec.groovy' : 'expect: false\n',
            '.gnomish/pipeline.yaml' : 'stages:\n  - build\n',
            '.gnomish/config.yaml' : CONFIG,
            '.gnomish/stages/build/stage.yaml' : STAGE,
            '.gnomish/stages/build/instructions.md': 'build it\n',
            '.gnomish/verify/lint.sh' : "printf '{\"findings\":[${findings}]}' > \"\$GNOMISH_FINDINGS_FILE\"\nexit 1\n",
            '.gnomish/verify/run-tests.sh' : 'test -f output.txt\n'
        ].each { path, text ->
            def file = project.resolve(path)
            Files.createDirectories(file.parent)
            Files.writeString(file, text.toString())
        }
    }
}
