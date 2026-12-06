# sandbox/sandbox-egress

## MODIFIED Requirements

### Requirement: Mandatory fail-closed self-check
Before the first gnome-product process in every materialized sandboxed environment — round, verification and judge boxes alike; the probes themselves run via `exec()` — the factory SHALL verify from inside the box: the in-box process user is non-root, direct egress fails, a non-allowlisted destination is denied, an allowlisted destination succeeds, and the isolation mechanism in effect matches the adapter passport.
**Implements**: FR8 of add-sandbox-core; FR3, NFR-R1, NFR-R2, NFR-O1, NFR-C1, UX3 of polish-sandbox-forensics; FR8 of harden-verification-integrity; FR11, FR12 of add-decision-arbiter
**Notes**: The non-root user is the channel-write and commit identity design D16 depends on; a rejected box is kept so the operator can inspect why the self-check failed, and the keep-stop is best-effort forensics.
**Notes**: Retention semantics of execution media other than the container adapter are owned by their own changes.
**Notes**: A salvage helper and a probe are not materialized environments: they run with no network and no gnome-product process, so no self-check precedes them.

#### Scenario: Silent protection degradation is caught
- **WHEN** the internal network was created without the internal flag and direct egress unexpectedly succeeds
- **THEN** the self-check fails, the environment is rejected, and the task reports an infrastructure failure — no round executes

#### Scenario: A root-running image is refused
- **WHEN** the sandbox image's default user is root (`id -u` is `0`), so channel writes and the in-box snapshot commit would run as root against root-owned cage surfaces (D16)
- **THEN** the self-check's non-root probe fails naming the probe, the environment is rejected, and no gnome-product process executes in it

#### Scenario: Fresh judge environment is self-checked too
- **WHEN** a fresh environment is materialized from the attempt commit for judge votes or for the attempt's command checks and a self-check probe fails
- **THEN** no vote or check process executes in it, and the check is an infrastructure failure with the reason `refused` — not issued again, no stage attempt burned

#### Scenario: The failed box is kept for inspection
- **WHEN** a self-check probe fails in a materialized box
- **THEN** the box's container is stopped, its container, volume, and network remain, the keep notice in the factory log names the kept container, and the environment is still rejected as an infrastructure failure

#### Scenario: A failed keep-stop does not mask the self-check failure
- **WHEN** the stop of a rejected box itself fails (runtime outage mid-rejection)
- **THEN** the reported failure is still the self-check failure, naming the failed probe

#### Scenario: Kept self-check box is governed by the existing sweep
- **WHEN** a box kept after a failed self-check is later evaluated by the `sandbox-lifecycle` sweep
- **THEN** it is enumerated and classified exactly like any other kept environment of its role — labels stamped at creation place it in the sweep universe — and no self-check-specific sweep logic exists

### Requirement: Guard outage is an infrastructure failure
When the guard is unreachable or down, an in-flight request SHALL classify as an infrastructure failure and burn no stage attempt. A check's request SHALL be issued again only as the `executor/infrastructure-retry` capability states; a stage round SHALL escalate at once. The factory SHALL restart a stopped guard when its box is next used.
**Implements**: NFR-R1 of add-sandbox-core; FR15 of extract-agent-round-runner; FR11, FR12 of add-decision-arbiter

#### Scenario: Guard crash burns no attempt
- **WHEN** the guard dies while a stage round is in progress
- **THEN** the round fails as an infrastructure failure, the attempt counter is unchanged, the task escalates cannot-execute with the round not issued again, and the stopped guard is restarted when its box is next used

#### Scenario: A dead guard around a check in a box is cannot-verify
- **WHEN** the guard of the box a `program` or `judge` check runs in is not running before the check's request or after it
- **THEN** the check's request is an infrastructure failure naming the guard, whatever the executor answered — reason `environment`, or `no-result` when the discarded answer was `pending` — the check is cannot-verify once no retry remains, and the attempt counter is unchanged

#### Scenario: A stage round and a check round are probed by one owner
- **WHEN** a stage round and a check round each run in a box with a guard
- **THEN** each is probed before and after its request by the same component, and no executor or round class probes for itself
