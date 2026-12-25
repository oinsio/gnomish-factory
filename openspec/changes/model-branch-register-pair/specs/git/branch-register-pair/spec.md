# Spec Delta: git/branch-register-pair

## Purpose

How the pair of a task branch and its factory register is moved in a clone, repeated after a
refused move, compared, judged and delivered to origin. The pair has one writer, one rule of
repetition and one delivery, whatever process runs git.

## ADDED Requirements

### Requirement: The pair has one writer of its ref transaction
Every move of a task branch or of its factory register in a clone SHALL be one ref transaction that names the expected value of each ref it moves or holds. One owner SHALL build that transaction for every writer, whether the writer works through a task worktree or over the clone's object store alone, and one renderer SHALL produce its text.
**Implements**: FR1, NFR-S2 of model-branch-register-pair
**Notes**: Before model-branch-register-pair a commit built over the object store moved the pair through a second text of the transaction, which had no verification lines.

#### Scenario: Both ways of writing render the same transaction
- **WHEN** the same move of the pair is written through a task worktree and over the object store
- **THEN** git receives the same transaction text in both, and the two clones hold the same two refs afterwards

#### Scenario: A move over the object store verifies what it does not move
- **WHEN** a commit built over the object store moves the branch while its move names a ref that must stay as read, and that ref moved since the reading
- **THEN** neither ref moves

#### Scenario: One file spells the ref transaction
- **WHEN** the production sources are scanned for the command that writes a ref transaction
- **THEN** one file spells it, and a seeded second speller fails the build

#### Scenario: A closing commit is one object write and one ref transaction
- **WHEN** a closing commit is written over the object store
- **THEN** the commit object is written first and one ref transaction follows, as before model-branch-register-pair, and no other durable step is made

### Requirement: The pair changes only by its named transitions
The factory SHALL change the pair in a clone only by one of these transitions: born with its first closing commit, head created at a base, head created from an observed pair, closed by a closing commit, advanced by an admitted gnome range, moved to origin's line, register brought forward to origin's, and left register removed. A transition that is not allowed for the standing of the pair SHALL be refused before any ref transaction is sent, with the pair named as it was read.
**Implements**: FR2, FR24, NFR-S2 of model-branch-register-pair
**Notes**: The standings are: no register, at the register, above the register, diverged from the register. Which transition each standing allows is the state table of design D2.
**Notes**: The requirement is about the factory's writes. A gnome's own commits in a host worktree, the register a touchpoint fetch lands while the clone holds no head, and the refs beside the pair that a transfer writes are the named exemptions of design D2.
**Notes**: When a left register may be removed is the requirement "A register left in the clone is removed only on origin's answer" of git/git-task-persistence. This requirement binds the removal to the one writer.

#### Scenario: A closing commit on a diverged pair is refused before git runs
- **WHEN** a closing commit is asked for on a pair whose register is neither the tip nor an ancestor of it
- **THEN** the transition is refused with both commits named, and no ref transaction was sent

#### Scenario: A gnome range is admitted only above a register
- **WHEN** a gnome range is to be admitted on a pair that has no register or has diverged from it
- **THEN** the transition is refused and the branch does not move

#### Scenario: A range judged for another reading moves nothing
- **WHEN** a closing commit is asked for with a judgement that was made for another reading of the pair
- **THEN** the transition is refused and neither ref moves

#### Scenario: A closing harvest lands on a pair that stands at its register
- **WHEN** a round in a box ends with no admission in between, the pair stands at its register, and the box's closing commit lies above the tip over a range that was inspected
- **THEN** the branch and the register both move to the closing commit

#### Scenario: The branch of a new host task is created by a ref transaction
- **WHEN** a host task is created on a base commit the clone holds and the clone holds no head of the task branch
- **THEN** the head is created at the base by one ref transaction, and no `git branch` command ran

#### Scenario: A taken branch name is answered as already existing
- **WHEN** a host task is created while the clone already holds a head of the task branch
- **THEN** the creation answers that the branch already exists, and the head is where it was

#### Scenario: A left register is removed by a transition of the pair
- **WHEN** the creation of a task finds a register without a head in the clone, and origin answers in the same step that it carries no branch of the task
- **THEN** the register is removed by the one writer of the pair, through the transition "left register removed", and no other class builds that ref transaction

#### Scenario: A head is created at a base only beside no register
- **WHEN** a host task is created on a base commit while the clone holds a register of the task and no head
- **THEN** the ref transaction that would create the head is refused, and no head exists afterwards

