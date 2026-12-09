package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.port.tracker.*
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig
import com.github.oinsio.gnomish.sandbox.BindingProperties
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import java.nio.file.Files
import java.nio.file.Path
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification
import spock.lang.TempDir
/**
 * NFR-R1 of add-board-command: when the tracker is unreachable, {@code gnomish board} adds no
 * retry loop of its own and relies entirely on the existing generic reporting {@link
 * RunExceptionReporting} already gives every subcommand (task 3.3) — proven here end to end
 * through {@link ManualRunRunner#run}, the real dispatch path a live invocation takes.
 */
class BoardCommandOutageSpec extends Specification implements AppAssemblyFixture {

    private static final String INSTANCE_NAME = 'board-instance'

    @TempDir
    Path tempDir

    @TempDir
    Path homeDir

    Path projectDir

    def setup() {
        projectDir = tempDir.resolve('project')
        Files.createDirectories(projectDir.resolve('.gnomish/stages/build'))
        Files.writeString(projectDir.resolve('.gnomish/pipeline.yaml'), 'stages:\n  - build\n')
        Files.writeString(projectDir.resolve('.gnomish/stages/build/instructions.md'), 'build it\n')
        Files.writeString(projectDir.resolve('.gnomish/stages/build/stage.yaml'), '''\
purpose: build it
executor:
  type: agent-cli
  model: model-x
instructions: stages/build/instructions.md
advancement: auto
''')
        Files.writeString(projectDir.resolve('.gnomish/config.yaml'), '''\
schemaVersion: "1"
autonomy:
  attemptLimit: 3
tracker:
  type: github
  abort-threshold: 3
  github:
    api-url: https://api.github.com
    repo: acme/widgets
''')
    }

    private ManualRunRunner newRunner(TrackerWiring boardWiring) {
        newManualRunRunner(projectDir, homeDir,
                new SandboxProperties(null, null, null, null, null, false, null, null, null, null, null, null),
                new BindingProperties('host', [:]),
                TaskGitFixture.real(),
                testProperties(instanceName: INSTANCE_NAME),
                boardWiring)
    }

    // NFR-R1: the tracker outage message ("gnomish run failed: <adapter message>") reaches stderr
    // as a single line, and the exception propagates unchanged so RunExitCodeMapper's own spec can
    // map it to a non-zero exit code (out of scope to re-prove that mapping here).
    // Scenario: observability/tracker-board / Unreachable tracker
    def "gnomish board prints one clear tracker-outage line to stderr and exits non-zero, with no retry"() {
        given: 'a tracker whose listReady fails as if the tracker endpoint refuses connections'
        def tracker = new OutageTracker()
        def factory = new OutageTrackerAdapterFactory(tracker)
        def runner = newRunner(
                new TrackerWiring([github: factory], MapSecretsProvider.NONE, TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()))
        def args = new DefaultApplicationArguments('board', "--dir=${projectDir}".toString())
        def originalErr = System.err
        def captured = new ByteArrayOutputStream()
        System.err = new PrintStream(captured, true, 'UTF-8')

        when:
        TrackerUnavailableException thrown = null
        try {
            runner.run(args)
        } catch (TrackerUnavailableException ex) {
            thrown = ex
        } finally {
            System.err = originalErr
        }

        then: 'the exception propagates unclassified, so the default exit-code mapping (non-zero) applies'
        thrown != null

        and: 'exactly one clear, single line was printed to stderr naming the tracker as the cause'
        def lines = captured.toString('UTF-8').split(System.lineSeparator())
        lines.length == 1
        lines[0] == "gnomish run failed: ${thrown.message}".toString()
        lines[0].toLowerCase().contains('tracker')

        and: 'BoardCommand added no retry loop of its own — the tracker was asked exactly once'
        tracker.listReadyCalls == 1
    }
}

/** Always fails {@code listReady} as if the tracker endpoint refuses connections (NFR-R1). */
class OutageTracker implements Tracker {

    int listReadyCalls = 0

    @Override
    List<ReadyTask> listReady(int limit) {
        listReadyCalls++
        throw new TrackerUnavailableException('tracker unreachable: connection refused')
    }

    @Override
    List<OpenTask> listOpen() {
        throw new AssertionError('BoardCommand must not call listOpen after listReady fails' as Object)
    }

    @Override
    TrackerTask fetchTask(TaskRef ref) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    List<HumanReply> collectDecisions(TaskRef ref) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    ClaimResult claim(TaskRef ref, String instanceId) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    void release(TaskRef ref) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    void park(TaskRef ref, ParkReason reason, String report) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    void finish(TaskRef ref, String summary) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    void declineFinished(TaskRef ref, String message) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    void recordAbort(TaskRef ref, AbortRecord record) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    void recordProgress(TaskRef ref) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    void acknowledgeDecision(TaskRef ref, String decisionText) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    void postNote(TaskRef ref, String text) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    HeartbeatResult heartbeat(TaskRef ref, String progressPayload) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    RemoveStaleClaimResult removeStaleClaim(TaskRef ref, ClaimFacts observedClaim) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    RepairIndexResult repairIndex(TaskRef ref, TrackerFacts observedFacts) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    List<ConditionTask> listConditions() {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    ConditionRef recordCondition(ConditionRef open, ConditionRecord record, ConditionText text) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    void closeCondition(ConditionRef ref) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    void callHumanOnCondition(ConditionRef ref) {
        throw new UnsupportedOperationException('not used by this fixture')
    }

    @Override
    void markHeld(TaskRef ref, ConditionIdentity condition, String note) {
        throw new UnsupportedOperationException('not used by this fixture')
    }
}

class OutageTrackerAdapterFactory implements TrackerAdapterFactory {

    private final Tracker tracker

    OutageTrackerAdapterFactory(Tracker tracker) {
        this.tracker = tracker
    }

    @Override
    String type() {
        'github'
    }

    @Override
    Tracker create(TrackerAdapterContext context) {
        tracker
    }

    @Override
    TaskRef expandRef(TrackerConfig config, String rawRef) {
        throw new UnsupportedOperationException('not used by this fixture')
    }
}
