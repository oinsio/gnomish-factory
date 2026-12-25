# Proposal: answer-tracker-calls-once

## Why

The factory talks to GitHub over HTTP for two things: the tracker (issues, labels and the
comments of an issue) and two verification checks (`github-actions` and `scm-status`). GitHub
answers each call with a status, headers and a body. Every caller reads that answer by itself,
and three things go wrong because of it.

**A listing is read up to its first page.** GitHub hands out a listing in pages of at most one
hundred entries. The tracker adapter asks for the first page at eleven places and never asks for
a second one. Seven of them read the comments of an issue, which is where the factory keeps its
markers: who holds the claim, where the last tenure ended, how many aborts were counted, and
what a human answered. On an issue with more than a hundred comments every newer marker is
invisible. A review of the code on 2026-12-23 derived these consequences:

- A claim on such an issue posts its comment on the second page and then verifies the claim
  against the first page. Two instances that claim the issue at once are both told they won
  (`GithubClaimLease.claim`, `GithubClaimWindow.winnerAgainst`).
- The first heartbeat of the winner finds no claim comment on the first page and reports that
  the claim is gone, so the holder stops its own run (`GithubHeartbeat.resolveClaim`).
- The reaper's listing sees no live claim on the issue (`GithubOpenQuery`), and `fetchTask`
  names the holder and the abort count from the oldest hundred comments (`GithubTaskFetcher`).
- A human's reply to a parked task is never collected (`GithubDecisions.collectDecisions`), so
  the task never resumes.
- A marker that is written "find, then update or post" does not find its earlier copy and posts
  a new comment on every repeat (`GithubCommentUpsert.find`).
- In a repository with more than a hundred labels a label that exists is judged missing, its
  creation is refused, and startup reports that the token cannot write
  (`GithubLabelProvisioner`).

**A failure is read as an answer, and each caller reads it in its own way.** Fifteen files of the
tracker adapter compare the HTTP status with a number, and two more do it in the checks. The
same rate limit is read four ways. `scm-status` waits for the time GitHub asked for.
`github-actions` fails at once. The tracker does not look at the rate limit at all. The label
read reports a rate-limited `403` as "token lacks write access to this repo", and that sentence
is what `gnomish doctor --online` and startup print.

**"The tracker is unavailable" does not mean one thing.** A failed tracker call is thrown as one
of ten exception types. Four of them say "the tracker is unavailable", and the bounded retry of
a final write repeats exactly those. They are thrown for every status that is not a success, so
a write that GitHub refused for good is repeated for ten minutes while the slot is held. An
example is a token that may read the issue and may not write to it: the read that confirms the
claim passes, and the label change is answered `403` on every repeat. A rate-limited write is
repeated before the time GitHub asked for. Inside one operation the class depends on which
request failed: in `claim` a failed label change is "unavailable" and a failed comment is not.

**The read that guards a final write fails in a third way.** Before a park or a finish the run
reads the task once to confirm that the claim is still its own (`ClaimGuard.stillOurs`, called
at `GuardedPark.java:145` and `FinishEffect.java:86`). That read stands before the retry, and
nothing catches its failure (`TerminalEffectDrive.java:61`). So a revoked token is not repeated
for ten minutes today: the guard read is answered `401`, it throws a plain failure
(`GithubIssueReader.java:36-38`), and the run ends in its crash arm with an abort record. A
deleted issue is read as "task gone", and the write is skipped as a lost claim. An outage that
meets the guard read ends in the crash arm too, while the same outage one request later is
waited out.

None of these consequences was reproduced. Each was derived by reading the code, so the work on
each starts with a red spec on the project's GitHub stand-in.

The sibling changes `answer-git-questions-once` and `own-sandbox-box` close the same class for
git and for docker. Their non-goals name this change for the tracker.

## What Changes

- One typed answer for a call to GitHub. It has five values: answered with a value, no such
  thing, rate limited with the time to wait, refused, and unavailable. It is built in one place
  from the status, the headers and the failure of the transport, in the module that owns the
  HTTP calls to GitHub. The tracker and both checks use it.
- A failed answer cannot be read as a value. A caller either handles each failed value as a case
  of its own or receives a failure that names what was asked and what GitHub said.