#### Scenario: A resync of the worktree writes no ref
- **WHEN** the pair was moved to origin's line in host mode and the worktree is brought behind it
- **THEN** the command that resyncs the worktree names no commit, and the head holds the value the ref transaction gave it

### Requirement: A move of the pair has one answer on both process seams
A move of the pair SHALL be answered as landed, as a lost race, as refused with nothing moved, or as unknown, by the same answer type for a write through a task worktree and for a write over the object store. A lost race SHALL be answered only when a ref the move named no longer holds the value the move expected.
**Implements**: FR3 of model-branch-register-pair
**Notes**: How a refusal is told apart is the requirement of answer-git-questions-once for a ref transaction. This requirement binds both process seams to one answer type.

#### Scenario: A write over the object store that lost a race answers a lost race
- **WHEN** another writer moves the branch between the reading and a move written over the object store
- **THEN** the move answers a lost race that names the branch, and neither ref moved

#### Scenario: A held lock answers nothing moved on both seams
- **WHEN** the lock of the ref store is held for longer than git waits, and a move is written through a task worktree and another over the object store
- **THEN** both answer "refused with nothing moved" with git's words

### Requirement: A move refused with nothing moved is repeated
Every writer of the pair SHALL repeat a move that git refused while no ref moved, with the same reading and the same content, at most twice after the first try. When the last try is refused the same way, the writer SHALL fail with git's words and SHALL NOT name a second writer.
**Implements**: FR4, NFR-R2, NFR-O2, UX2 of model-branch-register-pair

#### Scenario: A lifecycle commit lands after the ref store was busy
- **WHEN** the lock of the ref store is held during the first try of a lifecycle commit and is free at the second
- **THEN** the lifecycle commit lands, both refs name it, and one INFO line says the move was repeated

#### Scenario: A host closing commit lands after the ref store was busy
- **WHEN** the lock of the ref store is held during the first try of a host round commit and is free at the second
- **THEN** the round commit lands and the round does not fail

#### Scenario: An admitted harvest lands after the ref store was busy
- **WHEN** the lock of the ref store is held during the first try of a harvest admission and is free at the second
- **THEN** the range is admitted and the branch stands at its top

#### Scenario: A ref store that stays locked fails the write with git's words
- **WHEN** the lock of the ref store is held through all three tries of a move
- **THEN** the write fails, the failure quotes git, and it names no second writer

#### Scenario: A repeated move adds no wait of the factory's own
- **WHEN** a move is refused with nothing moved and is tried again
- **THEN** the next try starts with no pause of the factory's own, and the rule of repetition holds no clock and no sleeper

### Requirement: A lost race is repeated only by a writer that builds its content again
A writer whose content is a function of the reading alone SHALL, after a lost race, read the pair again, build its content again and try once more, at most twice after the first try. These writers are the reconcile with origin, the adoption of a branch, the import of a salvage and the operator admission. Every other writer SHALL land nothing after a lost race and SHALL fail with the step named.
**Implements**: FR4, NFR-R2, NFR-R3 of model-branch-register-pair
**Notes**: A round commit, a snapshot, a host salvage and a lifecycle commit carry content that was decided on the earlier reading, so they fail, as the requirement "A write through the task worktree stands on one reading" says.

#### Scenario: An admission that lost a race admits over the new reading
- **WHEN** another writer lands a commit between the reading of an operator admission and its move
- **THEN** the admission reads the pair again, judges the range of the new reading and lands on the new tip

#### Scenario: A lifecycle commit that lost a race fails
- **WHEN** another writer lands a commit between the reading of a lifecycle commit and its move
- **THEN** the lifecycle commit lands nothing, the write fails with the step named, and the other writer's commit is the tip

#### Scenario: Three lost races name a second writer
- **WHEN** a reconcile with origin loses a race at each of its three tries
- **THEN** it fails and says that a second writer holds the branch

#### Scenario: The bound of the tries is declared once
- **WHEN** the production sources are scanned for the number of tries of a move of the pair
- **THEN** one file declares it

### Requirement: Two commits relate in one vocabulary
Inside the git code two commits SHALL relate as the same, as ancestor, as descendant or as diverged, and no other vocabulary SHALL exist for it. Where a tip stands against its register SHALL be derived from that relation. A question about ancestry that git did not answer SHALL never become one of these values.
**Implements**: FR5, FR13 of model-branch-register-pair
**Notes**: What an unanswered ancestry question leads to is the requirement of answer-git-questions-once. The factory keeps its own fact about a branch, built from the standing by one mapper.

