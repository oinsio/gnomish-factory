package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyingStages
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration

/**
 * VerifyOrchestrator's check rounds (task 4.1 of add-stage-engine; task 4.2f of
 * migrate-verify-to-executor-contract) — every executor check reaches the engine's one port as a
 * check round whose request names exactly that check, answered here by the scripted rounds of its
 * executor's name as the run's registry resolves it (a {@code files-exist} check never reaches the
 * {@code shell} rounds, nor the other way round), each answer deriving to the verdict it scripted
 * (through VerdictDerivation, FR7) and each round receiving the chain's workspace unchanged; per-check
 * durations are measured from the injected clock across each round (FR3). Implements FR3 of
 * add-stage-engine; FR1, FR2 of migrate-verify-to-executor-contract.
 */
class CheckRoundDispatchSpec extends VerifyOrchestratorSpecBase {

    // FR3: a Builtin dispatches to the builtin runner (never the command runner) and its
    //      answer derives to the verdict the CheckResult carries
    def "dispatches a Builtin to the builtin runner and records the verdict its answer derives to"() {
        given: 'a builtin runner returning a specific Fail verdict, and an untouched command runner'
        def verdict = new Verdict.Fail([
            new Finding('boom', null, null)
        ])
        def builtinRunner = new ScriptedCheckRounds([verdict])
        def commandRunner = new ScriptedCheckRounds()
        def check = builtin('files_exist')

        when: 'the single builtin check is verified'
        def result = orchestrator(builtinRunner, commandRunner).verify(VerifyingStages.of([check]), CONTEXT, WORKSPACE, KEY, StartStates.at('build'), null)

        then: 'only the builtin runner was invoked, with that exact check'
        builtinRunner.calls == [check]
        commandRunner.calls.isEmpty()

        and: 'the CheckResult carries the verdict the runner answered'
        result.results[0].verdict() == verdict
    }

    // FR3: a Command dispatches to the command runner (never the builtin runner) and its
    //      answer derives to the verdict the CheckResult carries
    def "dispatches a Command to the command runner and records the verdict its answer derives to"() {
        given: 'a command runner returning a specific CannotVerify, and an untouched builtin runner'
        def verdict = new Verdict.CannotVerify(UntrustedText.subprocess('binary not found'), UntrustedText.subprocess('trace'))
        def builtinRunner = new ScriptedCheckRounds()
        def commandRunner = new ScriptedCheckRounds([verdict])
        def check = command('./gradlew test')

        when: 'the single command check is verified'
        def result = orchestrator(builtinRunner, commandRunner).verify(VerifyingStages.of([check]), CONTEXT, WORKSPACE, KEY, StartStates.at('build'), null)

        then: 'only the command runner was invoked, with that exact check'
        commandRunner.calls == [check]
        builtinRunner.calls.isEmpty()

        and: 'the CheckResult carries the verdict the runner answered'
        result.results[0].verdict() == verdict
    }

    // FR3: each runner receives the workspace the chain was given, threaded through unchanged
    def "passes the workspace through to whichever runner the check dispatches to"() {
        given: 'a passing builtin then a passing command, each recording its workspace'
        def seen = []
        def builtinRunner = new ScriptedCheckRounds([new Verdict.Pass(null, [])])
        builtinRunner.onRun = { check, ws -> seen << ws }
        def commandRunner = new ScriptedCheckRounds([new Verdict.Pass(null, [])])
        commandRunner.onRun = { check, ws -> seen << ws }
        def checks = [
            builtin('files_exist'),
            command('./gradlew test')
        ]

        when: 'the chain is verified'
        orchestrator(builtinRunner, commandRunner).verify(VerifyingStages.of(checks), CONTEXT, WORKSPACE, KEY, StartStates.at('build'), null)

        then: 'both runners received the exact WORKSPACE instance the chain was given'
        seen.size() == 2
        seen.every { it.is(WORKSPACE) }
    }

    // FR3: a builtin check's duration is measured from the injected clock across its runner call
    def "captures a builtin check duration measured across the runner call"() {
        given: 'a builtin runner whose call advances the clock by a known amount'
        def builtinRunner = new ScriptedCheckRounds([new Verdict.Pass(null, [])])
        builtinRunner.onRun = { check, ws ->
            clock.advance(Duration.ofSeconds(5))
        }
        def commandRunner = new ScriptedCheckRounds()

        when: 'the single builtin check is verified'
        def result = orchestrator(builtinRunner, commandRunner).verify(VerifyingStages.of([builtin('files_exist')]), CONTEXT, WORKSPACE, KEY, StartStates.at('build'), null)

        then: 'the recorded duration is the exact clock advance during the call'
        result.results[0].duration() == Duration.ofSeconds(5)
    }

    // FR3: a command check's duration is measured from the injected clock across its runner call
    def "captures a command check duration measured across the runner call"() {
        given: 'a command runner whose call advances the clock by a known amount'
        def builtinRunner = new ScriptedCheckRounds()
        def commandRunner = new ScriptedCheckRounds([new Verdict.Pass(null, [])])
        commandRunner.onRun = { check, ws ->
            clock.advance(Duration.ofMillis(250))
        }

        when: 'the single command check is verified'
        def result = orchestrator(builtinRunner, commandRunner).verify(VerifyingStages.of([command('./gradlew test')]), CONTEXT, WORKSPACE, KEY, StartStates.at('build'), null)

        then: 'the recorded duration is the exact clock advance during the call'
        result.results[0].duration() == Duration.ofMillis(250)
    }

    // FR3: per-check durations are independent — each is measured around only its own runner call
    def "measures each check's duration independently across its own runner call"() {
        given: 'a builtin advancing 2s then a command advancing 3s'
        def builtinRunner = new ScriptedCheckRounds([new Verdict.Pass(null, [])])
        builtinRunner.onRun = { check, ws ->
            clock.advance(Duration.ofSeconds(2))
        }
        def commandRunner = new ScriptedCheckRounds([new Verdict.Pass(null, [])])
        commandRunner.onRun = { check, ws ->
            clock.advance(Duration.ofSeconds(3))
        }
        def checks = [
            builtin('files_exist'),
            command('./gradlew test')
        ]

        when: 'the chain is verified'
        def result = orchestrator(builtinRunner, commandRunner).verify(VerifyingStages.of(checks), CONTEXT, WORKSPACE, KEY, StartStates.at('build'), null)

        then: 'each result carries only its own call duration, not the cumulative time'
        result.results[0].duration() == Duration.ofSeconds(2)
        result.results[1].duration() == Duration.ofSeconds(3)
    }
}