- One reading of the rate limit. A secondary rate limit that names no time is still a rate
  limit, with the minute GitHub prescribes for it. After a rate-limited answer no request goes
  out through that connection before the time GitHub asked for. Each kind of caller has one stated policy: a tracker call
  reports "unavailable" with the time, a final write waits at least that long, `scm-status`
  waits as it does today, `github-actions` fails at once and now names the time, and the label
  read at startup and in `doctor` names the rate limit and never a missing permission.
- One reader for listings. It follows the pages to the end or to a stated bound, and it says
  when it stopped at the bound. It learns the end from the `Link` header, or from the
  collection's own count where the endpoint documents one, so `scm-status` reads as it does
  today. Comments, issues, labels, workflow runs, jobs, commit statuses
  and check runs are all read through it.
- The comments of an issue are fetched and parsed in one place. Every operation of the tracker
  adapter reads the whole thread.
- A thread longer than the bound is never taken for a whole thread. An operation on that task
  fails and names the bound, and a listing leaves the task out and says so.
- Two classes of tracker failure at the port: the tracker is unavailable, and the tracker
  refused. Every operation reports the same class for the same answer, whichever of its requests
  failed. The bounded retry of a final write repeats an unavailable tracker only. A refused
  write is reported at once with GitHub's words.
- The read that confirms the claim and the final write become one operation with one owner. A
  refusal, an outage or a rate limit met on the read ends as it does on the write, and never in
  the crash arm.
- The tracker section of the daemon's snapshot counts failures of these two classes and nothing
  else.
- **BREAKING** for a third-party tracker adapter, inside the 0.x line: the read probe of the
  plugin API gains the answer "unavailable", and the port gains the refusal type.
- **BREAKING** in the same release: `TrackerAdapterFactory.probeRead` and
  `TrackerAdapterFactory.refuseForeignRef` each gain the host's `TimeEquipment` as their last
  parameter, because the client they build needs the host's clock. The API takes one minor
  version for both breaks, as its compatibility rule asks.
- A build gate keeps the HTTP status and the page size out of the adapters.

No option, file or exit code of the operator changes.

## Capabilities

### New Capabilities

- `plugin/github-answers`: how the factory reads GitHub's answer to one call, how it reads a
  rate limit, and how it reads a listing that spans pages.

### Modified Capabilities

- `tracker/tracker-port`: the two classes of tracker failure, the time to wait carried by an
  unavailable tracker and the instant its message names, the failures the tracker health counts, the read probe's answer for an
  unavailable tracker, and a long thread in the contract suite.
- `tracker/github-tracker`: every thread and listing is read past the first page, a thread
  longer than the bound, one failure class per answer inside every operation, the rate-limited
  label read, and the requirement "Label and transport failures join the retryable hierarchy",
  which is modified: only an unavailable tracker is retried.
- `tracker/tracker-take`: a final write that is refused, a final write that is rate limited,
  and the claim guard of a final write, which fails as the write does.
- `verification/github-external-check`: the runs and the jobs of a run are read past the first
  page, and a rate-limited query names the time to wait.
- `cli/operator-doctor`: the tracker probe's line for a rate limit and for a tracker that did
  not answer.

No requirement that `fix-torn-pair-read`, `answer-git-questions-once` or `own-sandbox-box` adds
or modifies is modified here. This change is sequenced after `fix-torn-pair-read`.

`plugin/github-plugin` is not modified. Its requirement "The GitHub core waits out a rate limit
it was told about" names "a `403` with GitHub's signal" and a wait of 60 seconds when no header
names one. This change adds one documented form of that signal, the words of a secondary rate
limit in the body, and states it in `plugin/github-answers`.

## Impact

- `githubapi`: the answer type, the one reader of a status, the rate-limit hold, the paged
  reader, and `GithubHttpClient`, `GithubConditionalRequestCache`, `GithubRetryConfig`,
  `GithubHttpException`.
- `adapters/github`: one owner of the comments of an issue, one owner of the issue listing by
  label, one owner that turns a failed answer into a port failure, and the 15 files that send
  a request today. Eight exception types are removed.
