# Spec Delta: git/git-answers

## Purpose

How the factory reads git's answer to a question about a clone, and which answers it may act on.
A failure of git is never taken for the answer "no".

## ADDED Requirements

### Requirement: A question to git has three answers
A question the factory asks git SHALL be answered "yes", "no" or "git did not answer". It SHALL be answered "no" only for the exit code that git documents as "no" for that command. Every other non-zero exit, and a command that did not run to its own exit, SHALL be "git did not answer".
**Implements**: FR1 of answer-git-questions-once
**Notes**: The exit codes are read from one table, confirmed against real git on macOS and Linux (design D1).

#### Scenario: The documented exit code is the answer no
- **WHEN** git exits with the code it documents as "no" for the command asked
- **THEN** the answer is "no"

#### Scenario: Another exit code is not the answer no
- **WHEN** git exits with a non-zero code that it does not document as "no" for the command asked
- **THEN** the answer is "git did not answer", and it carries the command and git's words

#### Scenario: A command that was cut off is not the answer no
- **WHEN** the git command is interrupted or killed on its deadline, whatever exit code it left
- **THEN** the answer is "git did not answer"
- **AND** it says whether the command was interrupted or killed on its deadline

### Requirement: An unanswered question is never read as no
No consumer SHALL obtain "no" from "git did not answer". A consumer that has no case of its own for an unanswered question SHALL receive a refusal that carries the git command, git's words and how the invocation ended. A step whose contract is that it never fails the operation it follows SHALL skip its work and report git's words, and SHALL NOT throw.
**Implements**: FR2, NFR-R2, NFR-O1, UX1 of answer-git-questions-once
**Notes**: How the invocation ended is kept because a listing of task branches stops on a read that was cut off and lists a branch as not read on a read git refused (design D2).

#### Scenario: A claimed run meets an unanswered question
- **WHEN** a question the run depends on is not answered while the instance holds the claim
- **THEN** the run ends as a crashed run that carries git's words
- **AND** no ref of the task is moved

#### Scenario: A best-effort step meets an unanswered question
- **WHEN** a best-effort push or a reconciliation after a recorded outcome meets an unanswered question
- **THEN** the step is skipped and one log line names the command and git's words
- **AND** the run's recorded outcome stands

#### Scenario: A lifecycle push after a landed commit does not fail the write
- **WHEN** a lifecycle commit has landed and the question about `origin` before its push is not answered
- **THEN** the lifecycle operation succeeds, the push is skipped, and one WARN names git's words
- **AND** the push is not skipped silently as for a clone without `origin`

#### Scenario: An interrupted question stops a listing of branches
- **WHEN** a listing of task branches asks how a tip relates to its register and the command is interrupted
- **THEN** the listing stops with the refusal, and the branch is not listed as one that could not be read

### Requirement: Ancestry is asked in one place
The question whether one commit is an ancestor of another SHALL be answered from git's documented exit codes: zero is "yes" and one is "no". The factory SHALL NOT judge a branch as diverged, delete a register, discard a local line or skip a push because the question was not answered.
**Implements**: FR3 of answer-git-questions-once

#### Scenario: A failed ancestry question deletes no register
- **WHEN** a diverged branch is reconciled under a tenure, origin holds no register, and git cannot answer whether the clone's register is on origin's line
- **THEN** the reconciliation fails with git's words and the clone's register is not deleted

#### Scenario: A failed ancestry question does not quarantine a sound branch
- **WHEN** git cannot answer whether the register is an ancestor of the branch tip
- **THEN** the reading of the pair fails with git's words, and the branch is not classified as diverged

#### Scenario: A failed ancestry question does not discard a local line
- **WHEN** git cannot answer how the clone's tip relates to origin's tip
- **THEN** the local line is kept and the reconciliation fails with git's words

#### Scenario: A commit that is not an ancestor is still answered no
- **WHEN** both commits are held by the clone and the first is not an ancestor of the second
- **THEN** the answer is "no" and the caller acts on it as before

### Requirement: The presence of a commit is held, not established or unanswered
The question whether the clone holds a commit SHALL answer that the commit is held, that it is not established, or that git did not answer. It SHALL answer "held" only when git read the commit. It SHALL answer "not established" only for the exit code with which git reports that it found no such commit. An object that git reports as unreadable SHALL be "git did not answer".
**Implements**: FR4 of answer-git-questions-once
**Notes**: Git gives one exit code for a commit the clone does not hold and for a commit in a pack it could not read, and no command tells them apart (design D5, measured). So the answer is not named "missing".

