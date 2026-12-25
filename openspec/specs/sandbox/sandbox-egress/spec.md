# sandbox-egress

## Purpose

The sandbox egress guard is the sole route out of a task container: an internal-only network makes direct connections to the internet or the host impossible by construction, and the guard proxy enforces a default-deny allowlist owned by operator config, resolving DNS itself so no direct name resolution channel exists. Every materialized sandboxed environment passes a mandatory fail-closed self-check before its first gnome-product process, catching silent isolation degradation before any round can run. Denials are captured as structured, body-free findings readable back from the guard, and the reference sandbox image bakes in the CA certificate and proxy configuration tools need to cooperate with the guard even when they ignore proxy environment variables.

## Requirements

### Requirement: The guard is the only route out
A task container SHALL be attached only to its internal-only network; the guard proxy SHALL be the single reachable egress point. Direct connections from the box to the internet or to the host SHALL be impossible by construction, not by convention.
**Implements**: FR7 of add-sandbox-core

#### Scenario: Ignoring proxy settings goes nowhere
- **WHEN** a process inside the box strips `HTTP_PROXY` variables and dials an external address directly
- **THEN** the connection fails because no route exists

### Requirement: Default-deny allowlist owned by the operator
The guard SHALL deny every destination not present in the allowlist from factory installation config — the `sandbox` scope of the operator egress block, `factory.egress.sandbox`, parsed by the name-only subset of the one egress entry grammar (exact host, IP literal, `*.suffix`). The allowlist SHALL live outside the box and outside the target repo; a repo may request additions, only the operator grants them.
**Implements**: FR7 of add-sandbox-core; FR17 of migrate-verify-to-executor-contract
**Notes**: The former `factory.sandbox.egress-allowlist` is a removed key (design D16 as amended 2026-11-09); the law's `executors.<name>.egress` grants stay as D10 of define-executor-contract states them.

#### Scenario: Non-allowlisted host is denied
- **WHEN** a process requests a host absent from the allowlist via the guard
- **THEN** the guard refuses the connection and records a structured denial event

#### Scenario: The sandbox scope is read by the one grammar
- **WHEN** `factory.egress.sandbox` lists `*.example.com`
- **THEN** the guard admits `api.example.com` and denies `example.com`, exactly as the in-process guard reads the same entry

#### Scenario: The sandbox scope refuses what the box guard cannot apply
- **WHEN** `factory.egress.sandbox` or a law's `executors.<name>.egress` lists a CIDR block or the class word `private`
- **THEN** loading reports a located error naming the scope and the entry, since the box guard matches names only

### Requirement: DNS resolves only through the guard
The box SHALL have no direct DNS access; name resolution SHALL happen at the guard. Open port-53 egress is a known exfiltration channel and SHALL NOT exist.
**Implements**: FR7 of add-sandbox-core

#### Scenario: Direct DNS query fails
- **WHEN** a process inside the box queries an external DNS server directly
- **THEN** the query gets no answer

### Requirement: Mandatory fail-closed self-check
Before the first gnome-product process in every materialized sandboxed environment — round, verification and judge boxes alike; the probes themselves run via `exec()` — the factory SHALL verify from inside the box: the in-box process user is non-root, direct egress fails, a non-allowlisted destination is denied, an allowlisted destination succeeds, and the isolation mechanism in effect matches the adapter passport.
**Implements**: FR8 of add-sandbox-core; FR3, NFR-R1, NFR-R2, NFR-O1, NFR-C1, UX3 of polish-sandbox-forensics; FR8 of harden-verification-integrity; FR11, FR12 of add-decision-arbiter
**Notes**: The non-root user is the channel-write and commit identity design D16 depends on; a rejected box is kept so the operator can inspect why the self-check failed, and the keep-stop is best-effort forensics.
**Notes**: Retention semantics of execution media other than the container adapter are owned by their own changes.
**Notes**: A salvage helper and a probe are not materialized environments: they run with no network and no gnome-product process, so no self-check precedes them.

#### Scenario: Silent protection degradation is caught
- **WHEN** the internal network was created without the internal flag and direct egress unexpectedly succeeds
- **THEN** the self-check fails, the environment is rejected, and the task reports an infrastructure failure — no round executes

#### Scenario: A root-running image is refused
- **WHEN** the sandbox image's default user is root (`id -u` is `0`), so channel writes and the in-box snapshot commit would run as root against root-owned cage surfaces (D16)
- **THEN** the self-check's non-root probe fails naming the probe, the environment is rejected, and no gnome-product process executes in it

