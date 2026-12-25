# Spec Delta: git/git-task-persistence

## ADDED Requirements

### Requirement: The pair is read as one snapshot
A reading of a task's branch and its factory register SHALL return two values that the clone's ref store held at one moment. Every decision and every write that needs both values SHALL take them from one such reading. The reading SHALL answer that a ref is absent only when git said so, and SHALL answer that the read is unavailable when git could not answer.
**Implements**: FR1, FR2, NFR-P1, NFR-R1, NFR-R3 of fix-torn-pair-read
**Notes**: Git answers two separate ref lookups from two states of the store; one pass over the store sees one state (design D1).

#### Scenario: A closing commit landing during a reading splits no pair
- **WHEN** a ref transaction moves the branch and the register while another process reads the pair
- **THEN** the reading holds the two values from before the transaction or the two values from after it

#### Scenario: A sound task is not quarantined by a concurrent closing commit
- **WHEN** an operator's admission lands its commit while a pickup of the same task classifies the branch
- **THEN** the pickup parks the foreign range it read or resumes over the admission, and the task is not quarantined as `Unknown`

#### Scenario: A failed read of the pair is not an absent register
- **WHEN** git cannot answer the reading, as in a directory that is no repository
- **THEN** the reading is reported as unavailable and no branch is classified `Unregistered` or `Bare` from it

#### Scenario: A register that names a missing object is unavailable to every reader
- **WHEN** the clone's register names an object the clone does not hold
- **THEN** a reading of the register alone and a reading of the pair both report the read as unavailable, and neither reports the register as absent

#### Scenario: A ref store that cannot be read is not an absent register
- **WHEN** the clone's ref store is damaged so that a listing of the pair prints no register and reports no error
- **THEN** neither a reading of the register alone nor a reading of the pair reports the register as absent: each reports the read as unavailable or answers the commit the register names

#### Scenario: A register that exists and was not printed is not absent
- **WHEN** a reading of the pair prints the branch and no register, and git reports that the register exists
- **THEN** the pair is read once more, and a second reading without the register is reported as unavailable

#### Scenario: A ref whose name only ends like the task's is not read
- **WHEN** the clone holds another ref whose name ends with the task branch's full name
- **THEN** the reading takes the task branch's own value and ignores the other ref

### Requirement: A ref is absent only when git reports it missing
A read of one ref of the clone SHALL answer one of three things: the ref is present, the ref is absent, or the read is unavailable. It SHALL answer "absent" only after git reported the ref as missing. Every other failure SHALL be unavailability, and no caller SHALL derive absence from it.

**Implements**: FR2, FR12, FR14, FR15 of fix-torn-pair-read.
**Notes**: Git documents the three answers for `git show-ref --exists` alone (design D11).

#### Scenario: A missing ref is absent
- **WHEN** the clone's ref store is sound and holds no ref of the name asked for
- **THEN** the read answers that the ref is absent

#### Scenario: A ref store that cannot be opened hides no ref
- **WHEN** the clone's ref store cannot be opened and the factory asks whether a task branch exists
- **THEN** the read is reported as unavailable, and the task is not taken for one without a branch

#### Scenario: A ref that exists and does not resolve is not absent
- **WHEN** a ref exists and names an object the clone does not hold
- **THEN** the read is reported as unavailable

#### Scenario: A tag of the same name does not stand in for a missing ref
- **WHEN** the clone holds no ref of the name asked for and holds a tag whose name ends with that full name
- **THEN** the read answers that the ref is absent, and the tag's commit is not taken

#### Scenario: A tag named HEAD does not stand in for a missing checkout
- **WHEN** the branch a worktree has checked out no longer exists and the clone holds a ref named `refs/tags/HEAD`
- **THEN** a reading of the worktree's `HEAD` answers that no commit is checked out, and never the tag's commit

#### Scenario: A tag does not stand in for the pinned branch of a task's law
- **WHEN** a task is resumed by hand, its pin names a base branch the clone does not hold, and the clone holds a tag whose name is that branch's full ref name
- **THEN** the resume is refused because the base resolves to no commit, and no law is read from the tag

