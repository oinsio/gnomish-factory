package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR9, NFR-R4, design D20 of harden-verification-integrity (task 2.4): {@code KeptBox.salvage} runs
 * the salvage in a helper over the box's volume, then disposes the helper — constructive before
 * destructive — and the boxes a resume reaches are those the present tenure did not create. FR16 of
 * fix-egress-denial-channel (design D16; task 8.2): the salvage disposes no box; it answers whether
 * it settled, and the box's disposal is the settlement's, after its guard's denials are handed back.
 */
class KeptBoxSalvageSpec extends Specification {

    def docker = new RecordingDockerCli()
    def equipment = BoxEquipmentFixture.forBox(docker, 'gnomish/img', ResourceLimits.defaults(), new VirtualClock())
    def ownership = StampFixture.tracked('proj-1', 'k1')
    def link = new BoxGitLink(Path.of('/factory/clone'), { String c, String b -> } as ContainerHarvest)
    def helpers = new SalvageHelpers(equipment, ownership, link, 'gnomish/k1')
    def old = new BoxName('k1', ObjectRole.MAIN_BOX, 'old1')
    LogCaptureSupport kept

    def setup() {
        kept = LogCaptureSupport.attach(KeptBox, Level.INFO)
    }

    def cleanup() {
        kept.detach()
    }

    /** The box found with the objects {@code listed} names, one listing per kind. */
    private KeptBox found(Map<ObjectKind, String> listed) {
        def selector = new StampSelector('k1', null)
        docker.onRun = { List<String> args ->
            def kind = ObjectKind.values().find {
                args == DockerLifecycleCommands.listStamped(it, selector)
            }
            DockerResult.of(0, kind == null ? '' : (listed[kind] ?: ''), '')
        }
        def box = new KeptBoxes(docker).find(selector).first()
        docker.runs.clear()
        docker.onRun = { List<String> args -> DockerResult.of(0, '', '') }
        box
    }

    def "D20, D16: a box with a volume is salvaged in a helper, then the helper is disposed, and the salvage answers it settled"() {
        given:
        def box = found((ObjectKind.CONTAINER): container, (ObjectKind.VOLUME): 'gnomish-vol-k1-old1\n')
        List<TaskExecutionEnvironment> handed = []

        when:
        def settled = box.salvage(helpers, { TaskExecutionEnvironment helper ->
            handed << helper
            true
        } as KeptWorkSalvage)

        then: 'the salvage ran in the helper, and only the helper is removed: the box is the settlement\'s'
        settled
        kept.list.isEmpty()
        handed*.class == [SalvageHelper]
        (handed.first() as SalvageHelper).container() == 'gnomish-salvage-k1-s1'
        docker.runs.first()[0..2] == ['run', '-d', '--rm']
        docker.runs.drop(1) == [
            DockerCommands.removeContainer('gnomish-salvage-k1-s1')
        ]

        where:
        container << ['gnomish-box-k1-old1\n', '']
    }

    // Scenario: git/git-task-persistence / A superseded box is kept and nothing of it is admitted
    def "D21: a box whose salvage did not reach the branch keeps everything but its helper"() {
        given:
        def box = found((ObjectKind.CONTAINER): 'gnomish-box-k1-old1\n', (ObjectKind.VOLUME): 'gnomish-vol-k1-old1\n')

        when:
        def settled = box.salvage(helpers, { false } as KeptWorkSalvage)

        then: 'the salvage answers it did not settle, and only the helper is removed; the box, its volume, guard and network stay until their retention age'
        docker.runs.drop(1) == [
            DockerCommands.removeContainer('gnomish-salvage-k1-s1')
        ]
        !settled
        kept.list*.formattedMessage == [
            'kept box gnomish-box-k1-old1 is kept: its salvage did not reach the branch'
        ]
    }

