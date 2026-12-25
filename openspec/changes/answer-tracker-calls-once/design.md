# Design: answer-tracker-calls-once

## Context

See `proposal.md`, "Why", for the fault. This change is sequenced after `fix-torn-pair-read`.

It shares no production file of the tracker or of the checks with that change or with the
siblings `answer-git-questions-once` and `own-sandbox-box`. It does share four files with them:
`docs/glossary.md` (all three add terms), `docs/guides/operator-guide.md` and
`docs/guides/operator-guide-serve.md` (`own-sandbox-box` edits the second), and
`operatorevent/src/main/java/com/github/oinsio/gnomish/operatorevent/OperatorEvent.java`
(`fix-torn-pair-read` and `own-sandbox-box` add codes). The working copy already holds the
edits of `fix-torn-pair-read` to the first, the second and the last. So the three siblings are
not applied side by side: they land in the order git, box, tracker, and this change takes the
next free `OperatorEvent` numbers after `own-sandbox-box` has taken its own.

Paths below use `GA` for `githubapi/src/main/java/com/github/oinsio/gnomish/githubapi`, `GH` for
`adapters/github/src/main/java/com/github/oinsio/gnomish/adapter/tracker/github`, `SC` for
`adapters/scm/src/main/java/com/github/oinsio/gnomish/adapter/scm`, `PA` for
`gnomish-plugin-api/src/main/java/com/github/oinsio/gnomish/app/port/tracker`, `A` for
`application/src/main/java/com/github/oinsio/gnomish/app` and `B` for
`bootstrap/src/main/java/com/github/oinsio/gnomish/app`.

### What the code does today, re-read on 2026-12-23

Every call to GitHub goes through one client, `GA/GithubHttpClient.java`. Its
`send(HttpRequest.Builder)` returns the JDK's `HttpResponse<String>` (`:145`). It retries a
transport failure, a `5xx` and a rate limit whose wait is at most 8 seconds
(`GA/GithubRetryConfig.java:67-73`). When the transport still fails it throws
`GithubHttpException` (`:179`). A `5xx` or a rate limit that is still there after the last
attempt is returned as a response. `GA/GithubConditionalRequestCache.java:70` wraps the client
for conditional requests and returns `Fresh(statusCode, body, eTag, rateLimit)` or
`NotModified(previousBody)`.

What the callers do with that:

| Fact | Evidence |
|---|---|
| The status is compared with a number in 15 files of `adapters/github`, at 25 requests. | `grep "statusCode()"` over `GH`: `GithubAbortFactsReader`, `GithubClaimLease`, `GithubCommentThread`, `GithubCommentUpsert`, `GithubFeedQuery`, `GithubForeignRepoCheck`, `GithubHeartbeat`, `GithubIndexRepair`, `GithubIssueReader`, `GithubIssues`, `GithubLabelOps`, `GithubLabelProvisioner`, `GithubOpenQuery`, `GithubStaleClaimRemoval`, `GithubStateWrites` |
| The same is done in two files of `adapters/scm`. | `SC/actions/GithubFreshBody.java:49-58`, `SC/status/ScmStatusReader.java:146-159` |
| No file of `adapters/github` reads the rate limit. | `grep -i ratelimit` over `GH` finds nothing |
| A rate-limited `403` on the label listing becomes "token lacks write access to this repo". | `GH/GithubLabelProvisioner.java:89-94`, `:133`; the probe of `doctor` is the same call (`GH/GithubTrackerAdapterFactory.java:220-231`) |
| The comment listing of an issue is spelled at seven places, each with `per_page=100` and no second page. | `GH/GithubAbortFactsReader.java:80`, `GH/GithubClaimLease.java:195`, `GH/GithubCommentThread.java:32`, `GH/GithubHeartbeat.java:102`, `GH/GithubIndexRepair.java:109`, `GH/GithubOpenQuery.java:144`, `GH/GithubStaleClaimRemoval.java:184` |
| That one document has four parsers. | `GH/GithubClaimComment.java:61-75`, `GH/GithubClaimWindow.java:108-121`, `GH/GithubCommentParser.java:26-36`, `GH/GithubCommentThread.java:42-56` |
| The issue listing by label is spelled at three places, and the label listing at one. None asks for a second page. | `GH/GithubFeedQuery.java:86`, `GH/GithubOpenQuery.java:91`, `GH/GithubIssues.java:111`, `GH/GithubLabelProvisioner.java:86` |
| The runs and the jobs of a run are read as one page. | `SC/actions/GithubWorkflowRunQuery.java:75`, `SC/actions/GithubWorkflowJobsFetcher.java:63` |
| One listing in the code base follows pages, with a bound of ten pages, and reports what it left unread. | `SC/status/ScmStatusReader.java:118-137`, `MAX_PAGES` at `:50` |
| A claim verifies itself against the first page. A claim comment that is not on it is never compared with a rival. | `GH/GithubClaimLease.java:124-127`, `GH/GithubClaimWindow.java:57-68` |
| Four failure types of the adapter extend `TrackerUnavailableException`, and four do not. Each is thrown for every status that is not a success. | `GH/GithubTransportException.java:15`, `GH/GithubStateWriteException.java:21`, `GH/GithubLabelOpsException.java:19`, `GH/GithubIndexRepairException.java:16`; `GH/GithubFeedQueryException.java:10`, `GH/GithubClaimException.java:28`, `GH/GithubHeartbeatException.java:16`, `GH/GithubStaleClaimException.java:18` |
| The retry of a final write repeats `TrackerUnavailableException` only, with a backoff from 500 ms to 60 s, for ten minutes. | `A/take/TerminalWriteRetry.java:60-75`; its two callers are `A/take/GuardedPark.java:154` and `A/take/FinishEffect.java:93` |
| The tracker health counts every `RuntimeException` that is not an interrupt. | `PA/TrackerHealthTracker.java:183-197` |
| Both callers read the task once before the retry, to confirm the claim, and nothing catches a failure of that read. | `A/take/ClaimGuard.java:48-51`, `A/take/GuardedPark.java:145`, `A/take/FinishEffect.java:86`, `A/terminal/TerminalEffectDrive.java:61` |
| That read is `fetchTask`, which the adapter does not wrap as "unavailable". A `404` is "task gone", every other failed status is a plain failure, and an exhausted transport failure leaves as the client's own exception. | `GH/GithubIssueReader.java:33-38`, `GH/GithubTracker.java:91-93` |
| `scm-status` learns the end of a listing from the `total_count` of the body and reads no header. | `SC/status/ScmStatusReader.java:128-134` |
| A `403` with neither `retry-after` nor `x-ratelimit-remaining: 0` is judged no rate limit. The wait when no header names one is a constant of 60 seconds. | `GA/GithubRateLimit.java:59-68`, `:33` |
| The adapter factory receives the host's time on `create` only. The read probe and the foreign-repository check build a client from the secrets and the configuration alone. | `GH/GithubTrackerAdapterFactory.java:92`, `:190`, `:224`; `gnomish-plugin-api/src/main/java/com/github/oinsio/gnomish/app/TrackerAdapterFactory.java:107`, `:129` |
| A daemon loop takes two failures for the same failure when the class and the message are equal. | `logtext/src/main/java/com/github/oinsio/gnomish/logtext/FailureReason.java:31-35` |

What the code already does right, and what this design keeps:

- One client, one retry and one judgement of a rate limit exist (`GA/GithubRetryConfig.java`,
  `GA/GithubRateLimit.java`). The stable requirements "One first-party GitHub HTTP core serves
  the tracker and the built-ins" and "The GitHub core waits out a rate limit it was told about"
  of `plugin/github-plugin` stand unchanged.
- `ScmStatusReader` reads a rate limit as a value of its own and follows pages to a bound. The
  design generalises both readings.
- Where a `404` has a meaning, the caller already gives it one: a beat reports the claim gone
  (`GH/GithubHeartbeat.java:105`, `:136`), a delete counts as done
  (`GH/GithubStaleClaimRemoval.java:224`, `GH/GithubLabelOps.java:82`), `fetchTask` reports the
  task gone (`GH/GithubIssueReader.java:33`).
- An interrupt is a cancellation and never an outage. The guard's refusal and an outrun size
  bound leave the client as themselves (`GA/GithubHttpClient.java:172-177`).

### One finding of the review that the code does not confirm

The review said that a failed comment inside `claim` "is not retried" while a failed label
change is, so the retry works for part of `claim`. The classes do differ:
`GH/GithubLabelOps.java:57` throws an "unavailable" type and `GH/GithubClaimLease.java:171`
does not. But no caller retries a claim at all. `TerminalWriteRetry` has two callers, and both
are final writes. The class comment of `GH/GithubClaimException.java` says the difference is
deliberate, for a reason that holds only if a claim were ever handed to that retry. So the
difference has no effect on a retry today. Its effects are elsewhere: the same outage reads as
two classes in one operation, and a refused final write is repeated as an outage. Task 1.6
measures the first, and task 1.7 the second.