#### Scenario: Fresh judge environment is self-checked too
- **WHEN** a fresh environment is materialized from the attempt commit for judge votes or for the attempt's command checks and a self-check probe fails
- **THEN** no vote or check process executes in it, and the check is an infrastructure failure with the reason `refused` — not issued again, no stage attempt burned

#### Scenario: The failed box is kept for inspection
- **WHEN** a self-check probe fails in a materialized box
- **THEN** the box's container is stopped, its container, volume, and network remain, the keep notice in the factory log names the kept container, and the environment is still rejected as an infrastructure failure

#### Scenario: A failed keep-stop does not mask the self-check failure
- **WHEN** the stop of a rejected box itself fails (runtime outage mid-rejection)
- **THEN** the reported failure is still the self-check failure, naming the failed probe

#### Scenario: Kept self-check box is governed by the existing sweep
- **WHEN** a box kept after a failed self-check is later evaluated by the `sandbox-lifecycle` sweep
- **THEN** it is enumerated and classified exactly like any other kept environment of its role — labels stamped at creation place it in the sweep universe — and no self-check-specific sweep logic exists

### Requirement: Denials are captured as structured findings
Every guard denial SHALL be recorded as structured metadata (host, path, method — never request bodies) and readable as findings from the guard, so a blocked attempt is a machine-readable signal rather than silence. Captured denials SHALL reach the task report for the round they occurred in, independently of the round's verdict and independently of whether that round ever closed.
**Implements**: NFR-O1 of add-sandbox-core; FR3, NFR-O1, NFR-S1 of fix-denial-report-attachment; FR1, FR5, NFR-O1 of fix-denial-attribution-durability
**Notes**: The recorded path carries no query string because a denial finding is committed to the task branch, and a query is gnome-chosen request payload rather than metadata about the destination.
**Notes**: A round that dies before its close has no attempt record to hold its denials, which is why they are carried out on its escalation.

#### Scenario: A denial changes no verdict, outcome or retry feedback
- **WHEN** a denial is attached to a round's record
- **THEN** no check verdict, no stage outcome, and no feedback context of a retry changes because of it

#### Scenario: A denial is attributed to the round whose read collected it
- **WHEN** a crash leaves a denial unread and the next round's read collects it
- **THEN** the denial is reported under that next round — a declared relaxation of event-time attribution, not an accident

#### Scenario: A denied request is captured as a structured finding
- **WHEN** the gnome attempts a request to a non-allowlisted host during a round
- **THEN** the guard records a structured denial finding carrying the denied host, path, and method (never the request body), readable back from the guard

#### Scenario: A denied request's query string never enters the finding
- **WHEN** the denied request carries a query string (`GET /upload?token=…`)
- **THEN** the recorded finding names the destination and the path up to the query, and the query itself appears nowhere in the finding

#### Scenario: Denied exfiltration attempt reaches the report on a passing attempt
- **WHEN** a round records a guard denial and every check of the attempt passes
- **THEN** the attempt's report entry carries the denial finding while the attempt result stays passed

#### Scenario: Denied exfiltration attempt of a hung round reaches the report
- **WHEN** a round that recorded a guard denial is killed before it could close
- **THEN** the denial is read from the environment and reported under the task's escalation rather than only in the factory log

### Requirement: Denial identity and idempotent merge
Every recorded denial SHALL carry a source-assigned identity — the id of the guard start that wrote the record, paired with the sequence number that start assigned — kept from the record it was parsed from. Attaching denials to a record SHALL merge idempotently by that identity against the denials already recorded at the branch tip. Identity SHALL come from the source's event coordinates, never from the finding's content.
**Implements**: FR7, NFR-R3 of fix-denial-attribution-durability; FR3, NFR-R2 of fix-egress-denial-channel
**Notes**: The identity is environment bookkeeping, not part of what a report shows.
**Notes**: An identity recorded before this change pairs a container id with a daemon timestamp; it matches no record a guard writes now, which is correct, since its guard is gone.

#### Scenario: A merge that dropped denials says how many
- **WHEN** a re-read's merge finds some of its denials already recorded at the tip
- **THEN** the merge outcome is logged as "N already present, M recovered"

