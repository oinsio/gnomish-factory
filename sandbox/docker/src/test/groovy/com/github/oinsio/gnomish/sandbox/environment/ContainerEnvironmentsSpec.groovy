package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR3, FR8, D5, D9 of add-sandbox-core: the per-task construction seam for
 * guarded container environments, verified without a daemon — the per-role
 * environment wiring, no box of any role offered what the tip records (design D10
 * of fix-egress-denial-channel), the round key exposed for bookkeeping,
 * and disposeExisting's full teardown of the round key's objects. The docker
 * availability probe moved out with its class ({@code DockerRuntimeProbeSpec}).
 */
class ContainerEnvironmentsSpec extends Specification implements ContainerEnvironmentsFixture {

    static final String KEY = 'org-repo-7'

    @TempDir
    Path guards

    /**
     * Swaps in the scripted docker, under which a materialize and its self-check pass daemon-free:
     * a box's guard exists only once its materialize has named the box (design D12 of
     * harden-verification-integrity), so a denial read is asserted on a materialized box.
     */
    def setup() {
        docker = new ScriptedSandboxDocker()
        guardRoot = guards
    }

    /** Materializes {@code environment} on a scripted branch and hands it back. */
    private static SelfCheckedEnvironment materialized(SelfCheckedEnvironment environment) {
        environment.materialize('task/x', null)
        environment
    }

    /** Chains {@code answer} in front of the scripted docker's own answers. */
    private void answering(Closure<DockerResult> answer) {
        def scripted = docker.onRun
        docker.onRun = { List<String> args ->
            answer.call(args) ?: scripted.call(args)
        }
    }

