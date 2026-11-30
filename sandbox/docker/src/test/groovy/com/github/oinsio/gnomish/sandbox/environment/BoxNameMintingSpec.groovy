package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR9, design D12 of harden-verification-integrity: the name of every object of a box is minted by
 * the box's creation, so two boxes created for one task, role and commit share no object name —
 * driven through the per-task seam a run builds its boxes with, materialize and self-check
 * included, over the scripted daemon.
 */
class BoxNameMintingSpec extends Specification {

    static final String KEY = 'org-repo-7'
    static final String PIN = 'abc123'

    static final Set<String> KINDS = [
        'gnomish-box-',
        'gnomish-guard-',
        'gnomish-vol-',
        'gnomish-net-'
    ] as Set

    @TempDir
    Path tempDir

    def docker = new ScriptedSandboxDocker()

    /**
     * The scripted daemon answers every guard as already running, a state no freshly minted name
     * can be in; here a guard answers running only once its creation was recorded, so each box
     * creates its own guard, as against a real daemon.
     */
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

    private ContainerEnvironments seam() {
        def sandbox = new SandboxProperties('gnomish/img', null, null, null, null, false, null, null, null, null)
        docker.environments(KEY, tempDir.resolve('clone'), sandbox, tempDir.resolve('guards'))
    }

    /**
     * The objects the scripted daemon recorded as created under {@code environmentKey}'s task
     * label — what each creation command ({@code run -d --name}, {@code network create}, {@code
     * volume create}) named, never every name a call merely mentions: until task 2.3 deletes the
     * reattach, a later materialize inspects the box the key's listing finds before it creates its
     * own, so the earlier box's name legitimately appears in the later creation's calls.
     */
    private List<String> created(String environmentKey) {
        docker.objects.of(environmentKey)
    }

    private static Set<String> prefixes(Set<String> names) {
        names.collect { String name ->
            KINDS.find {
                name.startsWith(it)
            }
        } as Set
    }

    // Scenario: sandbox/execution-environment / Names are minted at creation
    def "FR9: two #role boxes created for the same task and commit share no object name"() {
        given:
        def seam = seam()

        when: 'one box is created at the commit, then a second one for the same task, role and commit'
        create(seam).materialize('task/x', PIN)
        int between = created(key).size()
        create(seam).materialize('task/x', PIN)

        then: 'each box created its own container, guard, volume and network'
        def first = created(key).take(between) as Set
        def second = created(key).drop(between) as Set
        prefixes(first) == KINDS
        prefixes(second) == KINDS
        first.size() == 4
        second.size() == 4
        first.intersect(second).isEmpty()

        and: 'every name carries its own creation\'s suffix'
        first.every { it.endsWith('-s1') }
        second.every { it.endsWith('-s2') }

        where:
        role | key | create
        'round' | KEY | { ContainerEnvironments e ->
            e.roundEnvironment(RoundToken.of('c0ffee'))
        }
        'judge' | KEY + '-j' | { ContainerEnvironments e ->
            e.judgeEnvironment('c0ffee')
        }
        'verification' | KEY + '-v' | { ContainerEnvironments e ->
            e.verificationEnvironment('c0ffee')
        }
    }

    def "FR9: a box built but not yet created reads no guard log and holds no denial cursor"() {
        given:
        def box = seam().judgeEnvironment('c0ffee')

        when:
        def read = box.readDenials()

        then: 'no guard exists to have denied anything: nothing is read, nothing asked of the daemon'
        read.denials() == []
        read.positionAfter().isEmpty()
        box.denialCursor().isEmpty()
        docker.runs.isEmpty()
    }
}
