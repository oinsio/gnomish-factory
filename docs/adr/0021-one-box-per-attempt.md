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
   box to the next. No knob selects a longer life.
2. **A box is never entered again.** The only way to obtain a box to run in is to create one.
   An existing box is read — its work salvaged, its guard log read — and then disposed.
3. **Identity is the creation.** Every object of a box (container, volume, network, guard)
   takes a name with a suffix minted at creation, so no name can be computed from a task.
4. **The stamp says whose it is.** Every object carries, as labels fixed at creation, its role,
   the creating instance, the claim epoch of the tenure, and the round token or attempt commit it
   serves, beside the task, project and mode labels.
5. **Ownership is derived on every pass, never remembered.** The sweep lists the objects first
   and then asks, in this order: the daemon's own live set; the stamp; one tracker listing taken
   after the object listing. The staleness of a claim has one judge, the claim reaper.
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
    AwaitingVerdict --> Kept: verdict read, task parks
    Orphaned --> Kept: round box, stopped by the sweep
    Orphaned --> Disposed: any other role
    Kept --> Disposed: salvaged at resume, or aged out
    Remnant --> Disposed
    Disposed --> [*]
```

| State | Meaning | Roles |
|---|---|---|
| Reserved | the name is in the owner's live set; nothing exists in the runtime yet | all |
| Running | exists, and its owner's live set holds it | all |
| AwaitingVerdict | stopped by its owner after the harvest, while the attempt is verified | round box |
| Orphaned | running, in no live set, and no claim of its epoch exists | all |
| Kept | stopped and retained with its volume, for inspection or salvage | round box |
| Remnant | objects of a box with no container (a kill inside create or dispose) | all |
| Disposed | every object removed | all |

## Transitions

| From | To | Actor | Condition |
|---|---|---|---|
| Reserved | Running | owner | every object created carrying the full stamp |
| Reserved | Remnant | — | a kill or a failure inside creation |
| Running | AwaitingVerdict | owner | round box: the attempt commit is in the factory clone |
| Running | Disposed | owner | verification or judge box: the verdict is read |
| Running | Kept | owner | round box: escalation, abort or revocation inside the round |
| Running | Orphaned | — | the owner died, or its claim was removed or replaced |
| AwaitingVerdict | Disposed | owner | the verdict is read and the task continues (pass, or a new attempt) |
| AwaitingVerdict | Kept | owner | the verdict is read and the task parks |
| Orphaned | Kept | sweep | round box: stopped, never disposed from the running state |
| Orphaned | Disposed | sweep | guard, verification box, judge box, seed helper |
| Kept | Disposed | next owner | at resume: un-harvested work salvaged first, then disposed |
| Kept | Disposed | sweep | the retention age has passed (below) |
| Remnant | Disposed | sweep | the retention age from the runtime's creation timestamp, whatever the role |

**Never:** Kept, AwaitingVerdict or Remnant back to Running; a round box from Running or
Orphaned straight to Disposed (it may hold un-harvested work — the operator's explicit
`--discard-work` is the one exception); any act of the sweep on an object in Reserved, Running
or AwaitingVerdict.

## What the sweep may judge

| The object | Verdict |
|---|---|
| younger than the minimum age | not judged |
| named by this daemon's live set | owned: untouched |
| stamped by this instance, absent from its live set | unowned |
| stamped by another instance, and a claim of the stamped epoch is listed | owned: untouched, whatever the claim's age |
| stamped by another instance, the task settled with no claim or a claim of another epoch | unowned |
| its task awaits a human | not judged while it waits |
| its task is in a shape the claim reaper repairs (pending claim, lagging index) | not judged |
| the tracker listing failed | not judged, and the pass says so |
| carries no stamp (created before this decision) | retention age only |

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
- **A name computed from the round token.** Unique between rounds, repeated when one commit needs
  a box twice; the choice is then to reattach or to fail on a taken name.
- **The sweep keeps a remembered listing, made fresher.** Two readers of one memory remain, and a
  sibling instance's box is still judged by a name.
