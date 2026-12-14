#!/bin/sh
# Fake agent binary — stands in for `claude` behind the configurable CLI binary
# path (design D7, D11 of add-agent-executor). It does not parse its own
# invocation: real CLI flags (`-p`, `--output-format stream-json --verbose`,
# `--model`, ...) are accepted positionally on the command line for realism in
# ProcessBuilder logs, but the fake's behaviour is driven by the
# GNOMISH_FAKE_SCENARIO env var (the `--model` value is read only for the
# opt-in judge selection below), which names a scenario directory under
# scenarios/ (sibling to this script) — see README.md in that directory for
# the per-scenario file contract.
#
# Contract (task 2.1, FR15):
#   - prints the scenario's scripted stream-json to stdout, one event per line
#   - copies the scenario's workspace-files/ tree (if any) into the cwd the
#     caller launched us in — the fake's stand-in for "the agent wrote files"
#   - asks for the host named in request-denied (if any) through the round's
#     proxy — the fake's stand-in for a request the egress guard refuses
#   - writes the scenario's decision.json (if any) to $GNOMISH_ANSWER_FILE,
#     when that env var is set — the fake's stand-in for a decision request
#     in the answer file (FR9 of extract-agent-round-runner)
#   - sleeps for the scenario's sleep-seconds (if any) before exiting — the
#     fake's stand-in for a hung CLI, so roundTimeout-kill tests observe a
#     real killed OS process (FR13)
#   - writes the scenario's stderr noise and stderr.txt (if any) to stderr
#   - leaves a background job holding its stdin (if hold-stdin is present)
#   - leaves a file under the task user's home and a detached process (if
#     leave-behind is present)
#   - exits with the scenario's exitcode (default 0)
#
# Optional, backward-compatible extras (task 9.5, opt-in, unset/absent by
# default everywhere else so no existing scenario/spec is affected):
#   - if $GNOMISH_FAKE_CAPTURE_ARGV names a file path, "$@" is appended to it
#     (one invocation per line) before anything else runs — lets a spec
#     inspect what CLI argv a later attempt actually received
#   - if $GNOMISH_FAKE_CAPTURE_STDIN names a file path, this invocation's stdin
#     (the round prompt — prompts travel on stdin since add-sandbox-core, FR24/
#     D18) is appended to it, one block per invocation terminated by a "---"
#     line — lets a spec inspect the prompt a later attempt actually received
#   - if the scenario directory contains next-scenario, this invocation
#     plays the CURRENT scenario only the first time in a given cwd (a
#     marker file, .gnomish-fake-attempt-marker, is dropped in cwd to
#     remember that); every later invocation in the same cwd re-execs as the
#     scenario named in next-scenario instead — the multi-attempt stand-in
#     for "the operator answered, so attempt 2 is a different round" (D1),
#     relying on the workspace persisting across attempts of the same stage
#   - if $GNOMISH_FAKE_JUDGE_SCENARIO and $GNOMISH_FAKE_JUDGE_MODEL are both
#     set, an invocation whose argv carries `--model <judge model>` plays the
#     judge scenario instead of $GNOMISH_FAKE_SCENARIO — one binary standing in
#     for the executor and the judge (D4 of remove-interactive-console)
#
# Not production code: a test double, never PIT-mutated (Java-only gate).
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
SCENARIOS_DIR="$SCRIPT_DIR/scenarios"

if [ -z "${GNOMISH_FAKE_SCENARIO:-}" ]; then
    echo "fake-agent.sh: GNOMISH_FAKE_SCENARIO is not set" >&2
    exit 64
fi

# Optional argv capture, opt-in only — a no-op when unset (every existing
# caller leaves this unset, so behaviour there is unchanged). Args are joined
# with newline, one arg per line: each invocation's block ends with a line
# containing only "---" so a reader can split invocations even though a real
# prompt argument may itself contain embedded newlines.
if [ -n "${GNOMISH_FAKE_CAPTURE_ARGV:-}" ]; then
    printf '%s\n' "$@" >> "$GNOMISH_FAKE_CAPTURE_ARGV"
    printf -- '---\n' >> "$GNOMISH_FAKE_CAPTURE_ARGV"
fi

# Optional stdin capture, opt-in only — a no-op when unset. Since add-sandbox-core the round
# prompt is delivered on stdin, never argv (FR24, D18): this reads that stdin into the named
# file, one block per invocation, each terminated by a line containing only "---" (the same
# convention as the argv capture above) so a reader can split invocations. Only invocations
# whose caller sets this var read stdin; every other scenario leaves stdin untouched.
if [ -n "${GNOMISH_FAKE_CAPTURE_STDIN:-}" ]; then
    cat >> "$GNOMISH_FAKE_CAPTURE_STDIN"
    printf -- '\n---\n' >> "$GNOMISH_FAKE_CAPTURE_STDIN"
