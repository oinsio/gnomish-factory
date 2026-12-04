# verification/sealed-assets — delta for harden-verification-integrity

## Purpose

What keeps verification independent of the tree it verifies: the frozen law tree inside the
box, the declared protected paths, and the deterministic check that an attempt stayed within
them.

## ADDED Requirements

### Requirement: Law tree is materialized read-only into the environment
For every round and check the factory SHALL materialize the frozen law tree from the law
commit into the environment at a factory-owned path outside the working copy, exposed as
`GNOMISH_LAW_DIR`, read-only for the task user; content SHALL never be taken from the working
copy. In a box no directory on that path SHALL be writable by the task user.
**Implements**: FR1, NFR-S1, NFR-S3, NFR-R1, NFR-C1 of harden-verification-integrity
**Notes**: Host mode keeps the directory outside the worktree and declares no isolation from the task user, who is the factory user there.
**Notes**: A run whose law is bound to a working tree (the in-place mode, a manual run without a base) has no law commit: its law tree is read once, at the run's first seal and before its first round, and every environment of the run receives that reading (design D8 as amended 2026-12-04).

#### Scenario: A working-tree law is sealed as the run first read it
- **WHEN** a run's law is bound to a working tree, a law file is edited there after the run's
  first environment was sealed, and a later round or check of the same run gets its environment
- **THEN** the later environment's law directory holds the file as the first seal read it

#### Scenario: Gnome edit to a script is irrelevant
- **WHEN** the gnome rewrites `.gnomish/verify/run-tests.sh` in the working copy and a check runs
  `$GNOMISH_LAW_DIR/verify/run-tests.sh`
- **THEN** the law commit's script runs and the working-copy edit has no effect

#### Scenario: Write to the law dir fails
- **WHEN** a command in the box writes under `GNOMISH_LAW_DIR`
- **THEN** the write fails and the check continues against unchanged content

#### Scenario: The law directory cannot be replaced
- **WHEN** a command in a box, running as the task user, renames `GNOMISH_LAW_DIR` aside or creates
  a directory in its place
- **THEN** the rename and the creation fail, and a check that runs afterwards reads the law
  commit's content

#### Scenario: The sealing step writes nowhere the task user can write
- **WHEN** the law tree is sealed into a box by the one step that runs as root
- **THEN** that step creates and writes only the law directory, whose parent the task user cannot
  write

#### Scenario: The law directory holds exactly the law tree
- **WHEN** the law tree is materialized into an environment
- **THEN** the directory holds the law commit's `.gnomish/` entries and nothing else, each
  byte-identical to the law source's read of it

### Requirement: Protected paths are declared in the law
The law MAY declare `protected:` globs; the loader SHALL validate them lexically (no traversal,
no absolute paths) and SHALL reject a glob matching the law tree itself as redundant. A glob
SHALL be read by the factory's one glob grammar at load, a glob the grammar refuses SHALL be a
located error, and a glob that matches a directory SHALL protect every path beneath it.
**Implements**: FR2 of harden-verification-integrity
**Notes**: The grammar (design D8, `ProtectedPathMatcher` row as amended 2026-12-04): `/`-separated non-empty segments; a segment `**` is zero or more whole segments; elsewhere `*` is zero or more characters and `?` exactly one, within a segment; other characters match themselves exactly; `[`, `]`, `{`, `}`, `\` and a `**` joined to other text are reserved and refused.

#### Scenario: Traversal in a glob
- **WHEN** `protected:` contains `../secrets/**`
- **THEN** loading reports a located error naming the glob

#### Scenario: A glob outside the grammar is refused at load
- **WHEN** `protected:` contains `src/[test/**`
- **THEN** loading reports a located error naming the glob and the reserved character

#### Scenario: A double star stands for no directory too
- **WHEN** `**/*.snap` is protected and the attempt edits `a.snap` at the repository root
- **THEN** the path is a protected change by `**/*.snap`

#### Scenario: A glob naming a directory protects what lies beneath it
- **WHEN** `src/test` is protected and the attempt edits `src/test/a/FooSpec.groovy`
- **THEN** the path is a protected change by `src/test`

#### Scenario: A single star stays inside one segment
- **WHEN** `src/*.java` is protected and the attempt edits `src/a/Foo.java`
- **THEN** the path is not a protected change

### Requirement: diff-scope verdict executor
The built-in `diff-scope` SHALL compare the attempt commit with the task base (the commit the
task branch was created from) from the factory clone's objects and SHALL fail with one finding per protected path changed unless the stage
declares `allows-protected`, SHALL fail on deletion of a protected file regardless, and SHALL
fail when the diff exceeds the declared size cap. It needs no box.
**Implements**: FR3, NFR-R2, NFR-O1, UX1, M1 of harden-verification-integrity
**Notes**: The cap is the check's setting `max-changed-lines` (lines added plus lines removed over the range, the factory's envelope paths left out; a binary change adds none); absent means no cap. Renames are not detected: a moved protected file is a deletion and an addition (design D2 as amended 2026-12-04).

#### Scenario: A moved protected file is a deletion
- **WHEN** the attempt moves a protected file to another path
- **THEN** the check fails naming the deletion of the old path

#### Scenario: No cap declared
- **WHEN** the check declares no `max-changed-lines` and the attempt changes any number of lines outside the protected paths
- **THEN** the check passes

#### Scenario: diff-scope judges a host run
- **WHEN** `diff-scope` runs in a host git run whose attempt edits a protected file
- **THEN** the check fails with the finding for that path

#### Scenario: Relaxed test is caught
- **WHEN** the attempt edits `src/test/FooSpec.groovy` and `src/test/**` is protected
- **THEN** the check fails with a finding "protected path changed: src/test/FooSpec.groovy (by
  src/test/**)"

#### Scenario: Stage may touch protected paths
- **WHEN** the stage declares `allows-protected: true` and the attempt edits a protected file
- **THEN** the check passes and the change is recorded as a finding of level `note`

#### Scenario: Deletion is never allowed
- **WHEN** the attempt deletes a protected file in a stage with `allows-protected: true`
- **THEN** the check fails naming the deletion

#### Scenario: Oversized diff
- **WHEN** the attempt diff exceeds the declared cap
- **THEN** the check fails naming the size and the cap

### Requirement: diff-scope without an attempt range
In a run with no attempt commit, or when the attempt's range cannot be read, `diff-scope` SHALL
answer `failed` with class `infrastructure`, naming what is missing.
**Implements**: FR3 of harden-verification-integrity

#### Scenario: A run with no attempt commit
- **WHEN** `diff-scope` runs in an in-place run, which has neither an attempt commit nor a task base
- **THEN** it answers `failed` with class `infrastructure`, naming the missing range

### Requirement: Judges know what protected paths changed
Every `verdict` request SHALL carry, as delimited data, the list of protected paths the attempt
changed (possibly empty), so a judge grades with that knowledge and never from the gnome's
narrative alone. When the law declares `protected:` globs and the list cannot be computed, the
request SHALL NOT be sent and the check SHALL fail with class `infrastructure`.
**Implements**: FR4 of harden-verification-integrity
**Notes**: The list travels as the wire contract's `roleInputs.protectedChanges` (capability `executor/wire-contract`).

#### Scenario: Judge sees the protected change
- **WHEN** an attempt edits a protected threshold file and a judge runs
- **THEN** the judge's request carries that path inside the data delimiters

#### Scenario: An unknown list is never sent as empty
- **WHEN** the law declares `protected:` globs, a judge check runs and the attempt's changes cannot be read
- **THEN** no request reaches the judge and the check fails with class `infrastructure`