#### Scenario: A damaged object is not a missing commit
- **WHEN** the loose object of a commit exists in the clone and git reports that it cannot read it
- **THEN** the question is not answered, and the commit is not taken for a missing one

#### Scenario: A base commit that cannot be read is not a missing base
- **WHEN** the loose object of a task's base commit exists in the clone and git reports that it cannot read it
- **THEN** the creation of the task branch fails with git's words, and the base is not reported as missing

### Requirement: A commit that is not established is acted on only by declining
A consumer SHALL act on the answer "not established" only by declining. It SHALL NOT create a branch on that answer, SHALL NOT push on it, and SHALL NOT record the commit as absent from origin.
**Implements**: FR4, NFR-R3 of answer-git-questions-once

#### Scenario: A commit origin holds and the clone does not
- **WHEN** the factory compares its tip with a tip of origin that the clone has not fetched
- **THEN** the commit is answered "not established", and the catch-up push is declined as before

#### Scenario: A commit in a pack git cannot read is not established
- **WHEN** the clone holds a commit in a pack whose index git cannot read
- **THEN** the commit is answered "not established", and no branch is created and no push is made on that answer

### Requirement: An operator's revision is resolved by git and keeps its accepted forms
A revision as an operator wrote it SHALL be a value apart from a ref name and a commit id, and one owner SHALL ask git to resolve it. The owner SHALL answer the commit, that the revision does not resolve, or that git did not answer. Every form of a revision that is accepted before this change SHALL stay accepted: a short name, a full ref name, a full commit id, and an abbreviated commit id in either letter case.
**Implements**: FR14, NFR-S1, UX3 of answer-git-questions-once

#### Scenario: A base given as a full ref name
- **WHEN** an operator starts a run with `--base refs/heads/main` and the clone holds that branch
- **THEN** the base resolves to the branch's commit, as before

#### Scenario: A base given as an abbreviated commit id
- **WHEN** an operator starts a run with `--base` and the first seven characters of a commit the clone holds, in lower or upper case
- **THEN** the base resolves to that commit with no contact to origin, as before

#### Scenario: A revision that does not resolve
- **WHEN** git answers that the revision names no commit
- **THEN** the answer is "does not resolve", and the operator reads the refusal of today

#### Scenario: A revision that git could not resolve is not an unknown name
- **WHEN** git fails while it resolves the revision, or the command is cut off
- **THEN** the question is not answered, and the revision is not reported as one that resolves to no commit

### Requirement: The presence of a path in a commit has three answers
The question whether a commit carries a path SHALL answer that the path is there, that it is not there, or that git did not answer. It SHALL answer "not there" only when git listed the commit's tree and printed no entry for the path.
**Implements**: FR5, NFR-R3 of answer-git-questions-once

#### Scenario: A commit without the path
- **WHEN** git lists the tree of the commit and prints no entry for the path
- **THEN** the answer is "not there"

#### Scenario: A tree that cannot be listed
- **WHEN** git fails to list the tree of the commit
- **THEN** the question is not answered, and the path is not taken for a missing one

#### Scenario: An aborted run keeps the registered state file
- **WHEN** an `Aborted` outcome is written and git cannot answer whether the registered commit carries `state.json`
- **THEN** the write fails, and no `Aborted` commit without `state.json` is written

#### Scenario: A cleanup is not skipped on an unanswered question
- **WHEN** a pending marker is cleared and git cannot answer whether the registered commit carries `task.json`
- **THEN** the clear fails with git's words and is not logged as already done

### Requirement: A file is missing only when its path is not in the commit
A read of a file's content at a commit SHALL report the file as missing only when the path is not in the commit's tree. A read that failed for any other reason SHALL be a refusal with git's words.
**Implements**: FR5 of answer-git-questions-once

#### Scenario: A task with recorded rounds is not started over
- **WHEN** a container-mode resume reads `state.json` at the registered commit and git fails to read it though the commit carries the path
- **THEN** the resume fails with git's words, and the task does not start from its first stage

#### Scenario: A failed read of task.json is not a delivered task
- **WHEN** a container-mode take reads `task.json` at the branch tip and git fails to read it though the tip carries the path
- **THEN** the take fails with git's words, and the task is not handled as delivered and cleaned up

