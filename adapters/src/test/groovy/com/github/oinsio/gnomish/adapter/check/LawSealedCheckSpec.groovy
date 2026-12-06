package com.github.oinsio.gnomish.adapter.check

import com.github.oinsio.gnomish.adapter.law.GitObjectsLawSource
import com.github.oinsio.gnomish.adapter.law.LawMaterializer
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.GitObjectsFixture
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR1, M1 of harden-verification-integrity (design D8 as amended 2026-12-02 and 2026-12-04), end to
 * end on the host: a command check of a run bound to a law commit runs the law commit's script from
 * {@code $GNOMISH_LAW_DIR}, sealed into its environment by the run's {@link LawMaterializer} through
 * the runner's run binding, while the working copy the check runs in holds the gnome's edit of that
 * script — the edit has no effect on the verdict.
 */
class LawSealedCheckSpec extends Specification implements GitObjectsFixture, ShellCommandCheckRunnerTestSupport {

    private static final Map<String, String> LAW = [
        '.gnomish/config.yaml' : 'stages: []\n',
        '.gnomish/verify/run-tests.sh' : 'echo law-commit-tests; exit 1\n',
    ]

    @TempDir
    Path tempDir

    // Scenario: verification/sealed-assets / Gnome edit to a script is irrelevant
    def "M1: a check running \$GNOMISH_LAW_DIR/verify/run-tests.sh runs the law commit's script, not the working copy's edit"() {
        given: 'the run law over the law commit, and a working copy whose copy of the script passes'
        def git = openGitObjects(seedBareRepo(tempDir.resolve('origin'), LAW, [:]), tempDir)
        def law = new LawMaterializer(new GitObjectsLawSource(git, git.resolveRef('refs/heads/base').get(), '.gnomish'))
        Path workingCopy = Files.createDirectories(tempDir.resolve('work'))
        Path edited = workingCopy.resolve('.gnomish/verify/run-tests.sh')
        Files.createDirectories(edited.parent)
        Files.writeString(edited, 'echo gnome-edit; exit 0\n')
        def runner = new ShellCommandCheckRunner(new VirtualClock()).forRun(TestChildEnvironment.hostAllowlist(), law)

        when:
        def outcome = runner.probe(command('sh "$GNOMISH_LAW_DIR/verify/run-tests.sh"'), new DirectoryWorkspace(workingCopy))

        then: 'the law commit\'s failing script decided the verdict; the edit stayed in the working copy only'
        derived(outcome) instanceof Verdict.Fail
        findingsOf(outcome)[0].details().contains('law-commit-tests')
        !findingsOf(outcome)[0].details().contains('gnome-edit')
        Files.readString(edited) == 'echo gnome-edit; exit 0\n'
    }
}
