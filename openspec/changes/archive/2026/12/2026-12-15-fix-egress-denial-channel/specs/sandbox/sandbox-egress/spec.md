# Spec Delta

## ADDED Requirements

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
Before a factory process removes a kept box, it SHALL read the box's guard. The denials no record at the task's registered commit reports SHALL be written, once each, to the task's interrupted-round denials by a commit of the factory's own, and a guard holding such denials SHALL be removed by a factory process only after that commit landed. A write that fails SHALL leave the box kept.
**Implements**: FR16, FR17, NFR-R4, NFR-R5, UX6 of fix-egress-denial-channel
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
- **THEN** the denials commit lands before the box is removed and before the commit that records the resume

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

## MODIFIED Requirements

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

## REMOVED Requirements

### Requirement: Denial read-back is durable across processes
**Reason**: A box serves one attempt (ADR 0021), so no guard is read by a later round and a durable read position never applies to a live guard; design D10 of fix-egress-denial-channel removes it. Fate of each scenario:
- "The position never advances ahead of its record" — dropped (D10): no position is durable. A record lost after its read leaves the box kept, and the resume's read covers it: "A kept guard is read without a position" under "One reader of guard records".
- "A position lives only as long as its guard log" — dropped (D10).
- "The position and its record ride one commit" — dropped (D10).
- "The read stays bounded by the tail cap" — moved, title kept, to "One reader of guard records" in this capability.
- "Resume by another instance does not re-report past denials" — dropped (D10): it describes a resume over a surviving guard, a state ADR 0021 removed. What still holds is "A new box's source is read from its beginning" under "One reader of guard records".
- "A lost read position prefers duplicates over silence" — dropped (D10): there is no position to lose.
- "A denial is reported once while the position holds" — dropped (D10); within one process the promise is "Repeated reads of a live guard return each record once" under "One reader of guard records".
**Migration**: None for operators. A branch document carrying a read position stays readable; the position is ignored (`git/git-task-persistence`, "A recorded read position is ignored").

### Requirement: Denial loss is visible in the report
**Reason**: Loss is now counted from the guard's numbering instead of inferred; replaced by "Denial loss is counted from the guard's numbering". Fate of each scenario:
- "A loss marker gates nothing" — moved, title kept, to "Denial loss is counted from the guard's numbering" in this capability.
- "A source gone with recorded denials surfaces as loss" — dropped (D10, FR13): after ADR 0021 the marker fires on every retry that follows a recorded denial, although the earlier guard was read in full. The loss it was meant for is now recorded: "Denials of an interrupted round are recorded at resume".
- "A saturated tail cap surfaces as loss" — dropped (D5): replaced by "A gap in the numbering surfaces as a counted loss" and "A read that fills its bound reports no loss by its size" under "Denial loss is counted from the guard's numbering".
- "A quiet task shows nothing" — moved, title kept, to "Denial loss is counted from the guard's numbering" in this capability.
**Migration**: None. A loss marker recorded before this change stays in its document as the finding it is.
