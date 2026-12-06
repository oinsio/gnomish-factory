package com.github.oinsio.gnomish.domain.pipeline

import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.testfixtures.JudgeChecks

import java.time.Duration
import spock.lang.Specification

/**
 * StageSanityRule: the pure stage-level local-sanity rule (design D5a/D6,
 * FR11 + the FR7 attempt-limit clause). It applies catalog-free checks that
 * need no live target (NG7): the executor model must be non-blank for every
 * agent executor type (api, agent-cli) — pinned in the manifest so any instance
 * reproduces the stage identically, never left to an executor default; a
 * program stage may omit it; a command stage must declare its command and no
 * model, and no other stage may declare a command (StageMechanismRule, FR2/UX2
 * of add-command-executor); the resolved attempt limit
 * must be at least 1; an `external` check must have a positive interval, a
 * positive timeout, interval <= timeout, and a non-blank checkId; a `judge`
 * check's executor block is judged by the same mechanism rule as a stage's, at
 * verify[i].executor.*, and must resolve to an executor serving role verdict
 * (ExecutorRoleRule; D12 of extract-agent-round-runner). Builtin and Command
 * checks carry no FR11 sanity rule and are never flagged (no validation creep).
 * Executor and judge settings are an opaque pass-through map, accepted without
 * inspecting keys, values, or ranges (Q1/D5a); whether a model is real, or a
 * CI check exists, is target-liveness and deliberately not checked (NG7).
 * Problems are located ConfigErrors naming the stage manifest (NFR-O1, UX2).
 * Error order is deterministic (NFR-R1): stages in pipeline order; within a
 * stage the model error, then the command error, then the attempt-limit error, then verify-check
 * errors in check-list order and (within a check) field order.
 * Implements FR11 (and the FR7 attempt-limit clause) of load-pipeline-config;
 * FR2, UX2 of add-command-executor; FR13, UX1 of extract-agent-round-runner.
 */
class StageSanityRuleSpec extends Specification {

    private static StageDefinition stage(String name, ExecutorType type, String model,
            Map<String, Object> settings, int attemptLimit, List<VerifyCheck> verify) {
        new StageDefinition(
                name, "Purpose of $name",
                [new ArtifactInput.Source()], [
                    new ArtifactOutput("$name-out")
                ],
                new StageDefinition.Executor(type, model, settings),
                "stages/$name/instructions.md",
                verify,
                new AutonomyLimits(attemptLimit), AdvancementMode.AUTO)
    }

    private static StageDefinition stage(String name, ExecutorType type, String model,
            Map<String, Object> settings, int attemptLimit) {
        stage(name, type, model, settings, attemptLimit, [
            VerifyChecks.command('./gradlew check')
        ])
    }

    private static StageDefinition commandStage(String name, ExecutorType type, String model, String command) {
        new StageDefinition(
                name, "Purpose of $name",
                [new ArtifactInput.Source()], [
                    new ArtifactOutput("$name-out")
                ],
                new StageDefinition.Executor(type, model, [:], Sandbox.none(),
                type == ExecutorType.PROGRAM ? 'acme' : null,
                command == null ? null : new CommandLine(command)),
                "stages/$name/instructions.md",
                [],
                new AutonomyLimits(1), AdvancementMode.AUTO)
    }

    private static ConfigError forbiddenCommandModel(String stage) {
        new ConfigError("stages/$stage/stage.yaml", 'executor.model',
                'executor model is not allowed on a command stage; a command stage runs its declared command, not a model')
    }

    private static ConfigError missingCommand(String stage) {
        new ConfigError("stages/$stage/stage.yaml", 'executor.command',
                'missing required executor command; a command stage must declare the command it runs')
    }

    private static ConfigError forbiddenCommand(String stage, String type) {
        new ConfigError("stages/$stage/stage.yaml", 'executor.command',
                "executor command is not allowed on a $type stage; only a command stage declares a command" as String)
    }

    private static VerifyCheck ext(String checkId, Duration interval, Duration timeout) {
        VerifyChecks.external(checkId, 'ci-platform', interval, timeout, VerifyCheck.TimeoutClass.QUALITY)
    }