#### Scenario: The identity stays out of status.json and the text render
- **WHEN** a recorded denial carrying an identity is written and reported
- **THEN** the task branch documents carry the identity additively under contract v1, while `status.json` and the text render show the denial without it

#### Scenario: A fallback re-read records no duplicates
- **WHEN** a guard whose denials are partly recorded at the branch tip is read again from its beginning
- **THEN** only the denials whose identities are not yet recorded come out of the merge, and each denial is reported exactly once

#### Scenario: Repeated denials to the same destination are counted, not collapsed
- **WHEN** the gnome triggers two denials to the same host, path, and method in one round
- **THEN** both are recorded as distinct events with distinct identities

#### Scenario: Records written before identities existed still merge
- **WHEN** a re-read encounters recorded denials with no identity field
- **THEN** they are kept as-is and the read degrades to the duplicate-tolerant fallback for them alone

### Requirement: Guard outage is an infrastructure failure
When the guard is unreachable or down, an in-flight request SHALL classify as an infrastructure failure and burn no stage attempt. A check's request SHALL be issued again only as the `executor/infrastructure-retry` capability states; a stage round SHALL escalate at once. The factory SHALL restart a stopped guard when its box is next used.
**Implements**: NFR-R1 of add-sandbox-core; FR15 of extract-agent-round-runner; FR11, FR12 of add-decision-arbiter

#### Scenario: Guard crash burns no attempt
- **WHEN** the guard dies while a stage round is in progress
- **THEN** the round fails as an infrastructure failure, the attempt counter is unchanged, the task escalates cannot-execute with the round not issued again, and the stopped guard is restarted when its box is next used

#### Scenario: A dead guard around a check in a box is cannot-verify
- **WHEN** the guard of the box a `program` or `judge` check runs in is not running before the check's request or after it
- **THEN** the check's request is an infrastructure failure naming the guard, whatever the executor answered — reason `environment`, or `no-result` when the discarded answer was `pending` — the check is cannot-verify once no retry remains, and the attempt counter is unchanged

#### Scenario: A stage round and a check round are probed by one owner
- **WHEN** a stage round and a check round each run in a box with a guard
- **THEN** each is probed before and after its request by the same component, and no executor or round class probes for itself

### Requirement: Image carries the egress plumbing
The sandbox base image SHALL bake in everything egress needs at build time: the CA drop folder and `gnomish-trust-ca` (seam for later TLS interception), proxy settings for tools that ignore proxy env vars (JVM: `JAVA_TOOL_OPTIONS`, `GRADLE_OPTS`; Maven: a root-owned `settings.xml` selected by `MAVEN_ARGS`), and registry endpoints as build parameters rather than hardcoded values.
**Implements**: FR7, UX4 of add-sandbox-core; FR1, FR9 of add-sandbox-base-image

#### Scenario: Gradle build flows through the guard
- **WHEN** a Gradle build inside the box resolves dependencies
- **THEN** the traffic goes through the guard to allowlisted registries despite JVM ignoring proxy environment variables

#### Scenario: Plumbing is inherited, not copied
- **WHEN** an operator Dockerfile builds `FROM` the base and sets no proxy variable of its own
- **THEN** curl, Gradle and Maven inside the box all route through the guard

#### Scenario: An operator selects a Maven mirror
- **WHEN** an operator Dockerfile builds `FROM` the base and sets `GNOMISH_MAVEN_MIRROR` to its own mirror
- **THEN** Maven inside the box names that mirror through the root-owned settings, which the operator did not rewrite

#### Scenario: The reference recipe inherits the plumbing
- **WHEN** the reference recipe is built
- **THEN** it builds `FROM` the base and restates none of the egress plumbing, which it inherits like any operator image

### Requirement: Denial records travel on a channel of their own
The guard SHALL write its records on a stream of its container log that no other writer uses, and the guard process's own output SHALL be reduced to errors. The factory SHALL read records from that stream only. Text chosen by the box SHALL reach that stream only as an encoded string field of a record the guard composed.
**Implements**: FR1, NFR-S1 of fix-egress-denial-channel
**Notes**: The container log counts a read's line bound over both streams together, which is why silencing the guard process is part of the channel and not a second line of defence.

#### Scenario: Allowed traffic does not displace a denial
- **WHEN** a round sends more allowed requests through the guard than the read's line bound and is refused seven others
- **THEN** the round's read returns all seven denials