### What a failed guard read does today

An earlier draft of this change said that a revoked token is repeated for ten minutes. The code
says otherwise. `GuardedPark.deliver` and `FinishEffect.deliver` call `ClaimGuard.stillOurs`
first, and that is one `fetchTask`. It runs before `retry.confirm`, so the retry never sees it.

| What meets the guard read | Today |
|---|---|
| `401` (a revoked token), `403`, any other refusal | `GithubFeedQueryException`, a plain failure. `deliver` throws, `TerminalEffectDrive` does not catch, and the run ends in `ClaimedRunFailureDispatch`: an abort record, the breaker's count and a failure exit code. |
| `404` (a deleted issue) | `fetchTask` reports the task gone, the guard answers "not ours", and the write is skipped with the WARN of a lost claim. |
| A transport failure or a `5xx` that outlasts the retries of the core | The client's own exception or a plain failure, and the same crash arm. The same outage on the write one request later is repeated for ten minutes. |
| The read passes and the write is refused (a token that may read and not write, a marker comment answered `404`) | The write is repeated for ten minutes. This is the one case in which the ten minutes are spent. |

Task 1.7 measures the first and the last row.

### What GitHub documents, not measured here

No request was made to GitHub for this design. The facts below are taken from GitHub's public
REST documentation as known on 2026-12-23. Task group 1 puts them into the stand-in, and a check
against a real repository is an operator follow-up of the tasks.

- A listing returns at most 100 entries a page (`per_page`, default 30). A further page is
  asked with `page=<n>`. A response that has a further page carries a `Link` header with
  `rel="next"`.
- The comments of an issue are listed in ascending order of their id. The listing takes
  `since`, `per_page` and `page`, and no order parameter.
- A resource that is not there, and a resource the token may not see, are both answered `404`.
  An issue that was deleted is answered `410`.
- A rate limit is answered `403` or `429`. The primary limit sets `x-ratelimit-remaining: 0`
  and `x-ratelimit-reset`. A secondary limit may set `retry-after`, and it may set neither
  header. Its body then says that a secondary rate limit was exceeded, and GitHub asks the
  client to wait at least one minute. A `304` to a conditional request does not count against
  the primary limit.
- The listings of workflow runs, of the jobs of a run, of check runs and the combined status of
  a commit answer an object that carries `total_count` beside its entries. The listings of
  comments, of issues and of labels answer a bare array.
- GitHub asks a client to stop sending during a rate limit and warns that an integration that
  keeps going may be banned.

## Goals / Non-Goals

**Goals:** one reading of a GitHub answer, one reading of a rate limit with one stated policy for
each kind of caller, one reader of a listing, and one failure vocabulary at the tracker port.

**Non-Goals:** NG1 to NG13 of the proposal. This design changes no rule that turns a thread into
a fact, adds no retry loop, and adds no option.

## Domain model

The answer and the reader of listings are concepts of the conversation with GitHub, so they live
in `githubapi`. The two failure classes are part of the tracker port's language, so they live
beside the port in `gnomish-plugin-api`. The comments of an issue are the GitHub adapter's
medium for a task's thread, so their owner lives in `adapters/github`.

| Concept | Pattern | Why | Type |
|---|---|---|---|
| GitHub answer | Value object | What GitHub answered to one call. Two answers with the same content are the same answer. | new `GA/GithubAnswer.java` |
| Reply | Value object | The body and the headers of a successful response. | new `GA/GithubReply.java` |
| Rate limit | Value object | The time GitHub asked the client to wait. | `GA/RateLimit.java`, exists |
| Rate-limit hold | Domain service | "Until when no request may go out" belongs to the connection, not to one call. | new `GA/RateLimitHold.java` |
| Page bound | Value object | How many pages one read may ask for. | new `GA/PageBound.java` |
| Listing read | Value object | The pages a read obtained, and whether the listing ended or was cut. | new `GA/ListingRead.java` |
| Page end | Value object | How one listing tells that it has no further page: by the `Link` header or by its own count. | new `GA/PageEnd.java` |
| Guarded final write | Domain service | "Write the final record if the claim is still ours" is one operation of a run, not of a park or of a finish. | `A/take/TerminalWriteRetry.java`, exists, and gains the guard (D12) |
| Paged read | Domain service | Following pages belongs to no single listing. | new `GA/GithubPagedRead.java` |
| Issue comment | Value object | One comment of an issue as every rule of the adapter reads it. | new `GH/GithubComment.java` |
| Comments of an issue | Domain service | Listing, posting, editing and deleting the comments of one issue. | new `GH/GithubComments.java` |
| Tracker failure | The port's language | The two things a caller of the port can tell apart. | `PA/TrackerUnavailableException.java`, new `PA/TrackerRefusedException.java` |

The guarded final write is a concept of the run, so it lives in `application`. Every new term goes into `docs/glossary.md` as task 9.1.

## Decisions

**D1. One answer type, built by one reader of the status.**

*Context:* driven by FR1, FR3 and G3.

A new sealed type `GA/GithubAnswer.java` has five members:

- `Answered<T>(T value)`: GitHub did what was asked.
- `Absent<T>(int status)`: GitHub says no such thing exists or is visible to this credential.
  It carries the status, `404` or `410`, because three consumers print it in a sentence that a
  stable requirement holds (`SC/actions/GithubWorkflowRunPoll.java:144-159`,
  `GH/GithubLabelProvisioner.java:129-136`, `GH/GithubLabelAssessment.java:63-73`).
- `RateLimited<T>(int status, Duration wait, Instant until)`: GitHub asked the client to wait.
  `wait` is the time that is left when the answer is handed over, and `until` is the instant at
  which the wait ends (D4).
- `Refused<T>(int status, UntrustedText words, HttpHeaders headers)`: GitHub answered and said
  no. The words are the body of the refusal, minted as tracker text and cut to an excerpt.
- `Unavailable<T>(String why)`: the transport failed, or a server error outlasted the retries.

A new class `GA/GithubStatus.java` is the reader. It is the only code that compares the status
of a GitHub response with a number:

| Status | Answer |
|---|---|
| `2xx` | `Answered` |
| `304` to a conditional request with a cached body | `Answered`, with the cached body |
| `404`, `410` | `Absent` |
| `429`, or `403` with GitHub's rate-limit signal (`GA/GithubRateLimit.java`): `x-ratelimit-remaining: 0`, a `retry-after` header, or a body that names a secondary rate limit | `RateLimited` |
| `5xx` after the last attempt | `Unavailable` |
| every other status | `Refused` |
| no response: the transport failed on every attempt | `Unavailable` |

The value of `Answered` is a `GithubReply(String body, HttpHeaders headers)`. The reader of
listings reads a header of a success (D3), and the label assessment reads a header of a refusal
(the accepted permissions of a `403`, `GH/GithubLabelProvisioner.java:91-93`), which is why both
carry the headers.

The signatures change as follows. Today: `HttpResponse<String> send(HttpRequest.Builder)` and
`HttpResponse<String> sendTail(HttpRequest.Builder)` on `GithubHttpClient`, and
`ConditionalResult get(HttpRequest.Builder, String cacheKey)` and `getTail(...)` on
`GithubConditionalRequestCache`. After: each returns `GithubAnswer<GithubReply>`. The JDK's
`HttpResponse` no longer appears in a public signature of `githubapi`.
`GithubRetryConfig.retried` asks `GithubStatus` whether a response is a server error, so the
retry and the answer read one table. `GithubHttpException` stays inside `githubapi` as the
carrier across the retry seam and is no longer public.

`GithubStatus` has no clock. It reads the wait of a rate limit from `GithubRateLimit`, and the
client's hold (D4) turns that wait into the instant and builds the `RateLimited` member.

The ban on reading a status is a ban on the status of a GitHub response. The adapters keep
numbers of their own types: `Absent.status()` and `Refused.status()` are read to print a
sentence, never compared to choose a class.

*Rationale:* `ScmStatusReader` and `GithubFreshBody` already read a response into three or four
cases, each with its own table. One table makes a wrong comparison impossible to write in a new
place, and the return type keeps the status out of every caller.

*Alternatives rejected:* (0) No mechanism: each of the 17 files is fixed in place. A rate limit
keeps four readings, and the next call copies the nearest one, which is how the label read came
to call a rate limit a missing permission. (1) Exceptions in place of an answer: one exception
type for each of the four failed members, thrown by the client. It is the strongest alternative,
because most consumers do throw. It is rejected because `Absent` and `RateLimited` are outcomes
with a case in about half of the consumers (a beat, a delete, `fetchTask`, `scm-status`), and an
exception that is caught to continue hides the case from the compiler. (2) Keep
`HttpResponse` and add a method `classify()`: the status stays reachable, so nothing stops the
next comparison. (3) A general `HttpAnswer` in `httpegress`: the `http` check judges a status
against what the pipeline law declares, which is another rule (NG9), so the type would have one
consumer there and a table that is GitHub's.