- `adapters/scm`: `ScmStatusReader`, `GithubFreshBody`, `GithubWorkflowRunQuery`,
  `GithubWorkflowJobsFetcher`, `GithubWorkflowRunPoll`, `ScmStatusExecutor`, `ScmBuiltIns`.
- `gnomish-plugin-api`: `TrackerUnavailableException` (the time to wait),
  a new `TrackerRefusedException`, `TrackerReadVerdict` (a new answer), `TrackerHealthTracker`,
  and `TrackerAdapterFactory` (two methods gain the time equipment). A minor version bump, a
  regenerated compatibility baseline, and a row in the module's `README.md`.
- `application`: `TerminalWriteRetry`, which becomes the owner of "write the final record if
  the claim is still ours", its two callers `GuardedPark` and `FinishEffect`, `ClaimGuard`,
  which is deleted, and `TrackerWiring` (it hands its time equipment to the two factory
  methods).
- `bootstrap`: `TrackerReadProbe`, `BuiltInEntries` (it hands its clock to `scm-status`), one
  new architecture spec in its tests, and the owners list of `RawCaptureGateSpec`.
- `operatorevent`: new codes for a listing that was cut at the bound and for a refused final
  write.
- Test fixtures of `adapters/github`: the GitHub stand-in serves pages.
- `docs/glossary.md`, `docs/guides/adapter-author-guide.md`, `docs/guides/operator-guide.md`.
- No new module and no new library. One dependency becomes direct: `githubapi` names
  `untrustedtext` in its own signature, which its list of permitted edges already allows
  (`githubapi/build.gradle:91`). The git modules are not touched and gain no dependency.

## Goals

- G1: no decision of the factory rests on the first page of a listing that has more pages.
- G2: no failure of a call to GitHub is read as a value, as "nothing found" or as "no
  permission".
- G3: the HTTP status and the rate limit of a GitHub call are read in one place each.
- G4: "the tracker is unavailable" means one thing on every operation, and the retry of a final
  write and the daemon's tracker health read that same fact.
- G5: the class cannot return unnoticed: a new reader of a status, and a new listing that names
  its own page size, fail the build.

## Non-Goals

- NG1: the thread of a task as a model. `fetchTask` and the two listings work out the holder
  and the abort count by different rules (`GithubCommentBoundary` against `GithubTrackerFacts`
  and `GithubAbortFactsReader`), three functions are named "latest boundary index", and the
  in-memory adapter holds its own copy of about twelve thread rules. This change gives every
  rule the whole thread as one list of one comment type, and changes no rule. Pickup: the
  sibling change `model-task-coordination`. The condition is the change that adds a marker kind
  or changes a tenure rule, or the first defect in which the feed and `fetchTask` disagree about
  one task.
- NG2: one table of the state transitions of a task and one owner of a marker's identity in
  the GitHub adapter. Pickup: `model-task-coordination`, on the same condition as NG1.
- NG3: how a run ends, the guarded park as a whole, and the table of exit codes. This change
  adds one result to the retry of a final write, moves the guard read into that retry so that
  the read and the write have one owner, and adds one ERROR line to its two callers. It adds no
  outcome to `ClaimedRunFailureDispatch`. Pickup: the sibling change `unify-run-ending`. The
  condition is the change that adds an outcome to `ClaimedRunFailureDispatch` or a third caller
  of `TerminalWriteRetry`.
- NG4: the text of the reports the tracker receives. Pickup: the sibling change
  `unify-reports`, or the change that adds a third renderer of a report.
- NG5: a wait hint for `github-actions` on a rate limit, and "no workflow run on this commit"
  as a pending state of its own. This is NG11 of `migrate-verify-to-executor-contract`, whose
  condition ("the first change to the rate-limit handling of `github-actions`") this change
  meets. It is judged here: the classification stays "failed, infrastructure, at once", as the
  owner decided on 2026-11-10, and the reason now names the rate limit and the time to wait.
  The wait hint is deferred again, because it needs a pending form in the poll status of the
  domain, which the `http` check shares. Pickup, restated: the change that decides whether
  `github-actions` folds into `scm-status`, or the change that gives the domain's poll status a
  pending form with a wait.
