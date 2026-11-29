package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import com.github.oinsio.gnomish.sandbox.SealedTree
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.subprocess.StdinSource
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR3, FR10, NFR-R2, NFR-S3 of add-sandbox-core: the container adapter's Docker
 * orchestration verified without a daemon (a recording fake {@link DockerCli}) —
 * the materialize object sequence, the fail-fast on a failed create, the
 * required image, the best-effort idempotent dispose, and the pre-materialize
 * guards. Real {@code exec}/file streaming is covered by the Docker-gated
 * contract spec.
 */
class ContainerTaskExecutionEnvironmentUnitSpec extends Specification {

    static final String KEY = 'org-repo-7'
    static final ResourceLimits LIMITS = new ResourceLimits('2', '2g', 512L, '10g')
    static final Path SOURCE_CLONE = Path.of('/factory/project-clone')
    static final ObjectOwnership OWNERSHIP = new ObjectOwnership(OwnershipMode.TRACKED, 'proj-1')

    def docker = new RecordingDockerCli()
    def clock = new VirtualClock()
    List<List<String>> harvests = []
    def harvester = { String container, String branch ->
        harvests << [container, branch]
    } as ContainerHarvest

    private ContainerTaskExecutionEnvironment env(String image = 'gnomish/img') {
        new ContainerTaskExecutionEnvironment(
                BoxEquipmentFixture.forBox(docker, image, LIMITS, clock, OWNERSHIP.mode()),
                BoxNames.cell(KEY), new BoxGitLink(SOURCE_CLONE, harvester), ChildEnvAllowlist.none(), OWNERSHIP.projectId())
    }

    def setup() {
        // Default fake daemon: no container exists yet (inspect fails), every create succeeds —
        // the fresh-materialize baseline. Features override onRun for reattach and failure paths.
        docker.onRun = { List<String> args ->
            declaredVolumes(args)
            ?: (args[0] == 'inspect' ? DockerResult.of(1, '', 'No such object') : DockerResult.of(0, '', ''))
        }
    }

    /** The listing a materialize starts from: the task's containers, by their labels (task 2.1's bridge). */
    static final List<String> LIST = DockerLifecycleCommands.listTaskObjects(ObjectKind.CONTAINER, KEY)

    /** A box of this task that survived, named by an earlier creation's own suffix. */
    static final BoxName SURVIVOR = new BoxName(KEY, ObjectRole.MAIN_BOX, 'k0')
    static final List<String> INSPECT = DockerCommands.inspectContainerState('gnomish-box-' + KEY + '-k0')

    /** What the listing answers when {@link #SURVIVOR} exists. */
    static DockerResult listed(List<String> args) {
        args == LIST ? DockerResult.of(0, 'gnomish-box-' + KEY + '-k0\n', '') : null
    }
    static final List<String> IMAGE_INSPECT = DockerCommands.inspectImageConfig('gnomish/img')
    static final DeclaredVolumeOverrides NO_OVERRIDES = new DeclaredVolumeOverrides([])

    /** The box's git-floor probe that precedes every seed clone (design D13 of tighten-spec-contract). */
    static final List<String> GIT_PROBE = new BoxGitFloor(new RecordingDockerCli(), KEY, OWNERSHIP).versionProbe('gnomish/img')

    /** The shared fake's answer to the image-declared-volume read (FR1 of fix-image-declared-volumes). */
    private static DockerResult declaredVolumes(List<String> args, String answer = 'null') {
        RecordingDockerCli.answerDeclaredVolumes(args, answer)
    }

    private static List<String> runArgv(DeclaredVolumeOverrides overrides = NO_OVERRIDES) {
        DockerCommands.runContainer(new ContainerRunSpec(
                        BoxNames.name(KEY), 'gnomish/img', 'runc', LIMITS, false, '/gnomish/work', OWNERSHIP, overrides))
    }