**D2. A failed answer is a value inside the library and a thrown failure for a consumer that has
no case for it.**

*Context:* driven by FR2, NFR-O1, NFR-R2 and NFR-S1.

`GithubAnswer` has no accessor that returns a body, a boolean or an `Optional` on its own. A
consumer uses it one of two ways, as a consumer of `GitAnswer` and of `DockerAnswer` does:

- an exhaustive `switch` over the five members, for a consumer that has a case of its own
  (`Absent` on a beat, `RateLimited` in `scm-status`, the label assessment);
- `valueOr(Function<GithubAnswer<?>, RuntimeException>)`, which returns an `Optional<T>`: the
  value for `Answered`, empty for `Absent`, and what the function builds for the other three;
  and `requireOr(...)`, which returns the value and gives `Absent` to the function too.

The function is the consumer's one failure. In `adapters/github` it is the owner of D5. In
`adapters/scm` it is the failures the checks have today: the two of `github-actions` (D5), and
`ScmStatusReadException` of `scm-status`. `ScmStatusReader` builds that one for `Refused`, for
`Unavailable`, and for `Absent` on a listing where "not there" is no answer. The sentence names
the listing and the status, or why GitHub did not answer. `ScmStatusExecutor` turns it into a
failed result as today (`SC/status/ScmStatusExecutor.java:133-134`), so the catch of
`GithubHttpException` there has nothing left to catch. `RateLimited` keeps its own case in
`scm-status`: pending with the wait.

Three things stay thrown and are not members, because in each of them GitHub was not asked or
the call was cancelled, so there is no answer to read: `GithubCallInterruptedException` (an
interrupt), `EgressRefusedException` (the guard refused a hop) and `ExchangeLimitException` (the
answer outran the size bound). The stable requirements about them
(`tracker/tracker-port`, "An interrupted call is a cancellation, not an outage";
`tracker/github-tracker`, "An interrupt is not a transport failure") hold as they are.

No failure carries the token. `Refused` carries GitHub's words as `UntrustedText`, so they leave
only through the exits of that type.

*Alternatives rejected:* (0) No rule: an accessor `body()` that throws for a failed member. A
consumer then writes `answer.body()` and meets `Absent` as a crash where it meant a case.
(1) Fold the three thrown failures into `Refused` or `Unavailable`: the guard's refusal is the
operator's configuration and must never be retried or counted as a tracker outage, which is what
`Unavailable` would do to it.

**D3. One reader follows the pages of a listing, to its end or to a bound.**

*Context:* driven by FR6, NFR-P1 to NFR-P3, NFR-R4, NFR-S2 and NFR-S3.

A new class `GA/GithubPagedRead.java` reads a listing. A consumer gives it a path with its query,
a `PageBound` and a `PageEnd`. The reader adds `per_page=100` to the first request and
`page=<n>` to each further one, and it stops when the listing has ended or the bound is reached.

The reader is the one owner of "has this listing ended", and it knows two ways to learn it. A
new value `GA/PageEnd.java` names which one a listing uses:

- `PageEnd.byLink()`: the listing has a further page while the response carries a `Link` header
  with `rel="next"`. The reader reads the header for that one fact and never requests the URL
  in it: the next address is the same path with the next number, sent through the same admitted
  endpoint.
- `PageEnd.byCount(Function<String, PageCount> count)`: the collection states its own size. The
  consumer's function reads `PageCount(int listed, int total)` from a page body, because
  `githubapi` has no JSON library. The reader keeps the sum and stops when the sum reaches the
  total or a page lists nothing. This is the rule of `SC/status/ScmStatusReader.java:128-134`,
  moved as it is. The reader does not read the `Link` header for such a listing.

Which listing uses which is stated per endpoint in D7. A listing is counted where its endpoint
documents `total_count`, and linked where it answers a bare array.

The result is a `GithubAnswer<ListingRead>`. `ListingRead` is sealed: `Ended(List<GithubReply>
pages)` and `Cut(List<GithubReply> pages, PageBound bound)`. A consumer has to switch to reach
the pages, so it cannot take a cut listing for a whole one without writing that case. A page
that is not `Answered` ends the read with that page's answer, and the pages read before it are
dropped.

Each page is a conditional request under its own cache key, which is its path with the page
number, as `ScmStatusReader` keys its pages today. An unchanged page is a `304` and costs no
rate-limit budget.

`PageBound.DEFAULT` is ten pages, the bound `ScmStatusReader.MAX_PAGES` has today. A consumer
that needs only the first entries reads lazily: `GithubPagedRead.first(path, bound, end, enough)`
takes a predicate over the pages read so far and stops when it holds (the ready listing, D7).

`githubapi` has no JSON library, and this change adds none. The reader hands over page bodies,
and each consumer parses a page with the parser it has and joins the entries.

The loop of `SC/status/ScmStatusReader.java:118-137` is the first implementation of this rule,
and the tracker would be the second. `manual-sync-pairs.md` asks for the shared part in the
change that adds the second consumer, so `ScmStatusReader` moves onto the reader in this change.
It stops today by the `total_count` of the body, and it keeps doing so through
`PageEnd.byCount`. So it sends the requests it sends today, to GitHub and to a server such as
Gitea that the check also supports, whether or not that server sends a `Link` header. It keeps
the count for its report of unread entries.

*Rationale:* the bound and the "said when cut" exist once in the code base and are right. The
tracker needs the same thing at eleven places.

*Alternatives rejected:* (0) No reader, and no listing at all where one can be avoided: the
labels can be asked one by one (`GET .../labels/<name>`, five requests, `Absent` for a missing
one), which needs no pages. It is rejected for the labels because the stable requirement
"Read-only label probe" makes the probe the label listing, and it does not help the comments,
which have no other read. (1) Follow the URL of the `Link` header, as GitHub's guide suggests:
the factory would request an address a server chose. The guard would judge it, but the path and
the query would no longer be the factory's. (2) Stop when a page holds fewer than 100 entries:
it costs one empty request for a listing of exactly 100, 200 or 300 entries, and it reads a
server that caps a page lower as "ended". (3) Raise `per_page`: GitHub's ceiling is 100.
(4) One way to learn the end, the `Link` header, for every listing: it is the smaller reader.
It is rejected because `scm-status` reads up to ten pages by the count today, on GitHub and on
Gitea, and the header on its two listings is not documented. A context on a second page would
become "absent", and the check would wait to its timeout where it passes today.

**D4. A rate limit is read once, held by the connection, and met by one policy for each kind of
caller.**

*Context:* driven by FR3, FR4, FR5, NFR-R1 and UX1.

`GA/GithubRateLimit.java` stays the one judge of "is this a rate limit, and for how long".
`GithubStatus` asks it. The retry keeps waiting out a wait of at most 8 seconds inside one call.

`GithubRateLimit` gains one case. A `403` with neither `retry-after` nor
`x-ratelimit-remaining: 0` is a rate limit when its body names a secondary rate limit, which is
the form GitHub documents for a secondary limit that sets no header. `GithubRateLimit` reads
the body of a `403` for the words "secondary rate limit", case ignored, and nothing else of it.
The wait is its constant `DEFAULT_PAUSE` of 60 seconds (`GA/GithubRateLimit.java:33`), the
minute GitHub prescribes for that case. A `403` with none of the three signals stays a refusal.
Today such a response is repeated as an outage by a final write and usually passes. Without
this case it would become `Refused`, and the write would be deferred at once with a sentence
about a refusal.

A new class `GA/RateLimitHold.java` belongs to one `GithubHttpClient`. When the client is about
to hand a rate limit to its caller, the hold records the instant at which the wait ends, which
is its clock's instant plus the wait, and it builds the `RateLimited` answer from that instant.
A call made before that instant is answered `RateLimited` with the same instant and the time
left, and no request is sent. So the first answer and every held answer of one wait carry one
`until`. The hold makes no thread wait and has no timer: it is one instant, read at the start
of a call.

**Where the clock comes from.** The hold reads an `InstantSource` that the client receives. No
adapter may build a clock: `TimeSourceOwnerBoundarySpec` allows `InstantSource.system()` in
`ManualRunConfiguration` only. The client's public constructor is
`GithubHttpClient(AdmittedEndpoint endpoint, String token)` today
(`GA/GithubHttpClient.java:84`) and becomes
`GithubHttpClient(AdmittedEndpoint endpoint, String token, InstantSource clock)`. The
package-private seam `(AdmittedEndpoint, String, RetryConfig)` gains the same parameter. There
is one constructor shape, and no client without a hold. The five places that build a client
receive the clock as follows:

| Construction site | Today | After |
|---|---|---|
| The tracker, `GH/GithubTrackerAdapterFactory.java:125` through `GH/GithubTrackerAdapterFactorySupport.java:84` | `httpClientFor(config, token)` | `httpClientFor(config, token, clock)`. `create` already holds `context.timeEquipment().clock()` (`:92`) and passes it down. |
| The read probe, `GH/GithubTrackerAdapterFactory.java:224` | `probeRead(SecretsProvider, TrackerConfig)` | `probeRead(SecretsProvider, TrackerConfig, TimeEquipment)`. The host hands the equipment it holds (`A/TrackerWiring.java:204`, field at `:51`). |
| The foreign-repository check, `GH/GithubTrackerAdapterFactory.java:190` | `refuseForeignRef(SecretsProvider, TrackerConfig, TaskRef)` | `refuseForeignRef(SecretsProvider, TrackerConfig, TaskRef, TimeEquipment)`, from `A/TrackerWiring.java:195`. |
| `github-actions`, `SC/builtin/ScmBuiltIns.java:105` | `actions(connection, secrets, clock)` | Unchanged signature. It passes the `clock` it already receives. |
| `scm-status`, `SC/status/ScmStatusReader.java:84` | `ScmBuiltIns.statuses(connection, secrets)`, `ScmStatusReader.connect(connection, secrets)` | Both gain `InstantSource clock`. `B/BuiltInEntries.java:136` passes the clock it passes to `actions` at `:132`. |

The second and the third row change two default methods of the published
`TrackerAdapterFactory`. The old signatures are removed and not kept beside the new ones: a
kept overload would leave an adapter that overrides it compiling and never called. This is a
second break of the plugin API in this change, and it is declared with the first (D5).

One client is one admitted endpoint with one credential, held by one consumer. The tracker has
one, and each of the two checks has its own. Each learns of a rate limit from its own first
refused call. They are not joined, because the checks may use another credential, and a limit
belongs to a credential.

What each kind of caller does with `RateLimited`:

| Kind of caller | Files | Policy |
|---|---|---|
| A call of the tracker port | every operation of `GH/GithubTracker.java`, through the owner of D5 | Fails as `TrackerUnavailableException` that carries the wait. Its message names `until` and never the time left. |
| The retry of a final write | `A/take/TerminalWriteRetry.java`, for the guard read and the write alike (D12) | Sleeps the longer of its backoff and the wait. Gives the write up at once when the wait ends after its bound. |
| A daemon loop (feed, heartbeat, reaper, condition recorder) | callers of the port in `A/serve`, `A/lease`, `A/condition` | No code of its own. Its call fails as "unavailable", and its next call inside the wait sends nothing. Every failure of one wait has the same class and the same message, so the loop's repeat suppressor writes one line for the wait, as it does for an outage. |
| A verdict check with a pending form | `SC/status/ScmStatusReader.java`, `SC/status/ScmStatusResults.java` | Answers "pending" with the wait as its hint. Unchanged. |
| A verdict check without one | `SC/actions/GithubWorkflowRunPoll.java` | Answers CannotVerify at once, as today. The reason names the rate limit and the wait. |
| Startup provisioning | `GH/GithubLabelProvisioner.java` | Refuses startup. The sentence names the rate limit and the wait. |
| The read probe | `GH/GithubTrackerAdapterFactory.java` (`probeRead`), `B/doctor/TrackerReadProbe.java` | Answers "unavailable" with the wait (D5). |

*Rationale:* GitHub asks a client to stop during a rate limit. Five kinds of caller sit above
the client. A wait written into each of them is five places to keep in step, and a daemon loop
has no place for it. The connection is the one thing all of them pass.

*Alternatives rejected:* (0) No hold: each caller acts on the time it is given. The retry of a
final write can, and the daemon loops cannot without a schedule of their own, so the feed, the
heartbeat and the reaper would each keep sending at their interval. (1) Sleep inside the client
until the wait has passed: a call would block for up to an hour, with a slot held and a
heartbeat missed, and an interrupt would be the only way out. (2) A hold for the primary limit
only: a secondary limit is the one GitHub ties to a ban, and its wait is short. (3) A daemon
condition for the tracker, as the remote outage gate is for git: it is the right home for an
outage and a larger change (NG10). The hold does not stand in its way. (4) A message that names
the time left ("rate limited, 9 minutes left"): it reads well in one line. It is rejected
because the daemon loops take a failure with another message for another failure
(`FailureReason.of`), so each beat and each poll inside a wait of forty minutes would write its
own WARN, against the stable requirement "Repeated failures log edges, not floods" of
`observability/factory-logging`. (5) A client without a hold for the read probe and the
foreign-repository check, built by a second constructor with no clock: it is the strongest
alternative to the second API break, because each of the two builds a client for one read and
drops it, so a hold has nothing to hold there. It is rejected because a second constructor is a
second path that the next long-lived consumer can take, and it would need a list gate to stay
at two callers. One constructor needs none. (6) Leave a secondary limit without headers a
refusal and wait for the first report: the limit GitHub ties to creating content is the one a
final write meets, and a refusal there defers the write with a wrong sentence.

**D5. Two classes of tracker failure at the port, built by one owner in the adapter.**

*Context:* driven by FR10 to FR13, G4, NFR-O3 and UX4.

The port speaks two failure classes, both in `gnomish-plugin-api`:

- `PA/TrackerUnavailableException.java` exists. Its constructor is
  `TrackerUnavailableException(String message)` today. It gains
  `TrackerUnavailableException(String message, Duration retryAfter)` and the accessor
  `Optional<Duration> retryAfter()`. The time that is left lives in that accessor only. The
  message of a rate-limited failure names the instant at which the wait ends, in UTC to the
  second, so two failures of one wait are equal in class and message.
- A new `PA/TrackerRefusedException.java`: the tracker answered, and the answer is a refusal or
  cannot be read. It carries the tracker's words as `UntrustedText`.

"Unavailable" states a fact about the tracker. Whether a call is repeated is the caller's
policy. A claim is not repeated because no caller hands it to a retry, and that stays so.

A new class `GH/GithubTrackerFailure.java` is the adapter's one builder of both. It takes what
was asked (the operation and the issue or the repository) and a failed `GithubAnswer`, and it
builds:

| Answer | Failure |
|---|---|
| `Unavailable` | `TrackerUnavailableException` |
| `RateLimited` | `TrackerUnavailableException` with `retryAfter` set to `wait`, and a message that names `until` |
| `Refused` | `TrackerRefusedException` with the status and GitHub's words |
| `Absent`, where the operation has no outcome for it | `TrackerRefusedException`, "not found or not visible to this token", with the status `Absent` carries |
| `Answered` with a body the operation cannot read | `TrackerRefusedException`, naming what could not be read |
| `ListingRead.Cut` of a thread | `TrackerRefusedException`, naming the bound (D6) |

It is the function every consumer in `adapters/github` passes to `valueOr` and `requireOr`.

This decision deletes nine types. Their callers and duties today, from a grep of `GH`:

| Type | Thrown at | Caught at | Duty today | Carrier |
|---|---|---|---|---|
| `GithubTransport` (class) | wraps 12 port methods, `GH/GithubTracker.java:119-195` | | Turns an exhausted transport failure of a write into "unavailable". Eight port methods are not wrapped (`:86-102`, `:154-170`). | `Unavailable` of D1, for every operation. |
| `GithubTransportException` | `GH/GithubTransport.java:34`, `:50` | | The "unavailable" of the wrapper. Its message is minted as tracker text. | `GithubTrackerFailure`. The text keeps its family. |
| `GithubStateWriteException` | `GH/GithubCommentUpsert.java:79`, `:113`, `:124`; `GH/GithubConditions.java:80`; `GH/GithubIssues.java:77`, `:138`, `:145`; `GH/GithubStateWrites.java:187` | | "Unavailable" for every failed status and every unreadable body of a marker write. | `GithubTrackerFailure`, by the table above. |
| `GithubLabelOpsException` | `GH/GithubLabelOps.java:57`, `:85` | | The same, for a label change. | The same. |
| `GithubIndexRepairException` | `GH/GithubIndexRepair.java:102`, `:113` | | The same, for a repair. | The same. |
| `GithubFeedQueryException` | `GH/GithubAbortFactsReader.java:86`; `GH/GithubCommentParser.java:35`; `GH/GithubCommentThread.java:36`, `:54`; `GH/GithubFeedQuery.java:97`; `GH/GithubIssueDetailParser.java:38`; `GH/GithubIssueFeedParser.java:77`; `GH/GithubIssueJson.java:47`, `:58`, `:92`; `GH/GithubIssueReader.java:37`; `GH/GithubIssues.java:119`; `GH/GithubOpenQuery.java:99`, `:150`; `GH/GithubParkReason.java:49` | `GH/GithubCommentUpsert.java:75`, `GH/GithubIssues.java:76`, `:137`, each to throw a write type | A failed read and an unreadable body, as a plain failure. The three catches turn it into "unavailable" when the read is half of a write. | `GithubTrackerFailure`. The three converters go, because a read and a write now fail by the same table. |
| `GithubClaimException` | `GH/GithubClaimComment.java:74`; `GH/GithubClaimLease.java:117`, `:171`, `:199`, `:252`; `GH/GithubClaimWindow.java:119` | `GH/GithubClaimLease.java:188` | Two duties. An HTTP failure of a claim. And at `:117` the refusal to claim a condition issue, which is no failure of GitHub. The catch at `:188` deletes the claim comment the instance just posted, then rethrows. | The HTTP failures go to `GithubTrackerFailure`. The refusal at `:117` becomes an `IllegalArgumentException`, as a reference that names no task is in the in-memory adapter (`NoSuchTrackedTaskException`). The cleanup stays in `GithubClaimLease`: it deletes its comment before it throws for any failed answer of the verifying read. |
| `GithubHeartbeatException` | `GH/GithubHeartbeat.java:109`, `:140`, `:151`, `:156` | | A failed beat, as a plain failure. | `GithubTrackerFailure`. |
| `GithubStaleClaimException` | `GH/GithubStaleClaimRemoval.java:191`, `:227` | | A failed removal, as a plain failure. | `GithubTrackerFailure`. |