#### Scenario: The word HEAD is no base on origin
- **WHEN** a task names `HEAD` as its base, with any kind, and origin holds a branch or a tag of that name
- **THEN** the base is refused before any git command runs, the tracking ref of the default branch does not move, and no tag `refs/tags/HEAD` appears in the clone

#### Scenario: A tag of the branch's name does not stand in for the branch of a box
- **WHEN** a box is prepared for a task whose branch is missing from the clone, and a tag of the branch's name exists
- **THEN** the clone step of the box fails with words that name the missing branch, and no box is handed out

#### Scenario: An unreadable ref of the clone is not an outage of origin
- **WHEN** a claimed take locates its task's branch or refreshes its base, the clone cannot read a ref of its own, and origin answers
- **THEN** the take ends as a crashed run that counts towards the fuse, no outage of origin is signalled, and other tasks are still taken

#### Scenario: A damaged ref of the clone that fails the fetch is not an outage of origin
- **WHEN** a claimed take fetches its task's branch, a ref of the clone names an object the clone does not hold, the fetch fails on every attempt, and origin answers
- **THEN** the take ends as a crashed run that counts towards the fuse and carries git's words, no outage of origin is signalled, and the claim is not released outside the abort accounting

#### Scenario: An inspection shows the earlier copy of a branch the fetch did not deliver
- **WHEN** `gnomish status` reads a task whose fetch fails while origin answers, and the clone holds an earlier tracking copy of the branch
- **THEN** it shows that copy and says that the copy was not refreshed and why

#### Scenario: A ref created during the read is read
- **WHEN** a ref is created between the failed read of its id and the question whether it exists
- **THEN** the read answers the id the ref holds

### Requirement: Origin's pair is the fetch's own report
What a touchpoint fetch answers about origin's branch and register SHALL be what that fetch itself reported: the value it wrote for each of the two refs, or the value it found unchanged. A fetch that did not exit zero SHALL answer that origin was not observed, whatever it printed.
**Implements**: FR3 of fix-torn-pair-read
**Notes**: Reading the two tracking refs back after the fetch can mix the results of two fetches (design D2).

#### Scenario: Another fetch between the transfer and its use changes no observation
- **WHEN** a second fetch of the same task moves the tracking refs after a touchpoint fetch finished and before its answer is used
- **THEN** the first fetch's answer still names the pair that the first fetch landed

#### Scenario: An unchanged pair is still reported
- **WHEN** a touchpoint fetch finds origin's branch and register equal to what the clone already holds
- **THEN** its answer names both values, and they are the values origin holds

#### Scenario: A fetch that printed its lines and then failed observed nothing
- **WHEN** a touchpoint fetch reports the values it meant to write and then exits non-zero because one ref could not be written
- **THEN** the answer is that origin was not observed, and neither ref moved

### Requirement: A branch located at origin is judged by the pair its fetch observed
When a touchpoint located a task branch only at origin and its fetch observed origin's pair, every classification and every decision over that location SHALL use the observed tip and register, and SHALL read no tracking ref of the clone for it again. When origin carried no register, the clone's own register SHALL stand in its place.
**Implements**: FR9 of fix-torn-pair-read
**Notes**: A plain `git fetch` moves the tracking branch and never the register, so a later read of the clone's refs need not be a pair of origin (design D8).

#### Scenario: A third party's fetch after the locate changes no shape
- **WHEN** a plain `git fetch` moves the task's tracking branch after a touchpoint's fetch observed a parked pair and before the branch is classified
- **THEN** the shape is the one of the observed pair, and the task is not classified as a foreign range

#### Scenario: The adopted head and the shape come from one observation
- **WHEN** a pickup classifies a branch located only at origin and then adopts it from the same location, and the create is not refused
- **THEN** the head is created at the tip the shape was read at

#### Scenario: A status read of an observed branch shows the observed pair
- **WHEN** `gnomish status` reads a task whose branch a touchpoint located only at origin and observed
- **THEN** the report is read at the observed register

#### Scenario: An origin that lost its register is read at the clone's register
- **WHEN** the observation carried no register and the clone holds one
- **THEN** the location is read at the clone's register, and it is not classified as a branch with no register

