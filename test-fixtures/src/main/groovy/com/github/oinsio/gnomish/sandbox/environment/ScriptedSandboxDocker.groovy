package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.adapter.git.ContainerHarvestFetch
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.app.sandboxlifecycle.LeftoverReclaim
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.domain.engine.port.Sleeper
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.SandboxEgress
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.subprocess.StdinSource
import java.nio.file.Path
import java.time.Instant
import java.util.function.Supplier

/**
 * A scripted {@link RecordingDockerCli} whose answers make a full materialize +
 * self-check pass without a daemon (FR8, D5 of add-sandbox-core): every create succeeds, the guard reports
 * running, the task network reports internal, the runtime reports {@code runc},
 * and the exec'd self-check curl probes behave (direct egress fails, the guard
 * denies with 403). Lets app-layer specs drive {@code ContainerRunSupport} and
 * its judge/round environments daemon-free, recording every docker argv for
 * assertions — the mutation-gate counterpart of the Docker-gated E2E layer.
 */
class ScriptedSandboxDocker extends RecordingDockerCli {

    /** The project every box {@link #environments} builds by default is stamped with. */
    static final String PROJECT = 'test-project'

    /**
     * What {@code docker logs} of the guard container answers with — the guard's own stdout, one
     * {@code --timestamps} line per denial. Empty by default, so a scenario that is not about
     * denials sees a guard that blocked nothing; a scenario that is about them scripts the lines
     * whose parse it wants to assert on.
     */
    String guardLog = ''

    /**
     * The guard log's record stream, its stderr half (design D1 of fix-egress-denial-channel): by
     * default the addon's {@code selfcheck} record of the denied probe, so every self-check reads it
     * back (design D6); its start is its own, so a scenario's records may number from one.
     */
    String guardRecords = PROBE_RECORD

    /** The addon's {@code selfcheck} record of the denied-destination probe, ended by a line break. */
    static final String PROBE_RECORD = '{"gnomish":"egress","v":1,"start":"' + 'f' * 32 +
    '","seq":1,"type":"selfcheck","kind":"http","host":"' + EnvironmentSelfCheck.DENIED_PROBE_HOST + '","port":80}\n'

    /**
     * What a {@code docker exec} of the agent CLI inside the box prints — the round's stream-json.
     * Defaults to the fake agent's {@code plain-round} scenario, so a container round driven by the
     * real CLI adapter completes the way it does on the host against the fake agent (FR6 of
     * remove-interactive-console); the fake binary itself cannot run inside a box no daemon backs.
     */
    String agentRound = FakeAgentScenario.stdout('plain-round')

    /**
     * What an in-box file read answers for a path the read names: the file's content, or {@code null}
     * for a file the box does not hold. Every path is absent by default, as in a real box over the
     * fake agent's {@code plain-round}, which writes no answer file; a scenario about what the gnome
     * left in the box answers its path. Matched against the production read command, so the answer
     * of a read is never the self-check probe's.
     */
    Closure<String> boxFile = { String path -> null }

    /**
     * What a box's harvest lands in the task's quarantine, by the task branch's name: a revision of
     * the clone. By default a scripted box changed nothing, so its harvest lands the branch's own
     * tip, as a real harvest of an unchanged box does (design D18 of tighten-spec-contract); a
     * scenario about what a kept box holds names the commit it made (design D28 rule 4 of
     * harden-verification-integrity).
     */
    Closure<String> harvestedHead = { String branch -> 'refs/heads/' + branch }

    /**
     * The exit code an exec answers with, empty output, or {@code null} — the default — for the
     * answers below. A scenario about a working copy git cannot read answers its command here
     * (design D21 of harden-verification-integrity: a salvage that read nothing keeps its box).
     */
    Closure<Integer> execExit = { List<String> args -> null }

    /**
     * What the image inspection answers with (its {@code .Config} JSON), or {@code null} — the
     * default — for an image declaring no volume and carrying this factory's contract label
     * ({@link RecordingDockerCli#answerDeclaredVolumes}). A scenario about the image-contract
     * refusal sets a {@code Config} without the label (design D22 of add-sandbox-base-image).
     */
    String imageConfig = null

    /**
     * The runtime id each guard container answers its {@code {{.Id}}} inspect with, by the guard's
     * name; a guard not named here answers {@link #GUARD_ID}. A scenario about a kept box's guard —
     * a denial source other than the live box's own — gives it an id of its own here (design D20 of
     * harden-verification-integrity), so a position the branch records names one guard and no other.
     */
    final Map<String, String> guardIds = [:]

    /** The id every guard not named in {@link #guardIds} answers with. */
    static final String GUARD_ID = 'sha256:guard-container'

    /**
     * The run's disposal of its own unowned leftovers, asked by a box creation that found too little
     * free space before it reads again (design D17 of harden-verification-integrity): none by default;
     * a scenario about the reclaim counts or frees space here.
     */
    LeftoverReclaim reclaim = LeftoverReclaim.NONE

    /** The objects the scripted daemon holds with their labels: what a stamped listing selects. */
    final ScriptedDockerObjects objects = new ScriptedDockerObjects()