- NG6: value types for a GitHub repository and a connection, and one owner of the path prefix
  `/repos/<owner>/<repo>`. `GithubRepoRef` and `ScmRepository` stay two types with two rules
  for a value such as `a/b/c`. The table of CI conclusion words stays in two places. Pickup:
  the change that adds a third reader of a repository coordinate, or the first report of a
  `repo` value accepted by the tracker and refused by a check.
- NG7: the three places of `httpegress` that judge the host and the scheme of a URL. They are
  two stages on purpose, and this change edits none of them. Pickup: the change that adds a
  fourth judgement of a host, or that changes the grant rule.
- NG8: one answer type shared by git, docker and GitHub. The three stay three types with one
  vocabulary. Pickup: a fourth answer type, or a rule of reading that all three share.
- NG9: the `http` check. Its status is judged against what the pipeline law declares, which is
  another rule. Pickup: the change that makes the `http` check call GitHub's API.
- NG10: a daemon condition for the tracker, which would hold the feed while the tracker is
  down as the remote outage gate does for git. The rate-limit hold of this change stops
  requests during a rate limit only. Pickup: the change that adds a kind of daemon condition,
  or the first report of a daemon that kept calling a dead tracker at its poll interval.
- NG11: a cheaper read of a long thread (newest first, or only what changed since the last
  read). GitHub's listing of an issue's comments offers neither order nor a cursor that would
  make it safe. Pickup: the first measurement in which thread reads show in the rate-limit
  budget of a running daemon.
- NG12: a check that the tracker token can write. This is NG5 of `add-doctor-command`, and it
  stands. Its condition, restated: GitHub offers a way to evaluate a permission, or an operator
  reports `doctor` green and `take` refused on the first write more than once.
- NG13: a longer wait inside one call. The core keeps its ceiling of 8 seconds for a rate limit
  it waits out by itself. Pickup: the change that gives a caller a deadline to pass down.

Deferrals of earlier proposals that this change meets: NG11 of
`migrate-verify-to-executor-contract` (judged in NG5 above) and NG5 of `add-doctor-command`
(restated in NG12). The class comment of `GithubLabelProvisioner` left paging for later, and
this change takes it up.

## Users & Scenarios

- U1: an operator runs `serve` on a repository where one issue has gathered 140 comments over
  several rounds with a human. Today a claim on that issue can be given to two instances, and
  the holder's first heartbeat tells it the claim is gone. After this change the issue behaves
  as an issue with ten comments does.
- U2: a human answers a parked task whose thread is longer than a hundred comments. Today the
  answer is never collected. After this change the task resumes.
- U3: an operator runs `gnomish doctor --online` while the token is rate limited. Today the
  line says the token lacks write access. After this change it says the tracker is rate limited
  and when the probe can be repeated.
- U4: a token loses its write permission while a run parks its task. The read that confirms
  the claim still passes, and the label change is answered `403`. Today the park is repeated
  for ten minutes while the slot is held. After this change the run reports the refusal at once
  with GitHub's words, and the outcome stays on the branch for the next resume.
- U7: a token is revoked while a run parks its task. Today the read that confirms the claim is
  answered `401`, and the run ends in its crash arm with an abort record. After this change the
  run reports the refusal once, as in U4, and writes no abort record.
- U5: GitHub answers a `finish` with a rate limit of forty minutes. Today the write is repeated
  with a backoff of at most a minute. After this change nothing is sent before the forty
  minutes have passed, and the run defers the write at once, because the wait is longer than
  its bound.
- U6: a developer adds a call to GitHub in the tracker adapter and compares the status with
  `404`. The build fails and names the file and the gate.

## Requirements

### Functional

- FR1: a call to GitHub is answered with a value, "no such thing", "rate limited", "refused" or
  "unavailable". "No such thing" is answered only for the statuses GitHub documents for a
  resource that is not there or not visible. "Unavailable" is answered when the transport
  failed or GitHub kept answering with a server error after the retries of the core.
- FR2: no consumer obtains a value, "nothing found" or "no permission" from an answer that is
  rate limited, refused or unavailable. A consumer with no case of its own for such an answer
  receives a failure that names what was asked, the status and GitHub's words.
