# ADR 0025: Below 1.0.0 a format may break, and the release notes say how to move

Status: accepted (2026-12-18). Introduced by `model-task-run-aggregate` (design D15). It is
recorded here because a change's `design.md` archives with the change and governs nothing
afterwards.

## Context

Release 0.1.0 is public. The factory writes formats that a later build of the factory reads
again: the two state files of a task branch (`task.json`, `state.json`), the commit subjects of
that branch, the markers in a tracker thread.

`model-task-run-aggregate` added the stage visit to `state.json`. Its first design kept the file
readable by release 0.1.0 and kept a second reader for files of that release. That cost two old
rules in two places, a gate with two exemptions, three scenarios and their fixtures, all for
branches of a release that has no user outside the project. Every later change of the format
would have added a reader of the same kind.

Semantic versioning already answers this. A major version of 0 is for initial development, and
anything may change in any release. A public interface that must stay compatible starts at
1.0.0.

## Decision

1. **Below 1.0.0, an incompatible change of a format the factory itself reads is allowed in any
   release.** No change keeps a second reader, a mixed-fleet path or an additive-only form for
   the sake of an earlier 0.x release.
2. **From 1.0.0 on, such a change waits for the next major version.**
3. **A format that changes incompatibly raises its version number.** The reader's existing gate
   then refuses the old form by its number, with a diagnosis that names the file and the
   version. No reader guesses what an old file means.
4. **The release notes of that release say what changed and how to move from the previous
   release.** The steps are proved by a spec that builds the old form from committed files,
   applies the steps as written and shows the result (`VersionOneBranchMigrationSpec` is the
   first). Notes with unproved steps are not finished.

```mermaid
flowchart TD
    Change["incompatible change of a format"] --> Major{"major version"}
    Major -->|0| Allowed["allowed in this release"]
    Major -->|1 or more| Wait["waits for the next major version"]
    Allowed --> Bump["raise the format's version"]
    Bump --> Notes["release notes: what changed, how to move, steps proved by a spec"]
```

## What this does not change

- `docs/adr/0016-json-contract-versioning.md` governs the four JSON contracts that scripts and
  dashboards read (the status report, the board, the serve snapshot, the ledger). Its rules for a
  released version of those contracts stand.
- A persisted word that a reader must still recognise inside one format version keeps its rule:
  the escalation kind words of `EscalationKind` are not renamed without a read alias.

## Consequences

Positive: a format change carries one reader. The version gate, which already existed, becomes
the only thing that meets an old file. An operator who upgrades reads one section of the release
notes instead of meeting a behaviour nobody specified.

Negative: a task in flight at an upgrade does not continue. Its branch is refused, the task
parks once with the diagnosis, and the operator finishes such tasks before the upgrade or
restarts them by the steps of the notes. The one consumer today is the factory's own
self-hosting runner, whose tasks in flight are finished or restarted before the runner is
upgraded.

## Alternatives considered

**Keep compatibility across 0.x releases.** It is what the first design of
`model-task-run-aggregate` did. Rejected: it keeps code and specs for branches nobody has, and
the cost grows with every format change before 1.0.0.

**Convert an old branch in place.** A converter is a second reader with a writer attached, for
the same branches. Rejected for 0.x; a release from 1.0.0 on that must carry tasks across a
major version decides this again.