#### Scenario: The guard process's own output is never a record
- **WHEN** the guard process prints a line of its own that contains a complete record text — a malformed request line, an error, a traceback
- **THEN** the read yields no finding from that line

#### Scenario: A denial is written on the record stream only
- **WHEN** the guard refuses a request
- **THEN** one record of it appears on the record stream and no line about it appears on the other stream

### Requirement: A denial record is a whole typed line
A record SHALL be one whole line of a fixed schema naming its type, the id of the guard start that wrote it, and the sequence number that start assigned. The reader SHALL accept a line only when the whole line parses as one such record with nothing after it, and SHALL drop and count every other line.
**Implements**: FR2, NFR-O1, NFR-S1 of fix-egress-denial-channel
**Notes**: A start id is needed beside the number because a restarted guard container numbers from one again and keeps its container id.

#### Scenario: A record text inside a longer line is not a record
- **WHEN** a line of the record stream carries a complete record text preceded or followed by other characters
- **THEN** the reader drops the line and counts it

#### Scenario: Dropped lines are reported once per read
- **WHEN** a read drops several lines
- **THEN** the factory log carries one aggregate line for that read naming the box and the number dropped

#### Scenario: A record of an unknown type is dropped and counted
- **WHEN** a line is a well-formed record whose type the reader does not know
- **THEN** it becomes no finding and is counted among the dropped lines

#### Scenario: A request's text cannot break a record's line
- **WHEN** a denied request's host or path carries a line break or a quote
- **THEN** the record is still one line and its field holds that text encoded

### Requirement: Denial loss is counted from the guard's numbering
A gap in the sequence numbers the reader sees for one guard start SHALL be recorded as a loss marker — a synthetic finding on the same findings channel as the denials — naming that start and the number of records not read. The factory SHALL infer no loss from the size of a read.
**Implements**: FR4, FR13, NFR-O2, UX2, UX4 of fix-egress-denial-channel
**Notes**: The marker lets a report distinguish "no denials" from "no data".

#### Scenario: A gap in the numbering surfaces as a counted loss
- **WHEN** the first record a read sees for a guard start is numbered more than one above the last one read for that start
- **THEN** the record carrying that read's denials also carries a loss marker naming the number of records between them, and the factory log carries one coded line for it

#### Scenario: A read that fills its bound reports no loss by its size
- **WHEN** a read returns as many lines as its bound allows and the numbering it sees is unbroken
- **THEN** no loss marker is recorded

#### Scenario: A loss marker gates nothing
- **WHEN** a record carries a loss marker
- **THEN** no check verdict, no stage outcome, and no feedback context of a retry changes because of it, exactly as for the denials it stands in for

#### Scenario: A quiet task shows nothing
- **WHEN** a task records no denial and no loss condition occurs
- **THEN** no denial entry and no loss marker appear on any report surface

#### Scenario: A retried attempt reports no loss when nothing was lost
- **WHEN** an attempt records a denial, its checks fail, and the next attempt runs in its own box
- **THEN** the next attempt's record carries no loss marker

### Requirement: The self-check's probe is typed at the source
The first denial of the self-check's probe destination in a guard start SHALL be written as a record typed as the self-check's own, and SHALL never become a denial finding. Every later denial of that destination in the same start SHALL be an ordinary denial record.
**Implements**: FR5, NFR-S2, UX1 of fix-egress-denial-channel
**Notes**: The self-check runs before the first gnome-product process of every box, so the first denial of the probe destination is the factory's.

#### Scenario: The probe's denial is no finding
- **WHEN** a box passes its self-check and its round is refused nothing
- **THEN** the round's record carries no denial

#### Scenario: A later request to the probe destination is an ordinary denial
- **WHEN** a process in the box requests the probe destination after the self-check has run
- **THEN** the round's record carries a denial of that destination

#### Scenario: A restarted guard types its own first probe
- **WHEN** a guard container is started again and the self-check probes it
- **THEN** that start's first denial of the probe destination is typed as the self-check's

### Requirement: The self-check proves the denial channel
After its denied-destination probe is refused, the self-check SHALL read the probe's record back through the denial channel, and SHALL reject the box as an infrastructure failure when the record does not arrive within its bound.
**Implements**: FR6, NFR-P1 of fix-egress-denial-channel
**Notes**: A probe that only observes the refusal proves the allowlist; reading the record proves the path every denial finding takes.