    private static VerifyCheck extPins(String checkId, List<String> pinPaths) {
        VerifyChecks.external(checkId, 'ci-platform', Duration.ofSeconds(30), Duration.ofMinutes(1),
                VerifyCheck.TimeoutClass.QUALITY, pinPaths)
    }

    private static ConfigError badPinPath(String stage, int index, int pathIndex, String path) {
        new ConfigError("stages/$stage/stage.yaml", "verify[$index].pinPaths[$pathIndex]" as String,
                "invalid pin path '$path'; a pin path must be a normalized relative path with no absolute prefix and no '.'/'..' segments" as String)
    }

    private static VerifyCheck judge(String model) {
        JudgeChecks.agent('criteria.md', model)
    }

    private static VerifyCheck judgeBlock(ExecutorType type, String model, String name = null, String command = null) {
        new VerifyCheck.Judge('criteria.md', new StageDefinition.Executor(type, model, [:], Sandbox.none(), name,
        command == null ? null : new CommandLine(command)), Severity.DEFAULT)
    }

    private static ConfigError missingModel(String stage) {
        new ConfigError("stages/$stage/stage.yaml", 'executor.model',
                'missing required executor model; the model must be pinned in the manifest for every agent executor type (api, agent-cli)')
    }

    private static ConfigError nonPositiveAttempts(String stage, int limit) {
        new ConfigError("stages/$stage/stage.yaml", 'attempts',
                "non-positive resolved attempt limit $limit; the resolved limit must be at least 1" as String)
    }

    private static ConfigError blankCheckId(String stage, int index) {
        new ConfigError("stages/$stage/stage.yaml", "verify[$index].checkId" as String,
                "missing required external check identifier" as String)
    }

    private static ConfigError badInterval(String stage, int index, Duration interval) {
        new ConfigError("stages/$stage/stage.yaml", "verify[$index].interval" as String,
                "non-positive external poll interval $interval; the interval must be positive" as String)
    }

    private static ConfigError badTimeout(String stage, int index, Duration timeout) {
        new ConfigError("stages/$stage/stage.yaml", "verify[$index].timeout" as String,
                "non-positive external poll timeout $timeout; the timeout must be positive" as String)
    }

    private static ConfigError intervalOverTimeout(String stage, int index, Duration interval, Duration timeout) {
        new ConfigError("stages/$stage/stage.yaml", "verify[$index].interval" as String,
                "external poll interval $interval exceeds timeout $timeout; the interval must not exceed the timeout" as String)
    }

    private static ConfigError missingJudgeModel(String stage, int index) {
        new ConfigError("stages/$stage/stage.yaml", "verify[$index].executor.model" as String,
                'missing required executor model; the model must be pinned in the manifest for every agent executor type (api, agent-cli)')
    }

    private static ConfigError unservedRole(String stage, int index, String reason) {
        new ConfigError("stages/$stage/stage.yaml", "verify[$index].executor.type" as String,
                reason + "; a judge check needs an executor that serves role 'verdict'"
                + " (type agent-cli, or a program whose describe lists 'verdict')")
    }

    // FR11/FR7: a pinned non-blank model and a resolved limit >= 1 are sane
    // for both executor types; limit 1 is the FR7 boundary and is valid. The
    // model is any non-blank string — reality is never checked (NG7)
    // Scenario: pipeline/pipeline-config / Target liveness is not validated
    def "a pinned model with attempt limit #limit produces no errors for #type"() {
        expect: 'validating the stage yields an empty error list'
        StageSanityRule.validate([
            stage('plan', type, model, [:], limit)
        ]) == []

        where:
        type | model | limit
        ExecutorType.API | 'claude-sonnet-4-5' | 1
        ExecutorType.AGENT_CLI | 'no-such-model-anywhere' | 3
    }

