---
paths:
  - "**/*.java"
---

# Rule: logging

The one-page checklist for anyone adding or touching a log call — or any line of
text written to the operator's terminal. The reasoning,
the rejected alternatives and the accepted deviations live in
`docs/adr/0004-logging-policy.md`; this file is what you check the line against.
Together they implement FR1 of `harden-logging-observability`.

## Pick the level by the reader's required reaction

| Level | The reader …                                                 | Use for                                                         |
|-------|--------------------------------------------------------------|-----------------------------------------------------------------|
| ERROR | **must act** — work was lost, or a component cannot continue | unrecoverable failures, lost work, a daemon dying               |
| WARN  | **should look**; a persistent WARN means act                 | degraded results, fallbacks, destructive cross-instance actions |
| INFO  | reads it in a post-mortem timeline                           | lifecycle anchors, state changes, the per-task summary          |
| DEBUG | reads it only while diagnosing                               | per-item detail, retries in progress, reconciliation chatter    |

Not a WARN: a failure a bounded retry recovered (INFO at most, DEBUG per
attempt); a first-of-two attempts failing; anything emitted once per polled
item, per tool call, or per swept object (DEBUG — aggregate it if it matters).
A healthy hour of `serve` produces **zero** console output; WARN+ is the
console.

Not an ERROR: a death the daemon's own stop caused. Once
`ShutdownPhase.inProgress()` (module `:logtext`) is true, a killed subprocess,
an interrupted worker or an abandoned slot is one WARN without a stack — mark
the exemption with the `throwable-not-subject` comment below.

## Every WARN/ERROR carries its catalog code

The message head of a production WARN or ERROR is a stable `[GFnnn]` code from
`com.github.oinsio.gnomish.operatorevent.OperatorEvent` (module `:operatorevent`,
a JDK-only leaf every module can reach) — one constant per call site, never
reused, additive-only:

```java
log.error(OperatorEvent.SWEEP_LEDGER_APPEND_FAILED.head() + "failed to append sweep ledger line", e);
```

The code is what an alert, a grep and a spec key on, so the sentence beside it
may be rewritten at any time. Rules:

- **A new WARN/ERROR takes the next free number** in the catalog. Do not fill a
  gap left by a deleted constant — a retired code stays retired.
- **One code, one call site.** Two emitters of the same fault (a
  with-throwable twin, a roll-up branch) are two constants.
- **INFO and DEBUG never carry codes.** The catalog is the operator plane only.
- **Never spell the head as a string literal.** `"[GF110] persist failed"` is a
  copy of a code that can drift from the constant that owns it. Every module
  reaches the catalog — `:domain` included, since `split-logtext-leaves` moved it
  to the JDK-only `:operatorevent` leaf — so `OperatorEvent.X.head()` is the only
  accepted form, and `LogContractGateSpec` fails the build on a literal at any
  level, INFO included — and anywhere in a production source, not only inside a
  log call: a head parked in a constant or in a message built one statement
  earlier is the same copy.

`LogContractGateSpec` fails the build on an uncoded site, a duplicated code, a
code no test source names, or a literal head; exempt in place with
`log-contract-exempt: <reason>` when a site genuinely must stay uncoded — the
literal-head rule takes no exemption, since the fix is always available.

## Best effort must still leave a trace

Catching a failure and continuing with a degraded result — an empty default, a
skipped cleanup, an unread cursor — **requires a log line** carrying enough
context to attribute it: the subject, the check identity, the environment key,
and, when the degraded value feeds a decision, what that decision now rests on.
A bare `catch (… e) { /* best effort */ }` is a finding. The one exception: a
failure that *is* the normal outcome being classified (an expected `NotFound`
on a probe) — log the classification at DEBUG.

## One failure, one log

The layer that makes the **final decision** writes the WARN/ERROR. Layers below
it rethrow or log at DEBUG. Two lines for one fault is a finding.

## Pass the throwable as the trailing argument

```java
log.warn("could not read {}", path, e);              // yes
log.warn("could not read {}: {}", path, e.toString());   // no — amputated stack
log.warn("could not read {}: {}", path, e.getMessage()); // no — prints null for cause-only
log.warn("could not read " + path + ": " + e);           // no — concatenation calls toString()
```