#### Scenario: A box whose probe record does not arrive is rejected
- **WHEN** the guard refuses the probe and no record typed as the self-check's can be read back
- **THEN** the self-check fails naming the probe, the box is kept as any rejected box is, and no gnome-product process runs in it

#### Scenario: The probe record arrives and the box is accepted
- **WHEN** the guard refuses the probe and its record is read back
- **THEN** the self-check passes that probe with one bounded read of the guard log

### Requirement: Denial records are capped at the source
The guard SHALL write at most a fixed number of denial records per start. Beyond it, the guard SHALL write overflow records carrying the running count of denials it suppressed, bounded in number however many denials follow, and the round's record SHALL carry one finding stating the last count read as a lower bound.
**Implements**: FR8, NFR-C1, NFR-O2, UX3 of fix-egress-denial-channel
**Notes**: A cap applied by the reader bounds the report and leaves the log unbounded; applied by the writer it bounds both.

#### Scenario: A denial storm is capped and counted
- **WHEN** a round is refused ten thousand requests
- **THEN** its record carries the cap's number of denials and one finding stating a lower bound of the suppressed denials that is more than half their number, and the factory log carries one coded line for the overflow

#### Scenario: Overflow records stay bounded
- **WHEN** the suppressed count grows from one to ten thousand
- **THEN** the guard has written no more than twenty overflow records

#### Scenario: Below the cap no overflow appears
- **WHEN** a round is refused fewer requests than the cap
- **THEN** its record carries each denial and no overflow finding

#### Scenario: A suppressed denial is still refused
- **WHEN** a request is denied after the cap is reached
- **THEN** the client receives the guard's refusal exactly as before the cap

### Requirement: The guard fails closed
The guard SHALL set a request's refusal before it writes the record of it, and a hook that fails while deciding a request SHALL refuse that request.
**Implements**: FR9, NFR-S3 of fix-egress-denial-channel
**Notes**: Measured on 2026-12-12: an exception in the connect hook otherwise answers the client with an established tunnel to a host outside the allowlist.

#### Scenario: A failing hook refuses
- **WHEN** the guard's decision about a request raises an error
- **THEN** the client receives the guard's refusal and no connection to the destination is opened

#### Scenario: The refusal does not depend on the record
- **WHEN** writing a denial's record fails
- **THEN** the request is refused all the same

### Requirement: One reader of guard records
One component SHALL read guard records. The round's read of its live guard, the resume's read of a kept box's guard and the self-check's read-back SHALL go through it, with the same acceptance of lines, the same loss accounting and the same bound.
**Implements**: FR7, FR11, FR12, NFR-R3 of fix-egress-denial-channel
**Notes**: A read needs no running box: the container log of a stopped guard is read from the host.

#### Scenario: A kept guard's read counts loss like a live one
- **WHEN** the resume reads a kept box's guard whose numbering has a gap
- **THEN** the loss is counted, logged, and recorded with the denials that read found

#### Scenario: Repeated reads of a live guard return each record once
- **WHEN** one process reads the same live guard twice — at a round's close and again on a failure after it
- **THEN** the second read returns only records written after the first

#### Scenario: A restarted guard's records are not confused with the earlier start's
- **WHEN** a guard container is started again and both starts wrote a record numbered one
- **THEN** both records are read, each with its own identity

#### Scenario: A kept guard is read without a position
- **WHEN** a resume finds a kept box whose guard holds denials, some recorded at the branch tip and some not
- **THEN** it reads the guard from its beginning, drops the recorded ones by identity, and hands the others to the resume's record

#### Scenario: The read stays bounded by the tail cap
- **WHEN** a denial read runs
- **THEN** it reads no more than the guard log tail cap

#### Scenario: A new box's source is read from its beginning
- **WHEN** the first round of an attempt reads the denial source of its own box
- **THEN** the source is read from its beginning, and no denial of an earlier box is attached to the round

### Requirement: A check's denials are recorded with the check
When a check request ends, the factory SHALL read the guard of the box the request ran in, and SHALL record the denials read with that check's result — the denials of that request alone, also when several checks share one box. A check's denials SHALL change no verdict and SHALL enter no retry feedback.
**Implements**: FR14, FR15, UX5 of fix-egress-denial-channel
**Notes**: A check's denial explains its failure to the operator; the gnome's feedback stays the check's findings.

#### Scenario: A refused command check shows its denial
- **WHEN** a command check requests a destination outside the allowlist in the attempt's verification box
- **THEN** that check's result carries the denial, and the round's own denials list does not

