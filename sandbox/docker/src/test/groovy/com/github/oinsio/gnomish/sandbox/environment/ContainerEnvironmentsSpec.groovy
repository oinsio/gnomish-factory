package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.DenialCursor
import com.github.oinsio.gnomish.sandbox.DenialRestoration
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR3, FR8, D5, D9 of add-sandbox-core: the per-task construction seam for
 * guarded container environments, verified without a daemon — the per-role
 * environment wiring, the recorded denial cursor offered to every round box as it
 * is built and to no other role (FR5 of fix-denial-report-attachment; FR17 of
 * make-checkpoint-gate-durable), the round key exposed for bookkeeping,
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
        request.readDenials().denials() == []
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY, boxRole), 1000, null)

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
        round.readDenials().denials() == []
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY), 1000, null)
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
        verification.readDenials().denials() == []
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY, ObjectRole.VERIFICATION), 1000, null)
    }

    // FR17 of make-checkpoint-gate-durable (design D11); FR5 of fix-denial-report-attachment: the
    // round environment is born carrying what the tip records, so a round box reattaching to the
    // surviving guard container continues the delta instead of replaying it — with no step after
    // the build that a caller could run out of order, every round box of the run gets the offer
    // Scenario: sandbox/execution-environment / Every box build carries the offer
    def "FR17: the recorded cursor reaches the guard of every round environment built, the second included"() {
        given: 'the guard container named by the committed cursor is the live one'
        answering { List<String> args ->
            args in [1, 2].collect {
                GuardCommands.inspectGuardId(BoxNames.name(KEY, ObjectRole.MAIN_BOX, it))
            }
            ? DockerResult.of(0, 'sha256:container-1\n', '') : null
        }
        def seam = environments(KEY, ChildEnvAllowlist.none(), {
            ->
            DenialRestoration.at(new DenialCursor('sha256:container-1', '2026-08-19T10:00:00.000000001Z'))
        })

        when: 'the first round box reads its denials'
        materialized(seam.roundEnvironment(RoundToken.of('c0ffee'))).readDenials()

        then: 'it reads its guard log from the committed position, not from the start'
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY), 1000, '2026-08-19T10:00:00.000000001Z')

        when: 'a second round box is built — a retry in a new box, a resume'
        materialized(seam.roundEnvironment(RoundToken.of('c0ffee'))).readDenials()

        then: 'it was offered the position too: its own box, named anew, whose guard the fake gives the same id'
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY, ObjectRole.MAIN_BOX, 2), 1000, '2026-08-19T10:00:00.000000001Z')
    }

    // FR17, design D11 of make-checkpoint-gate-durable: the tip moves between boxes (a round
    // commits a newer cursor), so the supplier is read at each build — a value read once would be
    // the stale baseline the design rejects
    // Scenario: sandbox/execution-environment / The offer is read when the box is built, not when the run was assembled
    def "FR17: the restoration is read afresh for each round environment built"() {
        given: 'a tip whose recorded position moves between two builds'
        answering { List<String> args ->
            args in [1, 2].collect {
                GuardCommands.inspectGuardId(BoxNames.name(KEY, ObjectRole.MAIN_BOX, it))
            }
            ? DockerResult.of(0, 'sha256:container-1\n', '') : null
        }
        def positions = [
            '2026-08-19T10:00:00Z',
            '2026-08-19T11:00:00Z'
        ].iterator()
        def seam = environments(KEY, ChildEnvAllowlist.none(), {
            ->
            DenialRestoration.at(new DenialCursor('sha256:container-1', positions.next()))
        })

        when:
        materialized(seam.roundEnvironment(RoundToken.of('c0ffee'))).readDenials()
        def first = docker.runs.last()
        materialized(seam.roundEnvironment(RoundToken.of('c0ffee'))).readDenials()

        then: 'each box starts from the position the tip recorded when it was built'
        first == GuardCommands.guardLogs(BoxNames.name(KEY), 1000, '2026-08-19T10:00:00Z')
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY, ObjectRole.MAIN_BOX, 2), 1000, '2026-08-19T11:00:00Z')
    }

    // FR5 of fix-denial-report-attachment: the offer names the ROUND box's guard container, so
    // only the round box can ever match it. A request or verification box consuming it would reject
    // it on every read — a foreign-source INFO line and a synthetic "denials may be lost" marker
    // in that box's own findings, both false: its guard simply is a different container.
    def "FR5: a restored cursor is offered to the round box alone, not to the #role box"() {
        given: 'the guard container named by the committed cursor is the round box\'s, not this role\'s'
        answering { List<String> args ->
            args == GuardCommands.inspectGuardId(BoxNames.name(KEY, boxRole)) ? DockerResult.of(0, 'sha256:role-box\n', '') : null
        }
        int reads = 0
        def seam = environments(KEY, ChildEnvAllowlist.none(), {
            ->
            reads++
            new DenialRestoration(
                            Optional.of(new DenialCursor('sha256:round-box', '2026-08-19T10:00:00Z')),
                            [
                                new DenialIdentity('sha256:round-box', '2026-08-19T09:00:00Z')
                            ] as Set)
        })

        when:
        def read = materialized(freshBox(seam, role)).readDenials()

        then: 'no loss marker is minted, and the log is read from the start like any fresh box'
        read.denials() == []
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY, boxRole), 1000, null)

        and: 'building a role box never reads the tip at all'
        reads == 0

        where:
        role | boxRole
        'judge' | ObjectRole.JUDGE
        'request' | ObjectRole.VERIFICATION
        'verification' | ObjectRole.VERIFICATION
    }

    private static SelfCheckedEnvironment freshBox(ContainerEnvironments seam, String role) {
        switch (role) {
            case 'judge': return seam.judgeEnvironment('c0ffee', [])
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

        when:
        environments(KEY).disposeExisting()

        then: 'nothing is salvaged or started: each box goes, the task container first, then its guard, the volume and the network'
        docker.runs.findAll {
            !(it in listings.keySet())
        } == ['k0', 'k1'].collectMany {
            def box = new BoxName(KEY, ObjectRole.MAIN_BOX, it)
            [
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
        salvage ? seam.salvageKept('gnomish/' + KEY, {
            handed << it
            true
        } as KeptWorkSalvage) : seam.releaseKept()

        then: 'a helper ran the salvage only when asked, and the kept volume is gone either way'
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
        first.dispose()
        def scripted = docker as ScriptedSandboxDocker

        expect: 'the first box\'s volume survived its disposal'
        scripted.objects.of(KEY) == ['gnomish-vol-' + KEY + '-s1']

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
