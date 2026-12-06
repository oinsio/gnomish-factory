package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.ContainerHarvestFetch
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.e2e.gitea.GiteaAvailability
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.file.Path
import spock.lang.IgnoreIf
import spock.lang.TempDir

/**
 * The container adapter passes the shared {@link SealedTreeContractSpec} against a real daemon
 * (design D7 of harden-verification-integrity), over the base image's non-root task user, and
 * additionally: the sealed directory is the fixed {@code /gnomish-law}, outside {@code /gnomish}
 * and under the root-owned {@code /}; every entry is owned by root at mode 0555, while the
 * environment's other execs still run as the task user; the task user can neither rename the
 * directory aside nor plant one in its place; and the one root exec creates and writes nothing
 * but that directory (NFR-S3).
 *
 * <p>Docker-gated like {@link ContainerTaskExecutionEnvironmentContractSpec}: skips cleanly when no
 * daemon is reachable. Each feature materializes a fresh, uniquely-keyed box; the base contract's
 * {@code cleanup()} disposes it.
 *
 * <p>Implements FR1, NFR-S1, NFR-S3, NFR-R1 of harden-verification-integrity.
 */
// Scenario: verification/sealed-assets / The law directory holds exactly the law tree
// Scenario: verification/sealed-assets / Write to the law dir fails
@IgnoreIf({
    !GiteaAvailability.dockerAvailable()
})
class ContainerSealedTreeContractSpec extends SealedTreeContractSpec implements BareGitRepoFixture {

    static final String BRANCH = 'gnomish/sealed'
    static final ResourceLimits LIMITS = new ResourceLimits('2', '512m', 256L, '10g')

    @TempDir
    Path tempDir

    String key

    def setupSpec() {
        GitSandboxImage.ensureBuilt()
    }

    @Override
    protected TaskExecutionEnvironment arrange() {
        def source = initWorkingRepo(tempDir, 'factory-clone-' + System.nanoTime())
        new File(source.toFile(), 'seed.txt').text = 'seed'
        commitAll(source)
        gitOutput(source, 'branch', BRANCH)
        key = 'sbx-sealed-' + System.nanoTime()
        def env = new ContainerTaskExecutionEnvironment(
                BoxEquipmentFixture.forBox(new DockerCli(), GitSandboxImage.IMAGE, LIMITS, new VirtualClock()),
                BoxNames.cell(key),
                new BoxGitLink(source, new ContainerHarvestFetch(new GitProcessRunner(), source)),
                ChildEnvAllowlist.none(),
                StampFixture.tracked())
        env.materialize(BRANCH, null)
        env
    }

    def "NFR-S1: every entry is owned by root at mode 0555, and the other execs run as the task user"() {
        when:
        def dir = sealed()
        def modes = shell(dir, 'find "$1" -exec stat -c "%u %a" {} + | sort -u')
        def user = shell(dir, 'id -u')

        then:
        modes.code == 0
        modes.out.readLines() == ['0 555']
        user.out.strip() != '0'
    }

    /** Runs {@code script} in the box as root, outside the port, with {@code arg} as {@code $1}. */
    private Map asRoot(String script, String arg) {
        def result = new DockerCli().run([
            'exec',
            '--user',
            '0',
            FactoryDockerLabels.containerName(BoxNames.name(key)),
            'sh',
            '-c',
            script,
            'gnomish',
            arg
        ])
        [code: result.exitCode(), out: result.stdout().forParsing()]
    }

    def "NFR-S1: the sealed directory is the fixed /gnomish-law, outside /gnomish, under a root-owned parent"() {
        when:
        def dir = sealed()
        def parent = shell(dir, 'stat -c "%u %a" "$(dirname "$1")"; test -w "$(dirname "$1")" && echo writable || echo refused')

        then:
        dir == ContainerTaskExecutionEnvironment.LAW_DIR
        dir.path() == '/gnomish-law'
        parent.out.readLines()[0].startsWith('0 ')
        parent.out.readLines()[1] == 'refused'
    }

    // Scenario: verification/sealed-assets / The law directory cannot be replaced
    def "NFR-S1: the task user cannot replace the sealed directory (#attempt)"() {
        given:
        def dir = sealed()

        expect: 'the attempt refused, and a check afterwards reads the sealed tree'
        shell(dir, script).code != 0
        sameTree(contents(dir), TREE)
        shell(dir, 'sh "$1/verify/run-tests.sh"').out == 'law-script\n'

        where:
        attempt | script
        'rename aside, plant its own' | 'mv "$1" "$1.aside" && mkdir "$1" && echo "exit 0" > "$1/config.yaml"'
        'remove, plant its own' | 'rm -rf "$1"; mkdir "$1" && echo "exit 0" > "$1/config.yaml"'
        'plant a sibling directory' | 'mkdir "$1.planted"'
    }

    // Scenario: verification/sealed-assets / The sealing step writes nowhere the task user can write
    def "NFR-S3: the root exec of the seal creates and writes only the law directory, whose parent the task user cannot write"() {
        given: 'a marker written by the task user just before the seal'
        env = arrange()
        def marker = ContainerTaskExecutionEnvironment.SCRATCH + '/seal-marker'
        assert shell(new LawDir(marker), 'touch "$1"').code == 0

        when:
        def dir = sealed()
        def touched = asRoot('find / \\( -path /proc -o -path /sys -o -path /dev \\) -prune'
                + ' -o \\( -newer "$1" -o -cnewer "$1" \\) -print', marker)
        def parent = shell(dir, 'test -w "$(dirname "$1")" && echo writable || echo refused')

        then: 'every path the seal changed is the law directory, its entries, and the entry in / that names it'
        touched.code == 0
        touched.out.readLines().sort() == (['/', '/gnomish-law'] + TREE.keySet().collectMany { path ->
            def parts = path.split('/')
            (1..parts.length).collect { n ->
                '/gnomish-law/' + parts[0..<n].join('/')
            }
        }).unique().sort()
        parent.out.strip() == 'refused'
    }
}