#### Scenario: Checks sharing a box keep their own denials
- **WHEN** two command checks run one after the other in one verification box and each is refused once
- **THEN** each check's result carries exactly its own denial

#### Scenario: A judge's denial is recorded with the judge check
- **WHEN** a judge request is refused a destination in its own box
- **THEN** that judge check's result carries the denial

#### Scenario: A pending check's denials join its result
- **WHEN** a request of a check is refused a destination and answers `pending`, and a later request of the same check completes
- **THEN** the check's result carries the denial of the earlier request, also when another factory process made the later one

#### Scenario: A check's denial changes no verdict and no feedback
- **WHEN** a check's result carries a denial
- **THEN** the check's verdict, the stage's outcome and the feedback context of a retry are what they would be without it

#### Scenario: A check on the host records no denial
- **WHEN** a check runs with no box
- **THEN** its result carries an empty denials list

#### Scenario: A check box's probe is no finding
- **WHEN** a verification or judge box passes its self-check and its check is refused nothing
- **THEN** the check's result carries no denial

### Requirement: A consult's denials are recorded with the consult
When a request of an arbiter's consult ends, the factory SHALL read the guard of the box the request ran in, and the asking round's record of the consult SHALL carry the denials of all the consult's requests. A consult's denials SHALL change no decision, SHALL enter no text the gnome receives and SHALL not be rendered in the tracker.
**Implements**: FR20, UX7 of fix-egress-denial-channel
**Notes**: The arbiter reads text the gnome could shape; its refused requests are the operator's evidence, not the gnome's feedback.

#### Scenario: A refused consult shows its denial
- **WHEN** an arbiter's consult requests a destination outside the allowlist in its own box and answers
- **THEN** the asking round's record of the consult carries the denial, and neither the round's own denials list nor any check's does

#### Scenario: A retried consult keeps the denials of every try
- **WHEN** a consult's first request is refused a destination and fails on infrastructure, and its second request answers
- **THEN** the consult's record carries the denial of the first request

#### Scenario: A consult's denial changes no decision
- **WHEN** a consult's record carries a denial
- **THEN** the decision built from the consult, the text the gnome's next round receives and the tracker's comments are what they would be without it

#### Scenario: A consult on the host records no denial
- **WHEN** a consult runs with no box
- **THEN** its record carries an empty denials list

### Requirement: A bound environment is released through the read of its denials
An environment bound for one request of a check or of a consult SHALL be released by one operation, which reads the environment's denials before it releases it, and a read that fails SHALL fail neither the request nor the release.
**Implements**: FR21, NFR-R1 of fix-egress-denial-channel

#### Scenario: A consult's box is read before it is released
- **WHEN** a consult's request ends in a box whose guard holds a denial
- **THEN** the denial is read before the box is released

#### Scenario: An unreadable consult guard fails no consult
- **WHEN** the read of a consult's guard throws
- **THEN** the consult's answer stands, its record carries no denial, the box is released and one coded line names the executor and the role

#### Scenario: No second releaser exists
- **WHEN** the production sources of the composition root are scanned
- **THEN** the release of a bound environment is run in exactly one file

### Requirement: A request that throws keeps its denials
A request of a check or of a consult that throws after its environment was bound SHALL end as an infrastructure failure of that request carrying the denials read from the environment, and SHALL not be issued again. A refusal that ends the run SHALL pass unchanged, and the denials read before it SHALL be reported in one coded line that names their number and no destination.
**Implements**: FR23, NFR-R1 of fix-egress-denial-channel

#### Scenario: A check whose request threw keeps its try's denials
- **WHEN** a check's request is refused a destination in its box and then throws
- **THEN** the check's result is an infrastructure failure that carries the denial, and one coded line names the executor and the role with the cause

#### Scenario: A pending check whose poll threw keeps its denials
- **WHEN** the poll of a pending check is refused a destination in its box and then throws
- **THEN** the check's result is an infrastructure failure that carries the denial

#### Scenario: A consult whose request threw keeps its denials
- **WHEN** a consult's request is refused a destination in its box and then throws
- **THEN** the consult's record is a consult that could not be consulted and carries the denial

#### Scenario: A release that throws keeps the try's denials
- **WHEN** a request answers after a denial and the release of its environment throws
- **THEN** the request ends as an infrastructure failure that carries the denial