#### Scenario: A failed read of task.json on the host is not a delivered task
- **WHEN** a host take reads `task.json` at the registered commit and git fails to read it though the commit carries the path
- **THEN** the take fails with git's words, and the task is not handled as delivered and cleaned up

#### Scenario: A commit that carries no state file
- **WHEN** the registered commit carries no `state.json`
- **THEN** the file is reported as missing and the task starts at its first stage, as before

#### Scenario: A law directory that cannot be listed is not an empty law
- **WHEN** git fails to list a law directory of a commit that carries it
- **THEN** the law is not opened as an empty one, and the failure carries git's words

### Requirement: The text of a held commit is read or the read fails
The subject, the message and the parents of a commit SHALL be read from git or the read SHALL fail. A read that failed SHALL NOT be an empty text, a missing parent, or the answer that the commit is not the cleanup commit.
**Implements**: FR6 of answer-git-questions-once

#### Scenario: A harvested commit with an unreadable second parent
- **WHEN** the factory verifies a harvested state commit and git fails to read the commit's parents
- **THEN** the verification fails as unverifiable, and the commit is not accepted as one with a single parent

#### Scenario: A failed subject read is not a gnome violation
- **WHEN** the factory judges a snapshot and git fails to read the commit's message
- **THEN** the judgement is "cannot verify", and no boundary violation is reported

#### Scenario: A failed subject read is not an undelivered task
- **WHEN** the factory asks whether the registered commit is the cleanup commit and git fails to read its subject
- **THEN** the read fails with git's words, and the task is not classified as not delivered

### Requirement: A working tree is clean only on an answered status
The factory SHALL take a working tree for clean only when `git status` ran to its own exit with code zero and printed no entry. A status that failed SHALL NOT be read as "nothing to salvage".
**Implements**: FR7, FR12, NFR-S2 of answer-git-questions-once
**Notes**: The in-box script's readings are trusted no more than before. What leaves the box is still judged by the harvest admission on the host (design D11).

#### Scenario: A failed status on the host does not skip the salvage
- **WHEN** the host salvage asks whether the worktree has leftovers and `git status` fails
- **THEN** the salvage fails with git's words, and the leftovers are not reported as none

#### Scenario: A failed status in the box does not end the salvage as nothing left
- **WHEN** the in-box salvage script runs `git status` and the command fails
- **THEN** the script exits with a failure, and not with the code that means nothing is left to commit

#### Scenario: A failed tree question in the box does not skip the restore
- **WHEN** the in-box salvage script asks whether `HEAD` carries the state directory and the command fails
- **THEN** the script exits with a failure, and nothing is staged

### Requirement: The origin of a clone has three answers
The question about a clone's `origin` SHALL answer its URL, that no `origin` is configured, or that git did not answer. It SHALL answer "no origin" only for the exit code git documents for a remote that is not there.
**Implements**: FR8, NFR-R3 of answer-git-questions-once

#### Scenario: A clone without origin
- **WHEN** the clone has no remote named `origin`
- **THEN** the answer is "no origin", and every push point stays a silent no-op as before

#### Scenario: A park is not delivered on an unanswered question
- **WHEN** the delivery fence of a park asks about `origin` and the command is cut off or fails
- **THEN** the park is reported as not verified, and not as delivered

#### Scenario: A first push is not skipped on an unanswered question
- **WHEN** the first push of a task asks about `origin` and git does not answer
- **THEN** the first push fails with git's words

#### Scenario: A task is not routed fresh on an unanswered question
- **WHEN** a fetch of a task branch did not deliver and the question about `origin` is not answered
- **THEN** the task is not classified as one with no branch

#### Scenario: The project identity is not derived without the URL
- **WHEN** the sandbox identity of a project is derived and git does not answer the question about `origin`
- **THEN** the derivation fails with git's words, and no identity is derived as for a clone without `origin`

### Requirement: A refused write is a lost race only when a ref moved
A ref transaction SHALL have three answers: written, lost race, and refused with nothing moved. After a ref transaction that git refused, the factory SHALL read the refs the transaction named and compare them with the values it expected. The refusal SHALL be a lost race only when one of them differs. Otherwise it SHALL be refused with nothing moved, and it SHALL carry git's words.
**Implements**: FR9, NFR-P1 of answer-git-questions-once

