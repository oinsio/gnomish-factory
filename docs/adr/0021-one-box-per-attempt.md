# ADR 0021: One box per attempt, identified by its creation

Status: accepted (2026-11-29). Introduced by `harden-verification-integrity`.

## Context

A container-mode task used to keep one box for a whole segment of stages, find it again by a
name derived from the task (`gnomish-box-<task>`), and run its command checks in that same box.
Four defects came from that one premise:

- **The verified controls the verifier.** A process the gnome leaves running survives its
  `docker exec` and acts during the checks: measured, it rewrote a check's result file and read
  the check's environment. Files the gnome writes outside the working copy (tool directories,
  the agent's own configuration) carry into every later round.
- **A surviving box is entered again.** A volume that outlived a failed preparation or an
  interrupted run was reattached and never received the commits made since (two escalations of
  the `time-zones` reference project).
- **A name is not an identity.** The attempt number restarts on an answer and on an advancement,
  and one commit may need a box twice (a round reopened after a crash, a check run again), so
  every key built from what a box is *for* repeats.
- **The sweep judged ownership from memory.** It read an open-task listing another loop had
  published up to one interval earlier and a latch nothing retired, never asked the daemon which
  tasks it runs, and could not tell the box of the present tenure from the box of a past one. It
  stopped the box of a task its own daemon was running, twice.

The baseline elsewhere is the same: an ephemeral environment per build that no earlier build can
influence, even inside one tenant (SLSA Build L3); a retry is a new job in a new environment
(CI systems); owner identity is a unique id on the object, compared by equality and re-read
before a destructive act (Kubernetes garbage collection); a reaper asks its own table first and
lists what it may condemn before what protects it (Nomad, Karpenter).

## Decision

1. **A box serves one attempt.** The gnome's round runs in a box created for that attempt from
   the task branch's tip. The command checks of the attempt run in a second box created from the
   attempt commit. A judge request keeps its own box. Nothing but the commit crosses from one
   box to the next. No knob selects a longer life. Once a round's closing commit is harvested
   its box is stopped and nothing more is written into it: the round's record is built in the
   factory clone.
2. **A box is never entered again.** The only way to obtain a box to run in is to create one.
   An existing box is read — its work salvaged through a helper container over its volume, its
   guard log read — and then disposed. A stopped box is never started, not even to be read.
3. **Identity is the creation.** Every object of a box (container, volume, network, guard)
   takes a name with a suffix minted at creation, so no name can be computed from a task.
4. **The stamp says whose it is.** Every object carries, as labels fixed at creation, its role,
   the creating instance, the claim epoch of the tenure, and the round token or attempt commit it
   serves, beside the task, project and mode labels. Role, instance and epoch decide ownership;
   what the object serves is descriptive, read by an operator and by no verdict. The instance is
   one identity per process, the one its claims are issued under.
5. **Ownership is derived on every pass, never remembered.** The sweep lists the objects first
   and then asks, in this order: this instance's live tenures; the stamp; one tracker listing
   taken after the object listing. The staleness of a claim has one judge, the claim reaper.
7. **The claim's tenure is the owner's lease.** An object this instance stamped is its own for
   exactly as long as the tenure whose epoch it carries is live in the instance's tenure book
   (`ClaimEpochBook`): the epoch is issued before the first object exists and ends at one place,
   the end of the tenure, whatever way the run ends. No list of names is kept beside it. A run
   that ends without keeping or disposing its box leaves the same state a killed process leaves,
   and the same owner recovers it: the sweep.
6. **Speed comes from trusted inputs, not from reuse.** Dependencies reach a box through the
   image or a cache the gnome can read and cannot write.

## Box states

```mermaid
stateDiagram-v2
    [*] --> Reserved
    Reserved --> Running: created with its stamp
    Reserved --> Remnant: creation failed midway
    Running --> AwaitingVerdict: round box, attempt commit harvested
    Running --> Disposed: verification or judge box, verdict read
    Running --> Kept: round box, park or abort mid-round
    Running --> Orphaned: owner died or lost the claim
    AwaitingVerdict --> Disposed: verdict read, task continues
    AwaitingVerdict --> Kept: task parks, or the run ends unverified
    Orphaned --> Kept: round box, stopped by the sweep or the next owner
    Orphaned --> Disposed: any other role
    Kept --> Disposed: salvaged at resume, or aged out
    Remnant --> Disposed: salvaged at resume, or aged out
    Disposed --> [*]
```

