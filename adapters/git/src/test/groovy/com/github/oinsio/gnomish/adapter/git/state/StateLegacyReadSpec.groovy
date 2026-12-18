package com.github.oinsio.gnomish.adapter.git.state

import com.fasterxml.jackson.databind.node.ObjectNode
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.executorcontract.usagewire.ParticipantUsageDto
import com.github.oinsio.gnomish.executorcontract.usagewire.UsageSnapshotDto
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The legacy read of {@code state.json} (design D3 of model-task-run-aggregate): a document with no
 * {@code visit} field reads with visit number 0 and the opening {@code unrecorded}, and the state
 * mapper applies the old {@code PASSED} rule there, once: when the last round passed and the
 * position is not a gate, the rounds are the closed visit's, stamped {@link
 * AttemptRecord#CLOSED_UNRECORDED_VISIT}, so the start of the stage drops them; otherwise they are
 * the current visit's. The stamp is a reading only: the rounds keep every recorded field, and the
 * state writes back the document it was read from.
 *
 * <p>The two fixtures under {@code /legacy-state/} are {@code state.json} files the previous release
 * wrote, copied unchanged from a task branch (task 155's: the branch of task 149 records only files
 * older than the round identity, which this release refuses whatever their visit).
 *
 * <p>FR4, NFR-R2 of model-task-run-aggregate (task 4.2).
 */
class StateLegacyReadSpec extends Specification {

    private static final String TASK_ID = 'github:oinsio/gnomish-factory#155'

    private static String fixture(String name) {
        StateLegacyReadSpec.getResourceAsStream("/legacy-state/${name}.state.json").getText('UTF-8')
    }

