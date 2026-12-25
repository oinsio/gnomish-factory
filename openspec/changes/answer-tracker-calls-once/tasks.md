# Tasks: answer-tracker-calls-once

Traceability: FR, NFR, UX and M IDs from `proposal.md`; decisions D1 to D12 from `design.md`.
This change starts after `fix-torn-pair-read` is archived.
TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every scenario of
the deltas gets its marker `// Scenario: <spec-id> / <title>` with the test that exercises it.
Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, the
compile of the touched modules, Spotless, and `pitestVerifyAllKilled -PpitScope=<the task's
classes>`. The root `check` runs once, in group 11.
No task makes a request to GitHub. Every HTTP answer comes from the project's stand-ins:
`GithubIssueStandIn` with `FixtureGithubTransformer` (test fixtures of `adapters/github`), or a
WireMock server opened through `LoopbackWireMock`. Time comes from the virtual clock.

Path prefixes: `GA` = `githubapi/src/main/java/com/github/oinsio/gnomish/githubapi`,
`GAT` = `githubapi/src/test/groovy/com/github/oinsio/gnomish/githubapi`,
`GH` = `adapters/github/src/main/java/com/github/oinsio/gnomish/adapter/tracker/github`,
`GHT` = `adapters/github/src/test/groovy/com/github/oinsio/gnomish/adapter/tracker/github`,
`GHF` = `adapters/github/src/testFixtures/groovy/com/github/oinsio/gnomish/adapter/tracker/github`,
`SC` = `adapters/scm/src/main/java/com/github/oinsio/gnomish/adapter/scm`,
`SCT` = `adapters/scm/src/test/groovy/com/github/oinsio/gnomish/adapter/scm`,
`PA` = `gnomish-plugin-api/src/main/java/com/github/oinsio/gnomish/app/port/tracker`,
`A` = `application/src/main/java/com/github/oinsio/gnomish/app`,
`AT` = `application/src/test/groovy/com/github/oinsio/gnomish/app`,
`B` = `bootstrap/src/main/java/com/github/oinsio/gnomish/app`,
`BT` = `bootstrap/src/test/groovy/com/github/oinsio/gnomish`.

## 1. The stand-in pages, and the consequences before the fix (M4, D8)

