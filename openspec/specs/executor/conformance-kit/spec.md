# conformance-kit Specification

## Purpose

The executable definition of "speaks the executor contract": a command any executor author can
run against a candidate program, plus the reference executor and the misbehaving fake the
factory's own specs use.

## Requirements

### Requirement: Conformance command drives a candidate program
`gnomish executor verify <program>` SHALL run the candidate through every conformance case and
print one line per case with pass or fail and the first offending detail, exiting non-zero on
any failure. Cases SHALL cover: describe validity, settings-schema rejection, each declared
role, an undeclared role, oversized output, stderr noise, non-JSON stdout, pending then poll,
unknown request fields, malformed answer handling. The kit's core SHALL drive the Java mirror
interface.
**Implements**: FR8, FR12, UX2 of define-executor-contract

#### Scenario: Reference executor passes every case
- **WHEN** the kit runs against the reference executor
- **THEN** every case passes and the exit code is zero

#### Scenario: Misbehaving fake fails each case it is told to break
- **WHEN** the kit runs against the fake configured to break one named case
- **THEN** exactly that case fails with a detail naming the violation

#### Scenario: Role not declared is not exercised
- **WHEN** the candidate's describe lists `verdict` only
- **THEN** the kit runs the `verdict` case and reports the other roles as not applicable

#### Scenario: Undeclared role is refused by the candidate
- **WHEN** the kit requests a role the candidate's describe does not list
- **THEN** the case passes when the candidate writes no `completed` result for it, and fails naming the role when it does

#### Scenario: A built-in executor is driven through the same cases in process
- **WHEN** the kit's core runs against an in-process implementation of the mirror interface
- **THEN** every case that does not need a process or a document on the wire runs against it with the same verdict per case, the four wire-only cases (unknown request fields, oversized output, stderr noise, non-JSON stdout) are reported as not applicable, and no process is spawned

### Requirement: Pending case is gated by the poll capability
The pending-then-poll case SHALL run only against a candidate whose describe declares `poll`,
driven by the settings the command's `--pending-settings` option carries; for a candidate
without `poll` it SHALL be reported as not applicable.
**Implements**: FR12, FR23 of define-executor-contract

#### Scenario: Pending case needs the poll capability
- **WHEN** the candidate's describe declares no `poll` capability
- **THEN** the kit reports the pending-then-poll case as not applicable and sends no poll

### Requirement: Reference executor and misbehaving fake ship with the factory
A reference executor (a committed stand-in preset with no factory dependency) SHALL pass the kit
and SHALL be the executor the factory's own end-to-end specs run; a fake whose presets each break
one named case SHALL exist for negative specs. Both SHALL live outside production modules, in the
stand-in library, and no spec SHALL generate an executor program of its own.
**Implements**: FR12, M1 of define-executor-contract

#### Scenario: Factory end-to-end uses the reference executor
- **WHEN** the packaged-jar end-to-end suite runs a `program` stage
- **THEN** the stage's executor is the reference executor and the round completes

#### Scenario: Fake exercises the limit class
- **WHEN** the fake is told to return `failed/limit`
- **THEN** the engine spec observes a budget-exhausted escalation with no attempt burned

### Requirement: Schema files are the single source of truth
The request, result, answer and describe schemas SHALL live as files in the repository; Java
wire types SHALL round-trip against them in a spec, and the kit SHALL validate candidate output
against the same files, on the raw bytes the factory read, at the execution-environment port.
**Implements**: FR1, FR24, NFR-R3 of define-executor-contract

#### Scenario: Drift between DTO and schema is red
- **WHEN** a wire type gains a field the schema file does not declare
- **THEN** the round-trip spec fails naming the field

#### Scenario: Describe outside the schema fails the describe case
- **WHEN** the candidate's describe carries an enforcement level the schema's enum does not list
- **THEN** the describe case fails with the validator's message, although the factory's own reader would have read the level as `PROMPT_ONLY`

#### Scenario: Unknown request field reaches the candidate
- **WHEN** the kit runs the unknown-request-fields case
- **THEN** the request the candidate receives on standard input carries one field the request schema does not define, and the case passes only if the candidate answers as it does without it

#### Scenario: Observation leaves the factory's reads unchanged
- **WHEN** a case runs against a candidate whose documents all validate
- **THEN** the adapter reads the same result it reads without the kit's observation, and no production reader is configured differently for the kit

### Requirement: Re-poll case pins the idempotent poll
The conformance kit SHALL run a re-poll case against a candidate whose describe declares `poll`,
driven by the `--pending-settings` option: `start` returns `pending`, the key is polled until a
terminal status, and the same key is polled once more. The case SHALL pass only when that poll
returns the same terminal status and answer; for a candidate without `poll` it SHALL be reported
as not applicable.
**Implements**: FR12, FR11 of migrate-verify-to-executor-contract
**Notes**: Layered after `define-executor-contract`, which adds this capability and its twelve cases.

#### Scenario: Reference executor passes the re-poll case
- **WHEN** the kit runs the re-poll case against the reference executor
- **THEN** the second poll of the ended run's key returns the terminal result of the first, and the case passes

#### Scenario: Fake that forgets an ended run fails the re-poll case
- **WHEN** the kit runs against the fake configured to break the re-poll case
- **THEN** exactly that case fails with a detail naming the key and the differing or refused second poll

