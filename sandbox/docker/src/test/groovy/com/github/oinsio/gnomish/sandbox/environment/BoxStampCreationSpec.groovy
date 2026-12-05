package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR11, design D14 as amended of harden-verification-integrity: every creation command of a box —
 * the git-floor probe, the network, the volume, the seed helper, the container and the guard —
 * carries the stamp the run's {@link RunOwnership} gives it as it is created — the served label
 * included: a round box's round token, a judge or verification box's attempt commit — driven through the
 * per-task seam a run builds its boxes with, materialize and self-check included, over the
 * scripted daemon. The real-daemon twin is {@code LabelStampIdentitySpec} in {@code :bootstrap}.
 */
class BoxStampCreationSpec extends Specification {

    static final String KEY = 'org-repo-7'
    static final SandboxProperties SANDBOX = new SandboxProperties('gnomish/img', null, null, null, null, false, null, null, null, null, null, null)

    @TempDir
    Path tempDir

    def docker = new ScriptedSandboxDocker()

    /** A guard answers running only once its creation was recorded, as against a real daemon. */
    def setup() {
        Closure<DockerResult> scripted = docker.onRun
        docker.onRun = { List<String> args ->
            boolean guardProbe = args.take(3) == [
                'inspect',
                '-f',
                '{{.State.Running}}'
            ]
            boolean createdBefore = docker.runs.any {
                it.take(3) == ['run', '-d', '--name'] && it[3] == args.last()
            }
            guardProbe && !createdBefore ? DockerResult.of(1, '', 'No such object') : scripted(args)
        }
    }

    private ContainerEnvironments seam(RunOwnership ownership) {
        docker.environments(KEY, tempDir.resolve('clone'), SANDBOX, tempDir.resolve('guards'), ownership)
    }

    /** Every creation command the scripted daemon recorded: one-shot runs, detached runs, network and volume creates. */
    private List<List<String>> creations() {
        docker.runs.findAll {
            it.take(2) == ['run', '--rm'] || it.take(2) == ['run', '-d'] || it.take(2) == ['network', 'create'] ||
            it.take(2) == ['volume', 'create']
        }
    }

    private static Map<String, String> labels(List<String> argv) {
        argv.indices.findAll { argv[it] == '--label' }.collectEntries {
            def (String k, String v) = argv[it + 1].split('=', 2)
            [(k): v]
        }
    }

    // Scenario: sandbox/sandbox-lifecycle / Every object of a box carries the same stamp
    def "FR11: every object a round box creates carries the run's instance and epoch, each under its own role"() {
        when:
        seam(StampFixture.tracked('proj-1', 'TASK-7')).roundEnvironment(RoundToken.of('c0ffee')).materialize('task/x', null)

        then: 'the free-space and git probes, the network, the volume, the seed helper, the container and the guard'
        def stamped = creations().collect { labels(it) }
        stamped*.get(FactoryDockerLabels.ROLE_LABEL) == [
            'probe',
            'probe',
            'main',
            'main',
            'seed-helper',
            'main',
            'guard'
        ]

        and: 'one instance, one epoch, one box key across them all'
        stamped*.get(FactoryDockerLabels.INSTANCE_LABEL).toSet() == [StampFixture.INSTANCE.value()] as Set
        stamped*.get(FactoryDockerLabels.EPOCH_LABEL).toSet() == ['7'] as Set
        stamped*.get(FactoryDockerLabels.TASK_LABEL).toSet() == [KEY] as Set
        stamped*.get(FactoryDockerLabels.MODE_LABEL).toSet() == ['tracked'] as Set

        and: 'FR8, D14 as amended: each carries the round token the box was created for as its served label'
        stamped*.get(FactoryDockerLabels.SERVES_LABEL).toSet() == ['c0ffee'] as Set
    }

    def "FR11, D14 as amended: every object of a #role box carries the attempt commit it is created at as its served label"() {
        when:
        build(seam(StampFixture.tracked('proj-1', 'TASK-7'))).materialize('task/x', 'f00d')

        then: 'the free-space and git probes, the network, the volume, the seed helper, the container and the guard'
        def stamped = creations().collect { labels(it) }
        stamped*.get(FactoryDockerLabels.ROLE_LABEL) == [
            'probe',
            'probe',
            role,
            role,
            'seed-helper',
            role,
            'guard'
        ]
        stamped*.get(FactoryDockerLabels.SERVES_LABEL).toSet() == ['f00d'] as Set

        where:
        role | build
        'verification' | { ContainerEnvironments e ->
            e.verificationEnvironment('f00d')
        }
        'verification' | { ContainerEnvironments e ->
            e.verificationEnvironment('f00d', ['api.acme.example'])
        }
        'judge' | { ContainerEnvironments e ->
            e.judgeEnvironment('f00d', ['api.acme.example'])
        }
    }

    def "FR11: a manual run's objects carry role and instance and no epoch"() {
        when:
        seam(StampFixture.manual('proj-1')).roundEnvironment(RoundToken.of('c0ffee')).materialize('task/x', null)

        then:
        def stamped = creations().collect { labels(it) }
        !stamped.isEmpty()
        stamped.every {
            it[FactoryDockerLabels.MODE_LABEL] == 'manual' && it[FactoryDockerLabels.INSTANCE_LABEL] == StampFixture.INSTANCE.value() &&
            it[FactoryDockerLabels.ROLE_LABEL] != null && !it.containsKey(FactoryDockerLabels.EPOCH_LABEL)
        }
    }

    // Scenario: sandbox/sandbox-lifecycle / A tracked object is not created without its tenure's epoch
    def "FR11: a tracked box for a task whose tenure book holds no epoch is refused before any object exists"() {
        given:
        def claimless = RunOwnership.of(OwnershipMode.TRACKED, 'proj-1', StampFixture.INSTANCE, 'TASK-7', ClaimEpochSource.NONE)

        when:
        seam(claimless).roundEnvironment(RoundToken.of('c0ffee')).materialize('task/x', null)

        then:
        def e = thrown(IllegalStateException)
        e.message.contains('TASK-7')
        e.message.contains('no claim epoch')

        and: 'nothing was created: not even the one-shot probe'
        creations().isEmpty()
    }

    def "FR11: the epoch is read from the tenure book at each creation, so a box after a re-claim carries the new tenure"() {
        given: 'a tenure book the spec re-claims between two boxes'
        long token = 3L
        def book = { String taskId ->
            Optional.of(new ClaimEpoch(token))
        } as ClaimEpochSource
        def environments = seam(RunOwnership.of(OwnershipMode.TRACKED, 'proj-1', StampFixture.INSTANCE, 'TASK-7', book))

        when:
        environments.verificationEnvironment('abc123').materialize('task/x', 'abc123')
        int first = creations().size()
        token = 4L
        environments.verificationEnvironment('abc123').materialize('task/x', 'abc123')

        then:
        creations().take(first).collect {
            labels(it)[FactoryDockerLabels.EPOCH_LABEL]
        }.toSet() == ['3'] as Set
        creations().drop(first).collect {
            labels(it)[FactoryDockerLabels.EPOCH_LABEL]
        }.toSet() == ['4'] as Set
    }
}
