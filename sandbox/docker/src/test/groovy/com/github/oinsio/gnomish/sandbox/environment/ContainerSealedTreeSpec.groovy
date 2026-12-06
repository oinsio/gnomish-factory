package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.SealedTree
import java.nio.charset.StandardCharsets
import spock.lang.Specification

/**
 * FR1, NFR-S1 of harden-verification-integrity: the container seal verified without a daemon (the
 * scripted {@link DockerCli} of the file-channel specs) — one exec as root, the seal script with the
 * directory as its only argument, the tree on the exec's input framed path line then base64 line,
 * the box's fixed law directory handed back, and a failing exec thrown with the box's own words.
 * What the script does in a real box is {@code ContainerSealedTreeContractSpec}'s.
 */
class ContainerSealedTreeSpec extends Specification {

    ScriptedFileChannelDockerCli docker = new ScriptedFileChannelDockerCli()

    private LawDir seal(Map<String, byte[]> files) {
        new ContainerFileChannel(docker, new ContainerExecLaunches(BoxNames.minted('k1'), '/gnomish/work', ['TOKEN'] as Set), '/gnomish/work', '/gnomish/scratch')
        .sealTree(ContainerTaskExecutionEnvironment.LAW_DIR, SealedTree.of(files))
    }

    // NFR-S3: the one root exec names no path but the fixed law directory, outside /gnomish.
    def "FR1: the seal is one exec as root of the seal script, naming only the law directory"() {
        when:
        def dir = seal(['verify/run.sh': 'echo law\n'.getBytes(StandardCharsets.UTF_8)])

        then:
        dir == new LawDir('/gnomish-law')
        docker.starts.size() == 1
        docker.starts[0] == [
            'exec',
            '--user',
            '0',
            '-w',
            '/gnomish/work',
            '-i',
            FactoryDockerLabels.containerName(BoxNames.name('k1')),
            'sh',
            '-c',
            ContainerSealedTree.SEAL_SCRIPT,
            'gnomish',
            '/gnomish-law'
        ]
    }

    def "FR1: the tree reaches the exec's input as a path line then a base64 line per file, in path order"() {
        when:
        seal(['b/two': [0, -1] as byte[], 'a': 'one'.getBytes(StandardCharsets.UTF_8), 'c': new byte[0]])

        then:
        new String(docker.fed(0), StandardCharsets.UTF_8) == 'a\nb25l\nb/two\nAP8=\nc\n\n'
    }

    def "FR1: an empty tree is an empty input, still sealed"() {
        when:
        seal([:])

        then:
        docker.fed(0).length == 0
        docker.starts.size() == 1
    }

    def "NFR-S1: a failing seal throws naming the directory, the exit and the box's stderr"() {
        given:
        docker.script.exit = 1
        docker.script.stderr = 'mkdir: cannot create directory: File exists'

        when:
        seal(['a': 'x'.bytes])

        then:
        def e = thrown(UncheckedIOException)
        e.cause.message == 'in-box seal of /gnomish-law failed with exit 1; stderr: mkdir: cannot create directory: File exists'
    }

    def "the seal script stops at the first failed step and touches the tree only by its own directory"() {
        expect:
        ContainerSealedTree.SEAL_SCRIPT.startsWith('set -eu\n')
        ContainerSealedTree.SEAL_SCRIPT.contains('cd -- "$1"\n')
        ContainerSealedTree.SEAL_SCRIPT.endsWith('chown -R 0:0 .\nchmod -R 0555 .\n')
    }

    def "NFR-S1: the root launch forwards no variable and still withholds the declared credential names"() {
        when:
        def launch = new ContainerExecLaunches(BoxNames.minted('k1'), '/gnomish/work', ['TOKEN'] as Set)
        .asRoot(com.github.oinsio.gnomish.subprocess.StdinSource.NONE, ['true'])

        then:
        launch.argv() == [
            'exec',
            '--user',
            '0',
            '-w',
            '/gnomish/work',
            FactoryDockerLabels.containerName(BoxNames.name('k1')),
            'true'
        ]
        launch.environment().isEmpty()
        launch.withheld() == ['TOKEN'] as Set
    }
}