Three types stay, because a caller tells them apart or because they are not failures of a call:
`GithubForeignRepoException` (caught by name at `GH/GithubTrackerAdapterFactory.java:194` to
build the startup refusal), `GithubLabelProvisioningException` (the startup refusal of
provisioning) and `GithubTrackerConfigException` (a configuration error).

Three types of `githubapi` leave its public surface with D1. Their callers:

| Type | Read at | Carrier |
|---|---|---|
| `ConditionalResult`, `Fresh`, `NotModified` | `GH/GithubAbortFactsReader.java:82-84`, `GH/GithubFeedQuery.java:89-102`, `GH/GithubIssues.java:115-117`, `GH/GithubIssueReader.java:29-32`, `GH/GithubOpenQuery.java:95-97`, `:146-148`, `SC/status/ScmStatusReader.java:140-146`, `SC/actions/GithubFreshBody.java:38-49` | `Answered` carries the body of either. The status and the rate limit are members. No production caller reads `eTag()`. |
| `GithubHttpException` | caught at `GH/GithubClaimLease.java:188`, `:227`, `GH/GithubTransport.java:33`, `:49`, `SC/status/ScmStatusExecutor.java:133`, `SC/actions/GithubWorkflowRunPoll.java:114` | `Unavailable`. |
| `SC/actions/GithubFreshBody.java` (class of `adapters/scm`) | called at `SC/actions/GithubWorkflowRunQuery.java:79`, `SC/actions/GithubWorkflowJobsFetcher.java:65`, `:90` | Its two failures stay, built from the answer: `GithubWorkflowRunInfrastructureException` for `Unavailable` and `RateLimited`, `GithubWorkflowRunUnverifiableException` for `Refused` and `Absent`. |

The consumers of the two classes change as follows.

`A/take/TerminalWriteRetry.java`: `confirm(Runnable write)` returns the enum
`Result { CONFIRMED, DEFERRED }` today. After, its one public operation returns a sealed result
with four members: `Confirmed`, `ClaimLost`, `Deferred` and
`Refused(TrackerRefusedException cause)`. D12 states the operation and its signature. For an
unavailable tracker with a `retryAfter` it sleeps the longer of the backoff and that time, and
returns `Deferred` at once when that time ends after the deadline. Its two callers,
`A/take/GuardedPark.java:144-166` and `A/take/FinishEffect.java:85-102`, log one ERROR for
`Refused` with a new catalog code each and the tracker's words, and return what they return
for `Deferred`. So the outcome stays on
the branch, and the resume reconciles it, as after a write that was given up.

`PA/TrackerHealthTracker.java`: counts a failure when the call threw one of the two classes and
the thread is not interrupted. Any other exception is rethrown and changes neither the count nor
the time of the last success.

`PA/TrackerReadVerdict.java` is a sealed interface with `NotApplicable`, `ReadConfirmed`,
`Refused` and `Malformed`. It gains `Unavailable(String cause, Optional<Duration> retryAfter)`.
`B/doctor/TrackerReadProbe.java:71-83` gains the case: `fail`, the cause, the wait, and the
advice to repeat the probe.

The two additions to the port and the new member of the sealed interface are a surface change of
`gnomish-plugin-api`. A new permitted type breaks an exhaustive switch of a third-party caller.
The two methods of `TrackerAdapterFactory` that gain the time equipment (D4) break an adapter
that overrides either. So the API takes one minor version for both breaks and its baseline is
regenerated, as the stable requirement "Surface growth is additive and re-baselined" of
`plugin/plugin-api-contract` asks for a break before 1.0. The build script's comment
(`gnomish-plugin-api/build.gradle:35-39`) asks for a row in the table "Versioning" of
`gnomish-plugin-api/README.md` for every bump, and the surface table of that file lists the
port's types. Task 5.3 writes both. The version follows the one-version rule of the series
(design D16 of `model-task-coordination`): the published interface breaks once for the
series, and its version is raised once. The first change of the series that reaches its task
of closing the published interface raises the version and writes the row in the table
"Versioning". A later change of the series reads the newest row of that table. When the row
names a change of this series, it raises nothing and adds its breaks to that row and to the
comment of the build script.

*Rationale:* a search of `application`, `bootstrap` and `adapters` finds one place that reads
the class of a tracker failure, `TerminalWriteRetry.java:67`, and one that counts failures. No
caller names any of the adapter's own types. Two classes are what the callers tell apart.

*Alternatives rejected:* (0) No port types beyond the one that exists: every failure of GitHub
is "unavailable". That is today's state for a write, and it is why a token that may not write
holds a slot for ten minutes. (1) Three classes, with "the answer cannot be read" apart from "refused": it is
the strongest alternative, because the doctor already tells the two apart
(`TrackerReadVerdict.Malformed`). It is rejected for the port's failures because no caller of an
operation would act differently on it. The message says which it was. (2) Keep the adapter's
types as subclasses of the two port types: nothing reads them, and each keeps a sentence
template that the owner now builds from the subject. (3) Count every exception in the tracker
health, as today: a claim on a condition issue and a reference to an unknown task then show as
an outage of the tracker on the dashboard.

**D6. The comments of an issue have one owner, and a thread that was cut is no thread.**

*Context:* driven by FR7, FR8, NFR-O2, UX2 and UX3. This is the part the sibling
`model-task-coordination` builds on.

A new class `GH/GithubComments.java` owns the four calls about the comments of one issue:

- `list(GithubTaskId)` reads the whole thread through `GithubPagedRead` and parses it once into
  `List<GithubComment>`. `GithubComment` is `(long id, String body, Instant createdAt, Instant
  updatedAt)`, the union of what the four parsers read today.
- `post`, `edit` and `delete` are the calls written twice each today
  (`GH/GithubClaimLease.java:163-174` and `GH/GithubCommentUpsert.java:91-98`;
  `GH/GithubHeartbeat.java:128-134` and `GH/GithubCommentUpsert.java:100-108`;
  `GH/GithubClaimLease.java:217-230` and `GH/GithubStaleClaimRemoval.java:218-229`). Each returns
  a `GithubAnswer`, and each caller keeps its own policy for it: the claim logs a delete that
  failed, and the reaper throws for it.

`list` returns a `GithubAnswer<List<GithubComment>>`. A listing that was cut at the bound is not
a longer case of a thread. The owner turns `ListingRead.Cut` into a failure of its own kind, and
a consumer reaches the comments only for `Ended`. What each consumer does with a cut thread:

| Consumer | A thread that was cut |
|---|---|
| An operation on one task: `claim`, `fetchTask`, `collectDecisions`, a marker write, a beat, a stale-claim removal, an index repair | Fails as `TrackerRefusedException` that names the issue and the bound. A claim deletes the comment it posted first, as for any failed verifying read. |
| `listReady`, `listOpen` | Leaves that task out and logs one WARN with a new catalog code, through a repeat suppressor keyed by the issue. |

