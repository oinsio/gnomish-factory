# ADR 0023: A fact of a provider account is recorded once in the tracker, held without a probe

Status: accepted (2026-12-09). Introduced by `add-subscription-limit-gate` (design D5, D6, D7,
D10, D11 and D20); recorded here because a change's `design.md` archives with the change and
governs nothing afterwards. Extends decision 5 of
[ADR 0019](0019-operator-preconditions.md) with a level that is neither the daemon's nor the
task's.

## Context

A model provider can refuse requests for a whole account: a usage limit is reached, or the
prepaid balance is gone. That is a **provider hold** (`docs/glossary.md`). Before
`add-subscription-limit-gate` nothing in the factory recognised it: a stage round burned its
attempts against the limit, or the task parked for a human, and nothing returned such a task
to work. An operator away for eight hours found every task claimed during a two-hour limit
parked.

The fact has an owner that the factory had no level for. It is not a property of one task:
every task whose rounds run under the account meets the same limit. It is not a property of
one process either: several factory instances, on one host or on several, may run under one
**provider account**, and all of them are held at once. Two further constraints shape the
answer:

- **No request is spent to learn whether a hold has ended.** The operator rejected periodic
  trial requests as a risk to the account itself; the only trial is real work at a moment a
  record justifies.
- **A hold ends by itself, usually at a time the provider names**, and a human may know
  earlier that it has ended (a plan was upgraded, a balance was topped up).

ADR 0019 decision 5 already states the rule that places a precondition: the level is decided
by the owner of its truth. It names two levels — the daemon's (same for every task: a startup
check and a **daemon condition**) and the task's (depends on the task's law: a located
configuration error). A provider hold fits neither.

```mermaid
flowchart TD
    Q{"Who owns the truth?"}
    Q -->|"the task's law"| T["Task level:<br/>configuration error,<br/>parks that task"]
    Q -->|"one instance's setup"| D["Daemon level:<br/>daemon condition,<br/>in memory, probed"]
    Q -->|"a provider account"| A["Account level:<br/>condition task in the tracker,<br/>no probe"]
```

## Decision

1. **A fact of an account is recorded at the level every reader of that account shares: the
   tracker.** The tracker is the factory's coordination medium: it survives every
   restart, every instance reads it, and a human edits it with the tool they already use. A
   hold is recorded as a **condition task** — a tracker item the factory writes, keyed by the
   executor and the provider account, and named by its **condition identity** (that key and
   the model scope of one limit). Several limits of one account are several conditions, each
   with its own reset instant and strikes. A condition task is never a task: no task listing
   reports it and no claim takes it. Instances of another account, or whose pipeline declares
   no such executor, ignore it.
2. **Recorded once in meaning, not by a winner.** The tracker offers no compare-and-swap on
   "the one open condition of an identity", so two instances meeting one hold may each create
   one. Every reader folds the open condition tasks of one identity into one **provider
   condition** — the latest reset instant (none when one has none: a fold never shortens a
   hold), the highest strike count, a called human when any called — and every close closes
   all of them. The duplicates are harmless by construction, not prevented.
3. **Held without a probe.** A condition is in force while its reset instant, plus a fixed
   margin, is still ahead; while it names no reset instant; or once it has called a human. No
   request to the provider is ever made to learn whether it has ended. Once its time has come
   the condition stays open and stops holding, and the first round it covers decides: a
   completed round closes it, a hold of its own scope renews it with one strike more.
4. **Ended by time or by a human; strikes call a human.** A human ends a hold at any moment by
   closing its condition tasks. Three consecutive resumptions that meet the same limit again
   call a human on the condition task, once per account; from then on it holds until a human
   closes it. A condition with no reset instant never becomes due and counts no strike.
5. **Two holds, each with its own rule.** A condition in force over every model holds every
   autonomous claim of the factories it concerns; any condition in force holds a round it
   covers before the round starts. A held task is skipped only by the factories its condition
   is in force for; for any other factory it is an ordinary returned task, taken first. An
   explicit `take <ref>` consults nothing: the operator named the task, and that is their
   statement that the hold is over.