    // FR10 of define-executor-contract: a program stage may omit the model; a present one is carried
    //     to the executor as a setting, never judged here
    // Scenario: pipeline/pipeline-config / Program stage may omit the model
    def "a program stage with model '#model' produces no errors"() {
        expect:
        StageSanityRule.validate([
            stage('lint', ExecutorType.PROGRAM, model, [:], 1)
        ]) == []

        where:
        model << ['', '   ', 'acme-large']
    }

    // FR11 delta-spec scenario: model absent (blank, per the mapper contract)
    // or whitespace-only → located error, whatever the executor type
    // Scenario: pipeline/pipeline-config / Missing model is rejected
    def "a blank model (#label) is a located error for #type"() {
        expect: 'exactly one error locating executor.model in the stage manifest'
        StageSanityRule.validate([
            stage('plan', type, model, [:], 3)
        ]) == [missingModel('plan')]

        where:
        label | model | type
        'empty' | '' | ExecutorType.API
        'whitespace-only' | '   ' | ExecutorType.AGENT_CLI
        'tab' | '\t' | ExecutorType.API
    }

    // FR2, UX2 of add-command-executor: a command stage runs its declared command and pins no model
    // Scenario: pipeline/pipeline-config / Well-formed command stage is accepted
    def "a command stage with a command and no model produces no errors"() {
        expect:
        StageSanityRule.validate([
            commandStage('generate', ExecutorType.COMMAND, model, './gradlew generateSources')
        ]) == []

        where: 'the mapper maps an absent model to blank'
        model << ['', '   ']
    }

    // FR2, UX2 of add-command-executor: a model on a command stage would lie about what runs
    // Scenario: pipeline/pipeline-config / Model on a command stage is rejected
    def "a model on a command stage is a located error"() {
        expect:
        StageSanityRule.validate([
            commandStage('generate', ExecutorType.COMMAND, 'claude-sonnet-4-5', './gradlew generateSources')
        ]) == [
            forbiddenCommandModel('generate')
        ]
    }

    // FR2, UX2 of add-command-executor: the command is the command stage's mechanism identity
    // Scenario: pipeline/pipeline-config / Command stage requires its command
    def "a command stage without a command is a located error"() {
        expect:
        StageSanityRule.validate([
            commandStage('generate', ExecutorType.COMMAND, '', null)
        ]) == [missingCommand('generate')]
    }

    // FR2, UX2 of add-command-executor: only a command stage declares a command
    // Scenario: pipeline/pipeline-config / Command field on another executor type is rejected
    def "a command on a #label stage is a located error"() {
        expect:
        StageSanityRule.validate([
            commandStage('plan', type, 'claude-sonnet-4-5', './gradlew check')
        ]) == [
            forbiddenCommand('plan', label)
        ]

        where:
        label | type
        'api' | ExecutorType.API
        'agent-cli' | ExecutorType.AGENT_CLI
        'program' | ExecutorType.PROGRAM
    }

    // FR2, UX2 of add-command-executor: both mechanism faults of one command stage are reported,
    //     model before command
    def "a command stage with a model and no command reports both, model first"() {
        expect:
        StageSanityRule.validate([
            commandStage('generate', ExecutorType.COMMAND, 'claude-sonnet-4-5', null)
        ]) == [
            forbiddenCommandModel('generate'),
            missingCommand('generate')
        ]
    }

    // FR2, UX2 of add-command-executor: an agent stage missing its model and carrying a command
    //     reports both, model first
    def "an agent stage with no model and a command reports both, model first"() {
        expect:
        StageSanityRule.validate([
            commandStage('plan', ExecutorType.API, '', './gradlew check')
        ]) == [
            missingModel('plan'),
            forbiddenCommand('plan', 'api')
        ]
    }

    // FR11 delta-spec AND-clause (Q1/D5a): settings present as a mapping are
    // accepted as an opaque pass-through — no key, value, or range inspection
    // Scenario: pipeline/pipeline-config / Missing model is rejected
    def "arbitrary executor settings are accepted without inspection"() {
        expect: 'weird keys, negative numbers, and nesting produce no errors'
        StageSanityRule.validate([
            stage('plan', ExecutorType.API, 'claude-sonnet-4-5',
            ['': 'blank key', temperature: -99.9d, nested: [flags: [true, false]], budget: -1],
            3)
        ]) == []
    }