#### Scenario: Re-poll case needs the poll capability
- **WHEN** the candidate's describe declares no `poll` capability
- **THEN** the kit reports the re-poll case as not applicable and sends no poll

### Requirement: Pending cases poll from a new working copy
The conformance kit's pending-then-poll and re-poll cases SHALL send every `poll` with a request
naming a working copy other than the one `start` ran in, whose content follows the case's role:
for `verdict` or `decision` the content before `start`, for `transform` the files of `start`'s
working copy at the poll without its `.git`. A candidate passes them only when what a poll of its
key needs lives outside its working copy.
**Implements**: FR12, FR11 of migrate-verify-to-executor-contract
**Notes**: Design D11 as amended 2026-11-14; the rule Concourse states for its reused `check` containers — correctness holds from a cold container — made a case of the kit, so reusing a box later (proposal NG16) is only a cache. The role split mirrors the engine: a fresh-box verdict poll runs in a clean box at the attempt commit, a transform poll over the pending round commit, which carries `start`'s writes (FR10 of `extract-agent-round-runner`).
**Notes**: One poll copy per case serves all of its polls, and the poll is answered from the same pending table `start` filled, as one run of the engine holds one; the case's verdict joins what both copies observed. Known limits: a re-poll is not sent from a second new copy, and a candidate declaring several live roles is run in the first, as every pending case is.

#### Scenario: Reference executor passes the pending cases from a new working copy
- **WHEN** the kit runs the pending-then-poll and re-poll cases against the reference executor
- **THEN** each poll names a working copy other than `start`'s, holding the content its role prescribes, and both cases pass

#### Scenario: A verdict candidate polls from the content before start
- **WHEN** the kit runs the pending-then-poll case against a candidate whose first live role is `verdict`
- **THEN** the poll's working copy holds the content before `start`, none of the files `start` wrote

#### Scenario: A candidate that keeps its run in its working copy fails
- **WHEN** the kit runs against the fake preset that records its pending run in its working copy's `.git` at `start` and reads it back at `poll`
- **THEN** the pending-then-poll case fails with a detail naming the key and the refused poll

### Requirement: An in-process candidate carries the settings of its ordinary cases
An in-process candidate SHALL carry the settings the kit sends in its ordinary cases, and the
settings-schema case SHALL judge those same settings, so a built-in whose settings schema
requires a key is run, not reported not applicable. The kit SHALL drive such a candidate bound
to each case's own working copy. A program candidate SHALL keep empty ordinary settings, and the
command's options SHALL be unchanged.
**Implements**: FR1, FR13 of migrate-verify-to-executor-contract
**Notes**: `files-exist` requires `files` and `http` requires `url`; empty settings would fail their schemas (design D18).

#### Scenario: files-exist with its declared files passes the verdict case
- **WHEN** the kit runs the `files-exist` built-in in process with ordinary settings declaring `files` and a case working copy that holds every listed path
- **THEN** the settings-schema case passes, the verdict case runs against that case's working copy and passes, and no case is reported not applicable for its settings

### Requirement: Quota-hold case is driven by the operator's hold settings
The conformance kit SHALL run a quota-hold case under the settings the command's
`--hold-settings` option carries: one `start`, which SHALL pass only when its result is
`failed/infrastructure` with the reason `quota`, a `resumeAt` and a non-empty `modelScope`, in a
document the result schema accepts. Without the option the case SHALL be reported as not
applicable, and no request SHALL be sent for it.
**Implements**: FR3 of add-subscription-limit-gate
**Notes**: No request reveals which case it serves, so the operator names the settings under which the candidate reports a hold, as with `--pending-settings`.

#### Scenario: Reference executor passes the quota-hold case
- **WHEN** the kit runs against the reference executor with hold settings
- **THEN** the quota-hold case passes

#### Scenario: Fake that reports an unreadable hold fails the quota-hold case
- **WHEN** the kit runs with hold settings against the fake configured to break the quota-hold case
- **THEN** exactly that case fails with a detail naming the breach of the result schema

#### Scenario: Quota-hold case needs the hold settings
- **WHEN** the kit runs with no hold settings
- **THEN** it reports the quota-hold case as not applicable and sends no request for it

### Requirement: The kit exercises the signal answer
The conformance kit SHALL include a case in which a `transform` executor answers `completed` with
a `signal` answer that names the signal the request offered. The kit SHALL report the case as not
applicable for an executor whose describe lists no `transform` role or no `signals` capability.
**Implements**: FR17 of add-signal-transitions

#### Scenario: A transform executor passes the signal case
- **WHEN** `gnomish executor verify` runs the signal case, whose request names one signal in `roleInputs.signals`, against an executor that writes a `signal` answer with that name
- **THEN** the case is reported passed

#### Scenario: A signal answer with a blank name fails the case
- **WHEN** the executor writes a `signal` answer whose `name` holds only a space
- **THEN** the case is reported failed naming the field `name`

#### Scenario: An executor that declares signals and gives none fails the case
- **WHEN** the executor's describe lists `signals` and it answers the signal case `completed` with no answer
- **THEN** the case is reported failed naming the missing `signal` answer

#### Scenario: An executor that declares no signals skips the signal case
- **WHEN** the describe of a `transform` executor lists no `signals` capability, as the `command` built-in's does
- **THEN** the case is reported not applicable, naming the undeclared capability

#### Scenario: A verdict-only executor skips the signal case
- **WHEN** the executor's describe lists no `transform` role
- **THEN** the case is reported not applicable