The parsers stop reading JSON. `GithubClaimComment.parse`, `GithubClaimWindow.of`,
`GithubCommentParser.parseMarkers` and `GithubDecisions` take `List<GithubComment>`.
`GithubCommentThread` and its `RawComment` are deleted: their callers are
`GH/GithubCommentUpsert.java:44`, `:74` and `GH/GithubDecisions.java:38`, `:46`, their one duty
is the fetch and the parse into id, body and creation time, and `GithubComments.list` carries
it. The cache key `comments:<owner>/<repo>#<n>` is spelled twice today
(`GH/GithubAbortFactsReader.java:81`, `GH/GithubOpenQuery.java:145`) and five listing sites use
no cache. After this change every read of a thread is conditional, under the reader's key for
each page.

**What this gives `model-task-coordination`, and what it leaves.** The model of a thread needs
three things from the adapter, and gets them here: the whole thread or a typed reason why there
is none, in GitHub's order, as one comment type with the id, the body and both times. The
question of scope item 5 is whether closing the difference between `fetchTask` and the listings
is a small consequence of one reader. It is not, and this change does not close it. The two
differ in the rule, not in the read: `GithubCommentBoundary` orders `CLAIM` and `ABORT` markers
by their own timestamp, and `GithubTrackerFacts` orders claims by comment id after the last of
four boundary kinds by position. Choosing one of them is a decision about tenure, which is the
subject of the sibling (NG1). After this change both rules read the same list.

*Rationale:* seven sites must change to read pages. Writing the paged read once and handing out
one list is less work than writing it seven times, and it is the only way the four parsers can
see more than one page without each learning to join pages.

*Alternatives rejected:* (0) No owner: each of the seven sites calls `GithubPagedRead` and joins
the bodies. The four parsers each take a list of bodies, and the path stays spelled seven
times. (1) Read a cut thread as far as it goes: the facts would be those of the oldest thousand
comments, which is the fault this change removes, moved from 100 to 1000. (2) Fail the whole
listing for one cut thread: one issue with a thousand comments, which any user of the
repository can produce, would stop the feed for every task. (3) Read the thread before the
claim writes anything, so that a cut thread leaves no label behind: one more request on every
claim (NFR-P1). The listings already keep such a task away from `serve`, and `take <ref>`
fetches first.

**D7. Listings of issues, labels, runs and jobs go through the reader, and each says what a cut
means.**

*Context:* driven by FR9, NFR-P3 and M1.

A new class `GH/GithubIssueListing.java` owns "the open issues that wear a label", which is
spelled at three places and parsed by two parsers into the twin types `IssueRef` and
`GithubIssueEntry`. It reads through `GithubPagedRead` and parses each page with
`GithubIssueJson` into `GithubIssueEntry`. `GithubIssueFeedParser` and `IssueRef` are deleted.
Their callers are `GH/GithubFeedQuery.java:105-107` and `GH/GithubOpenQuery.java:81-129`. Their
one duty is the parse of the listing into the number, the title and the label names of each
issue, with pull requests left out. `GithubIssueJson.entries` does the same, and
`GithubIssueEntry` carries those three and the body, the texts as untrusted tracker text.

| Listing | Consumer | Ends by | Reads | A listing that was cut |
|---|---|---|---|---|
| Comments of an issue (D6) | `GH/GithubComments.java` | `Link` | All pages | No thread (D6). |
| Ready issues | `GH/GithubFeedQuery.java` | `Link` | Lazily: pages until `limit` tasks are held | Returns what it read and logs one WARN. The feed asks for few tasks, so the bound is not met in practice. |
| Open issues by state label | `GH/GithubOpenQuery.java` | `Link` | All pages | Returns what it read and logs one WARN that names the listing and the bound. |
| Condition issues | `GH/GithubIssues.java` | `Link` | All pages | The same. |
| Labels of the repository | `GH/GithubLabelProvisioner.java` | `Link` | All pages | A configured label among those read counts as present. One that is not among them cannot be judged, so provisioning refuses startup and names the bound, and the probe answers `Malformed` with that cause. No label is created. |
| Runs of a workflow at a commit | `SC/actions/GithubWorkflowRunQuery.java` | Count (`total_count`) | All pages | A matching run among those read is used. With none, the poll answers CannotVerify and names the bound. |
| Jobs of a run | `SC/actions/GithubWorkflowJobsFetcher.java` | Count (`total_count`) | All pages | The findings of the jobs read, and one finding that names the bound. |
| Statuses and check runs of a commit | `SC/status/ScmStatusReader.java` | Count (`total_count`), as today | All pages | As today: the count of unread reports is named beside an absent context. |

The three listings of the tracker and the comments answer a bare array, so the `Link` header is
their only end signal. The two listings of `github-actions` and the two of `scm-status` answer
an object with `total_count`, so the count is used, and none of the four depends on a header
that the documentation of its endpoint does not promise. `scm-status` is therefore no worse than
today on any platform it reads: it sends the same requests and stops by the same test.

The stable requirement "Read-only label probe" says the probe makes "the label listing request
alone". A repository with more than a hundred labels now costs the probe one request for each
further page of that listing. Those are requests of the same listing, the probe still writes
nothing, and the requirement's scenario holds for its repository. The requirement is not
modified.

*Alternatives rejected:* (0) No change for the listings that are short in practice (labels,
runs): the label listing is the one whose first page already misleads, with a wrong sentence at
startup, and a gate that allows `per_page` in three files would allow the fourth.
(1) Read every listing lazily: only the ready listing has a consumer that knows when it has
enough.

**D8. The stand-in serves pages, and every consequence is shown red before its fix.**

*Context:* driven by M4 and Q3.

The GitHub adapter is tested against two stand-ins. `GithubIssueStandIn` with
`FixtureGithubTransformer` (test fixtures of `adapters/github`) serves a repository's issues,
comments and labels from a registry over WireMock, and wires the real `GithubTracker` to it. It
is what the port's contract suite runs against. Specs of one class stub WireMock directly.
Every server is opened through `LoopbackWireMock`.

`FixtureGithubTransformer` answers a comment listing with every comment in one response
(`listCommentsResponse`), so no spec can see the first-page fault today. Task 1.1 makes it page
as GitHub documents: at most `per_page` entries, 30 when the request names none, the entries of
`page=<n>`, and a `Link` header with `rel="next"` while entries remain. The same for the issue
listing. The existing specs ask for `per_page=100` and seed fewer comments, so they see no
difference.

Group 1 then writes one red spec for each consequence of the proposal, on that stand-in, before
any production file changes. A consequence that its spec refutes ends that part of the work, and
the task records the measurement.

*Alternatives rejected:* (0) No change to the stand-in, and stubs for each page in each spec: the
contract suite could not hold FR14, and each spec would describe GitHub's paging again.
(1) Recorded answers of the real API: this proposal makes no request to GitHub, and the paging
of a listing is fully described by three documented facts.

**D9. The owners are held by the return type, and by one architecture spec where a type cannot
hold them.**

*Context:* driven by FR15 and G5.

The return type of D1 keeps the status out of `adapters/github` and `adapters/scm`: nothing they
can call returns an `HttpResponse`. A new architecture spec `GithubAnswerBoundarySpec` in
`bootstrap`, in the form of `TaskBranchRefsGateSpec`, holds what the type cannot. It scans the
production sources of `adapters/github` and `adapters/scm` with comments stripped:

1. No file imports `java.net.http.HttpResponse`. The ban is on the status of a GitHub
   response, not on a number an adapter's own type carries. After this change the text
   `statusCode()` stands at four places of `adapters/scm` and at none of `adapters/github`. The
   four are listed with their reason, and a fifth fails the spec: the accessors declared by
   `GithubWorkflowRunUnverifiableException` (`:31`) and
   `GithubWorkflowRunInfrastructureException` (`:25`), the call on the first at
   `SC/actions/GithubWorkflowRunPoll.java:117`, and the call on the check's own
   `ScmStatusRead.RateLimited` at `SC/status/ScmStatusResults.java:97`. The two readers of a
   response's status that exist today, `SC/status/ScmStatusReader.java:147` and
   `SC/actions/GithubFreshBody.java:50`, are gone.
2. No file spells `per_page` or `page=`.
3. The literal path of an issue's comments appears in `GithubComments` only, and the query
   `state=open&labels=` in `GithubIssueListing` only.
4. The exception types declared in `adapters/github` are exactly the three of D5, compared for
   equality so that a stale entry fails too.
5. `new TrackerUnavailableException(` and `new TrackerRefusedException(` appear in
   `GithubTrackerFailure` only.

The spec carries a seeded intruder for each list, as the other owner gates of `bootstrap` do.