#### Scenario: A usage read of an observed branch walks from the observed register
- **WHEN** `gnomish usage` reads a task whose branch a touchpoint located only at origin and observed with its register
- **THEN** the walk starts at the observed register

### Requirement: A push sends one reading of the pair
Every push of a task SHALL send the commit ids of one reading of the pair, one id for the branch and one for the register, in one atomic push that forces neither ref. A clone that holds no register for the task SHALL push nothing for it and SHALL report the push as failed.
**Implements**: FR4, NFR-S1 of fix-torn-pair-read
**Notes**: A push that names two refs lets git resolve them one after the other (design D3).

#### Scenario: A closing commit landing during a push splits no pushed pair
- **WHEN** a ref transaction moves the branch and the register after a push read the pair and before git sent it
- **THEN** origin receives the pair that was read, the branch and the register of one moment

#### Scenario: A register that would move backwards rejects the whole push
- **WHEN** the read pair's register is not a descendant of origin's register
- **THEN** origin moves neither the branch nor the register

#### Scenario: A clone without a register pushes nothing
- **WHEN** a push runs for a task whose register the clone does not hold
- **THEN** nothing is sent to origin and the push is reported as failed

### Requirement: A hand push the factory advises carries the pair
A command the factory gives an operator to push a task by hand, or to check whether origin holds it, SHALL name the task branch and its register together, each in full, and the push SHALL be one atomic push.
**Implements**: FR10 of fix-torn-pair-read
**Notes**: A park's commit moves both refs, so a push of the branch alone leaves origin's register behind it (design D9).

#### Scenario: A park that origin lacks names an atomic push of both refs
- **WHEN** a park's delivery fence exhausted its attempts and the park report says that origin is behind
- **THEN** the command in the report is one atomic push that names the task branch and the register in full

#### Scenario: A park whose delivery is unverified names both refs to check
- **WHEN** a park's delivery push did not run to its own exit and the park report says the delivery could not be verified
- **THEN** the report names the task branch and the register to check at origin, and the same atomic push for both

#### Scenario: A refused admission names an atomic push of both refs
- **WHEN** `gnomish admit` refuses a range and tells the operator how to remove it from origin's branch
- **THEN** the command it prints is one atomic push that sets the task branch and the register to the registered commit, forcing the branch alone under a lease

### Requirement: An adoption holds the register it observed
The adoption of a task branch from origin SHALL create the local head in one ref transaction that also verifies that the clone's register is still the one the adoption stood on: the observed register when origin carried one, otherwise the clone's own, which may be absent. When the transaction is refused and no local head exists, the adoption SHALL locate the branch again and adopt what the new observation carries, a bounded number of times.
**Implements**: FR5, NFR-R2, NFR-O1 of fix-torn-pair-read
**Notes**: The adoption still moves no register; it only refuses to create a head beside a register it did not see (design D4).

#### Scenario: A register that moved before the create lands no head
- **WHEN** the clone's register changes between the observation and the create
- **THEN** no local head is created by that transaction

#### Scenario: The adoption follows the newer observation
- **WHEN** a create was refused because the register moved and the branch is located again
- **THEN** the local head is created at the newly observed tip beside the newly observed register

#### Scenario: An origin without a register is adopted only beside no register
- **WHEN** the observation carried no register and the clone holds none
- **THEN** the local head is created and the clone still holds no register

#### Scenario: A clone register survives an adoption from an origin that lost its own
- **WHEN** the observation carried no register and the clone holds one
- **THEN** the local head is created and the clone's register is unchanged

### Requirement: An admission reports the commit it wrote
`gnomish admit` SHALL name, in the line it prints, the commit its own ref transaction created, and SHALL not read the branch again to learn it.
**Implements**: FR6 of fix-torn-pair-read
**Notes**: The line is the operator's record of what the command did (UX1).

#### Scenario: A commit written above the admission does not change its line
- **WHEN** another instance writes a commit onto the branch right after the admission's ref transaction
- **THEN** the admission's line names the admission commit, not the later one