    // Scenario: sandbox/execution-environment / One task, one box
    def "FR3: materialize inspects, then creates network, volume, seed clone, container, scratch dir, in order"() {
        when:
        env().materialize('gnomish/task-x', null)

        then:
        // The image's one inspection comes before any object exists (design D3 of
        // add-sandbox-base-image): what it says is decided on before anything is left behind.
        docker.runs == [
            LIST,
            IMAGE_INSPECT,
            GIT_PROBE,
            DockerCommands.createNetwork(BoxNames.name(KEY), OWNERSHIP),
            DockerCommands.createVolume(BoxNames.name(KEY), OWNERSHIP),
            DockerCommands.seedClone(BoxNames.name(KEY), 'gnomish/img', '/factory/project-clone', 'gnomish/task-x', null, OWNERSHIP),
            runArgv(),
            DockerCommands.exec(BoxNames.name(KEY), '/gnomish/work', [] as Set, StdinSource.NONE, [
                'mkdir',
                '-p',
                '/gnomish/scratch'
            ]),
        ]
    }

    // FR2 of harden-logging-observability: the remote end of a task's lifecycle gets its own INFO
    // anchor at its own choke point. Creating and reattaching mean very different things about
    // what the run started from, so the two are separate words, not one "materialized".
    // Scenario: sandbox/execution-environment / Image with no declared volumes
    // Scenario: observability/factory-logging / Container lifecycle is reconstructible
    def "FR2: a fresh materialize logs the creation anchor with the key, branch and image"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerMaterializer)

        when:
        env().materialize('gnomish/task-x', null)

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.INFO
        capture.list[0].formattedMessage ==
                "container environment ${KEY} created for branch gnomish/task-x (image gnomish/img);" +
                " declared volumes made ephemeral: none"

        cleanup:
        capture.detach()
    }

    // NFR-O1, UX1, design D7 of fix-image-declared-volumes: what the image's declared paths became
    // rides the creation anchor rather than a line of its own — one lifecycle event, one anchor.
    // Scenario: sandbox/execution-environment / Operator sees which paths were made ephemeral
    def "NFR-O1: the creation anchor names every declared path the box made ephemeral"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerMaterializer)
        docker.onRun = { List<String> args ->
            declaredVolumes(args, '{"/cache":{},"/opt/tool-state":{}}')
            ?: (args[0] == 'inspect' ? DockerResult.of(1, '', 'No such object') : DockerResult.of(0, '', ''))
        }

        when:
        env().materialize('gnomish/task-x', null)

        then:
        capture.list.size() == 1
        capture.list[0].formattedMessage ==
                "container environment ${KEY} created for branch gnomish/task-x (image gnomish/img);" +
                " declared volumes made ephemeral: [/cache, /opt/tool-state]"

        cleanup:
        capture.detach()
    }

    def "FR2: a reattach logs the reattachment anchor instead of the creation one"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerMaterializer)
        docker.onRun = { List<String> args ->
            listed(args) ?: (args[0] == 'inspect' ? DockerResult.of(0, 'true', '') : DockerResult.of(0, '', ''))
        }

        when:
        env().materialize('gnomish/task-x', null)

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.INFO
        capture.list[0].formattedMessage ==
                "container environment ${KEY} reattached for branch gnomish/task-x (image gnomish/img)"

        cleanup:
        capture.detach()
    }

    def "FR6: materialize reattaches to a stopped kept container — start it, never re-clone"() {
        given: 'the task container survived, stopped (keep semantics)'
        docker.onRun = { List<String> args ->
            listed(args) ?: (args[0] == 'inspect'
            ? DockerResult.of(0, 'false 2026-08-07T10:00:00Z\n', '')
            : DockerResult.of(0, '', ''))
        }

        when:
        env().materialize('gnomish/task-x', null)

        then: 'only a start — the surviving volume may hold the sole copy of unrecorded work'
        docker.runs == [
            LIST,
            INSPECT,
            DockerCommands.startContainer('gnomish-box-' + KEY + '-k0'),
        ]
    }

    def "FR6: materialize over a running container touches no docker object"() {
        given:
        docker.onRun = { List<String> args ->
            listed(args) ?: (args[0] == 'inspect' ? DockerResult.of(0, 'true 0001-01-01T00:00:00Z\n', '') : DockerResult.of(0, '', ''))
        }

        when:
        env().materialize('gnomish/task-x', null)

        then:
        docker.runs == [LIST, INSPECT]
    }

    // FR1 of polish-sandbox-forensics: the state inspect grew an OOMKilled field. It is appended,
    // so the reattach branch's leading-field parse must be untouched by it — asserted against the
    // real three-field output the extended command now returns.
    def "FR1: the reattach branch still recognizes running and stopped from the extended state line"() {
        given:
        docker.onRun = { List<String> args ->
            listed(args) ?: (args[0] == 'inspect' ? DockerResult.of(0, stateLine, '') : DockerResult.of(0, '', ''))
        }

        when:
        env().materialize('gnomish/task-x', null)

        then:
        docker.runs == expected

        where:
        stateLine || expected
        'true 0001-01-01T00:00:00Z false\n' || [LIST, INSPECT]
        'true 0001-01-01T00:00:00Z true\n' || [LIST, INSPECT]
        'false 2026-08-07T10:00:00Z true\n' || [
            LIST,
            INSPECT,
            DockerCommands.startContainer('gnomish-box-' + KEY + '-k0')
        ]
    }

    def "FR6: a commit pin on reattach runs the idempotent seed helper to reset the working copy"() {
        given:
        docker.onRun = { List<String> args ->
            listed(args) ?: (args[0] == 'inspect' ? DockerResult.of(0, 'true 0001-01-01T00:00:00Z\n', '') : DockerResult.of(0, '', ''))
        }

        when:
        env().materialize('gnomish/task-x', 'pin99')

        then:
        docker.runs == [
            LIST,
            INSPECT,
            GIT_PROBE,
            DockerCommands.seedClone(SURVIVOR, 'gnomish/img', '/factory/project-clone', 'gnomish/task-x', 'pin99', OWNERSHIP),
        ]
    }

    def "FR6: a leftover network from a half-removed environment is reused, not a failure"() {
        given: 'no container, but network create reports a duplicate'
        docker.onRun = { List<String> args ->
            if (args[0] == 'inspect') {
                return DockerResult.of(1, '', 'No such object')
            }
            declaredVolumes(args)
                    ?: args[0] == 'network' && args[1] == 'create'
                    ? DockerResult.of(1, '', 'network with name gnomish-net-' + KEY + ' already exists')
                    : DockerResult.of(0, '', '')
        }

        when:
        env().materialize('gnomish/task-x', null)

        then:
        noExceptionThrown()
        docker.runs.contains(DockerCommands.createVolume(BoxNames.name(KEY), OWNERSHIP))
    }

    def "FR3: the seed helper mounts the factory clone read-only and the task container never mounts it"() {
        when:
        env().materialize('gnomish/task-x', null)

        then: 'the one-shot helper is --rm, off-network, with the factory clone ro beside the task volume'
        def seed = docker.runs[5]
        seed[0] == 'run'
        seed.contains('--rm')
        seed.contains('none')
        seed.contains('/factory/project-clone:/gnomish/src:ro')
        seed.contains('gnomish-vol-' + KEY + '-s1:/gnomish/work')

        and: 'the seed script clones through the owner\'s value with the branch as a positional parameter, never interpolated'
        def script = seed[seed.indexOf('-c') + 1]
        script.contains('clone --no-local --no-hardlinks --single-branch --no-tags --no-recurse-submodules --branch "$1"')
        // FR3: both the worktree and its gitdir are trusted — git resolves a non-bare source to
        // <path>/.git and refuses that exact path as dubious under a real Linux bind mount.
        // Global scope via a throwaway GIT_CONFIG_GLOBAL file: git <= 2.43 (Ubuntu noble)
        // ignores safe.directory from -c / GIT_CONFIG_*, and the local clone's child
        // upload-pack would not see -c in any case.
        script.contains('export GIT_CONFIG_GLOBAL=/tmp/gnomish-seed-gitconfig')
        script.contains('git config --global --add safe.directory /gnomish/src\n')
        script.contains('git config --global --add safe.directory /gnomish/src/.git')
        script.contains('git remote remove origin')
        script.contains('git config gc.auto 0')
        !script.contains('gnomish/task-x')
        seed.last() == 'gnomish/task-x'

        and: 'the task container run mounts only the task volume'
        def run = docker.runs[6]
        run.findAll {
            it.toString().contains(':') && it.toString().contains('/gnomish')
        } ==
        [
            'gnomish-vol-' + KEY + '-s1:/gnomish/work'
        ]
    }

    def "FR3: a factory-chosen commit pin reaches the seed script as the second positional parameter"() {
        when:
        env().materialize('gnomish/task-x', 'abc123')

        then:
        def seed = docker.runs[5]
        seed == DockerCommands.seedClone(BoxNames.name(KEY), 'gnomish/img', '/factory/project-clone', 'gnomish/task-x', 'abc123', OWNERSHIP)
        seed.last() == 'abc123'
        seed[seed.size() - 2] == 'gnomish/task-x'
        seed[seed.indexOf('-c') + 1].contains('git reset --hard "$2"')
    }

    def "FR3: a failed docker create surfaces as DockerCommandFailedException naming the failure"() {
        given:
        docker.onRun = { args ->
            DockerResult.of(1, '', 'no space left on device')
        }

        when:
        env().materialize('task/x', null)

        then:
        def ex = thrown(DockerCommandFailedException)
        ex.message.contains('no space left on device')
    }

    // FR2, UX1, M2 of polish-sandbox-forensics: an operator diagnosing a failed materialize must
    // be able to paste a name into `docker logs` / `docker cp` straight from the message. M2 is
    // "every touched failure site", so this covers each of the materializer's throw sites, not one.
    // Scenario: sandbox/execution-environment / Materialize failure names the box
    def "FR2: every materialize failure names the task container ready-to-paste"() {
        given: 'the named management step is the one the daemon refuses'
        docker.onRun = { List<String> args ->
            args[0] == 'inspect'
            ? DockerResult.of(1, '', 'No such object')
            : (declaredVolumes(args)
            ?: (refuse(args) ? DockerResult.of(1, '', 'no space left on device') : DockerResult.of(0, '', '')))
        }

        when:
        env().materialize('task/x', null)

        then:
        def ex = thrown(DockerCommandFailedException)
        ex.message.contains('gnomish-box-' + KEY + '-s1')
        ex.message.contains('no space left on device')

        and: 'NFR-S1: nothing but object names and the runtime\'s own answer is in the message'
        !ex.message.contains('/factory/project-clone')

        where: 'each of the two throw sites — the network branch and the shared management step'
        step | refuse
        'create network' | { List<String> args -> args[0] == 'network' }
        'create volume' | { List<String> args -> args[0] == 'volume' }
        'seed clone' | { List<String> args ->
            args[0] == 'run' && args.contains('--rm')
        }
        'run container' | { List<String> args ->
            args[0] == 'run' && !args.contains('--rm')
        }
        'create scratch' | { List<String> args -> args[0] == 'exec' }
    }

    // FR1, FR2, NFR-C1 of fix-image-declared-volumes: the declared-volume read happens once per
    // create, before the run it feeds — the box's paths are occupied by the same argv that starts
    // it, so no window exists in which the daemon could make an anonymous volume for this image.
    // Scenario: sandbox/execution-environment / Explicit factory mounts are not overridden
    def "FR1: a fresh materialize reads the image's declared volumes once, before the run"() {
        given:
        docker.onRun = { List<String> args ->
            declaredVolumes(args, '{"/cache":{},"/gnomish/work":{}}')
            ?: (args[0] == 'inspect' ? DockerResult.of(1, '', 'No such object') : DockerResult.of(0, '', ''))
        }

        when:
        env().materialize('gnomish/task-x', null)

        then: 'exactly one image inspect, and it precedes the run'
        docker.runs.count { it == IMAGE_INSPECT } == 1
        docker.runs.indexOf(IMAGE_INSPECT) <docker.runs.findIndexOf {
            it[0] == 'run' && !it.contains('--rm')
        }

        and: 'the run carries the declared path the factory does not mount, and not the one it does'
        docker.runs.contains(runArgv(new DeclaredVolumeOverrides(['/cache'])))
    }

    // NFR-R1, design D4: an unreadable answer must fail the materialize, never degrade to an empty
    // override set — that would silently recreate the anonymous-volume leak with a green build.
    def "NFR-R1: an image inspect the runtime refuses fails the materialize and starts no container"() {
        given:
        docker.onRun = { List<String> args ->
            if (args[0] == 'image') {
                return DockerResult.of(1, '', 'No such image: gnomish/img')
            }
            args[0] == 'inspect' ? DockerResult.of(1, '', 'No such object') : DockerResult.of(0, '', '')
        }

        when:
        env().materialize('gnomish/task-x', null)

        then: 'the failure names the task container, ready to paste (FR2 of polish-sandbox-forensics)'
        def ex = thrown(DockerCommandFailedException)
        ex.message.contains('gnomish-box-' + KEY + '-s1')
        ex.message.contains('No such image: gnomish/img')

        and: 'no container was started — the leak window never opened'
        !docker.runs.any { it[0] == 'run' && !it.contains('--rm') }

        and: 'nothing at all was created: the image is read before the first object (design D3 of add-sandbox-base-image)'
        !docker.runs.any { it[0] in ['network', 'volume', 'run'] }
    }

    // Scenario: sandbox/execution-environment / Runtime unreachable at materialize returns the task
    def "D19, NFR-R2: a runtime unreachable at the first call leaves as the operator's precondition, and nothing is created"() {
        given:
        docker.onRun = { args ->
            throw new DockerUnavailableException('Cannot connect to the Docker daemon', null as Throwable)
        } as Closure<DockerResult>

        when:
        env().materialize('task/x', null)

        then: 'the typed precondition, the adapter outage kept as its cause — never a command failure'
        def refused = thrown(ContainerRuntimeUnavailableException)
        refused.cause instanceof DockerUnavailableException
        refused.message.contains(KEY)
        refused.message.contains('Cannot connect to the Docker daemon')

        and: 'the listing was the only call: create never ran'
        docker.runs == [LIST]
    }

    def "D19, NFR-R2: a runtime lost while a reattach starts the kept container leaves as the same precondition"() {
        given: 'the container exists, stopped; the runtime is gone when the reattach starts it'
        docker.onRun = { List<String> args ->
            if (args == LIST) {
                return listed(args)
            }
            if (args == INSPECT) {
                return DockerResult.of(0, 'false 2026-08-07T10:00:00Z\n', '')
            }
            throw new DockerUnavailableException('Cannot connect to the Docker daemon', null as Throwable)
        }

        when:
        env().materialize('task/x', null)

        then:
        def refused = thrown(ContainerRuntimeUnavailableException)
        refused.cause instanceof DockerUnavailableException

        and: 'the start was the call that met the outage; no fresh create was attempted'
        docker.runs == [
            LIST,
            INSPECT,
            DockerCommands.startContainer('gnomish-box-' + KEY + '-k0'),
        ]
    }

    def "FR3: the container adapter cannot be constructed without an image"() {
        when:
        env(image)

        then:
        thrown(IllegalStateException)

        where:
        image << [null, '', '   ']
    }

    // Scenario: sandbox/execution-environment / One task, one box
    def "NFR-R2: dispose removes container, guard, volume and network of the box its materialize named"() {
        given:
        def e = env()
        e.materialize('task/x', null)
        docker.runs.clear()

        when:
        e.dispose()

        then:
        docker.runs == [
            DockerCommands.removeContainer('gnomish-box-' + KEY + '-s1'),
            GuardCommands.removeGuard(BoxNames.name(KEY)),
            DockerCommands.removeVolume('gnomish-vol-' + KEY + '-s1'),
            DockerCommands.removeNetwork('gnomish-net-' + KEY + '-s1'),
        ]
    }

    def "FR9: an environment whose materialize named no box disposes nothing"() {
        when:
        env().dispose()

        then: 'no name was minted, so no name a box of this task carries is computed for a removal'
        docker.runs.isEmpty()
    }

    // Scenario: sandbox/execution-environment / Dispose is idempotent
    def "NFR-R2: dispose is best-effort — one failing step never stops the others or throws"() {
        given:
        def e = env()
        e.materialize('task/x', null)
        docker.onRun = { args ->
            if (args == DockerCommands.removeContainer('gnomish-box-' + KEY + '-s1')) {
                throw new DockerUnavailableException('down', null as Throwable)
            }
            DockerResult.of(0, '', '')
        }

        when:
        e.dispose()

        then: 'the failing container removal does not stop the volume and network removals, and nothing propagates'
        noExceptionThrown()
        docker.runs.contains(DockerCommands.removeVolume('gnomish-vol-' + KEY + '-s1'))
        docker.runs.contains(DockerCommands.removeNetwork('gnomish-net-' + KEY + '-s1'))
    }

    def "NFR-S3: a putFile path escaping the roots is refused before any docker exec"() {
        given:
        def e = env()
        e.materialize('task/x', null)

        when:
        e.putFile('../escape.json', 'x'.getBytes(StandardCharsets.UTF_8))

        then:
        thrown(PathEscapeException)
        docker.starts.isEmpty()
    }

    def "operations before materialize fail with a clear state error"() {
        when:
        env().scratchRoot()

        then:
        thrown(IllegalStateException)
    }

    // FR1 of harden-verification-integrity: no box, no seal — and no docker process is started for one
    def "sealTree before materialize is refused and never starts a docker process"() {
        when:
        env().sealTree(SealedTree.of(['verify/run.sh': 'x'.bytes]))

        then:
        thrown(IllegalStateException)
        docker.starts.isEmpty()
    }

    // FR1, NFR-S1 of harden-verification-integrity: a materialized box seals through its one root exec
    def "sealTree once materialized runs one root exec and returns the scratch root's law directory"() {
        given: 'a fake daemon whose execs exit 0 at once'
        def answering = new RecordingDockerCli() {
                    @Override
                    Process start(DockerExecLaunch launch, StderrPolicy stderr, StdinSource stdin) {
                        launches << launch
                        new ScriptedFileChannelProcess(new FileChannelExecScript())
                    }
                }
        answering.onRun = docker.onRun
        docker = answering
        def e = env()
        e.materialize('task/x', null)

        when:
        def dir = e.sealTree(SealedTree.of(['verify/run.sh': 'x'.bytes]))

        then:
        dir == new LawDir('/gnomish-law')
        answering.launches.size() == 1
        answering.launches[0].argv().subList(0, 3) == ['exec', '--user', '0']
    }

    // FR3: exec must be refused while no environment is bound — before materialize and again
    // after dispose — and the refusal happens before any docker process is ever started
    def "FR3: exec before materialize or after dispose is refused and never starts a docker process"() {
        given:
        def e = env()
        def command = new ExecCommand(['sh', '-c', 'true'], [:], null, StderrPolicy.PIPED)

        when: 'exec before materialize'
        e.exec(command)

        then:
        thrown(IllegalStateException)
        docker.starts.isEmpty()

        when: 'exec after materialize + dispose'
        e.materialize('task/x', null)
        e.dispose()
        e.exec(command)

        then:
        thrown(IllegalStateException)
        docker.starts.isEmpty()
    }

    def "FR5: harvest delegates to the factory-side fetch with the factory-derived container name and the materialized branch"() {
        given:
        def e = env()
        e.materialize('gnomish/task-x', null)

        when:
        e.harvest()

        then: 'the fetch seam gets the container name from the factory naming scheme, never from the box'
        harvests == [
            [
                'gnomish-box-' + KEY + '-s1',
                'gnomish/task-x'
            ]
        ]
    }

    def "FR9: a reattach adopts the surviving box's name: the harvest and the dispose address that box"() {
        given: 'the task container survived under the suffix its own creation minted'
        docker.onRun = { List<String> args ->
            listed(args) ?: (args[0] == 'inspect' ? DockerResult.of(0, 'true 0001-01-01T00:00:00Z\n', '') : DockerResult.of(0, '', ''))
        }
        def e = env()
        e.materialize('gnomish/task-x', null)

        when:
        e.harvest()
        e.dispose()

        then: 'no name was minted: every object addressed is the survivor\'s'
        harvests == [
            [
                'gnomish-box-' + KEY + '-k0',
                'gnomish/task-x'
            ]
        ]
        docker.runs.takeRight(4) == [
            DockerCommands.removeContainer('gnomish-box-' + KEY + '-k0'),
            GuardCommands.removeGuard(SURVIVOR),
            DockerCommands.removeVolume('gnomish-vol-' + KEY + '-k0'),
            DockerCommands.removeNetwork('gnomish-net-' + KEY + '-k0'),
        ]
    }

    def "FR5: harvest before materialize fails with a clear state error and never touches the fetch seam"() {
        when:
        env().harvest()

        then:
        thrown(IllegalStateException)
        harvests.isEmpty()
    }

    def "FR5: harvest after dispose fails — the volume is gone, there is nothing to fetch from"() {
        given:
        def e = env()
        e.materialize('gnomish/task-x', null)
        e.dispose()

        when:
        e.harvest()

        then:
        thrown(IllegalStateException)
        harvests.isEmpty()
    }

    def "the passport is the container passport, available before materialize"() {
        expect:
        env().passport() == CapabilityPassport.container()
    }

    def "scratchRoot is the fixed in-box scratch path once materialized"() {
        given:
        def e = env()
        e.materialize('task/x', null)

        expect:
        e.scratchRoot() == '/gnomish/scratch'
    }

    // FR9, D6, M3 (task 7.2): the exec child environment is the composed allowlist with an EMPTY
    // container base — passthrough names (values live from the factory environment) plus the
    // factory-set fragment become the exec's environment; no other factory variable reaches it.
    // FR1, FR2, FR3, NFR-O1 of fix-docker-exec-env-argv: the argv names each variable as a
    // value-less -e NAME, the launch's client environment carries the values, the declared
    // credential names are withheld, and the exec's log names the applied names and no value.
    // Scenario: sandbox/execution-environment / The container base set is empty
    def "FR9: exec passes exactly the composed allowlist as --env entries, with an empty container base"() {
        given: 'an allowlist passing JAVA_HOME through, over a factory env that also holds a noise key'
        def factoryEnv = [JAVA_HOME: '/jdk', AWS_SECRET_ACCESS_KEY: 'never', PATH: '/usr/bin']
        def allowlist = ChildEnvAllowlist.of(['JAVA_HOME'], ['GNOMISH_GITHUB_TOKEN'], TestChildEnvironment.valuesOf(factoryEnv))
        def e = environmentWith(allowlist)
        e.materialize('task/x', null)
        def logs = [
            LogCaptureSupport.attach(ChildEnvAllowlist, Level.DEBUG),
            LogCaptureSupport.attach(ContainerTaskExecutionEnvironment, Level.DEBUG)
        ]

        when: 'an exec with a factory-set fragment starts (the recording fake then stops it)'
        try {
            e.exec(new ExecCommand(['sh', '-c', 'true'], [GNOMISH_FINDINGS_FILE: '/gnomish/scratch/f.json'], null, StderrPolicy.PIPED))
        } finally {
            logs*.detach()
        }

        then: 'the argv names exactly the passthrough and factory-set variables, each without a value'
        thrown(IllegalStateException)
        def launch = docker.launches.last()
        envFlagValues(launch.argv()) == [
            'JAVA_HOME',
            'GNOMISH_FINDINGS_FILE'
        ] as Set
        !launch.argv().any { it.contains('=') }
        !launch.argv().any {
            it.contains('AWS_SECRET_ACCESS_KEY') || it.contains('never')
        }

        and: 'the launch environment carries their values, and nothing else'
        launch.environment() == [JAVA_HOME: '/jdk', GNOMISH_FINDINGS_FILE: '/gnomish/scratch/f.json']

        and: 'the docker client withholds the allowlist\'s declared credential names'
        launch.withheld() == allowlist.credentialNames()

        and: 'the exec\'s log names the applied names and no value of the composed map'
        def messages = logs.collectMany { it.list*.formattedMessage }
        messages.any {
            it.contains('JAVA_HOME') && it.contains('GNOMISH_FINDINGS_FILE')
        }
        messages.every { m ->
            !([
                '/jdk',
                '/gnomish/scratch/f.json',
                'never'
            ].any {
                m.contains(it)
            })
        }
    }

    // FR5 of fix-docker-exec-env-argv: the file channel's write and read forward no variable — no
    // -e on either argv, an empty overlay — while the declared credentials stay withheld.
    // Scenario: sandbox/execution-environment / Environment-free exec stays flag-free
    def "FR5: the file channel's write and read exec carry no environment flag and an empty overlay"() {
        given: 'an environment whose allowlist passes a variable through and declares a credential'
        def allowlist = ChildEnvAllowlist.of(['JAVA_HOME'], ['GNOMISH_GITHUB_TOKEN'],
        TestChildEnvironment.valuesOf([JAVA_HOME: '/jdk']))
        def e = environmentWith(allowlist)
        e.materialize('task/x', null)

        when: 'the channel writes a file (the recording fake stops the exec)'
        e.putFile('note.txt', 'x'.getBytes(StandardCharsets.UTF_8))

        then:
        thrown(IllegalStateException)

        when: 'the channel reads a file'
        e.readFile('note.txt', 64)

        then:
        thrown(IllegalStateException)
        docker.launches.size() == 2
        docker.launches.every { launch ->
            !launch.argv().contains('-e') && launch.environment().isEmpty() &&
            launch.withheld() == allowlist.credentialNames()
        }
    }

    // FR5 of fix-docker-exec-env-argv (design D4): the scratch mkdir is a management command
    // through docker.run whose argv forwards no variable, whatever the allowlist passes through.
    // Scenario: sandbox/execution-environment / Scratch directory creation carries no environment flag
    def "FR5: the materializer's scratch mkdir carries no environment flag"() {
        given:
        def allowlist = ChildEnvAllowlist.of(['JAVA_HOME'], ['GNOMISH_GITHUB_TOKEN'],
        TestChildEnvironment.valuesOf([JAVA_HOME: '/jdk']))

        when:
        environmentWith(allowlist).materialize('task/x', null)

        then: 'the recorded run is the scratch mkdir, and its argv holds no -e'
        def mkdir = docker.runs.findAll {
            it.first() == 'exec' && it.takeRight(3) == [
                'mkdir',
                '-p',
                '/gnomish/scratch'
            ]
        }
        mkdir.size() == 1
        !mkdir[0].contains('-e')
        !mkdir[0].any { it.contains('JAVA_HOME') }
        docker.launches.isEmpty()
    }

    private ContainerTaskExecutionEnvironment environmentWith(ChildEnvAllowlist allowlist) {
        new ContainerTaskExecutionEnvironment(
                BoxEquipmentFixture.forBox(docker, 'gnomish/img', LIMITS, clock, OWNERSHIP.mode()),
                BoxNames.cell(KEY), new BoxGitLink(SOURCE_CLONE, harvester), allowlist, OWNERSHIP.projectId())
    }

    private static Set<String> envFlagValues(List<String> argv) {
        def names = [] as Set
        argv.eachWithIndex { token, i ->
            if (token == '-e') {
                names << argv[i + 1]
            }
        }
        names
    }
}