One existing gate changes with D1. `RawCaptureGateSpec` holds a list of the files that read an
HTTP response body, `RawCaptureOwners.CAPTURE_OWNERS`
(`bootstrap/src/test/groovy/com/github/oinsio/gnomish/testsupport/RawCaptureOwners.groovy:63-99`),
and it fails for a listed file that no longer reads one. Ten files of `adapters/github` are on
it: `GithubClaimLease`, `GithubCommentThread`, `GithubCommentUpsert`, `GithubForeignRepoCheck`,
`GithubHeartbeat`, `GithubIndexRepair`, `GithubIssues`, `GithubLabelProvisioner`,
`GithubStaleClaimRemoval` and `GithubStateWrites`. After D1 none of them sees an
`HttpResponse`, and one is deleted. Task 10.2 removes the ten entries and adds the file of
`githubapi` that now reads the body into a `GithubReply` or into the words of a `Refused`, with
the family it mints. The per-task checks do not run this spec, so the list is brought in step
in one task, before the root `check`.

*Alternatives rejected:* (0) No gate, the type is enough: the type holds list 1 and none of the
others. (1) A grep in a build script: the project's owner gates are specs in `bootstrap`, which
run in `check` and name the file.

**D10. Sync surfaces.**

The change touches no declared pair, removes one undeclared duplication, and adds no parallel
implementation.

- **The three answer types.** `GitAnswer` (`gitobjects`), `DockerAnswer` (`sandbox/docker`) and
  `GithubAnswer` (`githubapi`) are three types with one vocabulary: the member names `Answered`,
  `Absent`, `Refused` and `Unavailable` are those of `DockerAnswer`, and the accessor `valueOr`
  is that of both siblings. They are not made one type, and they are not declared a pair.
  `manual-sync-pairs.md` asks for a shared abstraction when one rule is implemented a second
  time. The one rule the git and the docker answer share is "a process that did not run to its
  own exit answers nothing", and `own-sandbox-box` gives it one owner in `subprocess`. An HTTP
  call has no process, so this change implements that rule nowhere. What `GithubAnswer` reads
  (a status, a header, a transport failure) has no counterpart in the other two, and
  `RateLimited` exists only here.

  Rejected: one generic answer type below all three. It is the strongest alternative, since a
  reader of the code would meet one type. `githubapi` reaches `domain` and `httpegress`, and
  `gitobjects` reaches `subprocess`. A type all three can see needs a new leaf below `gitobjects`
  or a new edge from it, and the owner's constraint keeps the git library free of new
  dependencies. The type would also be four names with nothing behind them. Rejected too: a
  declared pair. No rule is kept in step between the ends, so there is nothing for a marker to
  state.
- **The paged read.** `ScmStatusReader` holds the first implementation of "follow the pages to a
  bound and say what was left". This change would add the second, so it extracts the shared
  reader into `githubapi` and moves `ScmStatusReader` onto it (D3). No pair is left.
- **The reading of a status.** `GithubFreshBody`, `ScmStatusReader.classify` and 15 files of the
  tracker each read a status. They collapse into `GithubStatus` (D1). No pair is left.
- **`ClaimLeases` and `GithubIndexRepair`** are a declared pair on the phrase of the repair
  marker (`docs/sync-pair-registry.md`). `GithubIndexRepair` changes how it reads its two
  requests, and its `observedShape` is not edited. No mirrored edit is needed.
- **The in-memory adapter and the GitHub adapter** each hold about twelve rules that turn a
  thread into facts. That is an undeclared pair, and it is the subject of
  `model-task-coordination` (NG1). This change adds no rule to either end. Of what it does add,
  the in-memory adapter mirrors nothing: it makes no call, so it has no status, no page and no
  rate limit, and its own failures are mistakes of the caller, which the tracker health no
  longer counts (D5). The one rule both adapters must hold is "the facts of a task do not depend
  on the length of its thread", and it is held by the shared contract suite (FR14), not by a
  second implementation.
- **The stand-in and GitHub.** `FixtureGithubTransformer` imitates an external contract. It is a
  test double, not a second implementation of a rule of the factory, so it is no pair. Its class
  comment names the three documented facts it serves (task 1.1).
- `EgressEntries` and `EgressGuardConfig` are not touched (NG7).

**D11. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `GA/GithubStatus.java` | What GitHub answered, `GithubAnswer<GithubReply>` | A response, or the failure of the transport. No clock. | Through `GithubHttpClient` and `GithubConditionalRequestCache`: `GH/GithubComments.java`, `GH/GithubIssueListing.java`, `GH/GithubIssueReader.java`, `GH/GithubIssues.java`, `GH/GithubLabelOps.java`, `GH/GithubLabelProvisioner.java`, `GH/GithubForeignRepoCheck.java`, `GH/GithubIndexRepair.java`, `GH/GithubStateWrites.java`, `SC/status/ScmStatusReader.java`, `SC/actions/GithubWorkflowRunQuery.java`, `SC/actions/GithubWorkflowJobsFetcher.java`, `GA/GithubPagedRead.java`, `GA/GithubRetryConfig.java`. | `HttpResponse<String>` as the return type of `send` and `sendTail`, `ConditionalResult` with `Fresh` and `NotModified`, the public `GithubHttpException`, every `statusCode()` comparison in `GH` and `SC`, `SC/actions/GithubFreshBody.java`, `ScmStatusReader.classify`. No exemption. | The return type. `GithubAnswerBoundarySpec`, list 1. |
| `GA/GithubRateLimit.java` with `GA/RateLimitHold.java` | That GitHub asked for a wait and until when, `GithubAnswer.RateLimited` | The response's status and headers, the body of a `403`, and a clock for the hold, handed to the client by its constructor (D4). | `GA/GithubStatus.java`, `GA/GithubRetryConfig.java`, `GA/GithubHttpClient.java`; read as a member by `GH/GithubTrackerFailure.java`, `GH/GithubLabelProvisioner.java`, `SC/status/ScmStatusReader.java`, `SC/actions/GithubWorkflowRunPoll.java`. | `Fresh.rateLimit()` and its two readers (`SC/actions/GithubFreshBody.java:51`, `SC/status/ScmStatusReader.java:148`), and the cause "token lacks write access" for a rate-limited status. No exemption. | The member type: a consumer cannot reach a body without a case for `RateLimited`. |
| `GA/GithubPagedRead.java` | The pages of a listing and how the read ended, `GithubAnswer<ListingRead>` | A client, its conditional-request cache, and the `PageEnd` of the listing. | `GH/GithubComments.java`, `GH/GithubIssueListing.java`, `GH/GithubLabelProvisioner.java`, `SC/status/ScmStatusReader.java`, `SC/actions/GithubWorkflowRunQuery.java`, `SC/actions/GithubWorkflowJobsFetcher.java`. | The literal `per_page=100` at fourteen places and the page loop of `SC/status/ScmStatusReader.java:118-137` with its end test (`:131`). No exemption. | `GithubAnswerBoundarySpec`, list 2. `ListingRead` is sealed, so a cut listing needs a case. |
| `GH/GithubComments.java` | The comments of one issue, `GithubAnswer<List<GithubComment>>` | A client. No claim. | `GH/GithubAbortFactsReader.java`, `GH/GithubClaimLease.java`, `GH/GithubCommentUpsert.java`, `GH/GithubDecisions.java`, `GH/GithubFeedQuery.java`, `GH/GithubHeartbeat.java`, `GH/GithubIndexRepair.java`, `GH/GithubOpenQuery.java`, `GH/GithubStaleClaimRemoval.java`, `GH/GithubTaskFetcher.java`. | The seven listing sites, the JSON reading of `GithubClaimComment.parse`, `GithubClaimWindow.parse`, `GithubCommentParser.parseMarkers` and `GithubCommentThread.parse`, `GithubCommentThread` itself, the two copies each of post, edit and delete, and the two copies of `readCommentId`. No exemption. | The parameter type `List<GithubComment>` of the parsers. `GithubAnswerBoundarySpec`, list 3. |
| `GH/GithubIssueListing.java` | The open issues that wear a label, `GithubAnswer<ListingRead>` parsed into `GithubIssueEntry` | A client. | `GH/GithubFeedQuery.java`, `GH/GithubOpenQuery.java`, `GH/GithubIssues.java`. | The three spellings of the listing path, `GH/GithubIssueFeedParser.java` and its `IssueRef`. No exemption. | `GithubAnswerBoundarySpec`, list 3. |
| `GH/GithubTrackerFailure.java` | The class of a failed tracker call, `TrackerUnavailableException` or `TrackerRefusedException` | A failed answer and what was asked. | `GH/GithubAbortFactsReader.java`, `GH/GithubClaimLease.java`, `GH/GithubCommentUpsert.java`, `GH/GithubConditions.java`, `GH/GithubDecisions.java`, `GH/GithubFeedQuery.java`, `GH/GithubHeartbeat.java`, `GH/GithubIndexRepair.java`, `GH/GithubIssueReader.java`, `GH/GithubIssues.java`, `GH/GithubLabelOps.java`, `GH/GithubOpenQuery.java`, `GH/GithubStaleClaimRemoval.java`, `GH/GithubStateWrites.java`, `GH/GithubTaskFetcher.java`, and the parsers `GH/GithubIssueDetailParser.java`, `GH/GithubIssueJson.java`, `GH/GithubParkReason.java`, `GH/GithubClaimComment.java`, `GH/GithubClaimWindow.java`, `GH/GithubCommentParser.java`. | The eight failure types and `GithubTransport` of D5, and the three catches that convert a read failure into a write failure. Exemptions: `GH/GithubLabelProvisioner.java` and `GH/GithubForeignRepoCheck.java` build the startup refusals D5 keeps, from the same answer. | `GithubAnswerBoundarySpec`, lists 4 and 5. |
| `A/take/TerminalWriteRetry.java` | How "write the final record if the claim is still ours" ended: landed, skipped for a lost claim, given up or refused, a sealed result (D12) | The time equipment, and for each call the tracker, the task and the instance. | `A/take/GuardedPark.java`, `A/take/FinishEffect.java`. | The enum `Result` with two values, the retry of a refusal, `A/take/ClaimGuard.java`, and the guard read that stands before the retry in both callers. No exemption. | The type: the guard is a private method of the owner and `ClaimGuard` is deleted, so no caller can read the guard apart from the write, and the owner has no operation that writes without it. The sealed return type: both callers switch with no default. |