fi

# Optional role selection, opt-in only (design D4 of remove-interactive-console): when both
# GNOMISH_FAKE_JUDGE_SCENARIO and GNOMISH_FAKE_JUDGE_MODEL are set and argv carries
# `--model <GNOMISH_FAKE_JUDGE_MODEL>`, this invocation is a judge vote and plays the judge
# scenario; every other invocation plays GNOMISH_FAKE_SCENARIO. The real adapter passes
# `--model` on every executor round and judge vote alike, and a manifest names the two models
# apart, so one binary can stand in for both roles without reading the prompt.
if [ -n "${GNOMISH_FAKE_JUDGE_SCENARIO:-}" ] && [ -n "${GNOMISH_FAKE_JUDGE_MODEL:-}" ]; then
    PREVIOUS_ARG=''
    for ARG in "$@"; do
        if [ "$PREVIOUS_ARG" = '--model' ] && [ "$ARG" = "$GNOMISH_FAKE_JUDGE_MODEL" ]; then
            GNOMISH_FAKE_SCENARIO=$GNOMISH_FAKE_JUDGE_SCENARIO
        fi
        PREVIOUS_ARG=$ARG
    done
fi

SCENARIO_DIR="$SCENARIOS_DIR/$GNOMISH_FAKE_SCENARIO"
if [ ! -d "$SCENARIO_DIR" ]; then
    echo "fake-agent.sh: unknown scenario '$GNOMISH_FAKE_SCENARIO' (no directory at $SCENARIO_DIR)" >&2
    exit 64
fi

# Multi-attempt redirect, opt-in only (scenario must contain next-scenario):
# the first invocation in a given cwd plays this scenario and drops a
# marker; every later invocation in the same cwd re-execs as the scenario
# named in next-scenario instead.
if [ -f "$SCENARIO_DIR/next-scenario" ]; then
    MARKER=".gnomish-fake-attempt-marker"
    if [ -f "$MARKER" ]; then
        GNOMISH_FAKE_SCENARIO=$(cat "$SCENARIO_DIR/next-scenario")
        export GNOMISH_FAKE_SCENARIO
        SCENARIO_DIR="$SCENARIOS_DIR/$GNOMISH_FAKE_SCENARIO"
    else
        touch "$MARKER"
    fi
fi

# 1a. Optional generated noise, emitted BEFORE the scripted stream so the
# scripted result event stays last (fix-round-stdout-drain task 4.1): the
# scenario names one stream-json line in noise-line and a repeat count in
# noise-repeat, and the fake prints that line that many times. A generator
# rather than a checked-in fixture — the point is a stream far larger than the
# ~64 KB OS pipe buffer, and a megabyte of committed JSON is not something a
# repository should carry. Writes are synchronous, so a scenario that exceeds
# the pipe buffer also stands in for a writer that would block on a full pipe.
if [ -f "$SCENARIO_DIR/noise-line" ] && [ -f "$SCENARIO_DIR/noise-repeat" ]; then
    NOISE_LINE=$(cat "$SCENARIO_DIR/noise-line")
    NOISE_REPEAT=$(cat "$SCENARIO_DIR/noise-repeat")
    i=0
    while [ "$i" -lt "$NOISE_REPEAT" ]; do
        printf '%s\n' "$NOISE_LINE"
        i=$((i + 1))
    done
fi

# 1b. Scripted stream-json to stdout, verbatim, one event per line.
if [ -f "$SCENARIO_DIR/stdout.jsonl" ]; then
    cat "$SCENARIO_DIR/stdout.jsonl"
fi

# 1c. Optional stderr (fix-terminal-receipt-convergence, FR20): generated noise — the line in
# stderr-noise-line, stderr-noise-repeat times — then stderr.txt verbatim, so the scripted error is
# the stderr's tail. A stand-in for a chatty CLI whose stderr goes far past an OS pipe buffer; the
# noise is generated, never committed, like the stdout noise above.
if [ -f "$SCENARIO_DIR/stderr-noise-line" ] && [ -f "$SCENARIO_DIR/stderr-noise-repeat" ]; then
    STDERR_LINE=$(cat "$SCENARIO_DIR/stderr-noise-line")
    STDERR_REPEAT=$(cat "$SCENARIO_DIR/stderr-noise-repeat")
    i=0
    while [ "$i" -lt "$STDERR_REPEAT" ]; do
        printf '%s\n' "$STDERR_LINE" >&2
        i=$((i + 1))
    done
