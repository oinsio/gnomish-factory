# Rule: manually synchronized pairs

Applies whenever one logical rule, contract, or vocabulary is implemented in
two (or more) places that must be kept in step by hand — with no shared
abstraction the compiler could enforce. Typical shapes in this codebase:

- **Execution-medium twins**: a host-mode and a container-mode implementation
  of the same rule (e.g. salvage, round-boundary check, attempt persistence).
- **Wire vocabulary pairs**: a JSON writer and its reader in decoupled
  modules, each holding its own string table for the same enum.
- **Mirrored validation**: a validator that must accept exactly what a
  resolver elsewhere resolves.

Pairs are not banned — some are deliberate layer decoupling, others are
honest debt from a second medium arriving after the first. What is banned is
an **undeclared** pair: synchronization that exists only in the author's
memory is where divergence bugs are born.

## Preference order

1. **Shared abstraction** — one implementation, two strategies
   (`ResumeMechanics<B>` is the in-repo model). Required as soon as a *second*
   implementation of the same rule is needed (rule of two): the change that adds the
   second consumer extracts the shared part in the same change, into a module both
   consumers can reach — a new leaf when none exists yet.
2. **Declared pair** — both ends carry the marker (below). Acceptable only when the two
   ends share no classpath by design (a build script and a Java class, a POSIX stand-in
   and a Groovy fake, two modules whose compile edge the layering gate forbids) — and then
   the row names the barrier. "The abstraction is premature" is not a reason: a pair kept
   in step by hand costs every later change a mirrored edit and an audit question, and
   the second divergence is found in production.
3. **Undeclared pair** — not acceptable. An audit finding.

Until 2026-11-06 the bar was the rule of three (a third implementation forced the
extraction). It was lowered after the GitHub HTTP core question of
`migrate-verify-to-executor-contract`: the tracker plugin's private client and the
`github-actions` built-in would have become a declared pair of some 550 lines — token header,
conditional-request cache, rate-limit classifier, retry — waiting for a third consumer that
`add-sandbox-gha-executor` already names. Jenkins' detached plugins and Kubernetes' in-tree
cloud providers are the record of what a duplicate left in place costs when it is finally
moved: a permanent compatibility shim. The pairs in the registry below predate the rule and
leave by the same preference order as their rows are next touched.

## Declaration marker

Every end of a pair carries, in its class-level javadoc, the exact phrase
`Kept in sync with` followed by a `{@link}` to the other end, plus one line
stating **what** must stay in sync (the invariant, not the file):

```java
/**
 * ...
 * <p>Kept in sync with {@link WorktreeSalvage}: both must produce a salvage
 * commit carrying the claim-epoch trailer and restore factory-owned paths.
 */
```

The phrase is the greppable contract: `grep -rn "Kept in sync with" src/main`
must enumerate every manual synchronization in the codebase. Both ends carry
the marker — a one-directional declaration is a finding.

## Audit obligations (enforced by `/audit-implementation`)

- A change touching one end of a declared pair must either change the other
  end or state in its artifacts why no mirrored change is needed.
- A change adding a second implementation of a rule that already exists in
  another mode/layer must either extract the shared abstraction or declare
  the pair at both ends in the same change.
- A change adding a *third* implementation must extract the abstraction.

## A new consumer of a declared pair

A declared pair is two implementations that were each right for the consumers they had.
A change that adds a **consumer** to a rule implemented as a pair chooses the end in its
`design.md` with the reason, and states whether both ends hold under the consumer's conditions
— the writers it may have at once, the processes it runs from, the medium it needs, the claim
it holds or does not hold. "Different media" is not a reason when the consumer's condition is
about something else. An end that fails the condition is the trigger for preference 1 — collapse
the pair — in the same change, not a reason to pick the other end for one medium.

The failure this exists for: `DeliveredCleanup` (`fix-terminal-receipt-convergence`) became a
consumer of `CleanupCommit` ↔ `GitObjectsTerminalCommits.cleanUp` with a condition neither end
had been asked — many writers from different processes, under no claim. It took the host end
for the host and the container end for the container. The host end serialised on the task
worktree's index lock, one step before the compare-and-swap that the "both media are CAS" risk
row relied on, and the loser failed instead of standing down (task 3.3, 2026-10-14). The
container end needed only a `.git`, which the host has. Design D8 of the same change collapsed
the pair: both media now write the cleanup commit through `GitObjectsTerminalCommits.cleanUp`,
`GitTaskRepository` opens its `GitObjects` over its own clone's `.git`, `CleanupCommit` is
deleted, and `DeliveredCleanupRaceSpec` races two host cleanups on real threads.

## The registry

The rows live in `docs/sync-pair-registry.md`, in two tables: the pairs that predate this rule,
and the declared pairs whose ends share no classpath, for which the registry is the only
navigational index. The file also records the pairs that were dissolved into one owner instead
of being declared. Audits read it beside the markers and treat a row of the first table as if
its markers were present.

A change that adds a pair with no shared classpath, changes what a listed pair keeps in step,
moves an end to another class, or collapses a listed pair edits the row in the same change, as
a task of its own with the row's text checked against the code. The registry is under `docs/`
so that the change can: a file under `.claude/` is beyond every pipeline stage
(`rule-edits.md`).