A source-scan gate fails the build on interpolated exceptions. It recognizes
`getMessage()`, `getLocalizedMessage()`, `toString()`, `String.valueOf(e)` and
string concatenation of the exception. Where the throwable genuinely is not the
subject, exempt in place with a comment on the call's own line or directly above
it:

```java
// throwable-not-subject: only the classification matters here; the cause is
//     re-thrown to the caller, which logs it.
log.debug("fetch classified as not-found for {}", ref);
```

## Carry untrusted text in `UntrustedText`; neutralize it at the exit

Agent/LLM output, subprocess and in-container command output, tracker-sourced
strings, manifest strings and task-branch document values are
attacker-influenced. They are carried by
`com.github.oinsio.gnomish.untrustedtext.UntrustedText` (module
`:untrustedtext`, a JDK-only leaf every module can reach) from the point of
capture: **mint at capture, render at the sink**. A capture accessor returns the
carrier, not a `String`; the text is neutralized only where it leaves the
carrier, and which rendering it gets is chosen by the plane it is leaving for.

The carrier has five ways out, each with its own allowlist:

| Way out                                      | Who may call it                      | What it yields                                           |
|----------------------------------------------|--------------------------------------|----------------------------------------------------------|
| `isBlank()`, `contains(String)`, `length()`  | anyone                               | a boolean or an int — no text leaves                     |
| `forLog()` / `forConsole()` / `forComment()` | anyone                               | neutralized text for a human plane                       |
| `forCommentInline()`                         | anyone                               | the comment plane without the label and the fence        |
| `forParsing()`                               | classes annotated `@UntrustedParser` | the bytes as captured, to be turned into a value         |
| `raw()`                                      | classes annotated `@UntrustedExit`   | the bytes as captured, to be written to a machine medium |

```java
log.warn("stage command failed: {}", failure.forLog());        // failure is an UntrustedText
throw new TaskListingFailedException(pattern, exitCode, failure);  // the carrier goes in whole
```

- **`forLog()`** strips control/ANSI sequences, flattens newlines so one event
  stays one line, and caps length — the log plane's exit. `toString()` is
  byte-identical to it, so an accidental concatenation is safe text rather than
  a leak; the gate still asks for the explicit call, so intent stays visible.
- **`forConsole()`** is the operator console's exit (see `ConsoleIO` below);
  **`forComment()`** is the tracker's, applied by the carrier itself.
- **`forCommentInline()`** is the same tracker rendering — stripped, mentions and
  issue references broken — without the label and the fence, for a field quoted
  inside a line the factory wrote itself. The fence says "everything between these
  markers is machine output", so it belongs to a block that really is; a report the
  factory assembled takes this exit field by field instead, and is published as it
  stands. Fencing an assembled report whole labels the factory's own lines untrusted
  and renders every field twice — the defect `ReportPlane` exists to prevent.
- **`@UntrustedExit`** marks the few classes that write raw bytes to a *machine*
  medium — the leaf's exit renderers, the branch document's JSON/state writers,
  the `--json` mappers, the judge findings funnel entry. Rendering there would
  corrupt the document the machine plane exists to keep verbatim. Membership is
  the `raw()` call, not the family: a machine writer whose every field is a
  string the factory minted itself reads no raw text, so marking it widens the
  allowlist for nothing. A
  gate asserts the call behind every marker, so the annotation cannot be applied
  on the family argument alone.
- **`@UntrustedParser`** marks the classes that turn captured text into a value
  that is no longer untrusted text: a typed value, a `String` that passed a
  *named* syntax gate (`RefNameSyntax`, `ModelIdSyntax`, `ContainerIdSyntax`), or
  a carrier re-minted with another provenance. Handing the text back unchanged as
  a `String` is not parsing — that is the escape hatch the type exists to close.
  A parser that yields a `String` says in its own javadoc what makes that string
  inert.
- **Queries carry no text**, so they need no annotation: emptiness and substring
  checks use them rather than `forParsing()`.
- **The factory's own prose mints `UntrustedText.factory`.** A `reason`, a `cause`
  or an empty `details` is a carrier on every path, so the sentence the factory
  composes for the path that captured nothing is a carrier too — minted in its own
  family, never in the family of whatever capture sits beside it. A sentence may
  quote a capture and stay factory prose *if the quote left its carrier through an
  exit first*; interpolating a capture raw keeps the capture's family.