#### Scenario: A ref that moved is a lost race
- **WHEN** a ref transaction is refused and one of its refs no longer holds the expected value
- **THEN** the write is reported as a lost race, and a writer that retries reads the pair again

#### Scenario: A refusal with unmoved refs is not a lost race
- **WHEN** a ref transaction is refused in every pass and every ref it named still holds the expected value
- **THEN** the write fails with git's words when the passes are spent
- **AND** the report does not say that a second writer holds the branch

#### Scenario: A write that was cut off has an unknown outcome
- **WHEN** the ref transaction did not run to its own exit
- **THEN** the outcome is reported as unknown, as before, and the refs are not read to guess it

### Requirement: A refused write is repeated within the existing passes
A writer that repeats a refused write SHALL repeat a lost race and a refusal with nothing moved alike, and only within the number of passes it has before this change. When the passes are spent, it SHALL name a second writer only if the last pass lost a race, and otherwise it SHALL fail with git's words. A writer that does not repeat a refused write before this change SHALL NOT gain a retry.
**Implements**: FR9, NFR-R1, UX2 of answer-git-questions-once
**Notes**: The reftable backend takes one lock for the whole ref store, and git waits on it for a bounded time inside each transaction. A refusal with nothing moved is what a lock held longer than that wait gives, so it is repeated and not failed at once (design D9).
**Notes**: `model-branch-register-pair` (sequenced after this change) modifies this requirement: "refused, nothing moved" is then repeated by every writer of the pair within one bound (its design D4).

#### Scenario: A lock held for a moment does not fail the write
- **WHEN** a ref transaction is refused once while another writer holds the lock of the ref store, no ref moved, and the lock is released before the next pass
- **THEN** the next pass writes, and the operation succeeds

#### Scenario: A refused write adds no pass
- **WHEN** a ref transaction is refused in every pass, for either reason
- **THEN** the writer makes as many passes as it makes before this change, and no more

### Requirement: Git names are checked where they are built
Inside the git modules a commit id, a full ref name, a short branch name and a commit range SHALL each be a value that is checked once, where it is built. A full ref name SHALL start with `refs/`, a commit id SHALL be one full object id, and a range SHALL be built from two commit ids.
**Implements**: FR10, NFR-S1 of answer-git-questions-once

#### Scenario: A short name is not a ref name
- **WHEN** a ref name that does not start with `refs/` is built
- **THEN** the construction is refused

#### Scenario: An abbreviated id is not a commit id
- **WHEN** a commit id is built from text that is not 40 or 64 lowercase hexadecimal characters
- **THEN** the construction is refused

#### Scenario: A range cannot carry an option
- **WHEN** a commit range is rendered for git
- **THEN** it is the two commit ids joined by two dots, and nothing else

### Requirement: Git exit codes are read only by listed owners
The production files of the git modules that read the exit code of a git invocation, and the files that spell the command of an owned question, SHALL be listed in one architecture spec with a reason each. A file outside a list SHALL fail the build.
**Implements**: FR11 of answer-git-questions-once

#### Scenario: A new reader of an exit code fails the build
- **WHEN** a production file of `adapters/git` or `gitobjects` that is not listed reads the exit code of a git invocation
- **THEN** the architecture spec fails and names the file

#### Scenario: A second speller of an owned question fails the build
- **WHEN** a production file other than the owner spells the git command of an owned question
- **THEN** the architecture spec fails and names the file

#### Scenario: A stale entry fails the build
- **WHEN** a listed file no longer reads an exit code or no longer spells the command
- **THEN** the architecture spec fails and names the entry

### Requirement: A failed check of the clone is named as a failure
The check of the clone's ref format and the check that a task worktree is registered SHALL report a git command that failed as a failure with git's words. Neither SHALL report it as another ref format or as a worktree that is not registered.
**Implements**: FR13 of answer-git-questions-once

#### Scenario: A failed ref format read does not advise a new clone
- **WHEN** `git rev-parse --show-ref-format` fails in the factory clone
- **THEN** the refusal says that the format could not be read and quotes git, and it does not say that the clone uses another format

#### Scenario: A failed worktree listing is not an unregistered worktree
- **WHEN** `git worktree list` fails while the factory checks a task worktree
- **THEN** the check fails with git's words, and the directory is not treated as an unregistered one