#### Scenario: A register that is an ancestor of the tip stands below it
- **WHEN** the register names an ancestor of the branch tip
- **THEN** the pair stands above its register, and the branch shape read from it is the one read before model-branch-register-pair

#### Scenario: A local branch that is missing is not a relation
- **WHEN** a reconcile with origin finds no local branch
- **THEN** it moves nothing and answers that there is nothing to reconcile, without naming a relation of two commits

#### Scenario: The standing maps to every branch fact
- **WHEN** each standing of a pair is mapped to the factory's fact about the branch
- **THEN** every standing has one fact, and the commits the fact names are those of the reading

### Requirement: A range of commits has one verdict
A range of commits judged by the factory SHALL have one verdict type with three values: passed, violated and cannot verify. A violated range SHALL become a boundary violation and a range that cannot be verified SHALL become the failure of the operation that asked, each through one translation. The rule a range is inspected by SHALL reach the judgement through a port of the pair model.
**Implements**: FR6 of model-branch-register-pair

#### Scenario: A violated range is a boundary violation on every path
- **WHEN** a range that changes a factory-owned path is judged at a host round close, at a harvest admission, at a salvage import and at a lifecycle write
- **THEN** each ends as a boundary violation that carries the same reason

#### Scenario: A range that cannot be verified is never a violation
- **WHEN** git does not answer while a range is inspected
- **THEN** the verdict is "cannot verify" with git's words, the operation that asked fails, and nothing is attributed to the gnome

#### Scenario: The judgement takes the inspection as a port
- **WHEN** a range is judged for a reading of the pair
- **THEN** the judgement is given an inspection that already holds its rule, and the pair model names no type of the rule

### Requirement: A delivery to origin has one outcome
Delivering the pair to origin SHALL be answered as delivered, as origin behind, as unverified or as no origin, by one outcome type for every push of a task. The question whether the clone has an origin SHALL be asked once for one delivery.
**Implements**: FR7, NFR-P1 of model-branch-register-pair

#### Scenario: One delivery asks about origin once
- **WHEN** a delivery fence runs in a clone with an origin and its first push is refused
- **THEN** the question about origin was asked once for the whole fence

#### Scenario: An unanswered question about origin is unverified
- **WHEN** git does not answer whether the clone has an origin
- **THEN** the delivery answers unverified with git's words, and nothing is pushed

#### Scenario: One file asks the delivery's question about origin
- **WHEN** the production sources of the push classes are scanned for the question about origin
- **THEN** the delivery service is the only one that asks it

### Requirement: The first push of a new task confirms at origin after a failure
One attempt of the first push of a new task SHALL be one plain push of the pair. When that push did not report success, the delivery SHALL ask origin once for the listing of the task's branch and register. It SHALL answer delivered when origin lists the branch at the commit the clone holds, and it SHALL send one push over the left register when origin lists a register and no branch. An attempt SHALL ask origin nothing before its push.
**Implements**: FR19, FR24, NFR-P1 of model-branch-register-pair
**Notes**: This is the attempt of the first push as refuse-task-with-gone-branch left it (its design D4). The retry of the whole attempt stays with its caller, which asks once for all attempts whether the clone has an origin.
**Notes**: What the push over a left register may carry is the requirement "One push form may carry a lease" of git/git-task-persistence. This requirement gives that push one sender.

#### Scenario: A first push that lands asks origin nothing
- **WHEN** the first push of a new task reports success
- **THEN** one push ran and no other command was sent to origin

#### Scenario: A first push that failed but landed is delivered
- **WHEN** the first push of a new task does not report success and origin then lists the branch at the commit the clone holds
- **THEN** the attempt is answered as delivered, after one push and one question

#### Scenario: A first push beside a left register replaces it
- **WHEN** the first push of a new task is rejected and origin then lists a register and no branch of the task
- **THEN** one push over the left register is sent with the listed commit, and the attempt is answered as delivered when it lands

#### Scenario: Three attempts ask once whether the clone has an origin
- **WHEN** the first push of a new task is tried three times
- **THEN** the question whether the clone has an origin was asked once, before the first attempt

#### Scenario: One file sends the push over a left register
- **WHEN** the production sources are scanned for the callers of the push form that carries a lease
- **THEN** the one implementation of the port to origin is the only caller

### Requirement: No origin keeps its consequence for each consumer
A delivery that answers "no origin" SHALL lead to these consequences and no other: a park proceeds with no replication note; an external check answers that its attempt commit cannot be delivered; a best-effort push sends nothing and logs nothing; an operator admission reports that there is no origin.
**Implements**: FR9, NFR-R4, UX1 of model-branch-register-pair
**Notes**: These are the consequences before model-branch-register-pair. The park's consequence was reached through the answer "delivered"; it is now stated for the answer "no origin".

