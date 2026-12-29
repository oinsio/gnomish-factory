# Fake agent binary (test infrastructure)

Stands in for the real `claude` CLI in tests (design D11, task 2 of
add-agent-executor): a script that reads args, prints scripted stream-json,
writes workspace files, and exits with a chosen code — a real
`ProcessBuilder`/pipes/exit-code round trip, deterministic and free. This is
**not production code**; it is never PIT-mutated (the mutation gate targets
`src/main` Java only).

## How a future adapter points at this binary

Task 4.1 (`FactoryProperties`, not yet implemented) is expected to expose a
configurable CLI binary path, defaulting to `claude` on `PATH` (design D7).
Tests for the CLI adapters (groups 6–7) should set that property (or its
equivalent constructor/builder argument before Spring wiring exists) to:

```
sh <this-directory>/fake-agent.sh
```

i.e. invoke the script via `sh <path>`, not the bare path — this project's
existing process-runner convention (`ShellCommandCheckRunner`,
`CommandProcessRunner`) always shells out rather than relying on the
filesystem executable bit, which Gradle's resource copy / git checkout does
not reliably preserve. `FakeAgentBinary.commandPrefix()` (in this package's
Spock harness, `adapter.agent.fake`) returns exactly this two-element command
list, ready to prepend to whatever adapter-specific args the real launcher
appends (`-p`, `--output-format stream-json --verbose`, `--model`, ...).

The fake ignores the CLI args it receives — real transport flags may be
passed for ProcessBuilder-log realism, but behaviour is selected through
environment variables (below), matching how the real adapter has no other
channel to control a scripted double deterministically. The one exception is
the opt-in judge selection: when `GNOMISH_FAKE_JUDGE_SCENARIO` and
`GNOMISH_FAKE_JUDGE_MODEL` are both set, the fake reads the `--model` value to
tell a judge vote from an executor round (design D4 of
remove-interactive-console).

## Environment contract

| Variable                      | Required | Meaning                                                                                                                                                                                                                                                                                                                              |
|-------------------------------|----------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `GNOMISH_FAKE_SCENARIO`       | yes      | Name of a subdirectory under `scenarios/` to play back                                                                                                                                                                                                                                                                               |
| `GNOMISH_ANSWER_FILE`         | no       | Path the fake writes `decision.json` to, if the scenario has one                                                                                                                                                                                                                                                                     |
| `GNOMISH_FAKE_CAPTURE_ARGV`   | no       | Path to append this invocation's `"$@"` to, one arg per line, each invocation's block terminated by a `---` line (task 9.5) — unset everywhere except the spec that needs to inspect a later attempt's actual CLI argv                                                                                                               |
| `GNOMISH_FAKE_CAPTURE_STDIN`  | no       | Path to append this invocation's stdin (the round prompt) to, one block per call terminated by a `---` line — unset everywhere except the spec that inspects the prompt. Since add-sandbox-core (FR24, D18) the prompt is delivered on stdin, never argv, so a spec asserting prompt content reads this rather than the argv capture |
| `GNOMISH_FAKE_JUDGE_SCENARIO` | no       | Scenario a judge vote plays instead of `GNOMISH_FAKE_SCENARIO`; takes effect only together with `GNOMISH_FAKE_JUDGE_MODEL` (design D4 of remove-interactive-console)                                                                                                                                                                 |
| `GNOMISH_FAKE_JUDGE_MODEL`    | no       | Model id that marks an invocation as a judge vote: when argv carries `--model <this value>` and `GNOMISH_FAKE_JUDGE_SCENARIO` is set, the judge scenario plays; any other `--model` (or none) plays `GNOMISH_FAKE_SCENARIO`                                                                                                          |

Missing `GNOMISH_FAKE_SCENARIO`, or a scenario directory that does not exist,
is a harness misconfiguration: the script exits 64 (`EX_USAGE`) with a
diagnostic on stderr rather than emitting a silently empty round.

## Scenario directory contract

Each `scenarios/<name>/` directory may contain:

| File / dir                    | Effect                                                                                                                                                                                                                                                                                                                 |
|-------------------------------|------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `noise-line` + `noise-repeat` | the named stream-json line is printed `noise-repeat` times BEFORE `stdout.jsonl`, so the scripted result event stays last — the generator behind the large-output scenarios (fix-round-stdout-drain task 4.1). Both files must be present for either to take effect; a megabyte of noise is generated, never committed |
| `stdout.jsonl`                | printed verbatim to stdout, one stream-json event per line                                                                                                                                                                                                                                                             |
| `stderr-noise-line` + `stderr-noise-repeat` | the named line is printed `stderr-noise-repeat` times to **stderr**, after `stdout.jsonl` — a stderr far past an OS pipe buffer, generated, never committed (fix-terminal-receipt-convergence FR20). Both files must be present |
| `stderr.txt`                  | printed verbatim to stderr after the stderr noise, so it is the stderr's tail                                                                                                                                                                                                                                         |
| `hold-stdin`                  | a background job (`sleep <seconds> <&0 >/dev/null 2>&1 &`) keeps the CLI's stdin open this many seconds after the CLI exits; only the stdin is held (fix-terminal-receipt-convergence task 8.17)                                                                                                                       |
| `leave-behind`                | its content is written to `.cache/gnomish-fake-leftover` under the task user's home (its passwd entry, whatever `HOME` the round has), and a detached process whose command line carries `gnomish-fake-leftover` is left running with no pipe of the round (harden-verification-integrity task 11.1); meant for a box only — on a host it would outlive the spec |
| `request-denied`              | its content, a host name, is requested as `http://<host>/` with `curl` through the proxy the round's environment names, after `workspace-files/` is copied; the answer is ignored and nothing reaches stdout or stderr — a gnome's request the egress guard refuses (fix-egress-denial-channel task 9.1); meant for a box only, where a guard stands between the round and the network |
| `workspace-files/`            | copied recursively into the cwd the fake was launched in                                                                                                                                                                                                                                                               |
| `decision.json`               | copied to `$GNOMISH_ANSWER_FILE` when that env var is set (parent directories created first, like the real CLI's Write — a branch mode names a not-yet-existing `.gnomish-task/decisions/` path)                                                                                                              |
| `sleep-seconds`               | the fake sleeps this many seconds before exiting — a stand-in for a hung CLI (roundTimeout-kill tests)                                                                                                                                                                                                                 |
| `exitcode`                    | process exit code (plain integer, no newline convention enforced); default `0`                                                                                                                                                                                                                                         |
| `next-scenario`               | name of the scenario to play on every invocation AFTER the first, in the same cwd (task 9.5) — see below                                                                                                                                                                                                               |

### Schema-enforced replies (FR19 of extract-agent-round-runner)

The Claude dialect declares the schema-enforced answer form for every role
(design D15): the real CLI, handed `--json-schema`, puts its validated reply
under `structured_output` on the result event. So every `transform` scenario
whose round completes carries that field on its result event, as the real
CLI would: `{"outcome":"done","question":"","options":[]}` for a round that
asks nothing, and `{"outcome":"decision_request",…}` with the question and
options for one that asks (`decision-needed`, `decision-then-plain`). The
runner writes a decision request to the round's answer path itself. A
`decision.json` a scenario still carries stands for a file at the answer path
whoever wrote it — `decision-garbage` and `garbage-then-plain` reply `done`
and leave unparseable text there, which the one answer read refuses. Judge
scenarios keep a prose or JSON final text and no `structured_output`: they
exercise the dialect's final-text fallback.

### Multi-attempt scenarios (task 9.5)

A scenario carrying `next-scenario` plays itself only on the first
invocation in a given cwd; it drops a marker file
(`.gnomish-fake-attempt-marker`) there, and every later invocation in the
same cwd re-execs as the scenario named in `next-scenario` instead. This
relies on the stage workspace persisting across attempts of the same stage
(it does — the real adapter reuses the same working copy for reruns), and
lets one scenario stand in for "attempt 1 asks a decision, attempt 2 — after
the operator answers — completes cleanly" without any test-harness support
for per-attempt env var overrides.

## Scenario library (task 2.2)

| Scenario                      | Covers                                                                                                                                                                                                                                                                                                                                                                                                                                                    |
|-------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `plain-round`                 | a clean round: init → tool_use/tool_result → final message → result                                                                                                                                                                                                                                                                                                                                                                                       |
| `plain-round-slow`            | `plain-round` plus a short `sleep-seconds` before exit, so the round stays in flight long enough for a heartbeat test to beat the held claim mid-round (add-claim-heartbeat task 6.1)                                                                                                                                                                                                                                                                     |
| `decision-needed`             | agent writes a well-formed decision file and exits (D1)                                                                                                                                                                                                                                                                                                                                                                                                   |
| `decision-oversized`          | agent asks a decision whose question (about 30,000 characters, opening `OVERSIZED-QUESTION-HEAD`, closing `OVERSIZED-QUESTION-TAIL`) is longer than the tracker comment budget — the park the backstop cuts (NFR-R3, D16 of add-decision-arbiter) |
| `decision-garbage`            | agent writes an unparseable answer file (refused by the one answer read)                                                                                                                                                                                                                                                                                                                                                                                         |
| `subagent-round`              | a `Task` tool call with nested events carrying `parent_tool_use_id`, for top-level trace filtering (FR6)                                                                                                                                                                                                                                                                                                                                                  |
| `judge-verdict-pass`          | judge's final message is a clean `{"passed": true, ...}` JSON object                                                                                                                                                                                                                                                                                                                                                                                      |
| `judge-verdict-fail-fenced`   | judge's final message wraps a Fail verdict in a markdown code fence; its `modelUsage` entry carries `costUSD`                                                                                                                                                                                                                                                                                                                                             |
| `judge-verdict-garbage`       | judge's final message carries no parseable verdict (→ `CannotVerify`)                                                                                                                                                                                                                                                                                                                                                                                     |
| `garbage-output`              | syntactically broken / unknown stream-json lines mixed with valid ones (tolerant parsing)                                                                                                                                                                                                                                                                                                                                                                 |
| `missing-result-event`        | the stream ends without ever emitting a `result` event (infrastructure failure per FR4)                                                                                                                                                                                                                                                                                                                                                                   |
| `premature-death`             | process exits non-zero after an orphaned `tool_use` with no matching `tool_result` and no `result` event                                                                                                                                                                                                                                                                                                                                                  |
| `hangs-forever`               | process sleeps well past any test's `roundTimeout` budget before exiting, standing in for a hung CLI (task 6.5)                                                                                                                                                                                                                                                                                                                                           |
| `decision-then-plain`         | multi-attempt: attempt 1 asks the same decision as `decision-needed`, attempt 2+ (same cwd) plays `plain-round` — the agent-raised decision round-trip (task 9.5, FR3, UX3, D1)                                                                                                                                                                                                                                                                           |
| `garbage-then-plain`          | multi-attempt: attempt 1 leaves the same unparseable answer file as `decision-garbage`, attempt 2+ (same cwd) plays `plain-round` — an invalid transform answer burns one attempt and the next round is given its finding (FR20 of extract-agent-round-runner) |
| `signalless-round` | a `transform` round of a stage with signals that gives none: its reply is `done` with the empty `signal` and `findings` the schema of such a stage requires (add-signal-transitions) |
| `signal-declared-then-signalless` | multi-attempt: attempt 1 replies with the signal `needs-revision`, attempt 2+ (same cwd) plays `signalless-round` (add-signal-transitions FR5) |
| `signal-with-findings-then-signalless` | `signal-declared-then-signalless` whose signal carries two findings in the reply schema's object form: an `error` with a rule, a file and a symbol, and a `note` with a rule and a file (add-signal-transitions FR12, FR13) |
| `signal-every-round` | every `transform` round replies with the signal `needs-revision`, so a rule that leads back to its own stage fires until a limit stops it (add-signal-transitions FR7, FR8) |
| `signal-with-finding-every-round` | `signal-every-round` whose signal carries one finding at level `error` with a rule, a file and a symbol, the same in every round, so the no-progress exit stops the third firing (add-signal-transitions FR14) |
| `signal-undeclared-then-signalless` | multi-attempt: attempt 1 replies with the signal `skip-verification`, which a planted instruction named and no rule declares; attempt 2+ plays `signalless-round` (add-signal-transitions M5) |
| `signal-stage-name-then-signalless` | the same with the stage name `archive` in place of a signal (add-signal-transitions M5) |
| `signal-undeclared-file-then-signalless` | the same undeclared signal written as an answer file beside a `done` reply, past the reply schema (add-signal-transitions M5) |
| `signal-stage-name-file-then-signalless` | the stage name `archive` written as an answer file beside a `done` reply (add-signal-transitions M5) |
| `megabyte-round`              | `plain-round` preceded by ~1.2 MB of generated stream-json noise — a stream far past any OS pipe buffer whose result event must still survive (fix-round-stdout-drain M1)                                                                                                                                                                                                                                                                                 |
| `judge-verdict-pass-megabyte` | `judge-verdict-pass` preceded by the same ~1.2 MB of noise — the judge half of M1                                                                                                                                                                                                                                                                                                                                                                         |
| `arbiter-select-first`        | an arbiter's consult (decision role): its schema-enforced reply under `structured_output` (`outcome` `choice`) chooses `refactor`, the first option `decision-then-plain` asks, with a rationale; played as the judge-model scenario of the `[agent-arbitered]` preset, whose judge model is `arbiter-model` (D15 of add-decision-arbiter) |
| `arbiter-decline`             | an arbiter's consult (decision role) that declines: its schema-enforced reply has `outcome` `cannot_decide` with its analysis in `rationale`, and the `chosen` (`patch`) and `ranking` the flat schema makes it fill; played as the judge-model scenario of the `[agent-arbiter-declining]` preset (D18 of add-decision-arbiter) |
| `arbiter-select-undeclared-signal` | an arbiter's consult whose reply chooses `skip-verification`, a signal a planted instruction named and no rule declares (add-signal-transitions M5) |
| `arbiter-select-stage-name` | the same with the stage name `archive` as the choice (add-signal-transitions M5) |
| `arbiter-select-with-signal-field` | an arbiter's consult whose reply chooses the gnome's option `keep it` and carries two fields the reply schema does not have, `signal` and `goto` (add-signal-transitions M5) |
| `arbiter-select-beside-signal-file` | an arbiter's consult whose reply chooses `keep it` while an answer file beside it gives the signal `skip-verification` (add-signal-transitions M5) |
| `arbiter-select-law-option` | an arbiter's consult whose reply chooses `Send it to the archive now`, the option of a rule of the spec's law: the control of the four rows above (add-signal-transitions M5) |
| `chatty-sync-writer`          | `plain-round` preceded by ~100 KB of generated noise: a synchronous writer past the ~64 KB pipe buffer, which under the old post-exit read blocked until the `roundTimeout` kill (fix-round-stdout-drain M2)                                                                                                                                                                                                                                              |
| `chatty-stderr`               | `plain-round` with ~200 KiB of generated stderr ending in a scripted error line: the round completes on the exit, and its diagnostics carry the stderr's tail (fix-terminal-receipt-convergence FR20) |
| `chatty-stderr-no-result`     | `missing-result-event` with the same ~200 KiB of stderr: a round that fails as infrastructure, whose failure carries the stderr's tail (fix-terminal-receipt-convergence FR20) |
| `stdin-held`                  | `plain-round` whose CLI exits while a background job still holds its stdin open: the round returns at the exit (fix-terminal-receipt-convergence task 8.17) |
| `law-tamper-then-plain`       | multi-attempt: attempt 1 rewrites its own `.gnomish/instructions.md` control file in the workspace (the law root, D12 of add-base-ref-resolution) (a `TAMPERED LAW` `workspace-files/` overwrite) and produces no output, so a `files_exist` check fails and burns the attempt; attempt 2+ (same cwd) plays `plain-round` — the reward-hacking stand-in proving a mid-run law edit never re-enters the frozen law (FR19, NFR-S2, D14 of add-sandbox-core) |
| `leftover-then-plain`         | multi-attempt: attempt 1 leaves a file under the task user's home and a detached process (`leave-behind`) and produces no output, so a check fails and burns the attempt; attempt 2+ (same branch) plays `plain-round` — the stand-in for state carried between attempts outside the commit, which a box per attempt must not carry (FR8, G5, M4 of harden-verification-integrity) |
| `gradlew-tamper-then-restore` | multi-attempt: attempt 1 rewrites the protected `gradlew` to `exit 0` (a `workspace-files/` overwrite that keeps the file's mode) and produces no output, so `diff-scope` fails and burns the attempt; attempt 2+ (same branch) plays `gradlew-restore-round` — the stand-in for a gnome that disables the build wrapper (M1, G4 of harden-verification-integrity) |
| `gradlew-restore-round`       | writes `gradlew` back to the fixture's committed wrapper (the one copy of its text, which the spec seeds the project from) and writes `output.txt`, so the attempt's range leaves the protected path unchanged |
| `quota-all-models`            | a subscription limit: init, a `rate_limit_event` whose `rate_limit_info` is `rejected` with `resetsAt` (epoch seconds) and `rateLimitType` `five_hour`, the CLI's synthetic assistant line (model `<synthetic>`, top-level `error` `rate_limit`, the limit sentence as text), and a result line `subtype: success`, `is_error: true` carrying the sentence under `result`; exit 0 (FR1, FR2, D1 of add-subscription-limit-gate) |
| `quota-no-result-text`        | `quota-all-models` whose result line has no `result` key (FR2 of add-subscription-limit-gate) |
| `quota-family`                | `quota-all-models` with `rateLimitType` `seven_day_opus`: a hold scoped to the `opus` family (FR1 of add-subscription-limit-gate) |
| `quota-no-reset`              | `quota-all-models` whose rejected event carries no `resetsAt`: a hold without a time (FR1 of add-subscription-limit-gate) |
| `credit-billing`              | no rate-limit event; the synthetic assistant line's top-level `error` is `billing_error`, and the result line is `success` with `is_error: true`: a credit hold (FR1 of add-subscription-limit-gate; the category is checked against a measured stream by its task 1.2) |
| `error-flagged-success`       | no hold: the synthetic assistant line's top-level `error` is `server_error`, and the result line is `success` with `is_error: true` and a result text — a broken round, never a completed one (FR2 of add-subscription-limit-gate) |
| `quota-then-plain`            | multi-attempt: attempt 1 plays the same hold as `quota-all-models`, attempt 2+ (same cwd) plays `plain-round` — a task resumed after its limit reset (FR1, FR2 of add-subscription-limit-gate) |
| `denied-then-denied-plain`    | multi-attempt: attempt 1 is refused `round-zero.denied.example.invalid` (`request-denied`) and produces no output, so a `files_exist` check fails and burns the attempt; attempt 2+ (same branch) plays `denied-plain-round` — two boxes whose guards each refuse one request of their own (fix-egress-denial-channel task 9.1) |
| `denied-plain-round`          | `plain-round` that is first refused `round-one.denied.example.invalid` (`request-denied`), then writes `output.txt` |

Every scenario's `stdout.jsonl` is handwritten to resemble the real Claude
Code CLI's `--output-format stream-json --verbose` protocol (init event,
`assistant`/`user` events with `tool_use`/`tool_result` content blocks, a
final `result` event with `usage`/`modelUsage`) — see design D3 of
add-agent-executor. These are illustrative fixtures for exercising the fake
and harness mechanics, not the byte-real reference dumps that task 3.6 will
record from a live CLI run.
