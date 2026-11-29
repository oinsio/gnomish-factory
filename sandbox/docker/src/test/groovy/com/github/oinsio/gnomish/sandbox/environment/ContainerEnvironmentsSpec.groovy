package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.domain.engine.DenialIdentity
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

    // FR8, D9: the judge role gets a real self-checked container environment, never a null seam
    // Scenario: sandbox/sandbox-egress / Fresh judge environment is self-checked too
    def "judgeEnvironment builds a self-checked container environment"() {
        when:
        def judge = materialized(environments(KEY).judgeEnvironment())

        then: 'a non-null decorator over the container adapter, guard attached'
        judge != null
        judge.passport() == CapabilityPassport.container()

        and: 'the denial read reaches this role\'s own guard container (FR1 of fix-denial-report-attachment)'
        judge.readDenials().denials() == []
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY, ObjectRole.JUDGE), 1000, null)
    }

    // FR3, FR8: the round role gets a real self-checked container environment, never a null seam
    def "roundEnvironment builds a self-checked container environment"() {
        when:
        def round = materialized(environments(KEY).roundEnvironment())

        then:
        round != null
        round.passport() == CapabilityPassport.container()

        and:
        round.readDenials().denials() == []
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY), 1000, null)
    }

    // FR13: the fresh verify-in: fresh-box role gets a real self-checked container environment,
    // never a null seam
    def "verificationEnvironment builds a self-checked container environment"() {
        when:
        def verification = materialized(environments(KEY).verificationEnvironment())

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
        materialized(seam.roundEnvironment()).readDenials()

        then: 'it reads its guard log from the committed position, not from the start'
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY), 1000, '2026-08-19T10:00:00.000000001Z')

        when: 'a second round box is built — a segment boundary, a resume reattach'
        materialized(seam.roundEnvironment()).readDenials()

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
        materialized(seam.roundEnvironment()).readDenials()
        def first = docker.runs.last()
        materialized(seam.roundEnvironment()).readDenials()

        then: 'each box starts from the position the tip recorded when it was built'
        first == GuardCommands.guardLogs(BoxNames.name(KEY), 1000, '2026-08-19T10:00:00Z')
        docker.runs.last() == GuardCommands.guardLogs(BoxNames.name(KEY, ObjectRole.MAIN_BOX, 2), 1000, '2026-08-19T11:00:00Z')
    }

    // FR5 of fix-denial-report-attachment: the offer names the ROUND box's guard container, so
    // only the round box can ever match it. A judge or verification box consuming it would reject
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
        'verification' | ObjectRole.VERIFICATION
    }

    private static SelfCheckedEnvironment freshBox(ContainerEnvironments seam, String role) {
        role == 'judge' ? seam.judgeEnvironment() : seam.verificationEnvironment()
    }

    // FR6: the round key is exposed verbatim for keep/dispose bookkeeping
    def "baseKey returns the round environment's sanitized key"() {
        expect:
        environments(KEY).baseKey() == KEY
    }

    // FR6, NFR-R2: disposeExisting removes container, guard, volume and network of the round key,
    // found by its labels (the bridge of task 2.1 of harden-verification-integrity), never by a
    // name computed from the key
    def "disposeExisting tears down every docker object the round key's labels select"() {
        given: 'a surviving round box of the key, under the name its creation minted'
        docker = new RecordingDockerCli()
        def listings = [
            (DockerLifecycleCommands.listTaskObjects(ObjectKind.CONTAINER, KEY)):
            'gnomish-guard-' + KEY + '-k0\ngnomish-box-' + KEY + '-k0\n',
            (DockerLifecycleCommands.listTaskObjects(ObjectKind.VOLUME, KEY)): 'gnomish-vol-' + KEY + '-k0\n',
            (DockerLifecycleCommands.listTaskObjects(ObjectKind.NETWORK, KEY)): 'gnomish-net-' + KEY + '-k0\n',
        ]
        docker.onRun = { List<String> args ->
            DockerResult.of(0, listings.getOrDefault(args, ''), '')
        }

        when:
        environments(KEY).disposeExisting()

        then: 'the task container first, then its guard, then the volume and the network'
        docker.runs.findAll { !(it in listings.keySet()) } == [
            DockerCommands.removeContainer('gnomish-box-' + KEY + '-k0'),
            DockerCommands.removeContainer('gnomish-guard-' + KEY + '-k0'),
            DockerCommands.removeVolume('gnomish-vol-' + KEY + '-k0'),
            DockerCommands.removeNetwork('gnomish-net-' + KEY + '-k0'),
        ]
    }
}