One row claims that two readers see one fact: the class the retry of a final write acts on and
the class the tracker health counts. The identity spec is `TrackerFailureClassIdentitySpec` in
`adapters/github`: for each request of each operation of the real `GithubTracker` on the
stand-in, behind a `TrackerHealthTracker`, it answers that one request with a server error and
then with a refusal. It asserts that the operation throws `TrackerUnavailableException` and then
`TrackerRefusedException`, and that the health count grew by one each time.

**D12. The guard read and the final write are one operation, owned by the retry.**

*Context:* driven by FR16, FR11, FR5 and UX4. The table "What a failed guard read does today"
above is the evidence.

To a caller, a park or a finish is "write the final record if the claim is still ours". Today
that is two steps with two sets of failure classes: the guard read fails into the crash arm,
and the write fails into the retry. After this change it is one operation of
`A/take/TerminalWriteRetry.java`:

- Today: `Result confirm(Runnable write)`, and `ClaimGuard.stillOurs(Tracker, TaskRef,
  InstanceId)` called by each caller before it.
- After: `Result guarded(Tracker tracker, TaskRef ref, InstanceId instanceId, Runnable write)`.
  `confirm` and the public `ClaimGuard` are gone. The guard is a private method of the owner.

One attempt is the guard read followed by the write, and the retry wraps the whole attempt. So
the read and the write have the same failure classes and the same results:

| What meets the guard read or the write | Result |
|---|---|
| The guard answers that the claim is another's, or that the task is gone | `ClaimLost`. Nothing is written. The caller logs its WARN of a skipped write, as today. |
| The tracker is unavailable | The attempt is repeated under the bound, then `Deferred`. |
| The tracker is rate limited, or the connection is held (D4) | The retry sleeps the longer of its backoff and the wait, or returns `Deferred` at once when the wait ends after the bound. |
| The tracker refuses, or the thread of the task was cut at the bound (D6) | `Refused` with the tracker's words. One attempt. |
| An interrupt, a refusal of the egress guard, an outrun size bound, a defect | Thrown as today. None of them is a failure of the tracker (D2). |

The guard is read again on every attempt. A claim that was lost while the retry waited is then
seen before the write and not after it. The cost is one conditional request for each repeat.

The crash arm is not changed and gains no outcome (NG3). It is no longer reached for a tracker
that refused, was down or asked for a wait during the guard read, so no abort record is written
for any of them and the breaker does not count them.

`GuardedPark.observeAtTarget` and `FinishEffect.observeAtTarget` already catch every failure of
their own read and answer "undetermined" (`A/take/GuardedPark.java:129-141`,
`A/take/FinishEffect.java:65-82`). They are not changed.

*Rationale:* the two callers hold the same two lines today, and the fault is in their order.
One owner states the order once, and the next final write cannot put the read outside the
retry.

*Alternatives rejected:* (0) No mechanism: each caller catches the two port failures around its
own guard read and maps them to its deferred result. It is two more copies of a rule the retry
already owns, and the wait of a rate limit would be ignored on the read. (1) A new class beside
the retry that calls the guard and then `confirm`: it is the strongest alternative, because it
keeps the retry a plain retry. It is rejected because `confirm` would stay callable, and the
retry is handed through ten files of `application` as a parameter, so only a list gate could
keep the new class its one caller. With the guard inside the retry the type holds it. (2) Read
the guard once, before the first attempt, inside the owner: a claim lost during a ten-minute
wait would be written over. (3) Leave the guard read to the crash arm and only correct the
example: the change would then promise "reported at once" (UX4) for a revoked token and deliver
an abort record.

## Risks / Trade-offs

- [The consequences are derived from the code and were not reproduced.] → Task group 1 writes a
  red spec for each before its fix. A consequence that the spec refutes ends that part of the
  work, and the task records the measurement.
- [GitHub's paging and rate-limit behaviour are documented and were not measured.] → The
  stand-in holds the documented facts in one place. The reader depends on the `page` parameter
  and on one of two end signals. For the three linked listings (comments, issues, labels) a
  missing `Link` header would stop the read after one page, which is what those three do today
  and no worse. The four counted listings do not depend on the header: `scm-status` keeps the
  end test it has, and the runs and the jobs read one page today. The operator follow-up of the
  tasks checks the header on a real repository.
- [A long thread costs more requests.] A thread of 250 comments costs three conditional requests
  for each read in place of one. → Unchanged pages are `304` and cost no budget. The bound caps
  one read at ten requests. NG11 names the cheaper read and when to take it up.
- [A thread of more than a thousand comments stops the factory for that task.] → It is reported
  once and holds up no other task (UX3). Q2 of the proposal leaves the bound to the owner.
- [A claim that meets a cut thread leaves the working label behind.] The claim moves the label
  before it reads the thread. When the read is cut, the comment is deleted and the label stays,
  and the open listing leaves the task out, so the sweep does not repair it. → It needs a thread
  that grew past the bound between the listing and the claim. The WARN of the open listing names
  the issue on every roll-up, and a human moves the label. Reading before writing would cost
  every claim a request (D6, alternative 3).
- [The hold stops reads during a secondary limit on writes.] A secondary limit is tied to a kind
  of request, and the hold stops every request of the connection for its wait. → That wait is
  short, and GitHub asks for exactly this. The heartbeat is the call that matters: it fails as
  "unavailable" during the hold, as it does today when GitHub refuses it. The guard read of a
  final write meets the hold too, and D12 makes it wait or defer as the write does.
- [A refused final write is no longer repeated.] A refusal that would have passed within ten
  minutes (a token rotated in place) now defers the write at once. → The outcome is on the
  branch, and the next resume completes it. The operator reads GitHub's words at once instead of
  after ten minutes.
- [A third-party adapter that throws its own exception type for an outage is no longer counted
  by the tracker health.] → No such adapter exists. The author guide states the two classes as
  an obligation (task 9.2), and the contract suite cannot check it for an adapter with no
  remote.
- [The plugin API takes a breaking minor version.] → It is inside the 0.x line, the build script
  names the break, and the baseline is regenerated in the same commit.
- [Two more clocks.] `GithubHttpClient` gains a clock for the hold. → It is the host's clock at
  every construction site (D4), and the specs of the hold use the virtual clock.
- [A second break of the plugin API.] `probeRead` and `refuseForeignRef` gain a parameter. An
  adapter that overrides either does not compile against the new version. → No third-party
  adapter exists. The break is declared in the proposal, in the build script and in the README
  row, and the old signatures are removed so that a stale override cannot be skipped unnoticed.
- [The words of a secondary rate limit are GitHub's and may change.] → A `403` whose body no
  longer holds them falls back to `Refused`, which reports GitHub's words at ERROR, so the
  change of wording is visible in the first such line. The words are one constant of
  `GithubRateLimit`.
- [A body that only quotes the words is read as a rate limit.] A `403` that refuses for another
  reason and mentions a secondary rate limit in its text would be waited out for a minute. → The
  cost is one minute and a retry, and the refusal then shows on the next attempt.
- [The guard is read on every repeat of a final write.] → One conditional request for each
  repeat, at most one a minute once the backoff has grown.

## Migration Plan

No file, label, marker or wire format changes, and no data is migrated. The change lands in the
order of the task groups, and each group leaves its modules compiling and their specs green.
Rollback is a revert of the change.

## Open Questions

None that changes the specs or the tasks. Q1 and Q2 of the proposal are the owner's to decide,
and the design holds under either answer to each: Q1 would add a consumer row to D4, and Q2
changes one constant. Q3 is the operator follow-up of the tasks.