| State | Meaning | Roles |
|---|---|---|
| Reserved | the tenure that will stamp it is live; nothing exists in the runtime yet | all |
| Running | exists, and the tenure of its stamped epoch is live | all |
| AwaitingVerdict | stopped by its owner after the harvest, while the attempt is verified | round box |
| Orphaned | running, its tenure ended, and no claim of its epoch exists | all |
| Kept | stopped and retained with its volume, for inspection or salvage | round box |
| Remnant | objects of a box of which some are gone (a kill inside create or dispose, a removal the runtime refused, a removal by hand) | all |
| Disposed | every object removed | all |

The roles are the round box (main), the verification box, the judge box, the guard, and three
helpers that hold no work of their own: the seed helper, which fills a new volume; the salvage
helper, a container over a kept box's volume in which the salvage commit and its harvest run;
and the probe, a one-shot container that asks the runtime a question (the image's git version,
the free space). A helper is disposed at once when unowned.

## Transitions

| From | To | Actor | Condition |
|---|---|---|---|
| Reserved | Running | owner | every object created carrying the full stamp |
| Reserved | Remnant | — | a kill or a failure inside creation |
| Running | AwaitingVerdict | owner | round box: the attempt commit is in the factory clone |
| Running | Disposed | owner | verification or judge box: the verdict is read |
| Running | Kept | owner | round box: escalation, abort or revocation inside the round |
| Running | Orphaned | — | the owner died, its claim was removed or replaced, or its run ended without keeping or disposing it |
| AwaitingVerdict | Disposed | owner | the verdict is read and the task continues (pass, or a new attempt) |
| AwaitingVerdict | Kept | owner | the verdict is read and the task parks |
| AwaitingVerdict | Kept | owner | the run ends with no verdict read: an operator precondition unmet (a full runtime disk), a shutdown, a lost claim; the resume re-verifies from the attempt commit |
| Orphaned | Kept | sweep | round box: stopped, never disposed from the running state |
| Orphaned | Kept | next owner | at resume: a round box of the task that still runs under another stamp is stopped before anything is salvaged |
| Orphaned | Disposed | sweep | guard, verification box, judge box, seed helper, salvage helper, probe |
| Kept | Disposed | next owner | at resume: un-harvested work salvaged first, through a salvage helper over the volume, then disposed |
| Kept | Kept | next owner | at resume: the salvage could not join the box's changes with the branch (a superseded box); nothing is admitted and the box is left to the retention age |
| Kept | Disposed | sweep | the retention age has passed (below) |
| Remnant | Disposed | next owner | at resume: a round box's volume whose container is gone is salvaged the same way, then disposed |
| Remnant | Disposed | sweep | the retention age from the runtime's creation timestamp, whatever the role |
| Kept | Disposed | operator | `gnomish boxes rm` with a scope that names the box |
| Remnant | Disposed | operator | the same |
| Running, Orphaned | Kept | operator | the same, with running boxes included: the container is stopped first, then the row above applies |
| Kept, Running | Remnant | any | a removal the runtime refused for some object of the box: the removal answers what it left |

The operator is the actor that is always there. The owner, the next owner and the sweep are
processes of the box's own project, and a project in which the factory never runs again has none
of them. The operator's command cannot tell Running from Orphaned in another project, so it
leaves a running box unless told to include it (amended 2026-12-18, `model-task-run-aggregate`,
design D21 and D22).