- **Pass-through is not parsing.** A file's content read off a branch is the
  document itself, not an answer about it: it keeps travelling as a carrier down
  to the mapper that lifts fields out of it, and that mapper re-mints each lifted
  field with the branch-document provenance.

The gate is type-level, not name-level — `UntrustedTextGateSpec` (`:bootstrap`,
ArchUnit plus a source scan) fails the build on: a production capture accessor
returning a plain `String` where its family is typed; a `raw()` call outside an
`@UntrustedExit` class; a `forParsing()` call outside an `@UntrustedParser`
class; and an `UntrustedText`-typed expression passed directly to an SLF4J call,
a `Throwable` constructor, a `ConsoleIO.print*` or a text-carrying `Tracker`
write. Both SLF4J shapes are scanned: the classic `log.warn(...)` and the fluent
`log.atLevel(...)....log(...)`, whose arguments sit past the level call and are
followed through the builder chain. Both annotated sets are pinned, so a class
joining either one fails the spec until the growth is acknowledged.

`LogText` (`:logtext`) remains as a `String → String` facade for callers that
hold text from a family not yet typed.

### A new capture source mints at the point of capture

The type gate sees only text the factory already wrapped. An adapter that reads a
subprocess stream, an HTTP response body or a document file straight into a
`String` shows no carrier for any rule to judge, so **the mint belongs at the read
itself**, not one layer down where the value is first used.

That layer has its own gate: `RawCaptureGateSpec` (`:bootstrap`) scans every
production source for the three capture shapes — `getInputStream()` /
`getErrorStream()`, a `body()` call in a file naming `java.net.http.HttpResponse`,
and a `Files.read*` — and fails the build on a hit outside
`RawCaptureOwners.CAPTURE_OWNERS`. It is the accessor-name scan that used to guard
log calls, pointed at the layer the type cannot reach once its vocabulary emptied.

Adding a capture source therefore means adding its file to that map **with the
family it mints**, or with the reason no mint is owed — a secret value, a document
the factory itself wrote, or the deliberate `:subprocess` / `:gitobjects` mechanics
carve-out, whose contract is process handling rather than text policy. The map is
also checked the other way: every listed file must still capture, so an entry left
behind after its read moves away fails the build rather than quietly permitting a
file for nothing.

### The sink is a backstop, not a substitute

The type gate sees *call sites and signatures*. An exception whose message was
composed one layer down, a record's `toString()`, an assembled operator report,
an MDC value — none of them shows a carrier at the log call, yet Logback renders
them all.

That hole is closed at the sink: the encoder renders the message, the throwable
and every MDC value through the `%safeMsg` / `%safeEx` / `%safeX{…}` converters
(`:bootstrap`), so no byte from an untrusted source can forge a record or drive a
terminal whatever the call site did. It is layer 3 of the three layers
`docs/adr/0004-logging-policy.md` states (capture → typed carrier and its exits →
sink backstop) — **defense in depth, not a license to skip the exit**.

Never log a secret **value**; a warning about a secret names the variable only.
`FindingsSanitizer` is a different control at a different boundary (plugin
findings, line structure preserved) — do not use it for log lines. Both it and
`LogText` are facades over the `:untrustedtext` leaf, which owns the character
table; neither may hold one of its own (`TextSafetyOwnerSpec`, `:bootstrap`).

## Never write to `System.out` / `System.err`

Text that goes to the operator's terminal outside the logger has one owner:
`ConsoleIO` (`app/port/console`), implemented by `SystemConsoleIO`. A production
class outside that owner writing to a process stream fails `ConsoleOwnerGateSpec`
(`:bootstrap`). Commands that have no console in hand take one by constructor from
the composition root.

Two paths, chosen by who reads the output:

```java
console.print(report);        // human — controls rendered visible (^[, ^X, ^?, \uXXXX)
console.printMachine(json);   // machine (--json) — byte-for-byte verbatim
```

`print` applies the console exit (`forConsole`): it makes controls **visible** rather than
removing them, and preserves line structure and length, because an operator report
is long by design and the operator must see that a hostile source tried. Never send
`--json` output down the human path — it is a parser's input, and neutralizing it
would corrupt it.

## Suppress repeats in poll and retry loops

A loop that can fail every tick uses `RepeatSuppressor` (`:logtext`): first
occurrence (or a changed reason) at the site's level, repeats DEBUG, periodic
roll-up with the count at the site's level, one recovery line with the outage.
A loop's roll-up period is derived from its interval (`RollUpPeriod.forInterval`), never taken from the catalog default.