Each spec of 1.2 to 1.9 is written to assert the behaviour the proposal asks for, and is shown
to fail on the code as it is. It stays in the tree under Spock's
`@PendingFeature(reason = "answer-tracker-calls-once task <n>: ...")`, where `<n>` is the task
that turns it green, until that task removes the annotation (`.claude/rules/testing.md`, "A
defect a new test reveals is not exempted"). It is never put under `@Ignore`: a pending feature
runs, and it fails the build on the day it starts to pass, so a consequence that stopped
reproducing is noticed. Below, "remove the pending mark" means removing that annotation. A
consequence that its spec does not show ends that part of the work: record the measurement in
the task report and correct the proposal and the design through `/opsx:update` before the group
that would fix it.

- [ ] 1.1 (M4, D8, Q3) Make `GHF/FixtureGithubTransformer.java` page the comment listing and the
      issue listing as GitHub documents: at most `per_page` entries (30 when the request names
      none, never more than 100), the entries of `page=<n>`, and a `Link` header with
      `rel="next"` while entries remain. Name the three documented facts in its class comment.
      Write `GHT/FixtureGithubPagingSpec.groovy` for a listing of 0, 100, 101 and 250 entries.
      Verify that it passes and that `GithubTrackerContractSpec` is still green.
- [ ] 1.2 (FR7, M4) Write red `GHT/LongThreadClaimSpec.groovy` on `GithubIssueStandIn`: an issue
      with 120 note comments, two trackers that claim it at once. It asserts exactly one
      `Acquired`. Verify that it fails today because both claims are acquired, and record what
      each claim returned.
- [ ] 1.3 (FR7, M4) In `GHT/LongThreadLeaseSpec.groovy` (red) on the same stand-in: after one
      claim on an issue with 120 comments, `heartbeat` returns `Beaten`, `listOpen` reports the
      claim as live with its holder, and `removeStaleClaim` of a dead claim deletes its comment.
      Verify that each fails today and record the result of each call.
- [ ] 1.4 (FR7, M4) In `GHT/LongThreadFactsSpec.groovy` (red): an issue with 120 comments
      followed by a claim, an abort and a second claim. It asserts that `fetchTask` names the
      second holder and one abort, and that `listReady` reports one abort for a ready issue with
      120 comments, a claim and an abort. Verify that both fail today and record the facts each
      call reported.
- [ ] 1.5 (FR7, M4) In `GHT/LongThreadWritesSpec.groovy` (red): a parked issue with 120 comments
      and a human reply after them, and a park marker written twice. It asserts that
      `collectDecisions` returns the reply and that the second park adds no comment. Verify that
      both fail today.
- [ ] 1.6 (FR10, M4, D5) Measure the failure class inside `claim` in
      `GHT/ClaimFailureClassSpec.groovy`: a `503` on every attempt of the label change, and in a
      second feature a `503` on every attempt of the claim comment. Record the type each throws.
      Search `application/src/main` and `bootstrap/src/main` for a caller that repeats a claim
      or catches `TrackerUnavailableException` around one, and record the result. Expected by
      the design: two types, and no caller that retries. If a retrying caller is found, stop and
      correct D5 through `/opsx:update`.
- [ ] 1.6a (FR5, FR10, D5) Add the two port types the specs of 1.7 name, before those specs. In
      `gnomish-plugin-api`: add to `PA/TrackerUnavailableException.java` the constructor
      `(String message, Duration retryAfter)` and `Optional<Duration> retryAfter()` beside the
      existing `(String message)`. Add `PA/TrackerRefusedException.java`, which carries the
      tracker's words as `UntrustedText`. Write their specs. No production code throws or
      catches either yet. The version of the API is raised in task 5.3.
- [ ] 1.7 (FR11, FR16, FR5, M4, D5, D12) Write red `AT/take/RefusedTerminalWriteSpec.groovy` with
      the virtual time equipment and a tracker fake, through `GuardedPark` and `FinishEffect`.
      Features: (a) the guard read passes and the park is refused on every attempt; (b) the
      guard read passes and the finish fails as unavailable with a wait of forty minutes;
      (c) the guard read itself is refused; (d) the guard read fails as unavailable with a wait
      of forty minutes. It asserts one attempt of the write for (a) and (b), and for (c) and (d)
      that `deliver` returns its deferred result and throws nothing. Then, in
      `GHT/RefusedParkClassSpec.groovy` (red), a park whose marker comment is answered `404`
      asserts `TrackerRefusedException`, and a `fetchTask` answered `401` asserts the same.
      Verify that (a) and (b) fail today on the number of attempts, that (c) and (d) fail today
      because `deliver` throws, and that the two features of the second spec fail on the type.
      Record the number of attempts over the ten-minute bound and the type each guard read
      threw. Expected by the design: the table "What a failed guard read does today". If (a)
      shows no repeat, stop and correct D5 and D12 through `/opsx:update`.
- [ ] 1.8 (FR3, FR9, M4) Write red `GHT/LabelReadConsequenceSpec.groovy` on WireMock: a label
      listing of 130 labels in two pages with a configured label on the second, and a label
      listing answered `403` with `x-ratelimit-remaining: 0`. It asserts no request that creates
      the existing label, and a cause that names the rate limit for `assess` and for `probeRead`.
      Verify that both fail today and record the sentence printed.
- [ ] 1.9 (FR9, FR5, M4) Write red `SCT/actions/LongListingConsequenceSpec.groovy` on WireMock:
      a failed run with 110 jobs whose only failed job is the 105th, a runs listing of two pages
      with the match on the second, and a runs query answered with a rate limit of ten minutes.
      It asserts the finding, the match and a reason that names the ten minutes. Verify that
      each fails today.

## 2. The answer type and the one reader of a status (FR1, FR2, D1, D2)

The client keeps `send` and `sendTail` until group 10, so every group leaves its modules
compiling. The new methods stand beside them.

- [ ] 2.1 (FR1, FR2, D1, D2) Add `GA/GithubAnswer.java` (the five members, `valueOr`,
      `requireOr`, no accessor that returns a body or a boolean on its own) and
      `GA/GithubReply.java`. `Absent` carries its status, and `RateLimited` carries the status,
      the wait and the instant at which the wait ends. `Refused` names `UntrustedText` in a
      public signature, so add `api project(':untrustedtext')` to `githubapi/build.gradle`. The
      module's list of permitted edges already holds it (`:91`), and its comment "No source
      here names it" is corrected. Write `GAT/GithubAnswerSpec.groovy`: for each member what `valueOr`
      and `requireOr` return or throw, and that the function receives the failed answer. Mark
      "A consumer with no case of its own receives a failure".
- [ ] 2.2 (FR1, FR3, D1, D4) Add `GA/GithubStatus.java` with the table of D1. It asks
      `GithubRateLimit` for the rate limit. Give `GA/GithubRateLimit.java` its third signal: a
      `403` with neither header whose body holds the words "secondary rate limit", case ignored,
      is a rate limit with the wait `DEFAULT_PAUSE`. Extend `GithubRateLimitSpec` for it, with a
      `403` whose body holds other words as the counter-case. Change
      `GA/GithubRetryConfig.java` so that `retried` asks `GithubStatus` for "server error".
      Write `GAT/GithubStatusSpec.groovy` as a data table over the statuses of D1, and mark the
      six scenarios of "A call to GitHub has five answers" and the four of "A rate limit is an
      answer of its own". Verify that `GithubRetryConfigSpec` and `GithubRateLimitRetrySpec`
      stay green.
- [ ] 2.3 (FR1, FR2, NFR-R2, NFR-S1, D1, D2) Add `ask(HttpRequest.Builder)` and
      `askTail(HttpRequest.Builder)` to `GA/GithubHttpClient.java`. Both return
      `GithubAnswer<GithubReply>`. A transport failure that outlasted the retries is
      `Unavailable`. An interrupt, a refusal of the guard and an outrun bound stay thrown as
      today. Write `GAT/GithubHttpClientAnswerSpec.groovy` on WireMock. Mark "An error body is
      never parsed as a listing", "A failure does not carry the credential" and the two
      scenarios of "A cancellation and the guard's refusals are not answers".
- [ ] 2.4 (FR1, NFR-P1, D1) Add `ask(HttpRequest.Builder, String cacheKey)` and `askTail(...)` to
      `GA/GithubConditionalRequestCache.java`. A `304` with a cached body is `Answered` with
      that body, and the cache is refreshed and cleared as today. Write
      `GAT/GithubConditionalAnswerSpec.groovy`. Mark "An unchanged resource is a value". Verify
      that `GithubConditionalRequestCacheSpec` stays green.

## 3. The rate-limit hold (FR4, NFR-R1, D4)

- [ ] 3.1 (FR4, NFR-R1, D4) Add `GA/RateLimitHold.java`: one instant, set from its clock and the
      wait when a rate limit is about to be handed to a caller, read at the start of a call. It
      builds the `RateLimited` answer, so the first answer and every held answer of one wait
      carry the same `until`. Write `GAT/RateLimitHoldSpec.groovy` with the virtual clock: a
      call inside the wait is answered with the time left and the same instant, a call at the
      end of the wait passes, and a later rate limit moves the instant.
- [ ] 3.2 (FR4, D4) Give `GithubHttpClient` the clock. Today:
      `GithubHttpClient(AdmittedEndpoint endpoint, String token)` and the package-private
      `GithubHttpClient(AdmittedEndpoint endpoint, String token, RetryConfig retryConfig)`.
      After: each gains `InstantSource clock` as its last parameter, and no constructor without
      it remains. `ask` and `askTail` pass the hold. Hand the host's clock to the five
      construction sites as the table of D4 states:
      - `GH/GithubTrackerAdapterFactorySupport.java:84`: today `httpClientFor(TrackerConfig,
        String)`, after `httpClientFor(TrackerConfig, String, InstantSource)`. `create` passes
        the clock it holds (`GH/GithubTrackerAdapterFactory.java:92`, `:125`).
      - The published `TrackerAdapterFactory` (`gnomish-plugin-api/.../app/TrackerAdapterFactory.java:107`,
        `:129`): today `refuseForeignRef(SecretsProvider, TrackerConfig, TaskRef)` and
        `probeRead(SecretsProvider, TrackerConfig)`. After: each gains `TimeEquipment
        timeEquipment` as its last parameter, and the old signatures are removed. Update the
        overrides (`GH/GithubTrackerAdapterFactory.java:175`, `:220`, with the testing seam at
        `:187`), the in-memory factory if it overrides either, and the callers
        `A/TrackerWiring.java:195`, `:204`, which pass the field `timeEquipment` (`:51`). Grep
        every module, test sources included, for the two method names before the edit.
      - `SC/builtin/ScmBuiltIns.java:105` passes the `clock` that `actions` already receives.
      - `SC/status/ScmStatusReader.java:84`: `connect(ScmConnection, SecretsProvider)` and
        `ScmBuiltIns.statuses(ScmConnection, SecretsProvider)` each gain `InstantSource clock`,
        and `B/BuiltInEntries.java:136` passes the clock it passes at `:132`.
      Update the test fixtures `GHF/GithubIssueStandIn.groovy` and `GithubFastRetryConfig`.
      Write `GAT/GithubHttpClientHoldSpec.groovy` on WireMock with the virtual clock and mark
      the four scenarios of "No request is sent before a rate limit's wait has passed". Verify
      with the request count of WireMock that the held call sent nothing, and that
      `TimeSourceOwnerBoundarySpec` is green: no new file builds a clock.

## 4. The reader of listings (FR6, NFR-P1 to NFR-P3, NFR-S2, D3)

- [ ] 4.1 (FR6, NFR-P2, D3) Add `GA/PageBound.java` (a positive number of pages, `DEFAULT` of
      ten), the sealed `GA/ListingRead.java` (`Ended`, `Cut`) and `GA/PageEnd.java` with
      `byLink()`, `byCount(Function<String, PageCount>)` and the record `PageCount(int listed,
      int total)`. Write `GAT/ListingReadSpec.groovy`: a bound below one is refused, a negative
      count is refused, and each member hands over its pages in order.
- [ ] 4.2 (FR6, NFR-P1, NFR-R4, NFR-S2, NFR-S3, D3) Add `GA/GithubPagedRead.java` with `all(path,
      bound, end)`. It adds `per_page=100` and `page=<n>`, and asks each page as a conditional
      request under the key of its path and number. For `byLink` it reads the `Link` header for
      `rel="next"` only. For `byCount` it stops when the sum of the listed entries reaches the
      total or a page lists nothing, and it does not read the header. Write
      `GAT/GithubPagedReadSpec.groovy` on WireMock, with both ends over a listing of 0, 100, 101
      and 250 entries. Mark the six scenarios of "A listing is read to its end or to a stated
      bound" and "A next link that names another host is not followed".
- [ ] 4.3 (NFR-P3, D3) Add `first(path, bound, end, enough)` to `GithubPagedRead`. Write the spec for
      a consumer that stops after one page and mark "A satisfied consumer costs no further
      page".
- [ ] 4.4 (FR9, D2, D3, D10) Move `SC/status/ScmStatusReader.java` onto `GithubPagedRead` and
      the answer: delete its page loop (`:118-137`), its `classify` (`:146-159`) and its `PAGE`
      and `MAX_PAGES` constants. Both listings are read with `PageEnd.byCount`, and the function
      it passes reads the `listed` and `total` that `ScmContextParser.Page` already holds. It
      keeps the `total_count` for its count of unread reports. A `404` of the check-runs listing
      stays "no check runs" through `Absent`. `ScmStatusReadException` is built for `Refused`,
      for `Unavailable` and for an `Absent` combined status, and names the listing and the
      status or the reason. Verify that `ScmStatusPaginationSpec`, `ScmStatusUnansweredSpec`,
      `ScmStatusPendingStateSpec` and `ScmStatusExecutorSpec` stay green with no change to their
      stubs or to what they assert: the stubs send no `Link` header, and the reader needs none.
      Verify with the request log of `ScmStatusPaginationSpec` that the requests are those of
      today, and that the catch of `GithubHttpException` in
      `SC/status/ScmStatusExecutor.java:133` is gone.

## 5. The two failure classes at the port (FR10 to FR13, D5)

- [ ] 5.1 (FR12, D5) Change `PA/TrackerHealthTracker.java:183-197` to count a failure only for
      the two classes of task 1.6a, on a thread that is not interrupted. Extend
      `TrackerHealthTrackerSpec.groovy` and mark the three scenarios of "Tracker health counts
      failures of the tracker only". Verify that the interrupt scenario it has stays green.
- [ ] 5.2 (FR13, D5) Add `Unavailable(String cause, Optional<Duration> retryAfter)` to the
      sealed `PA/TrackerReadVerdict.java`. Give `B/doctor/TrackerReadProbe.java:71-83` its case:
      `fail`, the cause, the wait, and the advice to run the probe again. Extend
      `BT/app/doctor/TrackerReadProbeSpec.groovy` and mark the two scenarios of "The tracker
      probe reports a tracker that did not answer".
- [ ] 5.3 (D4, D5) Close the work on the published interface of `gnomish-plugin-api`. The
      version follows the one-version rule of the series (design D16 of
      `model-task-coordination`). Read the newest row of the table "Versioning" of
      `gnomish-plugin-api/README.md`. If it names a change of this series, raise nothing: add
      both breaks to that row, with the name `answer-tracker-calls-once`, and to the comment
      of the build script. If it names no change of this series, raise the version by a minor
      step, write the row of this version, which names this change and both breaks, and name
      both breaks in the build script. The breaks are a new permitted type of
      `TrackerReadVerdict`, and the time equipment as a new parameter of
      `TrackerAdapterFactory.probeRead` and `TrackerAdapterFactory.refuseForeignRef` (task
      3.2). Report which of the two arms the task took. Add
      `TrackerRefusedException`, `TrackerReadVerdict.Unavailable` and
      `TrackerUnavailableException.retryAfter()` to the surface table of that file. Regenerate
      the compatibility baseline in the same commit. Verify that `japicmpApiGate` is green.
- [ ] 5.4 (FR5, FR11, FR16, D5, D12) Give `A/take/TerminalWriteRetry.java` the guarded write.
      Today: `Result confirm(Runnable write)` with the enum `Result { CONFIRMED, DEFERRED }`.
      After: `Result guarded(Tracker tracker, TaskRef ref, InstanceId instanceId, Runnable
      write)` with a sealed `Result`: `Confirmed`, `ClaimLost`, `Deferred`,
      `Refused(TrackerRefusedException cause)`. One attempt is the guard read, a private method
      with the body of `ClaimGuard.stillOurs`, followed by the write. The attempt is repeated
      for an unavailable tracker only. The retry sleeps the longer of its backoff and
      `retryAfter()`, and returns `Deferred` at once when that time ends after its deadline.
      `confirm` and its enum stay until task 5.5 moves the callers. Extend
      `AT/take/TerminalWriteRetrySpec.groovy` with the five rows of the table of D12, and with
      a guard that is read once for each attempt. Mark the two scenarios of "A rate-limited
      terminal write waits for the tracker's time", "A guard read that meets an outage is
      repeated with the write" and "A claim lost during the wait is seen before the write".
- [ ] 5.5 (FR11, FR16, NFR-O3, UX4, D5, D12) Add two codes to `OperatorEvent`, the next free
      numbers: a park the tracker refused and a finish the tracker refused. Move
      `A/take/GuardedPark.java:144-166` and `A/take/FinishEffect.java:85-102` onto `guarded` and
      switch over the sealed result with no default: `ClaimLost` keeps the WARN each has today,
      `Refused` is one ERROR with the new code, the task and the tracker's words, and both
      return what `Deferred` returns. Delete `confirm`, the enum and `A/take/ClaimGuard.java`,
      and move the sentence of its class comment about the revocation path to the owner. Its
      callers are the two files above, and its one duty is the guard read, which the owner now
      holds. Correct the comments that name `ClaimGuard` (`A/DeliveredCleanup.java:30`,
      `A/TakeFinishReport.java:57` with its import at `:6`, `A/TakeLoadedBranchRoutes.java:68`,
      `A/TakeReconcile.java:32`, `:80`, `A/TakeReconcileFinish.java:33`). Remove the pending
      marks of `RefusedTerminalWriteSpec` (task 1.7). Extend `GuardedParkSpec`,
      `GuardedParkLogSpec` and `FinishEffectSpec`. Mark the three scenarios of "A refused
      terminal write is not retried", "A refused guard read is a refused write" and "A guard
      read held by a rate limit defers the write". Sweep:
      `grep -rn "ClaimGuard\|TerminalWriteRetry.Result\.\|\.confirm(" application/src/main`
      shows only `TakeTakeover.java:62`, which calls another `confirm`.

## 6. The comments of an issue (FR7, FR8, FR10, D5, D6)

- [ ] 6.1 (FR10, NFR-O1, D4, D5) Add `GH/GithubTrackerFailure.java` with the table of D5: what
      was asked and a failed answer in, one of the two port failures out. The message of a
      rate-limited failure names `until` in UTC to the second and never the wait, which goes to
      `retryAfter()`. Write `GHT/GithubTrackerFailureSpec.groovy` as a data table over the six
      rows. For three `RateLimited` answers of one hold, with waits of forty, thirty-nine and
      thirty minutes, assert that `FailureReason.of` gives one string, and that a
      `RepeatSuppressor` fed with the three emits one line. Mark the three scenarios of "An
      unavailable tracker may say how long to wait" here.
- [ ] 6.2 (FR7, FR8, D6) Add `GH/GithubComment.java` and `GH/GithubComments.java` (`list`,
      `post`, `edit`, `delete`). `list` reads through `GithubPagedRead.all` and parses once. A
      cut listing is a failed answer of its own kind and never a list. Write
      `GHT/GithubCommentsSpec.groovy` on WireMock: one page, three pages in id order, a cut
      thread, a page that fails, and each of the three writes with `Answered`, `Absent` and
      `Refused`.
- [ ] 6.3 (FR7, FR8, D6) Move the readers of facts onto `GithubComments.list`:
      `GH/GithubAbortFactsReader.java`, `GH/GithubTaskFetcher.java`, `GH/GithubFeedQuery.java`
      (the comments of each issue) and `GH/GithubOpenQuery.java:143-155`. Change
      `GithubCommentParser.parseMarkers` and `GithubClaimComment.parse` to take
      `List<GithubComment>`. `fetchTask` fails as refused for a cut thread. `listReady` and
      `listOpen` leave the task out and log one WARN with a new `OperatorEvent` code through a
      repeat suppressor keyed by the issue. Remove the pending marks of `LongThreadFactsSpec`
      (task 1.4) and of the `listOpen` feature of `LongThreadLeaseSpec` (task 1.3). Mark "The
      open listing reports a live claim beyond the first hundred", "fetchTask names the holder
      and the aborts beyond the first hundred", "The ready listing counts an abort beyond the
      first hundred", "The ready listing leaves a thread past the bound out" and "The open
      listing leaves a thread past the bound out". Verify that `GithubFeedUnchangedQueueSpec`
      stays green: an unchanged queue is still answered from `304`.
- [ ] 6.4 (FR7, FR8, FR10, D5, D6) Move `GH/GithubClaimLease.java` onto `GithubComments`: the
      post, the verifying read and the delete. `GithubClaimWindow.of` takes
      `List<GithubComment>`. For any failed answer of the verifying read, a cut thread included,
      the claim deletes the comment it posted and then throws through `GithubTrackerFailure`.
      The refusal of a condition issue (`:117`) becomes an `IllegalArgumentException`. Remove
      the pending mark of `LongThreadClaimSpec` (task 1.2) and turn `ClaimFailureClassSpec` (task 1.6)
      into the assertion of one class. Mark "Two claims on a long thread have one winner", "A
      claim on a thread past the bound is refused", "A claim fails with one class for its label
      change and for its comment" and "A failed claim is not repeated by the adapter". Verify
      that `GithubClaimLeaseSpec` and the claim race of `GithubTrackerContractSpec` stay green.
- [ ] 6.5 (FR7, FR10, NFR-R3, D5, D6) Move `GH/GithubHeartbeat.java`,
      `GH/GithubStaleClaimRemoval.java` and `GH/GithubIndexRepair.java` onto `GithubComments`.
      `Absent` keeps its outcome in each: a beat reports the claim gone, a removal of a comment
      that is gone counts as done. Remove the remaining pending marks of `LongThreadLeaseSpec`. Mark
      "A beat finds a claim comment beyond the first hundred" and "A stale-claim removal finds a
      claim beyond the first hundred". Verify that `GithubHeartbeatSpec`,
      `GithubStaleClaimRemovalSpec`, `GithubIndexRepairSpec` and `GithubIndexRepairPhysicsSpec`
      stay green.
- [ ] 6.6 (FR7, FR10, D5, D6) Move `GH/GithubCommentUpsert.java` and `GH/GithubDecisions.java`
      onto `GithubComments`, and delete `GH/GithubCommentThread.java` with its `RawComment`. Its
      callers are `GH/GithubCommentUpsert.java:44`, `:74` and `GH/GithubDecisions.java:38`,
      `:46`, and its one duty is the fetch and the parse, which `GithubComments.list` carries.
      Delete the catch that converts a read failure into a write failure
      (`GH/GithubCommentUpsert.java:75-81`). Remove the pending marks of `LongThreadWritesSpec`
      (task 1.5) and of the park feature of `RefusedParkClassSpec` (task 1.7). Mark "A reply beyond the first
      hundred is collected", "A repeated marker write beyond the first hundred updates its
      earlier copy" and "A refused marker write is not retryable". Sweep:
      `grep -rn "GithubCommentThread\|readCommentId" adapters/github/src/main` shows
      `GithubComments` only.

## 7. The other listings and calls of the tracker adapter (FR3, FR5, FR9, FR10, D4, D5, D7)

- [ ] 7.1 (FR9, NFR-P3, D7) Add `GH/GithubIssueListing.java` and move `GH/GithubFeedQuery.java`,
      `GH/GithubOpenQuery.java` and `GH/GithubIssues.java` (`listOpen`) onto it. The ready
      listing reads through `GithubPagedRead.first` until it holds `limit` tasks. Delete
      `GH/GithubIssueFeedParser.java` and its `IssueRef`, whose callers are
      `GH/GithubFeedQuery.java:105-107` and `GH/GithubOpenQuery.java:81-129`. A cut listing
      returns what was read and logs one WARN with a new `OperatorEvent` code. Write
      `GHT/GithubIssueListingSpec.groovy` and mark the three scenarios of "Issue and label
      listings are read past the first page" that concern issues ("The hundred and first ready
      issue is listed", "A short ready listing costs one page", "An open listing that was cut is
      reported"). Verify that `GithubFeedQuerySpec`, `GithubOpenQuerySpec` and
      `GithubIssuesListSpec` stay green.
- [ ] 7.2 (FR3, FR5, FR9, UX1, D4, D7) Move `GH/GithubLabelProvisioner.java` onto
      `GithubPagedRead` and the answer. `GH/GithubLabelAssessment.java` gains a case for a rate
      limit and for an unavailable tracker, and its `toReadVerdict` maps both to
      `TrackerReadVerdict.Unavailable`. The cause table (`:129-137`) keeps `404`, `403` and
      `422` for `Absent` and `Refused` only, and takes the number from `Absent.status()` or
      `Refused.status()`, so a `410` is printed as `410`. A listing that was cut with a configured label not
      among those read refuses startup and names the bound. Remove the pending mark of
      `LabelReadConsequenceSpec` (task 1.8). Mark "A label on the second page is not created
      again", "A label that may be beyond the bound is not created", the two scenarios of "A
      rate-limited label read names the rate limit" and the two of "The read probe answers
      unavailable for a tracker that did not answer". Verify that `GithubLabelAssessmentSpec`,
      `GithubLabelProvisionerSpec` and `GithubTrackerReadProbeSpec` stay green for a refusal
      without a rate-limit signal.
- [ ] 7.3 (FR10, NFR-R3, D5) Move the remaining calls onto the answer and `GithubTrackerFailure`:
      `GH/GithubIssueReader.java` (and remove the pending mark of the `fetchTask` feature of
      `RefusedParkClassSpec`, task 1.7), `GH/GithubIssues.java` (create, patch),
      `GH/GithubLabelOps.java`, `GH/GithubStateWrites.java:182-192`, `GH/GithubConditions.java`
      and `GH/GithubForeignRepoCheck.java` (which keeps its own startup refusal). A success
      whose body cannot be read fails as refused and says what could not be read. `Absent` keeps
      its outcome where it has one today (`GithubIssueReader`, `GithubIssues.patch`,
      `GithubLabelOps.removeLabel`, `GithubForeignRepoCheck`). Delete the two catches of
      `GH/GithubIssues.java:76`, `:137`. Mark "A refused label flip is not retryable" and "An
      answer that cannot be read is refused". Verify
      that `GithubRetryableFailureSpec` stays green: a `5xx` on a label flip and a connection
      reset are still unavailable.
- [ ] 7.4 (FR10, M3, D5) Delete `GH/GithubTransport.java` and unwrap the twelve port methods of
      `GH/GithubTracker.java:119-195`. Delete the eight failure types of D5:
      `GithubTransportException`, `GithubStateWriteException`, `GithubLabelOpsException`,
      `GithubIndexRepairException`, `GithubFeedQueryException`, `GithubClaimException`,
      `GithubHeartbeatException`, `GithubStaleClaimException`. Before deleting, check the throw
      and catch sites of each against the table of D5 with a grep, and stop if a site is not in
      it. Sweep: `ls adapters/github/src/main/java/.../tracker/github/*Exception.java` shows
      `GithubForeignRepoException`, `GithubLabelProvisioningException` and
      `GithubTrackerConfigException` only.
- [ ] 7.5 (FR10, FR12, M5, D11) Write the identity spec
      `GHT/TrackerFailureClassIdentitySpec.groovy` on `GithubIssueStandIn` behind a
      `TrackerHealthTracker`: for each request of each operation of `GithubTracker` that makes
      one, answer that request with `503` on every attempt, and in a second row with `403` and
      no rate-limit signal. Assert `TrackerUnavailableException` and then
      `TrackerRefusedException`, and that the health count grew by one each time. Mark "A server
      error on any request of any operation is unavailable" and "A refusal on any request of any
      operation is refused", and of the port's requirement "An unreachable tracker is
      unavailable on a read", "An unreachable tracker is unavailable on a write" and "A tracker
      that rejects the credential is refused". The spec lists the operations it covers and compares that list
      with the methods of the `Tracker` interface, `release` exempt because it makes no request.

## 8. The checks (FR5, FR9, D4, D7)

- [ ] 8.1 (FR9, D3, D7) Move `SC/actions/GithubWorkflowRunQuery.java` and
      `SC/actions/GithubWorkflowJobsFetcher.java` onto `GithubPagedRead` and the answer. Both
      listings are read with `PageEnd.byCount`: each parser reads the `total_count` of its
      body and the number of entries of the page. A runs
      listing that was cut with no match is CannotVerify naming the bound. A jobs listing that
      was cut yields the findings read and one finding that names the bound. The log of a job
      is read through `askTail`. Remove the pending marks of the first two features of
      `LongListingConsequenceSpec` (task 1.9) and mark the four scenarios of "Runs and jobs are
      read past the first page". Verify that `GithubWorkflowRunQuerySpec`,
      `GithubWorkflowJobsFetcherSpec` and `GithubWorkflowRunsContractSpec` stay green.
- [ ] 8.2 (FR5, D4, D5) Delete `SC/actions/GithubFreshBody.java`. Its callers are
      `SC/actions/GithubWorkflowRunQuery.java:79` and
      `SC/actions/GithubWorkflowJobsFetcher.java:65`, `:90`, and its duty is the two failures
      of the checks, which are now built from the answer:
      `GithubWorkflowRunInfrastructureException` for `Unavailable` and `RateLimited`,
      `GithubWorkflowRunUnverifiableException` for `Refused` and `Absent`, with the status each
      answer carries, so `misconfigurationReason` (`:144-159`) prints the number GitHub sent. In
      `SC/actions/GithubWorkflowRunPoll.java` remove the catch of `GithubHttpException`
      (`:114`) and make the reason of a rate limit name the rate limit and the wait. Remove the
      last pending mark of `LongListingConsequenceSpec` and mark "A rate-limited runs query names the
      wait". Verify that `GithubWorkflowRunQueryClassificationSpec`,
      `GithubWorkflowJobsFetcherClassificationSpec` and `GithubWorkflowRunPollWireMockSpec` stay
      green: a `401`, a `403` without the signal and a `404` keep their sentences.

## 9. The contract suite and the documents (FR14, D10)

- [ ] 9.1 (FR1, FR4, FR6, FR10) Add to `docs/glossary.md`, in the contexts of the tracker and
      of verification: **GitHub answer**, **Rate-limit hold**, **Page bound**, **Page end**, **Cut listing**,
      **Tracker refusal**, **Guarded final write**, and the meaning of **unavailable** for the tracker with its time to
      wait. Verify that each entry names its type and that no entry uses a banned synonym.
- [ ] 9.2 (FR10, FR12) Update `docs/guides/adapter-author-guide.md`: the two failure classes as
      an obligation of an adapter, the time to wait and the message that names the instant, what
      the tracker health counts, the `Unavailable` answer of the read probe, the time equipment
      that `probeRead` and `refuseForeignRef` now receive, and the long thread of the contract
      suite. Verify
      by reading each passage against a scenario of `tracker/tracker-port` in this change.
- [ ] 9.3 (FR14, D10) Add `TrackerLongThreadContract.groovy` beside the contracts of
      `test-fixtures/src/main/groovy/com/github/oinsio/gnomish/app/port/tracker/contract/` and
      include it in `TrackerContract`. It fills a thread with 150 notes through the port and
      holds the three scenarios of "Contract suite covers a long thread". Verify that
      `InMemoryTrackerContractSpec` and `GithubTrackerContractSpec` both pass it, and mark the
      three scenarios in the contract.
- [ ] 9.4 (UX1, UX3, UX4) Update `docs/guides/operator-guide.md` and
      `docs/guides/operator-guide-serve.md` where they describe the tracker probe of `doctor`,
      startup provisioning and a final write that could not be written: the rate-limit line, an
      issue with more comments than the bound, and a refused final write. Verify by reading
      each changed passage against a spec named in groups 5 to 7.

## 10. The gate (FR15, G5, D9)

- [ ] 10.1 (FR15, M2, D1, D9) Remove `send` and `sendTail` from `GA/GithubHttpClient.java`,
      `get` and `getTail` with `ConditionalResult`, `Fresh` and `NotModified` from
      `GA/GithubConditionalRequestCache.java`, and make `GA/GithubHttpException.java`
      package-private. Before removing, grep the callers of each across every module, test
      sources and test fixtures included, and move the test callers onto `ask`. Verify that
      every module compiles, that `grep -rn "HttpResponse" adapters/github/src/main
      adapters/scm/src/main` is empty, and that `grep -rn "statusCode()" adapters/github/src/main
      adapters/scm/src/main` shows the four places D9 lists and no other: the declarations in
      `GithubWorkflowRunUnverifiableException` and `GithubWorkflowRunInfrastructureException`,
      the call at `SC/actions/GithubWorkflowRunPoll.java`, and the call at
      `SC/status/ScmStatusResults.java`. Each is a number of the checks' own types.
- [ ] 10.2 (D1, D9) Bring `RawCaptureOwners.CAPTURE_OWNERS`
      (`BT/testsupport/RawCaptureOwners.groovy:63-99`) in step with D1. Remove the ten entries
      of `adapters/github` that D9 names, `GithubCommentThread` among them. Add the file of
      `githubapi` that now reads a response body into a `GithubReply` or into the words of a
      `Refused`, with the family it mints, and correct the reasons of the entries of
      `GithubConditionalRequestCache` and `ExchangeHttpResponse` where they name a moved
      reader. No entry is added for a file that does not read a body. Verify that
      `RawCaptureGateSpec` is green, its reached-every-file assertion included.
- [ ] 10.3 (FR15, M1, M3, M6, D9) Write `BT/architecture/GithubAnswerBoundarySpec.groovy` in the
      form of `TaskBranchRefsGateSpec`, with the five lists of D9 and a seeded intruder for
      each. Mark the three scenarios of "The adapters read no status and name no page size".
      Verify that it passes, and that it fails for each intruder.

## 11. The final gate

- [ ] 11.1 (M1 to M7) Run the root `./gradlew check` and `scripts/check-spec-contract.sh` once.
      Verify that both are green on macOS and in CI on Linux, that
      `grep -rn "answer-tracker-calls-once task" --include="*.groovy" .` finds no
      `@PendingFeature` left from group 1, and that the report lists M1, M2, M3, M6 and M8 with
      the grep and the count of each.

## Operator follow-up

- Q3 of the proposal: on a real GitHub repository, read an issue with 101 comments with
  `per_page=100` and confirm that the first response carries a `Link` header with `rel="next"`
  and that `page=2` returns the hundred and first comment. The factory's code is not needed for
  it: `gh api -i "repos/<owner>/<repo>/issues/<n>/comments?per_page=100"` shows the header. If
  the header is absent, tell the session that implements this change before group 4. The three
  linked listings of D7 depend on it. The four counted listings do not.
- Q3, the counted listings: confirm on a real repository that the bodies of
  `actions/runs?head_sha=<sha>` and of `actions/runs/<id>/jobs` carry `total_count`, with
  `gh api`. If either does not, tell the implementing session before task 8.1.
- No file under `.claude/` or `.gnomish/` needs an edit for this change.