    // FR7 delta-spec scenario: a resolved limit below 1 (default or override
    // — resolution happened before this rule) → located error naming the value
    // Scenario: pipeline/pipeline-config / Non-positive attempt limit is rejected
    def "a non-positive resolved attempt limit #limit is a located error"() {
        expect: 'exactly one error locating attempts in the stage manifest'
        StageSanityRule.validate([
            stage('implement', ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:], limit as int)
        ]) == [
            nonPositiveAttempts('implement', limit as int)
        ]

        where:
        limit << [0, -1]
    }

    // FR11 external clause: positive interval, positive timeout, interval <=
    // timeout (equal is valid — the boundary), non-blank checkId → no errors.
    // Builtin and Command checks alongside carry no FR11 rule (no creep)
    // Scenario: pipeline/pipeline-config / External check timing is sane
    def "sane external and non-external checks produce no errors (interval #interval, timeout #timeout)"() {
        expect: 'validating the stage yields an empty error list'
        StageSanityRule.validate([
            stage('review', ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:], 3, [
                VerifyChecks.builtin('files_exist', [paths: ['x']]),
                VerifyChecks.command('./gradlew check'),
                ext('ci/build', interval, timeout),
            ])
        ]) == []

        where:
        interval | timeout
        Duration.ofSeconds(30) | Duration.ofMinutes(10)
        Duration.ofMinutes(10) | Duration.ofMinutes(10)
    }

    // FR11 external clause: a non-positive interval/timeout or interval >
    // timeout, or a blank checkId, is a located error naming the offending
    // check by its verify-list index and field
    // Scenario: pipeline/pipeline-config / External check timing is sane
    def "an unsane external check (#label) is a located error"() {
        expect: 'exactly the expected located error(s) for the external check'
        StageSanityRule.validate([
            stage('review', ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:], 3, [
                ext(checkId, interval, timeout)
            ])
        ]) == expected

        where:
        label | checkId | interval | timeout || expected
        'zero interval' | 'ci/build' | Duration.ZERO | Duration.ofMinutes(1) || [
            badInterval('review', 0, Duration.ZERO)
        ]
        'negative interval' | 'ci/build' | Duration.ofSeconds(-1) | Duration.ofMinutes(1) || [
            badInterval('review', 0, Duration.ofSeconds(-1))
        ]
        'zero timeout' | 'ci/build' | Duration.ofSeconds(30) | Duration.ZERO || [
            badTimeout('review', 0, Duration.ZERO)
        ]
        'negative timeout' | 'ci/build' | Duration.ofSeconds(30) | Duration.ofSeconds(-1) || [
            badTimeout('review', 0, Duration.ofSeconds(-1))
        ]
        'interval over timeout' | 'ci/build' | Duration.ofMinutes(2) | Duration.ofMinutes(1) || [
            intervalOverTimeout('review', 0, Duration.ofMinutes(2), Duration.ofMinutes(1))
        ]
        'blank checkId' | '   ' | Duration.ofSeconds(30) | Duration.ofMinutes(1) || [blankCheckId('review', 0)]
        'empty checkId' | '' | Duration.ofSeconds(30) | Duration.ofMinutes(1) || [blankCheckId('review', 0)]
    }

    // FR11 external clause: field-order determinism within one check — a blank
    // checkId, then interval faults, then timeout faults, in that field order
    // Scenario: pipeline/pipeline-config / External check without an identifier is rejected
    def "multiple faults in one external check are ordered checkId, interval, timeout"() {
        expect: 'all three located errors in field order'
        StageSanityRule.validate([
            stage('review', ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:], 3, [
                ext('', Duration.ZERO, Duration.ofSeconds(-1))
            ])
        ]) == [
            blankCheckId('review', 0),
            badInterval('review', 0, Duration.ZERO),
            badTimeout('review', 0, Duration.ofSeconds(-1)),
        ]
    }

    // FR16 (add-sandbox-core) pin-path clause: normalized relative pin paths —
    // including ones pointing outside `.gnomish/`, their normal use — are
    // accepted; the loader never reads them, only their lexical form matters
    // Scenario: pipeline/pipeline-config / Pin path outside `.gnomish/` is accepted
    def "normalized relative pin paths produce no errors"() {
        expect: 'validating the external check yields an empty error list'
        StageSanityRule.validate([
            stage('review', ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:], 3, [
                extPins('ci/build', [
                    '.github/workflows/ci.yml',
                    'analyzer/config.xml'
                ])
            ])
        ]) == []
    }

    // FR16 (add-sandbox-core): an absent (empty) pin-path list is the valid,
    // vacuous form — the adapter's own contributed paths still apply
    def "no declared pin paths produce no errors"() {
        expect: 'the external check with an empty pin-path list is sane'
        StageSanityRule.validate([
            stage('review', ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:], 3, [
                extPins('ci/build', [])
            ])
        ]) == []
    }

    // FR16 (add-sandbox-core) delta-spec scenario: a pin path that is absolute
    // or contains `.`/`..` segments (or is blank) can never match a repo object
    // and is a located error naming the offending check and path index
    // Scenario: pipeline/pipeline-config / Absolute or root-escaping pin path is rejected
    // Scenario: pipeline/pipeline-config / A pin path with a dot segment is rejected
    def "a non-normalized pin path (#label) is a located error"() {
        expect: 'exactly one located error naming the offending pin path'
        StageSanityRule.validate([
            stage('review', ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:], 3, [
                extPins('ci/build', [path])
            ])
        ]) == [
            badPinPath('review', 0, 0, path)
        ]

        where:
        label | path
        'absolute' | '/etc/passwd'
        'parent traversal' | '../secrets/ci.yml'
        'dot-dot segment' | '.github/../ci.yml'
        'dot segment' | './ci.yml'
        'bare dot' | '.'
        'bare dot-dot' | '..'
        'blank' | '   '
        'empty' | ''
    }

    // FR16 (add-sandbox-core): pin-path errors are located by their index in the
    // pin-path list, in list order, so multiple bad paths each name their slot;
    // a valid path between two bad ones contributes nothing
    def "pin-path errors are located by list index in order"() {
        expect: 'errors name pinPaths[0] then pinPaths[2], skipping the valid pinPaths[1]'
        StageSanityRule.validate([
            stage('review', ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:], 3, [
                extPins('ci/build', [
                    '/abs.yml',
                    'ok/ci.yml',
                    '../up.yml'
                ])
            ])
        ]) == [
            badPinPath('review', 0, 0, '/abs.yml'),
            badPinPath('review', 0, 2, '../up.yml'),
        ]
    }

    // FR16 (add-sandbox-core): within one external check, timing faults come
    // before pin-path faults — the deterministic field order (checkId, interval,
    // timeout, then pin paths)
    def "timing faults are ordered before pin-path faults in one external check"() {
        expect: 'the blank-checkId and interval errors precede the pin-path error'
        StageSanityRule.validate([
            stage('review', ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:], 3, [
                VerifyChecks.external('', 'ci-platform', Duration.ZERO, Duration.ofSeconds(1),
                VerifyCheck.TimeoutClass.QUALITY, ['/abs.yml'])
            ])
        ]) == [
            blankCheckId('review', 0),
            badInterval('review', 0, Duration.ZERO),
            badPinPath('review', 0, 0, '/abs.yml'),
        ]
    }

    // FR13 of extract-agent-round-runner: a judge's agent-cli block with a model, and a program
    //     block (which may omit the model), are sane
    def "a sane judge block (#label) produces no errors"() {
        expect: 'validating the stage yields an empty error list'
        StageSanityRule.validate([
            stage('review', ExecutorType.API, 'claude-sonnet-4-5', [:], 3, [check])
        ]) == []

        where:
        label | check
        'agent-cli with a model' | judge('claude-opus-4-1')
        'program without a model' | judgeBlock(ExecutorType.PROGRAM, '', 'acme')
    }

    // FR13, UX1 of extract-agent-round-runner: the judge block is judged by the stage's own rule,
    //     so a blank model gets the stage's error, located at the block
    def "a blank judge block model (#label) is the stage's located missing-model error"() {
        expect: 'exactly one error locating the judge block model'
        StageSanityRule.validate([
            stage('review', ExecutorType.API, 'claude-sonnet-4-5', [:], 3, [
                judge(model)
            ])
        ]) == [
            missingJudgeModel('review', 0)
        ]

        where:
        label | model
        'empty' | ''
        'whitespace-only' | '   '
    }

    // FR13, UX1 of extract-agent-round-runner: a command or api block resolves to no verdict server
    def "a judge block of type #type resolves to no executor serving verdict, a located error"() {
        expect:
        StageSanityRule.validate([
            stage('review', ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:], 3, [check])
        ]) == [
            unservedRole('review', 0, reason)
        ]

        where:
        type | check || reason
        ExecutorType.COMMAND | judgeBlock(ExecutorType.COMMAND, '', null, 'make check') || "executor type 'command' resolves to the built-in executor 'command', which serves only role 'transform'"
        ExecutorType.API | judgeBlock(ExecutorType.API, 'claude-opus-4-1') || "executor type 'api' resolves to no executor"
    }

    // FR13 of extract-agent-round-runner: the mechanism errors precede the role error of one block
    def "a judge block's mechanism errors come before its role error"() {
        expect:
        StageSanityRule.validate([
            stage('review', ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:], 3, [
                judgeBlock(ExecutorType.COMMAND, 'm', null, null)
            ])
        ]) == [
            new ConfigError('stages/review/stage.yaml', 'verify[0].executor.model',
            'executor model is not allowed on a command stage; a command stage runs its declared command, not a model'),
            new ConfigError('stages/review/stage.yaml', 'verify[0].executor.command',
            'missing required executor command; a command stage must declare the command it runs'),
            unservedRole('review', 0, "executor type 'command' resolves to the built-in executor 'command', which serves only role 'transform'"),
        ]
    }

    // FR11: check errors are located by the check's index in the verify list,
    // so faults in later checks name the right position; sane checks (Command,
    // Builtin, valid External/Judge) contribute nothing
    def "verify-check errors are located by verify-list index"() {
        given: 'a stage whose 2nd and 4th checks are faulty'
        def stages = [
            stage('review', ExecutorType.API, 'claude-sonnet-4-5', [:], 3, [
                VerifyChecks.command('./gradlew check'),
                ext('', Duration.ofSeconds(30), Duration.ofMinutes(1)),
                VerifyChecks.builtin('files_exist', [:]),
                judge(''),
            ])
        ]

        expect: 'errors name index 1 (external) then index 3 (judge)'
        StageSanityRule.validate(stages) == [
            blankCheckId('review', 1),
            missingJudgeModel('review', 3),
        ]
    }

    // NFR-R1 determinism: stages in pipeline order; within a stage the model
    // error, then attempts, then verify checks in list order; a sane stage
    // contributes nothing
    def "errors are ordered by stage, then model, attempts, verify checks"() {
        given: 'a broken first stage, a sane middle stage, a broken last stage'
        def stages = [
            stage('plan', ExecutorType.API, ' ', [:], 0, [
                ext('', Duration.ZERO, Duration.ofSeconds(1))
            ]),
            stage('implement', ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:], 3),
            stage('review', ExecutorType.AGENT_CLI, '', [:], -2, [
                judge('')
            ]),
        ]

        expect: 'model, attempts, then per-check field errors, per broken stage in stage order'
        StageSanityRule.validate(stages) == [
            missingModel('plan'),
            nonPositiveAttempts('plan', 0),
            blankCheckId('plan', 0),
            badInterval('plan', 0, Duration.ZERO),
            missingModel('review'),
            nonPositiveAttempts('review', -2),
            missingJudgeModel('review', 0),
        ]
    }
}