fi
if [ -f "$SCENARIO_DIR/stderr.txt" ]; then
    cat "$SCENARIO_DIR/stderr.txt" >&2
fi

# 2. Workspace files the "agent" wrote this round, copied into the cwd the
# caller launched us in (the stage workspace, or a harness temp dir in tests).
if [ -d "$SCENARIO_DIR/workspace-files" ]; then
    cp -R "$SCENARIO_DIR/workspace-files/." .
fi

# 2a. Optional refused request (fix-egress-denial-channel, task 9.1): when the scenario carries
# request-denied, the fake asks for http://<its content>/ through the proxy the round's
# environment names, the way a gnome's tool asks for a destination outside the allowlist. The
# answer is ignored and nothing of it reaches stdout or stderr. Meant for a box only: on a host no
# guard stands between the round and the network.
if [ -f "$SCENARIO_DIR/request-denied" ]; then
    curl -q -s -o /dev/null --max-time 15 "http://$(cat "$SCENARIO_DIR/request-denied")/" >/dev/null 2>&1 || true
fi

# 2b. Optional leftovers (task 11.1 of harden-verification-integrity): when the scenario carries
# leave-behind, its content is written to .cache/gnomish-fake-leftover under the task user's home
# (the sandbox base image leaves the home itself to root and .cache to the user), and a
# process that outlives the CLI is left running, its own command line carrying the word
# gnomish-fake-leftover so a reader can find it under /proc. It holds none of the round's pipes
# (stdin, stdout and stderr go to /dev/null) and leaves the CLI's session when setsid exists, the
# way a daemon an agent starts would. Played inside a box only: on a host it would outlive the spec.
if [ -f "$SCENARIO_DIR/leave-behind" ]; then
    # The passwd entry, not $HOME: a round's environment may point HOME elsewhere.
    TASK_HOME=$(getent passwd "$(id -u)" | cut -d: -f6)
    mkdir -p "$TASK_HOME/.cache"
    cp "$SCENARIO_DIR/leave-behind" "$TASK_HOME/.cache/gnomish-fake-leftover"
    if command -v setsid >/dev/null 2>&1; then
        setsid sh -c 'while :; do sleep 1; done' gnomish-fake-leftover </dev/null >/dev/null 2>&1 &
    else
        sh -c 'while :; do sleep 1; done' gnomish-fake-leftover </dev/null >/dev/null 2>&1 &
    fi
fi

# 3. Answer-file stand-in (FR9, D3 of extract-agent-round-runner): the decision
# request is only written when the caller wired $GNOMISH_ANSWER_FILE, the path
# the factory named for the round. Parent directories are created like the real
# CLI's Write tool would — a branch mode names a path under
# .gnomish-task/decisions/ that need not exist yet in a fresh working copy.
if [ -f "$SCENARIO_DIR/decision.json" ] && [ -n "${GNOMISH_ANSWER_FILE:-}" ]; then
    mkdir -p "$(dirname "$GNOMISH_ANSWER_FILE")"
    cp "$SCENARIO_DIR/decision.json" "$GNOMISH_ANSWER_FILE"
fi

# 4. Optional sleep before exiting — the fake's stand-in for a hung CLI
# process (a scenario that outlives a test's roundTimeout budget).
if [ -f "$SCENARIO_DIR/sleep-seconds" ]; then
    sleep "$(cat "$SCENARIO_DIR/sleep-seconds")"
fi

# 4b. Optional stdin holder (fix-terminal-receipt-convergence, task 8.17): a background job that
# keeps the CLI's stdin open for hold-stdin seconds after the CLI exits. Its stdout and stderr go to
# /dev/null, so only the stdin is held — no pipe of the round stays open through it — and its stdin
# is redirected explicitly, since a shell gives a background job /dev/null otherwise.
if [ -f "$SCENARIO_DIR/hold-stdin" ]; then
    sleep "$(cat "$SCENARIO_DIR/hold-stdin")" <&0 >/dev/null 2>&1 &
fi

# 5. Exit code — default 0 (a clean round) when the scenario has no opinion.
EXIT_CODE=0
if [ -f "$SCENARIO_DIR/exitcode" ]; then
    EXIT_CODE=$(cat "$SCENARIO_DIR/exitcode")
fi
exit "$EXIT_CODE"