#### Scenario: A run-ending refusal passes with its denials counted
- **WHEN** a request is refused a destination in its box and then raises a refusal that ends the run
- **THEN** the refusal reaches the run unchanged, and one coded line names the executor, the role and one denial

### Requirement: Denials of an interrupted round are recorded at resume
Before a factory process removes a kept box, it SHALL read the box's guard. The denials no record of the task's history up to its registered commit reports SHALL be written, once each, to the task's interrupted-round denials by a commit of the factory's own, and a guard holding such denials SHALL be removed by a factory process only after that commit landed. A write that fails SHALL leave the box kept.
**Implements**: FR16, FR17, NFR-R4, NFR-R5, UX6 of fix-egress-denial-channel; FR17 of model-task-run-aggregate
**Notes**: A round no process finished has no attempt record and no escalation to hold its denials, which is why the task holds them.

#### Scenario: An interrupted round's denial reaches the task record
- **WHEN** a factory process is killed in a round after the gnome was refused a destination, and another process resumes the task
- **THEN** a commit written before the resumed round starts records that denial among the task's interrupted-round denials

#### Scenario: A kill between the read and the commit loses nothing
- **WHEN** the resuming process is killed after it read the kept guard and before the denials commit landed
- **THEN** the kept box, guard included, is still present, and the next resume records the denial exactly once

#### Scenario: A guard already recorded adds nothing
- **WHEN** a resume reads a kept guard whose denials an earlier resume recorded and whose removal did not happen
- **THEN** no denial is recorded again, no commit is written, and the guard is removed

#### Scenario: A kept guard with nothing to record goes with its box
- **WHEN** a kept box's guard holds no denial the registered commit does not report
- **THEN** the guard is removed with the rest of the box, and no commit is written for it

#### Scenario: An unreadable kept guard does not block the resume
- **WHEN** a kept box's guard log cannot be read
- **THEN** the resume proceeds, records no denial from it, and logs the box it could not read

#### Scenario: A resume from a recorded outcome reads the kept guard first
- **WHEN** a task whose registered commit records a park is resumed while a kept box's guard holds a denial no record reports
- **THEN** the commit that records the resume lands first, and the denials commit lands above it, before the box is removed and before the first round of the continuation

#### Scenario: A return does not record a closed round's denials again
- **WHEN** a container task parked after a round that recorded a denial is returned, with a reply or with none, and its kept box's guard still holds that denial
- **THEN** no denials commit is written for it, and the box is removed

#### Scenario: Discarded work keeps its denials
- **WHEN** a resume with `--discard-work` finds a kept box whose guard holds a denial no record reports, on a tip that is no interrupted verification
- **THEN** the denial is recorded among the task's interrupted-round denials and the box is removed with its work

#### Scenario: A denials commit that cannot land keeps the box
- **WHEN** the denials commit loses its ref transaction to another writer
- **THEN** the box, guard included, is still present, and a later settlement records the denial exactly once

#### Scenario: A delivered task's kept guard is reported, not recorded
- **WHEN** the cleanup of a delivered task removes a kept box whose guard holds a denial
- **THEN** one coded line names the task key and the denial, no commit is written, and the box is removed

### Requirement: A resumed verification carries its round's denials
When the task's registered commit is an interrupted verification, the factory SHALL write no commit for a kept guard's denials; it SHALL report them in one coded line, and the round whose verification is resumed SHALL carry them as its own.
**Implements**: FR16, FR17, NFR-R4 of fix-egress-denial-channel
**Notes**: A commit on a snapshot would erase the interrupted verification, and a kept box left for later would be salvaged against the rule that releases it unsalvaged; so the box goes at once and the line is the trace of the one window.

#### Scenario: A resumed verification carries its round's denials
- **WHEN** a factory process is killed during the verification of a round that was refused a destination, and another process resumes the verification
- **THEN** no commit is written on the snapshot, and the attempt record that closes the verification carries the denial among the round's own

#### Scenario: A resumed verification reports what it hands over
- **WHEN** the resume of an interrupted verification reads a kept guard holding a denial no record reports
- **THEN** one coded line names the task key and the denial before the box is removed

#### Scenario: A pending round's kept guard is reported, not recorded
- **WHEN** the registered commit is a pending round and a kept box's guard holds a denial no record reports
- **THEN** one coded line names the task key and the denial, no commit is written, and the box is removed
