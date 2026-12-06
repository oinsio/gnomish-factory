package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException
import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import spock.lang.Specification

/**
 * FR14, design D17 as amended and D18 of harden-verification-integrity: the free-space probe is a
 * one-shot {@code run --rm} of the sandbox image with no network, stamped as a probe on the
 * container and on the anonymous volume it mounts, that reports the volume's {@code df} — read into
 * a {@link DiskHeadroom} carrying the host's thresholds. A probe that ran and failed, or answered no
 * reading, is no refusal; a runtime that could not run it is the container-runtime precondition.
 */
class DockerRuntimeDiskProbeSpec extends Specification {

    static final String IMAGE = 'gnomish/img'
    static final BoxStamp STAMP = StampFixture.probe(BoxNames.name('k1'))
    static final DiskThresholds THRESHOLDS = new DiskThresholds(10, 5)

    def docker = new RecordingDockerCli()

    private DockerRuntimeDiskProbe probe() {
        new DockerRuntimeDiskProbe(docker, IMAGE, STAMP, THRESHOLDS)
    }

    def "the probe is a one-shot container of the image, no network, its stamp on the container and on its volume"() {
        given:
        def labels = FactoryDockerLabels.ownershipLabelArgs(STAMP)
        def volumeLabels = labels.indices.findAll {
            labels[it] == '--label'
        }.collect {
            ',"volume-label=' + labels[it + 1] + '"'
        }.join('')

        expect:
        DockerRuntimeDiskProbe.argv(IMAGE, STAMP) == ['run', '--rm'] + labels + [
            '--network',
            'none',
            '--mount',
            'type=volume,dst=/gnomish-probe' + volumeLabels,
            IMAGE,
            'sh',
            '-c',
            'df -P -k /gnomish-probe && df -P -i /gnomish-probe'
        ]
    }

    def "a label value holding a quote is doubled inside its quoted mount field"() {
        given:
        def stamp = StampFixture.probe(BoxNames.name('k1'), StampFixture.manual('pro"j'))

        expect:
        DockerRuntimeDiskProbe.argv(IMAGE, stamp).find {
            it.startsWith('type=volume')
        }
        .contains('"volume-label=com.github.oinsio.gnomish.project=pro""j"')
    }

    def "the two df reports become free and total bytes (from KiB) and inodes, with the thresholds"() {
        given:
        docker.diskReport = {
            -> RecordingDockerCli.dfReport(1000, 250, 400, 30)
        }

        when:
        def headroom = probe().read()

        then:
        headroom == new DiskHeadroom(250L * 1024, 1000L * 1024, 30, 400, THRESHOLDS)
        docker.runs == [
            DockerRuntimeDiskProbe.argv(IMAGE, STAMP)
        ]
    }

    def "a file-system name with spaces is read from the end of the row, and a negative free count reads as none"() {
        given:
        docker.diskReport = {
            ->
            'Filesystem 1024-blocks Used Available Capacity Mounted on\n' +
            'my disk  100  110  -10  100% /gnomish-probe\n' +
            'Filesystem Inodes IUsed IFree IUse% Mounted on\n' +
            'my disk  0  0  0  -  /gnomish-probe\n'
        }

        expect:
        probe().read() == new DiskHeadroom(0, 100L * 1024, 0, 0, THRESHOLDS)
    }

    def "a probe that answers no reading is a failed docker command, not a refusal: #why"() {
        given:
        docker.diskReport = { -> report }

        when:
        probe().read()

        then:
        def failed = thrown(DockerCommandFailedException)
        failed.message.contains('free-space probe')

        where:
        why | report
        'nothing printed' | ''
        'one report only' | 'Filesystem x\n/dev/vda1 100 50 50 50% /gnomish-probe\n'
        'counts that are no numbers' | 'h\n/dev/vda1 a b c 50% /gnomish-probe\n/dev/vda1 1 1 1 50% /gnomish-probe\n'
        'another mount point' | '/dev/vda1 100 50 50 50% /elsewhere\n/dev/vda1 100 50 50 50% /elsewhere\n'
    }

    def "a probe that ran and failed is a failed docker command carrying what docker said"() {
        given:
        docker.diskReport = { -> null }
        docker.onRun = { List<String> args ->
            DockerResult.of(125, '', 'no space left on device')
        }

        when:
        probe().read()

        then:
        def failed = thrown(DockerCommandFailedException)
        failed.message.contains('no space left on device')
    }

    def "a runtime that could not run the probe is the container-runtime precondition"() {
        given:
        docker.diskReport = { -> null }
        docker.onRun = { List<String> args ->
            throw new DockerUnavailableException('daemon down', null as Throwable)
        }

        when:
        probe().read()

        then:
        thrown(ContainerRuntimeUnavailableException)
    }
}