### Requirement: A write through the task worktree stands on one reading
A factory write through a task worktree SHALL read the pair before it reads anything at the register, SHALL read the register's files at the commit that reading named, and SHALL land its commit under that same reading. When the pair moved since the reading, the write SHALL land nothing and SHALL fail with the step named.
**Implements**: FR8 of fix-torn-pair-read
**Notes**: A version read after the work was done checks nothing; the container writes already read first (design D7).

#### Scenario: A commit landing during a host lifecycle write fails that write
- **WHEN** another writer lands a commit on the task branch after a host lifecycle write read the pair and before it lands its own commit
- **THEN** the lifecycle write lands nothing and fails, and the other writer's commit is the branch tip

#### Scenario: A host lifecycle write reads both documents at one registered commit
- **WHEN** the register moves between the host lifecycle write's read of `task.json` and its read of `state.json`
- **THEN** both documents are the ones of the registered commit the write read first

#### Scenario: A resume in a box reads both documents at one registered commit
- **WHEN** a closing commit lands between the read of `task.json` and the read of `state.json` of a resume in a box
- **THEN** both documents are those of the commit the register named at the first read, and no decision is made on documents of two commits

#### Scenario: A commit landing during a host round commit fails that round commit
- **WHEN** another writer lands a commit on the task branch after a host round commit read the pair and before it lands
- **THEN** the round commit lands nothing and the persist fails

#### Scenario: A commit landing during a host snapshot fails that snapshot
- **WHEN** another writer lands a commit on the task branch after a host round snapshot read the pair and before it lands
- **THEN** the snapshot lands nothing and the persist fails

#### Scenario: A commit landing during a host salvage fails that salvage
- **WHEN** another writer lands a commit on the task branch after a host salvage read the pair and before it lands
- **THEN** the salvage lands nothing and fails

### Requirement: The pair's refs are resolved only by listed owners
The production files that name a task's local branch head or its register in order to read or move them SHALL be listed in one architecture check, each with its reason. A production file outside the list that names either SHALL fail the build.
**Implements**: FR7 of fix-torn-pair-read
**Notes**: A separate lookup looks harmless on its own, so the list is what makes a new one visible (design D6).

#### Scenario: A new resolver of the task head fails the build
- **WHEN** a production file that is not listed names a task's local branch head or its register
- **THEN** the architecture check fails and names the file

## MODIFIED Requirements

### Requirement: Origin's pair is acted on only as observed
A decision that writes a task's branch or register from origin's state SHALL use only what that touchpoint's own fetch landed. When origin did not answer the fetch, the factory SHALL move neither ref, adopt no branch and park no task for it, and SHALL say that origin was not observed. The fetch SHALL land origin's branch whether or not it fast-forwards. When origin answered that it carries no register, the clone's fetched copy of one SHALL be removed in the same step.
**Implements**: FR20 of harden-verification-integrity; FR15 of fix-torn-pair-read
**Notes**: A remote-tracking ref is a copy with no date: a plain `git fetch` moves the tracking branch and never the fetched register (design D24).

#### Scenario: A tracking ref another fetch moved decides nothing
- **WHEN** a plain `git fetch` moved the tracking branch ahead of the local one and the reconcile's own fetch fails
- **THEN** neither the branch nor the register moves, one line says origin was not observed, and the run continues on the clone's pair

#### Scenario: A rewritten origin branch is observed
- **WHEN** origin's task branch no longer descends from the tip the clone's remote-tracking ref holds, and a touchpoint fetches it
- **THEN** the fetch lands origin's tip and answers it as observed, with a local branch and with none, and no pickup of that clone answers "not observed" for it

#### Scenario: A failed fetch parks no task
- **WHEN** a take finds a task branch only as a remote-tracking ref and its touchpoint fetch does not deliver because origin does not answer
- **THEN** no head is created, the task is not quarantined as `Unregistered`, and the claim returns to the pool

#### Scenario: A register origin no longer carries leaves no copy behind
- **WHEN** origin answers that it carries no register for the task and the clone holds a fetched copy of one
- **THEN** the fetched copy is removed and the clone's own register is unchanged

#### Scenario: A clone register survives an origin that lost its own
- **WHEN** the local branch is behind origin's, origin carries no register, and the clone's register is on origin's line
- **THEN** the branch moves to origin's tip, the clone's register stays, and the next push restores origin's register