    ScriptedSandboxDocker() {
        onRun = { List<String> args ->
            def held = objects.answer(args)
            if (held != null) {
                return held
            }
            if (imageConfig != null && args == DockerCommands.inspectImageConfig(args.last())) {
                return DockerResult.of(0, imageConfig, '')
            }
            // Matched against the production command itself, never a copy of its format string: the
            // container-state inspect (the OOM annotation's) grows fields over time.
            if (args[0] == 'inspect' && args == DockerCommands.inspectContainerState(args.last())) {
                return DockerResult.of(1, '', 'No such object')
            }
            def declared = answerDeclaredVolumes(args)
            if (declared != null) {
                return declared
            }
            if (args[0] == 'inspect' && args.contains('{{.Id}}')) {
                return DockerResult.of(0, (guardIds[args.last()] ?: GUARD_ID) + '\n', '') // the guard's denial-source identity
            }
            if (args[0] == 'inspect' && args.contains('{{.State.Running}}')) {
                return DockerResult.of(0, 'true\n', '') // guard already running
            }
            if (args[0] == 'network' && args[1] == 'inspect') {
                return DockerResult.of(0, 'true\n', '') // task network is --internal
            }
            if (args[0] == 'inspect' && args.contains('{{.HostConfig.Runtime}}')) {
                return DockerResult.of(0, 'runc\n', '') // runtime matches the configured default
            }
            if (args[0] == 'logs') {
                return DockerResult.of(0, guardLog, guardRecords) // the guard's log, scripted per scenario
            }
            DockerResult.of(0, '', '')
        }
    }

    @Override
    Process start(DockerExecLaunch launch, StderrPolicy stderr, StdinSource stdin) {
        List<String> args = launch.argv()
        starts << args
        Integer scripted = execExit(args)
        if (scripted != null) {
            return new FakeExecProcess(scripted, '')
        }
        // The agent CLI's own exec: every round and vote asks for stream-json output.
        if (args.contains('stream-json')) {
            return new FakeExecProcess(0, agentRound)
        }
        // An in-box file read: the script's positional path follows the script and its $0.
        int read = args.indexOf(ContainerFileChannel.READ_SCRIPT)
        if (read >= 0) {
            def content = boxFile(args[read + 2])
            return content == null
                    ? new FakeExecProcess(ContainerFileChannel.ABSENT_EXIT, '')
                    : new FakeExecProcess(0, content)
        }
        // The two exec'd self-check probes: direct egress must fail; the proxied
        // probe of a denied host must observe the guard's 403.
        args.contains('--noproxy') ? new FakeExecProcess(1, '') : new FakeExecProcess(0, '403')
    }

    /**
     * Builds a per-task {@link ContainerEnvironments} over this scripted docker —
     * the daemon-free stand-in for {@code ContainerEnvironmentFactory.forTask}, exposed
     * here because the seam constructor and {@code DockerCli} are package-private.
     * {@code recorded} is the identities the tip records, read by the settlement of kept boxes
     * (design D10, D13 of fix-egress-denial-channel); a spec whose flow reads the branch tip
     * passes the production supplier, the rest keep the default of nothing recorded.
     */
    ContainerEnvironments environments(
            String key,
            Path sourceClone,
            SandboxProperties sandbox,
            Path guardRoot,
            RunOwnership ownership = StampFixture.manual(PROJECT),
            Supplier<Set<DenialIdentity>> recorded = {
                -> [] as Set<DenialIdentity>
            }) {
        def timing = new BoxTiming(new TimeEquipment(
                        // A fixed instant git accepts as a commit date (the epoch is rejected), never the
                        // wall clock (FR21 of supervise-daemon-loops-and-embed-dashboard).
                        new VirtualClock(Instant.parse('2026-01-01T00:00:00Z')), { d -> } as Sleeper), DEFAULT_COMMAND_TIMEOUT)
        def headroom = new BoxHeadroom(DiskThresholds.DEFAULTS, reclaim)
        new ContainerEnvironments(
                new BoxEquipment(this, sandbox, SandboxEgress.none(), timing, guardRoot, ImageContractCheck.current(),
                new SequentialBoxSuffixes(), headroom),
                key,
                new BoxGitLink(sourceClone, { String container, String branch ->
                    new GitProcessRunner().run(sourceClone, 'update-ref',
                    ContainerHarvestFetch.quarantine(branch).name(), harvestedHead(branch))
                } as ContainerHarvest),
                ChildEnvAllowlist.none(),
                ownership,
                recorded,
                [])
    }

    /** Reads a fake-agent scenario's scripted stream from the {@code fake-agent} resources beside this fixture. */
    private static final class FakeAgentScenario {

        static String stdout(String scenario) {
            def resource = ScriptedSandboxDocker.getResource("/fake-agent/scenarios/${scenario}/stdout.jsonl")
            if (resource == null) {
                throw new IllegalStateException("no fake-agent scenario '${scenario}' on the test classpath")
            }
            resource.getText('UTF-8')
        }
    }
}
