# tracker/github-tracker

## ADDED Requirements

### Requirement: A condition task is an issue with the condition label
The GitHub adapter SHALL keep a condition task as an open issue wearing a fifth configurable
label, `condition`, provisioned at startup with the other four. Its title SHALL name the
executor, the account, the reason, the model scope and the reset time; its body SHALL open with
the structural record and continue with text telling a human that closing the issue ends the
hold. Closing the issue SHALL close the condition; a called human SHALL be the needs-human
label on that issue.
**Implements**: FR5, FR16, UX1, UX2 of add-subscription-limit-gate
**Notes**: The label's default name is `gnomish:condition`.

#### Scenario: Recording creates one labelled issue
- **WHEN** a condition is recorded against a repository holding no open condition issue
- **THEN** one open issue wears the condition label, its title names the executor, the account, the reason, the model scope and the reset time, and its body opens with the record

#### Scenario: Updating rewrites the same issue
- **WHEN** an open condition is recorded again with a later reset instant
- **THEN** the same issue carries the new record and the new title, and no issue was created

#### Scenario: A record aimed at a closed issue opens a new issue
- **WHEN** a condition issue is closed by a human and the condition is recorded again under that issue's reference
- **THEN** one new open issue wears the condition label and carries the record, and the closed issue is still closed

#### Scenario: A human closing the issue closes the condition
- **WHEN** a human closes a condition issue
- **THEN** the next listing of open conditions does not contain it

#### Scenario: A called human is the needs-human label
- **WHEN** a human is called on a condition
- **THEN** the issue wears the condition label and the needs-human label

#### Scenario: The label is provisioned with the others
- **WHEN** the adapter starts against a repository that lacks the condition label
- **THEN** the label exists afterwards with its default color and description

#### Scenario: The label name is configurable
- **WHEN** the tracker subsection names another label for `condition`
- **THEN** condition issues are created and listed under that label

### Requirement: Issues with the condition label are outside every task query
The ready query, the open query and the single-issue fetch SHALL treat an issue wearing the
condition label as no task, whatever other factory label it wears. The held marker SHALL be a
structural comment of its own kind on the task's thread, carrying the condition's executor,
account and model scope, with the note as the comment's human text.
**Implements**: FR9, FR15 of add-subscription-limit-gate
**Notes**: An instance older than this capability drops the unknown marker kind with a warning and reads the task as an ordinary returned one. A held marker that names no model scope is dropped the same way.

#### Scenario: A condition issue with the needs-human label is not an open task
- **WHEN** a condition issue wears the needs-human label and the open query runs
- **THEN** the result does not contain it and the count of open fronts is unchanged

#### Scenario: A condition issue with the ready label is not a ready task
- **WHEN** a condition issue wears the ready label and the ready query runs
- **THEN** the result does not contain it

#### Scenario: The held marker is one comment with the note
- **WHEN** a claimed task is marked as held with a note
- **THEN** the task's thread carries one structural comment of the held kind whose human text is the note

#### Scenario: The held fact is read from the thread the listing already fetches
- **WHEN** the ready query lists a task whose latest held marker no claim follows
- **THEN** the entry names the marker's condition and no request beyond the comments read was made

#### Scenario: A later claim clears the held fact after its comment is removed
- **WHEN** a held task is claimed again, that claim's comment is removed as stale, and the ready query lists the task
- **THEN** the entry names no condition

#### Scenario: The removal of the marking claim keeps the held fact
- **WHEN** the claim that marked a task as held is removed as stale and the ready query lists the task
- **THEN** the entry names the marker's condition
