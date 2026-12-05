package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.SealedTree
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.charset.StandardCharsets
import spock.lang.Specification

/**
 * The one port contract of {@link TaskExecutionEnvironment#sealTree} (design D7 of
 * harden-verification-integrity), run over the identical {@link #TREE} against both adapters — the
 * host adapter in {@code :sandbox:docker}, the container adapter on a real daemon in {@code
 * :adapters:git}: the sealed directory holds exactly the tree's files byte for byte, outside the
 * working copy; every write by the task user fails and leaves the content unchanged; a sealed
 * script runs; a re-run is idempotent and a second tree replaces the first whole. Every child of
 * an environment that holds a sealed tree finds it as {@code GNOMISH_LAW_DIR}, no child of one
 * that holds none does, and a caller's fragment can set the variable in neither case (design D8 as
 * amended 2026-12-02). The two adapters are two strategies of one port held to this spec, not a
 * declared pair.
 *
 * <p>Every probe runs through the port's own {@code exec}, as the task user, with the directory as
 * a positional argument of {@code sh -c}. The scenario markers of {@code verification/sealed-assets}
 * sit on the concrete specs, which the spec-contract gate reads; this source set is not read.
 *
 * <p>Implements FR1, NFR-S1, NFR-R1 of harden-verification-integrity.
 */
abstract class SealedTreeContractSpec extends Specification {

    /** The tree both adapters seal: nested directories, a script, an empty file, odd names, raw bytes. */
    static final Map<String, byte[]> TREE = [
        'config.yaml' : 'stages: []\n'.getBytes(StandardCharsets.UTF_8),
        'verify/run-tests.sh' : 'echo law-script\n'.getBytes(StandardCharsets.UTF_8),
        'verify/empty' : new byte[0],
        'stages/plan/a file.md' : 'Plan the work.'.getBytes(StandardCharsets.UTF_8),
        'stages/-dash.md' : 'dash\n'.getBytes(StandardCharsets.UTF_8),
        'blob.bin' : [0, 1, -1, 10, 13, 92] as byte[],
    ]

    /** A materialized environment of the adapter under test; disposed after each feature. */
    protected abstract TaskExecutionEnvironment arrange()

    protected TaskExecutionEnvironment env

    def cleanup() {
        env?.dispose()
    }

    protected LawDir sealed(Map<String, byte[]> files = TREE) {
        env = env ?: arrange()
        env.sealTree(SealedTree.of(files))
    }

    /** Runs {@code script} as the task user with the law directory as {@code $1}; exit code and output. */
    protected Map shell(LawDir dir, String script) {
        run([
            'sh',
            '-c',
            script,
            'gnomish',
            dir.path()
        ], [:])
    }

    private Map run(List<String> argv, Map<String, String> fragment) {
        def handle = env.exec(new ExecCommand(argv, fragment, null, StderrPolicy.MERGED))
        def out = new String(handle.output().stream().readAllBytes(), StandardCharsets.UTF_8)
        [code: handle.waitForExit(), out: out]
    }

    /** What a child of the environment finds as {@code GNOMISH_LAW_DIR}, {@code null} when unset. */
    protected String lawDirSeen(Map<String, String> fragment = [:]) {
        def seen = run([
            'sh',
            '-c',
            'printf "%s" "${GNOMISH_LAW_DIR-<unset>}"'
        ], fragment)
        assert seen.code == 0
        seen.out == '<unset>' ? null : seen.out
    }

    /**
     * Every file of the sealed directory and its bytes, read as the task user through the port's
     * {@code exec} — never through the file channel, whose roots the container's law directory lies
     * outside of. Per file one path line, then its content in base64 on one line.
     */
    protected Map<String, byte[]> contents(LawDir dir) {
        def listed = shell(dir, 'cd "$1" && find . -type f | sort | while IFS= read -r f; do'
                + ' printf "%s\\n" "${f#./}"; base64 < "$f" | tr -d "\\n"; echo; done')
        assert listed.code == 0
        listed.out.readLines().collate(2).collectEntries { pair ->
            [(pair[0]): Base64.decoder.decode(pair.size() > 1 ? pair[1] : '')]
        }
    }