    private static TaskState read(String json) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(json)))
    }

    private static String write(TaskState state) {
        TaskStateJson.mapper().writeValueAsString(StateJsonMapper.toDto(state))
    }

    private static ObjectNode tree(String json) {
        TaskStateJson.mapper().readTree(json) as ObjectNode
    }

    private static AttemptRecord round(int n, AttemptRecord.Result result) {
        AttemptRecords.of(n, result, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
    }

    private static TaskState legacy(Position position, List<AttemptRecord> rounds) {
        new TaskState(position, 1, rounds, UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 2)
    }

    private static StageDefinition stage(String name) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ], new AutonomyLimits(5), AdvancementMode.AUTO)
    }

    def executor = new ScriptedExecutor([
        ExecutionResult.completed(ExecutorUsage.none(), new ToolTrace(new AttemptKey(TASK_ID, 'stage', 0), []), [])
    ])
    def checks = new ScriptedCheckRounds()
    def persistence = new InMemoryAttemptPersistence()

    /** Runs one round of {@code state}'s stage, which passes, the way a pickup runs it off the branch. */
    private TaskOutcome runFrom(TaskState state) {
        def name = (state.position() as Position.AtStage).name()
        checks.scripted << new Verdict.Pass(null, [])
        def ports = new EnginePorts(CheckRouting.of(executor, checks, new ScriptedCheckRounds(), new ScriptedCheckRounds()),
                new RecordingEventListener(), persistence, VirtualTimeEquipment.on(new VirtualClock()), RoundIdentity.inPlace())
        new Engine().run(new PipelineDefinition('1', new AutonomyLimits(5), [stage(name)]),
        new TaskContext(TASK_ID, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        state, new FakeWorkspace(), ports)
    }

    // D3: the previous release's file after a pass: two rounds of review-artifacts, the last passed,
    // the position already at fix-artifacts
    // Scenario: git/git-task-persistence / A legacy state after a pass starts the next stage clean
    def "a legacy state after a pass reads as the unrecorded visit with its rounds stamped as the closed visit's"() {
        when:
        def state = read(fixture('after-pass'))

        then:
        state.visit() == StageVisit.UNRECORDED
        state.visit().opening() == VisitOpening.UNRECORDED
        state.position() == new Position.AtStage('fix-artifacts')
        state.attempts()*.result() == [
            AttemptRecord.Result.QUALITY_FAILURE,
            AttemptRecord.Result.PASSED
        ]
        state.attempts()*.visit() == [
            AttemptRecord.CLOSED_UNRECORDED_VISIT,
            AttemptRecord.CLOSED_UNRECORDED_VISIT
        ]

        and: 'the start of the stage drops them'
        state.startOfStage().attempts().isEmpty()
        state.startOfStage().attemptsUsed() == 0
        state.startOfStage().visit() == StageVisit.UNRECORDED
        state.startOfStage().totals() == state.totals()
    }

    // D3, NFR-R2: the run a pickup makes from that file
    // Scenario: git/git-task-persistence / A legacy state after a pass starts the next stage clean
    def "a run from a legacy state after a pass starts the stage at round zero with no prior feedback"() {
        when:
        def outcome = runFrom(read(fixture('after-pass')))

        then:
        executor.requests.size() == 1
        executor.requests[0].stage().name() == 'fix-artifacts'
        executor.requests[0].attempt() == 0
        executor.requests[0].feedback().isEmpty()
        outcome instanceof TaskOutcome.Completed
        persistence.entries.first().state.attempts()*.stage() == ['fix-artifacts']
    }

    // D3: the previous release's file mid-visit: one failed round of review-artifacts, one attempt burned
    // Scenario: git/git-task-persistence / A legacy state mid-visit keeps its rounds
    def "a legacy state mid-visit reads as the unrecorded visit with its rounds as the current visit's"() {
        when:
        def state = read(fixture('mid-visit'))

        then:
        state.visit() == StageVisit.UNRECORDED
        state.position() == new Position.AtStage('review-artifacts')
        state.attemptsUsed() == 1
        state.attempts()*.result() == [
            AttemptRecord.Result.QUALITY_FAILURE
        ]
        state.attempts()*.visit() == [0]
        state.startOfStage().is(state)
    }

    // D3, NFR-R2: the run a pickup makes from that file continues the visit
    // Scenario: git/git-task-persistence / A legacy state mid-visit keeps its rounds
    def "a run from a legacy state mid-visit continues with its rounds as the visit's history"() {
        given:
        def recorded = read(fixture('mid-visit'))

        when:
        def outcome = runFrom(recorded)

        then:
        executor.requests.size() == 1
        executor.requests[0].attempt() == 1
        executor.requests[0].feedback() ==
                recorded.attempts().last().checkResults().findAll {
                    !(it.verdict() instanceof Verdict.Pass)
                }
        !executor.requests[0].feedback().isEmpty()
        outcome instanceof TaskOutcome.Completed
        persistence.entries.first().state.attempts()*.round() == [0, 1]
    }

    // D3: the old rule, applied by the mapper alone; whether the last round passed is asked only here
    def "the legacy read stamps the rounds as the closed visit's only when the last passed outside a gate, #shape"() {
        when:
        def state = read(write(legacy(position, rounds)))

        then:
        state.visit() == StageVisit.UNRECORDED
        state.attempts()*.visit() == visits
        state.startOfStage().attempts()*.round() == kept
        state.startOfStage().attemptsUsed() == used
        state.startOfStage().consultsUsed() == consults

        where:
        shape | position | rounds | visits | kept | used | consults
        'a pass at a stage' | new Position.AtStage('test') | [
            round(0, AttemptRecord.Result.QUALITY_FAILURE),
            round(1, AttemptRecord.Result.PASSED)
        ] | [-1, -1] | [] | 0 | 0
        'a pass at the pipeline end' | new Position.PipelineEnd() | [
            round(0, AttemptRecord.Result.PASSED)
        ] | [-1] | [] | 0 | 0
        'a pass at a gate' | new Position.AwaitingApproval('test') | [
            round(0, AttemptRecord.Result.PASSED)
        ] | [0] | [0] | 1 | 2
        'a failure after a pass' | new Position.AtStage('test') | [
            round(0, AttemptRecord.Result.PASSED),
            round(1, AttemptRecord.Result.QUALITY_FAILURE)
        ] | [0, 0] | [0, 1] | 1 | 2
        'a round that could not verify' | new Position.AtStage('test') | [
            round(0, AttemptRecord.Result.CANNOT_VERIFY)
        ] | [0] | [0] | 1 | 2
        'no round' | new Position.AtStage('test') | [] | [] | [] | 1 | 2
    }

    // D3: a document that records its visit is read as written, the rule not applied
    def "a state that records its visit keeps its rounds' numbers even when the last passed at a stage"() {
        given:
        def state = new TaskState(new Position.AtStage('test'), new StageVisit(2, VisitOpening.DECIDED), 0,
                [
                    round(0, AttemptRecord.Result.PASSED).inVisit(2)
                ], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)

        expect:
        read(write(state)) == state
        read(write(state)).attempts()*.visit() == [2]
    }

    // D3, NFR-R2: the stamp is a reading; a legacy file read and written again is the file it was,
    // so no round of it is written with a visit
    def "a legacy state file read and written back is #name byte for byte, with no visit field"() {
        when:
        def written = write(read(fixture(name)))

        then:
        written == fixture(name)
        !tree(written).has('visit')
        tree(written).get('attempts').every { !it.has('visit') }

        where:
        name << ['after-pass', 'mid-visit']
    }

    // D3: a closed round in a state that has since recorded a visit is written as a round of no visit,
    // which that state's filter drops as well
    def "a closed round carried into a recorded visit is written with no visit and dropped on the next start"() {
        given:
        def pipeline = PassPipelines.auto('plan', 'implement')
        def advanced = read(fixture('after-pass')).recordPassAndAdvance(
                round(0, AttemptRecord.Result.PASSED), pipeline.findStage('plan'), pipeline, ExecutorVersions.none())

        when:
        def written = write(advanced)

        then:
        advanced.visit() == new StageVisit(1, VisitOpening.ADVANCED)
        tree(written).get('attempts').every { !it.has('visit') }
        read(written).attempts()*.visit() == [0, 0, 0]
        read(written).startOfStage().attempts().isEmpty()
    }

    // D3: the reader alone stamps the closed visit; a round on the branch never names it
    def "a round whose visit on the branch is #visit is refused on read"() {
        given:
        def json = tree(fixture('mid-visit'))
        (json.get('attempts').get(0) as ObjectNode).put('visit', visit)

        when:
        read(TaskStateJson.mapper().writeValueAsString(json))

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message == 'state.json attempt 0 names a negative visit'

        where:
        visit << [-1, -2]
    }

    // FR4, NFR-R2: the previous release's reader, which knows no visit field, binds a document this
    // release wrote with one: the same position, counters and rounds
    // Scenario: git/git-task-persistence / The previous release reads a state that carries the visit
    def "the previous release's reader reads a state carrying the visit with its position, counters and rounds unchanged"() {
        given:
        def current = new TaskState(new Position.AtStage('implement'), new StageVisit(4, VisitOpening.ADVANCED), 1,
                [
                    round(0, AttemptRecord.Result.PASSED).inVisit(3),
                    round(0, AttemptRecord.Result.QUALITY_FAILURE).inVisit(4)
                ], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 2)
        def written = write(current)
        def dto = StateJsonMapper.readDto(UntrustedText.branchDocument(written))

        when:
        def previous = TaskStateJson.mapper().readValue(written, PreviousReleaseState)

        then: 'the document carries the visit the previous reader does not know'
        tree(written).has('visit')
        tree(written).get('attempts')*.get('visit')*.intValue() == [3, 4]

        and: 'the previous reader binds the rest as this one does'
        previous.version == 1
        previous.position == dto.position()
        previous.attemptsUsed == 1
        previous.consultsUsed == 2
        previous.totals == dto.totals()
        previous.executorVersions == dto.executorVersions()
        previous.pendingPolls == dto.pendingPolls()
        previous.attempts.size() == 2
        [
            previous.attempts,
            dto.attempts()
        ].transpose().every { PreviousReleaseAttempt was, StateAttemptDto now ->
            was.taskId == now.taskId() && was.stage == now.stage() && was.roundToken == now.roundToken() &&
            was.round == now.round() && was.result == now.result() && was.startedAt == now.startedAt() &&
            was.checks == now.checks() && was.denials == now.denials() && was.usage == now.usage() &&
            was.stop == now.stop()
        }
        previous.attempts*.result == ['passed', 'qualityFailure']
    }

    /** {@code StateJsonDto} as the previous release declares it: every field but {@code visit}. */
    static class PreviousReleaseState {
        int version
        StatePositionDto position
        int attemptsUsed
        List<PreviousReleaseAttempt> attempts
        UsageSnapshotDto totals
        Map<String, String> executorVersions
        List<StatePendingPollDto> pendingPolls
        int consultsUsed
    }

    /** {@code StateAttemptDto} as the previous release declares it: every field but {@code visit}. */
    static class PreviousReleaseAttempt {
        String taskId
        String stage
        String roundToken
        int round
        String result
        String startedAt
        List<StateCheckDto> checks
        List<StateDenialDto> denials
        List<ParticipantUsageDto> usage
        StateStopDto stop
    }
}