- FR3: a rate limit is read in one place, with the time GitHub asked the client to wait. It is
  never reported as a refusal for a missing permission. A `403` whose body names a secondary
  rate limit and whose headers name no time is a rate limit with a wait of 60 seconds.
- FR4: after a rate-limited answer the factory sends no request through the connection that
  received it before the time to wait has passed. A call made earlier through that connection
  is answered "rate limited" with the same instant at which the wait ends and the time that is
  left, and no request is sent for it. A connection is one admitted endpoint with one
  credential, as one consumer holds it.
- FR5: each kind of caller has one policy for a rate limit. A call of the tracker port fails
  as "unavailable" and carries the time to wait. The retry of a final write waits at least that
  long, and defers the write at once when the wait is longer than its bound. `scm-status`
  answers "pending" with the wait, as today. `github-actions` answers an infrastructure failure
  at once and names the rate limit and the time. The label read at startup and the probe of
  `doctor` name the rate limit and the time.
- FR6: a listing is read through one reader that follows its pages until the listing ends or a
  stated bound of pages is reached. The reader says which of the two happened. It learns the
  end in one of two stated ways: from the `Link` header, or from the collection's own count
  where the endpoint documents one. No caller names a page size or a page number.
- FR7: every operation of the GitHub tracker reads the whole thread of an issue. A marker or a
  reply beyond the first hundred comments counts for the claim, the holder, the boundary, the
  abort count, the held fact, the collected replies and the search for an earlier copy of a
  marker.
- FR8: a thread that was cut at the bound is never read as a whole thread. An operation on
  that one task fails as refused and names the task and the bound. A listing leaves that task
  out and reports it once.
- FR9: the listings of issues by label, of a repository's labels, of the runs of a workflow, of
  the jobs of a run, and of the statuses and check runs of a commit are read past the first
  page. A listing that was cut at the bound is reported by its reader and is never taken for
  the whole listing where a decision depends on what is missing.
- FR10: a failed call of the tracker port is one of two classes. "Unavailable" means the
  tracker could not be reached, kept failing on its side, or asked the client to wait.
  "Refused" means the tracker answered and the answer is a refusal or cannot be read. Every
  operation of the GitHub adapter reports the same class for the same answer, whichever of its
  requests received it.
- FR11: the retry of a final write repeats a write only when the tracker was unavailable. A
  refused write is not repeated. It is reported once with the tracker's words, the outcome
  stays recorded on the branch, and a later resume completes the write.
- FR12: the tracker health of the daemon counts a failed call only when it failed as
  unavailable or as refused.
- FR13: the read probe of a tracker adapter answers "unavailable" for a tracker that did not
  answer or is rate limited, with the time to wait when there is one. `doctor` prints that
  answer as a line of its own, with advice to repeat the probe.
- FR14: the contract suite of the tracker port holds on every adapter that the facts of a task
  do not depend on how long its thread is.
- FR15: the production files of the tracker adapter and of the checks read no HTTP status of a
  GitHub response, name no page size, and declare no failure type beyond a listed few. A file
  that does fails the build.
- FR16: the read that confirms the claim before a final write and the write itself are one
  operation. A refusal, an outage or a rate limit met on the read has the result it has on the
  write: refused, repeated under the bound, or deferred. None of them ends the run in its crash
  arm, and none writes an abort record. A claim that is no longer the instance's own still
  skips the write.

### Non-Functional: Performance

- NFR-P1: a thread or a listing of at most one hundred entries costs the number of requests it
  costs today. A longer one costs one further request for each further page. Each page is
  asked with a conditional request, so an unchanged page costs no rate-limit budget.
- NFR-P2: one listing is read for at most ten pages, which is a thousand entries.
- NFR-P3: the ready listing stops asking for pages once it holds the number of tasks it was
  asked for.

### Non-Functional: Reliability

- NFR-R1: no retry loop is added. The retry of the core keeps its attempts, its backoff and its
  ceiling of 8 seconds for a rate limit. The hold of FR4 makes no thread wait: a call that
  meets it returns at once.
- NFR-R2: an interrupted call stays a cancellation and never becomes "unavailable". A refusal
  of the egress guard and an answer that outran the size bound stay the failures they are
  today, and neither is retried.