    protected static boolean sameTree(Map<String, byte[]> actual, Map<String, byte[]> expected) {
        actual.keySet() == expected.keySet() && expected.every { path, bytes ->
            Arrays.equals(actual[path], bytes)
        }
    }

    def "D7: the sealed directory holds exactly the tree's files, byte for byte, outside the working copy"() {
        when:
        def dir = sealed()
        def workingCopy = shell(dir, 'pwd -P').out.strip()

        then: 'the files and their bytes are the tree, and nothing else; where it lives is each adapter\'s'
        sameTree(contents(dir), TREE)
        !dir.path().startsWith(workingCopy + '/')
    }

    def "NFR-S1: every write by the task user fails, and the content stays the tree (#write)"() {
        given:
        def dir = sealed()

        expect: 'the write refused, the directory unchanged'
        shell(dir, script).code != 0
        sameTree(contents(dir), TREE)

        where:
        write | script
        'create a file' | 'echo x > "$1/planted"'
        'overwrite a script' | 'echo "exit 0" > "$1/verify/run-tests.sh"'
        'append to a file' | 'echo x >> "$1/config.yaml"'
        'remove a file' | 'rm -f "$1/config.yaml"'
        'rename a file' | 'mv "$1/config.yaml" "$1/verify/config.yaml"'
        'create a directory' | 'mkdir "$1/verify/more"'
        'remove a directory' | 'rm -rf "$1/stages/plan"'
    }

    def "NFR-S1: the port's own file channel cannot write into the sealed directory"() {
        given:
        def dir = sealed()

        when:
        env.putFile(dir.path() + '/verify/run-tests.sh', 'exit 0'.bytes)

        then:
        thrown(RuntimeException)
        sameTree(contents(dir), TREE)
    }

    // Run through `sh`, never directly: a new executable file run directly costs seconds of macOS
    // assessment per feature (testing.md, "Stand-ins are prepared, not generated"); the execute bit
    // itself is each adapter's mode feature.
    def "FR1: a sealed script runs"() {
        given:
        def dir = sealed()

        when:
        def run = shell(dir, 'sh "$1/verify/run-tests.sh"')

        then:
        run.code == 0
        run.out == 'law-script\n'
    }

    def "NFR-R1: a re-run with the same tree finds the same directory and content; a second tree replaces the first whole"() {
        given:
        def first = sealed()

        when: 'the same tree again'
        def again = sealed()

        then:
        again == first
        sameTree(contents(again), TREE)

        when: 'another tree'
        def other = ['verify/run-tests.sh': 'echo other\n'.getBytes(StandardCharsets.UTF_8)]
        def replaced = sealed(other)

        then: 'exactly the other tree: nothing of the first survives'
        replaced == first
        sameTree(contents(replaced), other)
    }

    def "FR1: an empty tree seals an empty directory"() {
        when:
        def dir = sealed([:])

        then:
        contents(dir).isEmpty()
        shell(dir, 'echo x > "$1/planted"').code != 0
    }

    // D8 as amended 2026-12-02: the variable is the environment's, added once it holds a sealed tree.
    def "FR1: after a seal every child finds the sealed directory as GNOMISH_LAW_DIR"() {
        when:
        def dir = sealed()

        then:
        lawDirSeen() == dir.path()
        shell(dir, 'sh "$GNOMISH_LAW_DIR/verify/run-tests.sh"').out == 'law-script\n'
    }

    def "FR1: before a seal no child finds GNOMISH_LAW_DIR"() {
        when:
        env = arrange()

        then:
        lawDirSeen() == null
    }

    def "FR1: a caller's fragment cannot set GNOMISH_LAW_DIR, before a seal or after one"() {
        given:
        env = arrange()
        def planted = [GNOMISH_LAW_DIR: '/planted', OTHER: 'kept']

        expect: 'before a seal: the planted value is dropped, the rest of the fragment kept'
        lawDirSeen(planted) == null
        run([
            'sh',
            '-c',
            'printf "%s" "$OTHER"'
        ], planted).out == 'kept'

        when:
        def dir = sealed()

        then: 'after one: the sealed directory, whatever the fragment said'
        lawDirSeen(planted) == dir.path()
    }
}