**Never:** Kept, AwaitingVerdict or Remnant back to Running; a write into a round box after its
closing commit was harvested; a round box from Running or Orphaned straight to Disposed (it may
hold un-harvested work — the operator's explicit `--discard-work` is the one exception); any act
of the sweep on an object in Reserved, Running or AwaitingVerdict.

## What the sweep may judge

The rows are read top down and the first that matches decides. The tracker listing is made once
per pass, after the object listing, and only when some listed object reaches the rows that need
it — that is, when a tracked object that is no probe carries no epoch of a live tenure of this
instance.

| # | The object | Verdict |
|---|---|---|
| 1 | younger than the minimum age | not judged |
| 2 | stamped by this instance with the epoch its tenure book holds for the object's task | owned: untouched |
| 3 | carries no stamp (created before this decision) | retention age only |
| 4 | a probe | unowned |
| 5 | the tracker listing failed | not judged, and the pass says so |
| 6 | its task awaits a human | neither aged nor disposed while it waits; a container still running is stopped |
| 7 | its task is in a shape the claim reaper repairs (pending claim, lagging index) | not judged |
| 8 | stamped by this instance with an epoch its tenure book no longer holds for the task (by row 2) | unowned |
| 9 | stamped by another instance, and a claim of the stamped epoch is listed | owned: untouched, whatever the claim's age |
| 10 | stamped by another instance, the task settled with no claim or a claim of another epoch | unowned |

Row 6 stands above row 8 on purpose: a park ends the tenure, so an owner's own kept box of an
escalated task reaches the table as "stamped by this instance with an ended epoch", and only the
task's state tells it from a leftover.

Rows 2 and 8 compare the task and the epoch, never a name: every object of a box, the unnamed
seed helper included, carries both from its creation, so no role needs a case of its own. The
cost is the grain: an object a live tenure left behind (a dispose that failed between two
attempts) stays owned until that tenure ends, and is then judged like any other leftover.
*Amended 2026-11-30 (decision review after the task 3.2 escalation, issue #134):* the first
wording kept a live set of box names beside the stamp; see "Alternatives rejected".

An unowned object follows the decision matrix of the `sandbox-lifecycle` capability: a running
round box is stopped, a stopped one is kept, every other role is disposed at once.

**Retention.** A kept box is disposed once `factory.sandbox.kept-reap-age` (seven days by
default) has passed since it stopped. The clock does not run for a box whose task awaits a
human: it is not judged at all until the task leaves that state, so an escalation answered
after a month still finds the box it left. The cost is disk held for as long as a task waits;
the free-space precondition reports it.

## Consequences

- Leftover processes, out-of-branch files and a reattached volume cannot reach a later round or a
  check: no mechanism resets a box, because none is reused.
- Whatever can change a verdict is in the commit, where the judge, `diff-scope` and a human see it.
- An attempt pays a box start and a cold dependency install twice. A project with a heavy build
  pays more until its dependencies are in the image or a read-only cache.
- More boxes are created and disposed, so a failed disposal is more frequent; it costs disk, never
  reuse, and the free-space precondition reclaims the daemon's own leftovers first.
- Host mode is unchanged: it has no box and declares no isolation.

## Alternatives rejected

- **Keep the box, reset it at the round boundary** (kill the task user's processes, clean the
  tool directories). Each reset is a list of what to clean, and the first thing missed is the
  hole; the process holding the box alive runs as the task user too.
- **A box per stage, reused across its attempts.** Keeps the channel between attempts that the
  baseline closes, and the resume path — a new box from the branch — must work anyway.
- **Write the round's record through the stopped box, or stop it only after the record.** The
  first re-enters a box; the second leaves the gnome's leftover processes alive through the
  checks. The record is built in the factory clone instead.
- **Start a kept box to salvage from it.** Re-entry, into a container layer the gnome wrote; a
  helper over the volume reads the same work from a clean image.
- **Admit the commit a salvage made in the box as branch history.** The round's record and every
  lifecycle commit are written in the factory clone, so a kept box stands behind the branch and
  its commit cannot descend from the tip; bringing the box up to the branch would be a write into
  it. The box proposes content instead, and the factory writes the salvage commit on the
  registered commit by a three-way merge. A box whose changes cannot be joined is superseded: it
  stays Kept and ages out.
- **A name computed from the round token.** Unique between rounds, repeated when one commit needs
  a box twice; the choice is then to reattach or to fail on a taken name.
- **The sweep keeps a remembered listing, made fresher.** Two readers of one memory remain, and a
  sibling instance's box is still judged by a name.
- **A live set of box names, beside the stamp** (the first wording of this decision). Each
  writer reserved a name before it created and released it after a keep or a dispose, so every
  way a run can end had to release by hand: an audit of the code before the sweep read the set
  found eight exits that release nothing (an exception out of the engine or out of the branch
  creation, a revocation, a park or release of the resume's law binding after its first box, a
  failed abort record, an exception inside a check's binding) and a keep that released only
  the names a Docker listing returned. Each such name would have protected a running box for the
  daemon's life. A name also cannot express an unnamed object, so the seed helper of a slow clone
  would have been disposed mid-creation. The tenure book already has the one release point the
  set lacked, and every tracked object already carries its epoch.
