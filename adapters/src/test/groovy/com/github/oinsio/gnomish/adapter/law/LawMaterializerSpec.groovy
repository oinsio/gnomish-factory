package com.github.oinsio.gnomish.adapter.law

import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.GitObjectsFixture
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment
import com.github.oinsio.gnomish.subprocess.ProcessLaunch
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR1, NFR-S1, NFR-R1, NFR-C1 of harden-verification-integrity: the law tree reaches a real host
 * environment from the law commit's objects — through {@link GitObjectsLawSource}, the source every
 * ref-bound path uses — while the environment's working copy holds an edited copy of the same
 * files. The sealed directory holds exactly the law tree, a script run from it is the law commit's,
 * a write into it fails, and a re-run finds the same content. The child finds the directory as
 * {@code GNOMISH_LAW_DIR} because the environment holds the sealed tree — no fragment names it.
 */
class LawMaterializerSpec extends Specification implements GitObjectsFixture {

    private static final Map<String, String> LAW = [
        '.gnomish/config.yaml' : 'stages: []\n',
        '.gnomish/verify/run-tests.sh' : 'echo law-commit-tests\n',
        '.gnomish/stages/plan/instructions.md': 'Plan the work.',
        'outside.md' : 'Not law.',
    ]

    /** A link under the law root: the law source refuses it, so the law directory leaves it out. */
    private static final Map<String, String> LINKS = ['.gnomish/alias.md': 'config.yaml']

    @TempDir
    Path tempDir

    TaskExecutionEnvironment env

    def cleanup() {
        env?.dispose()
    }

    private LawMaterializer materializer() {
        def git = openGitObjects(seedBareRepo(tempDir, LAW, LINKS), tempDir)
        new LawMaterializer(new GitObjectsLawSource(git, git.resolveRef('refs/heads/base').get(), '.gnomish'))
    }

    /** A host environment whose working copy carries the gnome's edit of the law's test script. */
    private TaskExecutionEnvironment edited() {
        Path workingCopy = Files.createDirectories(tempDir.resolve('work'))
        Path script = workingCopy.resolve('.gnomish/verify/run-tests.sh')
        Files.createDirectories(script.parent)
        Files.writeString(script, 'echo gnome-edit\n')
        env = new HostTaskExecutionEnvironment(workingCopy, new VirtualClock(), TestChildEnvironment.hostAllowlist(), ProcessLaunch.grouped())
        env.materialize('task/law', null)
        env
    }

    private Map run(LawDir dir, String script) {
        def handle = env.exec(new ExecCommand(['sh', '-c', script], [:], null, StderrPolicy.MERGED))
        def out = new String(handle.output().stream().readAllBytes(), StandardCharsets.UTF_8)
        [code: handle.waitForExit(), out: out]
    }

    private static Map<String, String> files(LawDir dir) {
        Path root = Path.of(dir.path())
        Files.walk(root).withCloseable { walk ->
            walk.filter {
                Files.isRegularFile(it)
            }.toList().collectEntries {
                [(root.relativize(it).toString()): Files.readString(it)]
            }
        }
    }

    // Scenario: verification/sealed-assets / Gnome edit to a script is irrelevant
    def "FR1: a script run from the law directory is the law commit's, whatever the working copy holds"() {
        given:
        def box = edited()

        when:
        def dir = materializer().seal(box)
        def ran = run(dir, 'sh "$GNOMISH_LAW_DIR/verify/run-tests.sh"; cat .gnomish/verify/run-tests.sh')

        then: 'the law commit\'s script ran; the working copy still holds the edit'
        ran.code == 0
        ran.out == 'law-commit-tests\necho gnome-edit\n'
    }

    // Scenario: verification/sealed-assets / The law directory holds exactly the law tree
    def "NFR-C1: the law directory holds exactly the law tree's files, each as the law source reads it"() {
        given:
        def materializer = materializer()

        when:
        def dir = materializer.seal(edited())

        then: 'every law file and nothing else: not the link, not the file outside the law root'
        files(dir) == [
            'config.yaml' : 'stages: []\n',
            'verify/run-tests.sh' : 'echo law-commit-tests\n',
            'stages/plan/instructions.md': 'Plan the work.',
        ]
    }

    // Scenario: verification/sealed-assets / Write to the law dir fails
    def "NFR-S1: a write into the law directory fails, and the content stays the law's"() {
        given:
        def dir = materializer().seal(edited())

        when:
        def write = run(dir, 'echo "exit 0" > "$GNOMISH_LAW_DIR/verify/run-tests.sh"')

        then:
        write.code != 0
        files(dir)['verify/run-tests.sh'] == 'echo law-commit-tests\n'
    }

    def "NFR-R1: a re-run on the same environment finds the same directory and content"() {
        given:
        def materializer = materializer()
        def box = edited()
        def first = materializer.seal(box)
        def content = files(first)

        when:
        def again = materializer.seal(box)

        then:
        again == first
        files(again) == content
    }
}