```java
switch (suppressor.failed(key, reason)) {
    case RepeatOccurrence.First f -> log.warn("workflow poll failing: {}", f.reason());
    case RepeatOccurrence.Repeat r -> log.debug("workflow poll still failing ({})", r.count());
    case RepeatOccurrence.RollUp u -> log.warn("workflow poll failing {}x over {}", u.count(), u.elapsed());
}
```

A site that floods *within one operation* (a parse loop over one file, a bulk
deletion) counts locally and emits **one** aggregate line per operation instead
— a different invariant, deliberately not a second suppressor.

## Keep the MDC complete and leak-free

- Every line emitted while working a task carries `taskId` (plus `stage` /
  `attempt` where they apply).
- A virtual-thread hop that logs wraps its body with `MdcAwareThread` so the
  context is copied in and cleared on exit.
- `stage` / `attempt` are cleared at the same boundaries that clear `taskId`.
- A daemon worker sets `component` once at start by framing its loop with
  `DaemonComponent.<NAME>.framing(...)` — that enum owns the vocabulary
  (janitor, reaper, snapshot, sweep, heartbeat, dashboard); a new daemon adds a constant
  there rather than a string literal at the call site.
- Per-task work done by a daemon runs inside `MdcAwareThread.taskScope(id)`
  (try-with-resources), so `grep taskId=<id>` finds it. That helper owns the
  key's spelling; a module that cannot reach `:logtext` and must repeat the
  literal says why in place and pins the two equal with a spec.

## Assert logging with the shared helper

Specs that assert emitted lines use
`com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport` (module
`:test-fixtures`; it saves and restores the logger's level and detaches its own
appender). Do not hand-roll a `ListAppender` block in a new spec; existing
hand-rolled blocks migrate when their spec is touched, not in bulk.

Assert the **event**, not the sentence: the emitter's `OperatorEvent` head, the
level, and the attribution key (`taskId`, the check identity) the line must
carry. A `startsWith('some prose')` re-freezes the wording the code exists to
free — use the constant's `head()`, or `contains` for the fragment that really
is the subject of the assertion.

## A line names its subject and the scope of its numbers

An operator reads one task on four planes — the log, the ledger and its dashboard, the tracker
comments, `gnomish status` — and a line that names the wrong thing misleads more than a line
that is missing. Four clauses:

1. **A line rendered from an engine event or a lifecycle write names that event's own subject.**
   The attempt line names the stage, the attempt and the result of the round that finished (the
   event's key and its last recorded round), and never puts a counter of the state after it in
   their place; a figure of the state after the event is printed under a name that says so
   (`position=`, `stageAttempts=`). The failure: `attempt finished: attemptsUsed=0` after a pass
   printed the stage's counter, which a pass resets, instead of the attempt that finished.
2. **A number carries its scope: stage, pickup or task** (`docs/glossary.md`, "Attempt",
   "Pickup"). A ledger field spells the scope in its key (`stageAttempts`, `pickupRounds`,
   `pickupTokensByModel`, `taskRounds`, `taskTokensByModel`); a log line may print a group of
   figures under its scope's name (`pickup: rounds=…, wall=…, tokens=…; task: rounds=…,
   tokens=…`). A time of the line's own span (`startedAt`, `finishedAt`, `wallMillis` of a
   `taskOutcome` line) is the line's subject and needs no prefix. The failure: the canonical
   task summary took its attempts from the stage visit, its wall time from the pickup and its
   tokens from the whole task and named none of them, so a delivered task read `attempts=0`,
   and the dashboard added a returned task's whole usage once for every pickup.
3. **A label is derived from the thing written, never passed beside it.** A lifecycle commit's
   subject, its anchor word, its failure message and its push label all come from its
   `TaskLifecycleEvent`; an escalation's kind from `EscalationKind.word(report)`; an attempt's
   result from `AttemptRecord.Result.wire()`. A caller that hands a writer a label and the thing
   separately can hand it the wrong pair. The failure: the cleanup commit was logged as
   `event=COMPLETED` and the tracker-write confirmation as `event=RESUMED`, while `git log` said
   `gnomish: cleanup` and `gnomish: task write-confirmed`.
4. **A figure is printed in the factory's words, never in a programming language's own
   notation.** A record, a map of records or a `null` passed to a log call or appended to a
   report prints `TokenUsage[input=…]`; the forms of usage are `UsageText`'s, and an absent
   value has a word or a dash. The failure: `gnomish status`, the round's closing line and the
   execution's closing line each printed a usage record as Java renders it, and two text
   searches for the pattern each missed one of them.

The instances that exist are gated: `LifecycleEventOwnerSpec`, `LifecycleAnchorIdentitySpec`,
`EscalationKindOwnerSpec`, `AttemptResultOwnerSpec` and `UsageTextOwnerSpec` in `:bootstrap`,
and `OperatorReportTruthSpec`, which compares every anchor, attempt line, summary and ledger
line of one real flow with the task branch and asserts that the captured log holds no record
notation. A new line is held by review, against items 10–13 below. Introduced by
`fix-untruthful-operator-reports`.

## Before you commit the line, check

1. Level matches the reader's required reaction (table above).
2. No swallowed failure without a trace; no second line for the same fault.
3. Throwable is the trailing argument.
4. Untrusted text left its carrier through an exit; no secret values.
5. Loop sites suppress or aggregate.
6. The line is findable by `taskId` if it concerns a task.
7. A new WARN/ERROR took the next free `OperatorEvent` code as its message head.
8. A spec pins that code — its level, and its attribution key where the line
   concerns a task or a check — through `LogCaptureSupport`.
9. Terminal output outside the logger went through `ConsoleIO` — `print` for a
   human, `printMachine` for `--json`.
10. Whose subject does the line name? A line rendered from an event names that event's stage,
    attempt or commit; a figure of the state after it says so in its name.
11. What scope does each number carry — stage, pickup or task — and does its name, or the group
    it is printed under, say so?
12. Where does each label come from? From the value written (its event, its report, its
    result), never from a string or a constant the caller passes beside it.
13. Is any argument a record, a collection of records or a nullable? It is rendered by its
    owner, never by its `toString`.

## The gates that ask for you

- **Static** (`LogContractGateSpec`, `:bootstrap`): every WARN/ERROR site
  carries a code, every code belongs to one site, every code is named by some
  test source, and no production source spells a head as a literal. In-place escape hatch
  for the first three: `log-contract-exempt: <reason>`.
- **Console owner** (`ConsoleOwnerGateSpec`, `:bootstrap`): a source scan
  failing the build on `System.out.print*` / `System.err.print*` in any
  production class but `SystemConsoleIO`.
- **Untrusted text** (`UntrustedTextGateSpec`, `:bootstrap`): the type gate
  described above — capture accessors return the carrier, `raw()` and
  `forParsing()` stay inside their annotated sets, and a carrier never reaches a
  log call, a `Throwable` constructor, a console print or a tracker write without
  an exit. Both annotated sets are pinned, so growth must be acknowledged.
- **Runtime** (`LogExpectationGate` in `:test-fixtures` +
  `checkLogExpectationGate` in `build-logic`): a global Spock extension watches
  every feature's operator plane. It **reports** — per module, in
  `build/reports/log-expectation-gate/<task>/features-*.txt` — every WARN/ERROR
  no capture was watching, and the build **fails** on a code the whole build's
  `test` run emitted that no capture anywhere in it was watching. The verdict is
  one build-wide task; its report is `build/reports/log-expectation-gate.txt` at
  the root.

  A spec declares "I know about this line" by attaching a capture — either
  `LogCaptureSupport` or an older hand-rolled `ListAppender`; both are read off
  Logback, so no migration is owed. Appearing in the per-feature report is not a
  failure: crossing a line another spec pins is normal, and the pin may live in
  another module. Close a real failure by pinning the line where its emitter
  lives. Where a spec must traverse a path nothing pins,
  `@AllowsUnexpectedLogEvents(reason = "...")` on the feature or the spec; the
  reason is mandatory, the same shape as `real-time-wiring` and
  `log-contract-exempt`.

  Do not invent a `[GFnnn]` literal in a test source: `GF999` is pinned by
  `LogContractGateSpec` as the code no test source names. Take codes from
  `OperatorEvent`. Naming a constant is what satisfies the "named by some test
  source" check, so name it in the spec that actually provokes the line through a
  capture — a mention in a javadoc example satisfies the check while proving
  nothing, which is how `GF042` went unpinned until `split-logtext-leaves`
  deleted the spec whose comment was carrying it.