6. **Read once per feed cycle and once before a round.** The feed lists the open conditions
   once per cycle; a claimed run reads them before each round through the same owner. The two
   reads fail in opposite directions, each by what its caller can still do: a feed that cannot
   read claims nothing in that cycle, a run that cannot read starts its round and says so once.

## Relation to ADR 0019

ADR 0019 decision 5 places a precondition by the owner of its truth. This ADR applies the same
rule to an owner that rule did not list. The **provider account** owns the truth of a provider
hold, so the record lives where every factory that shares the account reads: neither in one
daemon's memory (the daemon level would leave the second instance of the account to learn the
hold by its own rejected request, and lose it on restart) nor on each task (the task level
would copy one account's state onto every waiting task).

The two levels differ in every mechanism, and the difference is deliberate:

| | Daemon condition (ADR 0019) | Provider condition (this ADR) |
|---|---|---|
| Owner of the truth | one instance's setup | a provider account |
| Where it lives | one daemon's memory | the tracker, as condition tasks |
| Who reads it | that daemon | every instance of the account |
| How it ends | only its own passing probe | its time and a completed round, or a human |
| A probe | yes: the check that opened it | never |
| What it holds | the whole feed, which reads nothing from the tracker | claims (all-model condition) and covered rounds |

A provider condition opens no daemon condition and changes none; the daemon conditions of
ADR 0019 are untouched. The `lifecycle/provider-conditions` capability owns the requirements of
the account level; the `serve/factory-serve` capability keeps those of the daemon level.

## Consequences

- **Cost per feed cycle: one tracker list call** for the open conditions, and none per ready
  task; a claimed run adds one read before each round. The board pays one list call of its
  own. No provider request is made for a condition at any time.
- **The race leaves duplicates, not inconsistency.** Two instances recording at the same moment
  may leave two open condition tasks of one identity; every reader sees one condition. The
  writers take no lock and need none (the writers' table of the design).
- **The human action is: close every open condition task of the limit.** A human who closes
  one of two duplicates leaves the other holding; the factory lists open condition tasks only,
  so it cannot see the close. The held line in the log and the condition task's text name every
  condition task of the limit, so the human can close each.
- **A task held by a limit is never parked**: its claim is released, and it is taken again by a
  factory the limit does not concern, or by its own once the limit ends.
- **The account is named by the operator** (`factory.provider-accounts.<executor name>`, else
  `default`); no executor reports it and no value derived from a credential is ever written.
  Two instances that leave it unset on different accounts share one record and hold each other
  needlessly: a visible cost, ended by naming the accounts.
- **Only a typed signal opens a condition.** Provider outages, overload and expired credentials
  stay ordinary infrastructure failures and escalate (NG6 of `add-subscription-limit-gate`):
  they carry no reset time, so held without a probe they could only be ended by a human.
  Pickup condition: the first dialect that reports a typed outage or credential category the
  factory can act on without a probe.

## Alternatives rejected

- **No record (alternative zero)** — each instance learns the hold from its own rejected round
  and forgets it on restart: one claimed and released task per slot per instance per restart,
  and a human has no way to end the hold.
- **A daemon condition in each instance's memory** — it cannot be ended from the tracker, is
  lost on restart, and is unknown to the second instance of the same account.
- **A waiting state on each stopped task** (steelmanned: the wait is visible on the task and
  needs no account name) — N tasks carry N copies of one account's state, a human ending the
  hold makes all of them stale at once, and each instance still needs "my account is held" to
  keep from claiming. What survives of it is the note on the held task.
- **Periodic trial requests before the reset time** — rejected by the operator as a risk to the
  account.
- **Closing the condition at its reset time** — a weekly limit often stands behind the
  five-hour one; the closed record would be created again with its strike count lost.
- **A stable-key idempotent create, or a compare-and-swap** — GitHub has no unique key on
  issues; a search followed by a create has the same window, and the fold makes the window
  harmless.
- **One condition per account, the scopes of its limits unioned** — loses which limit says
  what: a five-hour hold met under a weekly one of one model family would be rewritten as
  "every model until the weekly reset", idling every stage for days.
- **The claim hold alone, for any open condition** — a weekly limit on one model would idle
  stages that run on another. **The round hold alone** — every fresh task would be claimed and
  released once per condition, each release costing a claim TTL.