    // FR8, D9: a judge request's box — the granted judge environment (FR11, design D14 of
    //     harden-verification-integrity) — and a program request's box, the granted verification
    //     environment, are real self-checked container environments, never a null seam
    // Scenario: sandbox/sandbox-egress / Fresh judge environment is self-checked too
    def "a #role request's environment builds a self-checked container environment under its own role"() {
        when:
        def request = materialized(build(environments(KEY)))

        then: 'a non-null decorator over the container adapter, guard attached'
        request != null
        request.passport() == CapabilityPassport.container()

        and: 'the denial read reaches this role\'s own guard container (FR1 of fix-denial-report-attachment)'
        request.readDenials() == []
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY, boxRole), 1000)

        where:
        role | boxRole | build
        'judge' | ObjectRole.JUDGE | { ContainerEnvironments e ->
            e.judgeEnvironment('c0ffee', [])
        }
        'program' | ObjectRole.VERIFICATION | { ContainerEnvironments e ->
            e.verificationEnvironment('c0ffee', [])
        }
    }

    // FR3, FR8: the round role gets a real self-checked container environment, never a null seam
    def "roundEnvironment builds a self-checked container environment"() {
        when:
        def round = materialized(environments(KEY).roundEnvironment(RoundToken.of('c0ffee')))

        then:
        round != null
        round.passport() == CapabilityPassport.container()

        and:
        round.readDenials() == []
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY), 1000)
    }

    // FR8 of harden-verification-integrity: the attempt's verification box is a real self-checked
    // container environment, never a null seam
    def "verificationEnvironment builds a self-checked container environment"() {
        when:
        def verification = materialized(environments(KEY).verificationEnvironment('c0ffee'))

        then:
        verification != null
        verification.passport() == CapabilityPassport.container()

        and:
        verification.readDenials() == []
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY, ObjectRole.VERIFICATION), 1000)
    }

    // D10 of fix-egress-denial-channel: every box is new, and so is its guard, so no box of any role
    //     is offered what the tip records; the tip is read only by the settlement of kept boxes
    def "D10: a #role box is built without reading the tip, and its guard is read from its start"() {
        given: 'a tip that records a denial of an earlier box'
        int reads = 0
        def seam = environments(KEY, ChildEnvAllowlist.none(), {
            ->
            reads++
            [
                new DenialIdentity('0123456789abcdef0123456789abcdef', '2')
            ] as Set
        })

        when:
        def read = materialized(freshBox(seam, role)).readDenials()

        then: 'no loss marker is minted, and the log is read from the start like any fresh box'
        read == []
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY, boxRole), 1000)

        and: 'building the box never reads the tip at all'
        reads == 0

        where:
        role | boxRole
        'round' | ObjectRole.MAIN_BOX
        'judge' | ObjectRole.JUDGE
        'request' | ObjectRole.VERIFICATION
        'verification' | ObjectRole.VERIFICATION
    }

    private static SelfCheckedEnvironment freshBox(ContainerEnvironments seam, String role) {
        switch (role) {
            case 'judge': return seam.judgeEnvironment('c0ffee', [])
            case 'round': return seam.roundEnvironment(RoundToken.of('c0ffee'))
            case 'request': return seam.verificationEnvironment('c0ffee', [])
            default: return seam.verificationEnvironment('c0ffee')
        }
    }

    // FR6: the round key is exposed verbatim for keep/dispose bookkeeping
    def "baseKey returns the round environment's sanitized key"() {
        expect:
        environments(KEY).baseKey() == KEY
    }

    // FR6, NFR-R2: disposeExisting removes container, guard, volume and network of every box of
    // the round key in the project, whoever created it, each found by its stamp (design D12 of
    // harden-verification-integrity), never by a name computed from the key
    // Scenario: sandbox/execution-environment / Discard is the operator's
    def "disposeExisting tears down every box of the round key the project's stamp selects"() {
        given: 'a surviving round box of the key, and the volume of an older one'
        docker = new RecordingDockerCli()
        def selector = StampFixture.tracked().boxesOf(KEY)
        def listings = [
            (DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, selector)):
            'gnomish-guard-' + KEY + '-k0\ngnomish-box-' + KEY + '-k0\n',
            (DockerLifecycleCommands.listStamped(ObjectKind.VOLUME, selector)): 'gnomish-vol-' + KEY + '-k0\ngnomish-vol-' + KEY + '-k1\n',
            (DockerLifecycleCommands.listStamped(ObjectKind.NETWORK, selector)): 'gnomish-net-' + KEY + '-k0\n',
        ]
        docker.onRun = { List<String> args ->
            DockerResult.of(0, listings.getOrDefault(args, ''), '')
        }

        when: 'the guards hold nothing, so the handle has nothing left to dispose'
        environments(KEY).disposeExisting().disposeBoxes()

        then: 'nothing is salvaged or started: each box is stopped when it has a container, its guard read (design D16 of fix-egress-denial-channel), and it goes, the task container first, then its guard, the volume and the network; the listings by the key the answer is judged by (D22) aside'
        def judged = ObjectKind.values().collect {
            DockerLifecycleCommands.listStamped(it, new StampSelector(KEY, null))
        }
        docker.runs.findAll {
            !(it in listings.keySet()) && !(it in judged)
        } == ['k0', 'k1'].collectMany {
            def box = new BoxName(KEY, ObjectRole.MAIN_BOX, it)
            (it == 'k0' ? [
                DockerCommands.stop(FactoryDockerLabels.containerName(box))
            ] : []) + [
                GuardCommands.guardLogs(box, GuardRecords.TAIL_LINES),
                DockerCommands.removeContainer(FactoryDockerLabels.containerName(box)),
                GuardCommands.removeGuard(box),
                DockerCommands.removeVolume(FactoryDockerLabels.volumeName(box)),
                DockerCommands.removeNetwork(FactoryDockerLabels.networkName(box)),
            ]
        }
    }

    // FR9, D20 of harden-verification-integrity: the resume's settlement of the boxes an earlier
    // tenure left goes through the seam — salvaged in a helper over the volume and disposed, or
    // released unsalvaged — reaching only boxes the present tenure did not create
    def "D20: salvageKept salvages each earlier box in a helper and disposes it; releaseKept disposes it unsalvaged"() {
        given: 'the volume of a box an earlier tenure left'
        docker = new RecordingDockerCli()
        def selector = StampFixture.tracked().boxesBefore(KEY)
        def volumes = DockerLifecycleCommands.listStamped(ObjectKind.VOLUME, selector)
        docker.onRun = { List<String> args ->
            DockerResult.of(0, args == volumes ? 'gnomish-vol-' + KEY + '-k0\n' : '', '')
        }
        def handed = []

        when:
        def seam = environments(KEY)
        def left = salvage ? seam.salvageKept('gnomish/' + KEY, {
            handed << it
            true
        } as KeptWorkSalvage) : seam.releaseKept()

        then: 'a helper ran the salvage only when asked, and the kept volume is gone either way'
        left.denials().isEmpty()
        handed*.class == (salvage ? [SalvageHelper] : [])
        docker.runs.count { it.take(2) == ['run', '-d'] } == (salvage ? 1 : 0)
        docker.runs.contains(DockerCommands.removeVolume('gnomish-vol-' + KEY + '-k0'))

        where:
        salvage << [true, false]
    }

    // FR9, D12 of harden-verification-integrity: a box whose disposal failed half-way is never
    // reused — the next box mints its own names — and a second disposal finishes what is left
    // Scenario: sandbox/execution-environment / A failed disposal cannot be reused
    def "a box whose disposal left its volume is never mounted again, and a second disposal completes it"() {
        given: 'a materialized round box whose volume removal fails once'
        def failing = true
        answering { List<String> args ->
            args.take(2) == ['volume', 'rm'] && failing ? DockerResult.of(1, '', 'volume is in use') : null
        }
        def seam = environments(KEY)
        def first = materialized(seam.roundEnvironment(RoundToken.of('c0ffee')))
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal, Level.WARN)
        first.dispose()
        capture.detach()
        def scripted = docker as ScriptedSandboxDocker

        expect: 'the first box\'s volume survived its disposal'
        scripted.objects.of(KEY) == ['gnomish-vol-' + KEY + '-s1']

        and: 'the disposal named it in its one coded warning (D22 of model-task-run-aggregate)'
        capture.list.size() == 1
        capture.list[0].formattedMessage.startsWith(OperatorEvent.BOX_DISPOSAL_LEFT_OBJECTS.head())
        capture.list[0].formattedMessage.contains('gnomish-vol-' + KEY + '-s1')

        when: 'the task needs a box again'
        docker.runs.clear()
        materialized(seam.roundEnvironment(RoundToken.of('c0ffee')))

        then: 'the new box creates and mounts a volume of its own'
        docker.runs.contains(DockerCommands.createVolume(BoxNames.name(KEY, ObjectRole.MAIN_BOX, 2),
                StampFixture.box(BoxNames.name(KEY, ObjectRole.MAIN_BOX, 2)).serving('c0ffee')))
        !docker.runs.any {
            it.take(2) == ['run', '-d'] && it.contains('gnomish-vol-' + KEY + '-s1:/gnomish/work')
        }

        when: 'the leftover is disposed a second time, found by its stamp'
        failing = false
        seam.disposeExisting()

        then:
        !scripted.objects.of(KEY).contains('gnomish-vol-' + KEY + '-s1')
    }
}
