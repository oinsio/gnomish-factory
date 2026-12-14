package com.github.oinsio.gnomish.app

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.EgressProperties
import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.sandbox.environment.OwnershipMode
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.InstantSource
import java.util.concurrent.TimeUnit

/**
 * One self-checked round box over a real daemon and the pinned guard image, for the record-stream
 * specs of fix-egress-denial-channel (task 9.1): the run's production container support, whose
 * allowlist names one local HTTP target on the default bridge — served by the guard image's own
 * Python, so the spec pulls no image beyond the one its gate already requires — and the guard's
 * container log read raw, its two streams apart, for what the factory's reader is not asked.
 */
class GuardRecordStreamWorld implements BareGitRepoFixture {

    /** The port the allowlisted target serves on; the guard admits by host, whatever the port. */
    static final int TARGET_PORT = 8000

    /** Whole-line JSON: one value and nothing after it, as the factory's reader takes a record (design D3). */
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    final String taskId
    final String targetName
    final String targetIp
    final TaskExecutionEnvironment round
    final String guardName
    private final Path logDir

    GuardRecordStreamWorld(Path tempDir, String label) {
        taskId = "CTN-${label}-${System.nanoTime() % 100000}"
        targetName = "gnomish-e2e-target-${taskId}".toLowerCase()
        targetIp = startTarget(targetName)
        logDir = Files.createDirectories(tempDir.resolve('guard-log'))
        def project = initWorkingRepo(tempDir, 'guard-record-project')
        Files.createDirectories(project.resolve('.gnomish'))
        Files.writeString(project.resolve('.gnomish/instructions.md'), 'build it\n')
        commitAll(project)
        def sandbox = new SandboxProperties(FakeAgentSandboxImage.ensureBuilt('plain-round'), null, null, null, [], false,
        null, null, null, null, null, null)
        def support = ContainerSupportFixture.direct(project, taskId, sandbox,
                new FactoryProperties(null, null, null, null, null, null, null, null, new EgressProperties([targetIp], [])),
                OwnershipMode.MANUAL, ClaimEpochSource.NONE)
        support.taskRepository().createTask(
                new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of()),
                TaskStart.commit(project, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), TaskState.atStageStart('work'))
        addRemote(project, 'origin', 'https://example.invalid/org/guard-record-project.git')
        round = support.roundBox().first(TestLaws.empty())
        guardName = ContainerE2eDocker.named('guard', taskId)
    }

    /** The allowlisted target's URL for {@code path}, a curl glob allowed in it. */
    String allowed(String path) {
        "http://${targetIp}:${TARGET_PORT}${path}"
    }

    /** Runs {@code script} in the round box, through the box's own proxy settings; the output's lines. */
    List<String> inBox(String script) {
        def handle = round.exec(new ExecCommand(['sh', '-c', script], [:], null, StderrPolicy.MERGED))
        def output = new String(handle.output().stream().readAllBytes(), 'UTF-8')
        assert handle.waitForExit() == 0: output
        output.readLines()
    }

    /**
     * One curl over a URL glob through the box's proxy (globbing off when {@code literal}); the status
     * codes it saw, one per request — each on a line of its own, whatever the body before it.
     */
    List<String> statuses(String url, boolean literal = false) {
        inBox("curl -q -s ${literal ? '-g ' : ''}--max-time 300 -w '\\n%{http_code}\\n' '${url}' || true")
                .findAll { it ==~ /\d{3}/ }
    }

    static List<String> deniedHosts(List<Map> records) {
        records.findAll { it.type == 'deny' }*.host
    }

    /** The lines {@code capture} holds that carry {@code event}'s code. */
    static List<String> coded(LogCaptureSupport capture, OperatorEvent event) {
        capture.list*.formattedMessage.findAll { it.startsWith(event.head()) }
    }

    /** The guard's container log read whole, each stream apart: {@code [stdout: lines, stderr: lines]}. */
    Map<String, List<String>> guardLog() {
        def out = logDir.resolve('stdout')
        def err = logDir.resolve('stderr')
        def process = new ProcessBuilder('docker', 'logs', guardName)
                .redirectOutput(out.toFile()).redirectError(err.toFile()).start()
        assert process.waitFor(120, TimeUnit.SECONDS) && process.exitValue() == 0
        [stdout: Files.readAllLines(out).findAll {
                !it.isEmpty()
            }, stderr: Files.readAllLines(err).findAll {
                !it.isEmpty()
            }]
    }

    /** Every line of the record stream decoded as a JSON object; a line that is not one fails the spec. */
    List<Map> records() {
        guardLog().stderr.collect { String line ->
            def parsed = JSON.readValue(line, Object)
            assert parsed instanceof Map && parsed.gnomish == 'egress': "not a guard record: ${line}"
            parsed as Map
        }
    }

    /**
     * Waits until the record stream satisfies {@code done}: the daemon copies the guard's standard
     * error into its log on its own thread, so the spec makes no premise of when a refused request's
     * record lands there (testing.md, "A scheduling order is never a premise").
     */
    List<Map> awaitRecords(Closure<Boolean> done) {
        // real-time-wiring: a real Docker daemon copies the guard's stream into its log on the wall
        //     clock; the wait for a record the spec caused is bounded on the same clock.
        def clock = InstantSource.system()
        def deadline = clock.instant().plus(Duration.ofSeconds(60))
        def seen = records()
        while (!done.call(seen)) {
            assert clock.instant().isBefore(deadline): "the guard's record stream never held what the spec waited for: ${seen.size()} records"
            Thread.sleep(200)
            seen = records()
        }
        seen
    }

    void cleanup() {
        ContainerE2eDocker.removeTaskObjects(taskId)
        ContainerE2eDocker.removeContainer(targetName)
    }

    private static String startTarget(String name) {
        def run = docker([
            'run',
            '-d',
            '--name',
            name,
            '--entrypoint',
            'python3',
            GuardImageAvailability.IMAGE,
            '-m',
            'http.server',
            TARGET_PORT.toString(),
            '--directory',
            '/tmp'
        ])
        assert run.exit == 0: "target container failed to start: ${run.output}"
        def ip = docker([
            'inspect',
            '-f',
            '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}',
            name
        ]).output.strip()
        assert ip ==~ /(\d{1,3}\.){3}\d{1,3}/: "target container has no bridge IP: '${ip}'"
        ip
    }

    private static Map docker(List<String> args) {
        def process = new ProcessBuilder((['docker'] + args) as String[]).redirectErrorStream(true).start()
        def output = new String(process.inputStream.readAllBytes(), 'UTF-8')
        [exit: process.waitFor(), output: output]
    }
}