- NFR-R3: an answered call keeps the outcome it has today. A `404` on a heartbeat still means
  the claim is gone, a `404` on a delete still means the comment is gone, and a label that was
  already removed is still a success.
- NFR-R4: a kill between two pages of one read leaves nothing behind. A read holds no state
  outside the conditional-request cache.

### Non-Functional: Observability

- NFR-O1: a failure names what was asked (the operation and the task or the repository), the
  status and GitHub's words. A rate-limited failure of a tracker call names the instant at which
  the wait ends and not the time that is left, so every call inside one wait fails with the
  same words and the daemon's repeat suppression writes one line for the wait. The time that is
  left travels beside the message, for the caller that waits.
- NFR-O2: a listing or a thread that was cut at the bound is reported at WARN with a catalog
  code, once per task or listing while it stays so, and names the bound.
- NFR-O3: a refused final write is reported at ERROR with a catalog code of its own, apart from
  the code of a write that was given up after its retries.

### Non-Functional: Security

- NFR-S1: the token never appears in a failure, a log line or a report. GitHub's words are
  carried as untrusted tracker text and leave only through the exits that neutralise it.
- NFR-S2: the address of a further page is built by the factory from the path it asked and a
  page number. A URL that the server sent in a header is never requested.
- NFR-S3: every request, a further page included, passes the egress guard as today.

### Non-Functional: Cost

Considered: this change makes no model call and has no cost requirement.

## Operator Experience Criteria

- UX1: an operator whose token is rate limited reads "rate limited" and a time in `doctor`, at
  startup and in the daemon's log. The operator does not read that the token lacks access.
- UX2: a task whose issue has more than a hundred comments is claimed, beaten, parked, resumed
  and finished as any other task. The operator sees no difference.
- UX3: for an issue with more comments than the bound the operator reads one line that names
  the task and the bound. The task is not worked on, and no other task is held up by it.
- UX4: a final write that GitHub refused is reported at once, with GitHub's words, and the
  operator does not wait ten minutes for it. This holds whether the refusal met the write or
  the read that confirms the claim before it.
- UX5: the operator sees no new option, file, command or exit code.

## Success Metrics

- M1: the page size `per_page` is spelled in one production file. It is spelled in fourteen
  today: eleven places of `adapters/github` and three files of `adapters/scm`.
- M2: no production file of `adapters/github` or `adapters/scm` reads the status of a GitHub
  response. Seventeen files do today.
- M3: `adapters/github` declares three failure types. It declares eleven today.
- M4: every consequence named under "Why" has a spec on the GitHub stand-in that shows it
  before the fix and passes after it. A consequence that the spec refutes is recorded as
  refuted, with the measurement, and its fix is dropped.
- M5: one spec sends a server error and a refusal to every request of every tracker operation
  that makes one, and asserts the same class each time.
- M6: the path of an issue's comment listing is spelled in one production file. It is spelled
  in seven today.
- M7: the root `./gradlew check` is green.
- M8: the read that confirms the claim before a final write is spelled in one production file.
  It is called from two today.

## Open Questions

- Q1 (decided by the owner on 2026-12-24): `github-actions` does not wait on a rate limit. This
  change keeps the decision of 2026-11-10 and only names the time in the failure (NG5).
- Q2 (decided by the owner on 2026-12-24): the bound of ten pages is accepted. A thread of more
  than a thousand comments is a task the factory refuses to work on. The bound is one constant.
- Decided by the owner on 2026-12-24: a secondary rate limit is recognised by the documented
  words in the body of a `403` that carries no rate-limit header. It is a named exception to the
  rule that the text of a message is not read, with one owner. A final write is repeated while
  the tracker is unavailable and is not repeated after the tracker refused it, for example for a
  missing permission. The published plugin API changes, and its version is raised once for the
  whole series of changes.
- Q3: what GitHub does with pages and with a rate limit is taken from its public documentation
  and was not measured against the real service for this proposal. Task group 1 holds the
  documented behaviour in the stand-in. A check against a real repository is an operator
  follow-up of the tasks. The words by which GitHub marks a secondary rate limit in a body are
  documented and were not measured either.
