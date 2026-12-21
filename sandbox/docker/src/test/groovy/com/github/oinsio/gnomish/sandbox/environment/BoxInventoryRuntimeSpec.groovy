package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Result
import com.github.oinsio.gnomish.app.port.run.BoxScope
import com.github.oinsio.gnomish.app.port.run.BoxSelection
import java.time.Duration
import java.time.InstantSource
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.Timeout

/**
 * FR18, FR19 of model-task-run-aggregate (design D21), on a real container runtime: the inventory
 * lists the boxes of two project identities, and the removal of one project takes every object of
 * its boxes while every object of the other project stays. Only the runtime can show that its
 * label filters, its listing formats and its removals select exactly the objects a stamp names.
 *
 * <p>Docker- and guard-image-gated: the stopped container of each box is created from the guard
 * image, which is never started.
 */
@Timeout(value = 180, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container layer')
class BoxInventoryRuntimeSpec extends Specification {

    final DockerCli docker = new DockerCli(Duration.ofMinutes(1))
    final String run = Long.toString(System.nanoTime() % 1_000_000_000L, 36)
    final String projectA = 'inv-a-' + run
    final String projectB = 'inv-b-' + run
    final List<BoxName> created = []

    def cleanup() {
        created.each {
            new ContainerEnvironmentDisposal(docker).dispose(it)
        }
    }

    /** A stopped box of {@code project}: its container, created and never started, its volume and network. */
    private List<String> box(String project, String task) {
        def name = new BoxName(task, ObjectRole.MAIN_BOX, 's' + run)
        created << name
        def stamp = StampFixture.tracked(project, task).stampFor(name, ObjectRole.MAIN_BOX)
        assert docker.run(DockerCommands.createVolume(name, stamp)).ok()
        assert docker.run(DockerCommands.createNetwork(name, stamp)).ok()
        assert docker.run([
            'create',
            '--name',
            FactoryDockerLabels.containerName(name)
        ] +
        FactoryDockerLabels.ownershipLabelArgs(stamp) + [GuardImageAvailability.IMAGE]).ok()
        [
            FactoryDockerLabels.containerName(name),
            FactoryDockerLabels.volumeName(name),
            FactoryDockerLabels.networkName(name)
        ]
    }

    private boolean exists(String name) {
        ObjectKind.values().any {
            new KeptBoxes(docker).stillListed(new ListedDockerObject(name, it, [:]))
        }
    }

    // Scenario: sandbox/sandbox-lifecycle / A removal takes whole boxes of one scope
    def "FR19: the removal of one project on a real runtime removes its boxes, and every object of the other project is still there"() {
        given:
        def ofA = box(projectA, 'ta-' + run) + box(projectA, 'tb-' + run)
        def ofB = box(projectB, 'tc-' + run)
        // real-time-wiring: a real Docker daemon stamps the objects' creation on the wall clock, and
        //     the inventory ages them against its clock.
        def inventory = new DockerBoxInventory(docker, InstantSource.system())

        when: 'the inventory lists both projects'
        def listed = inventory.list(BoxSelection.of(BoxScope.of(null, null, true)))
                .findAll { it.projectId() in [projectA, projectB] }

        then:
        listed.collect { [it.projectId(), it.taskKey()] } as Set == [
            [projectA, 'ta-' + run],
            [projectA, 'tb-' + run],
            [projectB, 'tc-' + run]
        ] as Set
        listed.every { it.objects().size() == 3 && it.age() != null }

        when: 'the operator removes one project'
        def report = inventory.remove(BoxSelection.of(BoxScope.of(null, projectA, false)))

        then:
        report.entries()*.result() == [
            Result.REMOVED,
            Result.REMOVED
        ]
        ofA.every { !exists(it) }
        ofB.every { exists(it) }
    }
}