    def "D20, D16: a box with no volume has nothing to salvage and settles, its disposal left to the settlement"() {
        given:
        def box = found((ObjectKind.CONTAINER): 'gnomish-box-k1-old1\n', (ObjectKind.NETWORK): 'gnomish-net-k1-old1\n')
        def ran = false

        when:
        def settled = box.salvage(helpers, { ran = true } as KeptWorkSalvage)

        then:
        settled
        !ran
        docker.runs.isEmpty()
    }

    def "D20: a box whose helper was refused is kept with its work, and the salvage fails"() {
        given:
        def box = found((ObjectKind.VOLUME): 'gnomish-vol-k1-old1\n')
        docker.onRun = { List<String> args ->
            args[0] == 'run' ? DockerResult.of(125, '', 'refused') : DockerResult.of(0, '', '')
        }
        def ran = false

        when:
        box.salvage(helpers, { ran = true } as KeptWorkSalvage)

        then: 'only the half-created helper is removed; the kept box is not touched'
        thrown(com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException)
        !ran
        docker.runs.drop(1) == [
            DockerCommands.removeContainer('gnomish-salvage-k1-s1')
        ]
    }

    def "D20: a salvage that throws disposes its helper and keeps the box"() {
        given:
        def box = found((ObjectKind.VOLUME): 'gnomish-vol-k1-old1\n')

        when:
        box.salvage(helpers, {
            throw new IllegalStateException('admission refused')
        } as KeptWorkSalvage)

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'admission refused'
        docker.runs.drop(1) == [
            DockerCommands.removeContainer('gnomish-salvage-k1-s1')
        ]
    }

    def "D20: the boxes before the present tenure exclude every object the tenure's labels also select"() {
        given: 'two boxes of the key, one of them stamped by this instance and epoch'
        def before = ownership.boxesBefore('k1')
        def present = before.excluded().get()
        docker.onRun = { List<String> args ->
            if (args == DockerLifecycleCommands.listStamped(ObjectKind.VOLUME, before)) {
                return DockerResult.of(0, 'gnomish-vol-k1-old1\ngnomish-vol-k1-mine1\n', '')
            }
            args == DockerLifecycleCommands.listStamped(ObjectKind.VOLUME, present)
                    ? DockerResult.of(0, 'gnomish-vol-k1-mine1\n', '')
                    : DockerResult.of(0, '', '')
        }

        expect: 'only the earlier tenure box is reached'
        new KeptBoxes(docker).find(before)*.name() == [old]

        and: 'the excluded listing filters by the present tenure on top of the key and project'
        present.filterArgs() == before.filterArgs() + [
            '--filter',
            'label=' + FactoryDockerLabels.instanceLabelAssignment(StampFixture.INSTANCE),
            '--filter',
            'label=' + FactoryDockerLabels.epochLabelAssignment(StampFixture.EPOCH)
        ]
        before.filterArgs() == ownership.boxesOf('k1').filterArgs()
    }

    def "D20: a manual run's tenure is its instance alone; a plain selector excludes nothing"() {
        expect:
        StampFixture.manual('proj-1').boxesBefore('k1').excluded().get().filterArgs().takeRight(2) == [
            '--filter',
            'label=' + FactoryDockerLabels.instanceLabelAssignment(StampFixture.INSTANCE)
        ]
        new StampSelector('k1', null).excluded().isEmpty()
        ownership.boxesOf('k1').excluded().isEmpty()
    }

    def "D20: a tracked run whose book holds no epoch excludes by its instance alone"() {
        given:
        def claimless = RunOwnership.of(OwnershipMode.TRACKED, 'proj-1', StampFixture.INSTANCE, 'k1', { String t ->
            Optional.empty()
        } as com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource)

        expect:
        claimless.boxesBefore('k1').excluded().get().filterArgs().count {
            it.startsWith('label=com.github.oinsio.gnomish.')
        } == 4
    }

    def "an excepted tenure needs a label"() {
        when:
        new StampSelector('k1', null).except([])

        then:
        thrown(IllegalArgumentException)
    }
}