#### Scenario: A park without origin carries no note
- **WHEN** a host-mode task parks in a clone with no origin
- **THEN** the park proceeds, its report carries no replication note, and no remote was contacted

#### Scenario: An external check without origin cannot deliver
- **WHEN** an external check runs in a clone with no origin
- **THEN** the check answers that its attempt commit cannot be delivered and names the missing remote

#### Scenario: A best-effort push without origin is silent
- **WHEN** a lifecycle commit lands in a clone with no origin
- **THEN** nothing is pushed and no line is logged for the push

### Requirement: The delivery fence asks origin after a push that was cut off
The delivery fence SHALL have one implementation for a park and for an external check. After a push that was cut off by its deadline, it SHALL ask origin once whether origin carries the commit: it SHALL answer delivered when origin carries it, origin behind when origin answers without it, and unverified when origin does not answer. After a push that was interrupted it SHALL ask nothing and answer unverified.
**Implements**: FR8, UX3 of model-branch-register-pair
**Notes**: Before model-branch-register-pair the fence of an external check asked nothing after a cut-off push and answered "could not be verified".

#### Scenario: An external check proceeds when origin carries the commit after a cut-off push
- **WHEN** the push of an external check's attempt commit is cut off by its deadline and origin then answers that it carries the commit
- **THEN** the delivery is answered as delivered and the check polls

#### Scenario: A park and an external check answer alike after a cut-off push
- **WHEN** a park's push and an external check's push are each cut off, and origin answers the same for both
- **THEN** both fences give the same outcome

#### Scenario: An interrupted push asks origin nothing
- **WHEN** the push of a delivery fence is interrupted
- **THEN** the outcome is unverified and no further command is sent to origin

#### Scenario: Origin silent after a cut-off push is unverified
- **WHEN** a push is cut off by its deadline and origin does not answer the question that follows
- **THEN** the outcome is unverified, and it does not say that origin is behind

### Requirement: A touchpoint fetch names the task branch in full
A touchpoint fetch SHALL ask origin for the task branch by its full ref name under `refs/heads/`. A tag on origin whose name equals the branch name SHALL never be landed as origin's branch.
**Implements**: FR10 of model-branch-register-pair
**Notes**: The requirement holds only if task 1.1 of model-branch-register-pair shows that git lands the tag for a short name. If git lands the branch, the requirement is removed before implementation.

#### Scenario: A tag named like the task branch is not fetched as the branch
- **WHEN** origin holds a branch `gnomish/T-1` and a tag `gnomish/T-1` on another commit, and a touchpoint fetches task `T-1`
- **THEN** origin's observed tip is the branch's commit

#### Scenario: A tag alone is not a branch
- **WHEN** origin holds a tag `gnomish/T-1` and no branch of that name, and a touchpoint fetches task `T-1`
- **THEN** the fetch answers that origin carries no such branch, and no tracking ref is written

### Requirement: A register in a clone without a head follows origin by a ref transaction
No fetch SHALL write the register of a task in a clone. A touchpoint fetch SHALL land origin's register in its tracking copy alone. In a clone that holds no head of the task, the factory SHALL then set the register to the observed one by one ref transaction that verifies that the clone still holds no head and names the register's value as it was read. When that transaction is refused, the register SHALL stay and the branch SHALL be located again.
**Implements**: FR25, NFR-S2 of model-branch-register-pair
**Notes**: The requirement holds only if task 1.6 of model-branch-register-pair shows that the forced in-place fetch can move a register under a head. If the measurement refutes it, the requirement is removed before implementation.
**Notes**: The requirement "An adoption holds the register it observed" of git/git-task-persistence stands as it is: after this transaction the clone's register is the observed one, which is what the adoption verifies (design D22).

#### Scenario: A register under a head is not moved by a fetch
- **WHEN** a touchpoint of a clone without a head runs while another process creates the head of the task and lands a closing commit
- **THEN** the clone's register names that closing commit afterwards, and the touchpoint's fetch wrote the tracking copy alone

#### Scenario: A clone without a head takes origin's register
- **WHEN** a touchpoint observes origin's register in a clone that holds no head of the task and an older register or none
- **THEN** the clone's register names the observed commit, set by one ref transaction that verified that no head exists

#### Scenario: A register that equals origin's costs no write
- **WHEN** a touchpoint observes a register that the clone already holds
- **THEN** no ref transaction is sent
