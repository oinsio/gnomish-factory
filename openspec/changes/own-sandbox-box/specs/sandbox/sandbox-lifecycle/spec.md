# Spec Delta: sandbox/sandbox-lifecycle

## ADDED Requirements

### Requirement: A removal reaches one box
A decision to remove a box SHALL be carried out on that box and on no other. The sweep and the aged reaper SHALL remove the box that the judged object belongs to, by the names of that box's own objects. They SHALL NOT remove another box of the same environment key, in their own project or in another.
**Implements**: FR7, NFR-P2, G2 of own-sandbox-box
**Notes**: The box of an object is read from the object's own name, which carries the suffix minted at the box's creation; an object that belongs to no box is removed by its own name, as before.

#### Scenario: A stale verification box is removed and the live one stays
- **WHEN** the sweep finds the unowned verification box a dead run left, while a live tenure of the same task runs a check in another verification box
- **THEN** every object of the stale box is removed, and every object of the live box is still there and still running

#### Scenario: An aged kept box does not take the current box of its task
- **WHEN** the aged reaper disposes a kept round box past its retention age, while the same task runs a round in another round box
- **THEN** the kept box is removed, and the running round box is untouched

#### Scenario: Two projects with one task key keep their boxes
- **WHEN** project A's sweep disposes a box of a task key that a box of project B on the same daemon also carries
- **THEN** every object of project B's box is still there

#### Scenario: The removal of one box lists nothing by task key
- **WHEN** the sweep removes one box
- **THEN** it issues no listing filtered by the task label alone, for the guard read or for the removal

### Requirement: The owner of a box is one value
The owner of a box SHALL be the factory instance and the claim epoch its stamp carries. Whether a box was created by the present tenure SHALL have one definition, and the resume's settlement and the sweep's ownership verdict SHALL both read it. A stamp that carries no instance SHALL have no owner, and no owner SHALL NOT count as the present tenure.
**Implements**: FR8, NFR-R2, G4 of own-sandbox-box
**Notes**: A `manual` run has no claim epoch, so its present tenure is the process's instance.

#### Scenario: A resume settles the boxes of an earlier epoch and leaves its own
- **WHEN** an instance resumes a task under a new claim epoch while a box of the same instance and an earlier epoch survives
- **THEN** the earlier box is settled, and a box the present tenure created is neither stopped nor removed

#### Scenario: The resume and the sweep agree on the present tenure
- **WHEN** a box is stamped with this instance and the epoch the tenure book holds for its task
- **THEN** the resume's settlement leaves it, and the sweep's verdict for it is owned

#### Scenario: A manual run's own boxes are its process's
- **WHEN** a `manual` run resumes a task while a box another process created for it survives
- **THEN** the other process's box is settled, and a box this process created is left

#### Scenario: An object without the instance label has no owner
- **WHEN** the sweep or a resume reads an object whose stamp carries no instance label
- **THEN** the read does not fail, the sweep's verdict for the object is unstamped as before, and the resume does not take it for an object of the present tenure

### Requirement: A run takes only the round boxes of its own task
A resume, a discard and the keep at the end of a run SHALL take the boxes whose stamp names the run's task and the role of a round box. They SHALL NOT select a box by the ending of an environment key. A box whose stamp carries no task key SHALL be selected by its role label. An object whose name names no box SHALL be passed over and left to the sweep.
**Implements**: FR5, FR6, NFR-R2, G2 of own-sandbox-box
**Notes**: The round box of a task `X-v` and the verification box of a task `X` carry the same environment key, so the key alone cannot tell them apart (design D6).

#### Scenario: A resume leaves the verification box of a task that shares its key
- **WHEN** a task whose id is `X-v` is resumed while a live run of task `X` checks an attempt in a verification box of the same project
- **THEN** the verification box of `X` is neither stopped nor removed, and no salvage helper is started over its volume

#### Scenario: A kept box of an older build is still settled
- **WHEN** a resume finds a kept round box of its task that an older build stamped with a role label and no task key label
- **THEN** the box is settled as a box an earlier tenure left, and its work is salvaged as before

#### Scenario: An object of the released version is passed over and swept by age
- **WHEN** a resume and a sweep meet an object the released version made, which carries no role, no instance and no minted suffix in its name
- **THEN** the resume passes it over, and the sweep removes it by its own name once it is past its age, as before

#### Scenario: A lone guard that cannot be told is left to the sweep
- **WHEN** a resume lists a guard whose box has no other object left and whose stamp carries no task key
- **THEN** the resume passes it over, and the sweep reads that guard and removes it by its own name

### Requirement: An undelivered listing of boxes is no list
A listing of boxes that docker did not deliver SHALL NOT be read as an empty list. A resume or a discard that cannot list the boxes of its task SHALL stop with a failure that names the task and carries docker's words. It SHALL salvage nothing and SHALL remove nothing.
**Implements**: FR5, UX5, G1 of own-sandbox-box

#### Scenario: A failed listing at resume removes no box
- **WHEN** a resume asks for the boxes an earlier tenure left and docker refuses or cuts off the listing
- **THEN** no box is stopped, salvaged or removed, and the resume fails with the task's key and docker's words

#### Scenario: A kept box is not passed over without a word
- **WHEN** a kept box of the task exists and the listing that would find it is not delivered
- **THEN** the resume does not continue as if no box were kept, and the box's guard is left unread and in place

#### Scenario: A failed listing under discard removes no box
- **WHEN** an operator resumes with `--discard-work` and the listing of the task's boxes is not delivered
- **THEN** no box is removed and the command fails with docker's words

### Requirement: A keep that cannot list its boxes does not change the run's outcome
The keep at the end of a run SHALL be best effort. When docker does not deliver the listing of the task's boxes, the keep SHALL stop no box, SHALL write one coded warning that names the task and carries docker's words, and SHALL NOT fail the run.
**Implements**: FR5, UX6, NFR-O1 of own-sandbox-box
**Notes**: The keep runs after the outcome of the run is recorded and pushed; a box it could not stop is stopped by the next keep or by the sweep, as after a refused stop.

#### Scenario: A failed listing at the keep leaves a recorded park a park
- **WHEN** a run parks a task, records and pushes the outcome, and docker refuses or cuts off the listing of the keep that follows
- **THEN** the run ends with the result and the exit code of the park, the reconciliation with origin still runs, and one coded warning names the task and quotes docker

#### Scenario: An unreachable runtime at the keep is reported once
- **WHEN** the runtime is unreachable when the keep at the end of a run would list the task's boxes
- **THEN** no box is stopped, one coded warning carries docker's words, and the run's recorded outcome stands

### Requirement: One path stops and removes a box
The end of a box SHALL have one owner that holds its steps and their order: stop the container, read the guard, salvage the work, remove the objects, answer what is left. The run's own disposal, the resume's settlement, the sweep and the operator's removal SHALL use it, and each SHALL name the steps it runs. Under the resume's rule a box whose guard holds a denial that no record of the task reports SHALL stay until that denial has a carrier.
**Implements**: FR9, FR10, NFR-R3, NFR-R4 of own-sandbox-box
**Notes**: The sweep and the operator's removal keep the rule "report and remove", since neither reads a task branch; a run's own box was read by its round and is removed with no second read.

#### Scenario: The resume keeps a box until its denials have a carrier
- **WHEN** a resume settles a kept box whose guard holds a denial no record of the task reports
- **THEN** the box and its guard are still there until the denial is recorded, handed to the resumed verification, or reported as recorded nowhere, and they are removed after that

#### Scenario: The sweep and the operator report and remove
- **WHEN** the sweep or `gnomish boxes rm` removes a box whose guard holds denial records
- **THEN** the guard is read first, one coded warning names what it held, and the box is removed

#### Scenario: A run's own box is removed with no second read
- **WHEN** a run disposes the round box whose round it closed
- **THEN** the box is removed through the same path, and its guard is not read again

#### Scenario: The fate of kept denials is decided outside the composition root
- **WHEN** the production sources of the composition root are scanned for the decision between recording kept denials, handing them over and reporting them
- **THEN** none is found there, and the composition root only wires the service of the core that decides it

#### Scenario: One file removes the objects of a box
- **WHEN** the production sources of the sandbox are scanned for the removal of a box's container, guard, volume or network
- **THEN** one file holds the removal commands of a box

### Requirement: Each caller of a disposal keeps its steps
A run's own box and a box the sweep removes SHALL be removed with no stop before, whether its container runs or not. The resume SHALL stop a box, read its guard and salvage its work before it removes it, and SHALL leave a box whose salvage did not settle. The operator's removal SHALL stop a running box it was told to include, and SHALL remove no object of a box whose stop was refused.
**Implements**: FR9, NFR-R4 of own-sandbox-box
**Notes**: These are the steps each caller runs today; a stop before every removal would make each verification attempt wait for the runtime's stop, and a sweep that left running boxes would never remove a stale running verification box (design D8).

#### Scenario: The sweep removes a running box that holds no work as it is
- **WHEN** the sweep finds an unowned verification box or judge box whose container still runs
- **THEN** every object of that box is removed in the same pass, and no stop is asked first

#### Scenario: A run removes its verification box with no stop
- **WHEN** a run disposes the verification box of an attempt that ended while the box's container still runs
- **THEN** the box is removed, and the run does not wait for a stop of the container

#### Scenario: A box whose salvage did not settle stays, and its denials are handed over
- **WHEN** a resume settles a kept box whose salvage does not reach the branch
- **THEN** the box, its volume and its guard are still there for the next resume, and the denials its guard held are handed to the caller all the same

#### Scenario: A refused stop ends the operator's removal
- **WHEN** an operator removes a running box with running boxes included and the runtime refuses the stop
- **THEN** no object of the box is removed, and the command names the objects still there

## MODIFIED Requirements

### Requirement: Ownership labels at creation
Every Docker object the factory creates, of any kind and of any role, SHALL be stamped atomically at creation with labels carrying factory ownership, the task environment key, the task key, the ownership mode, the project identity, its role and the creating instance, and for a `tracked` object the claim epoch and the commit it serves. No factory object SHALL exist without them. Labels SHALL carry no credentials or secrets.
**Implements**: FR2, NFR-S1 of add-serve-sandbox-lifecycle; FR11 of harden-verification-integrity; FR6, NFR-S1 of own-sandbox-box
**Notes**: The mode is `tracked` for claim-backed tasks and `manual` for `gnomish run`. Labels are fixed at creation and there is no post-creation labelling step; the stamp is what lets a later pass tell the present tenure's objects from a past one's.
**Notes**: The instance is one identity per process, the one its claims are issued under. Role, instance and claim epoch decide ownership. The round or commit an object serves is descriptive: an operator reads it, no verdict does, and only an object created for that round or commit carries it.

#### Scenario: Object is born owned
- **WHEN** a slot creates a task container concurrently with a sweep evaluation
- **THEN** the container already carries its whole stamp at the instant it becomes listable, and the sweep classifies it by those labels and never as unknown

#### Scenario: No secret material in labels
- **WHEN** any factory object's labels are inspected on the host
- **THEN** they contain only the ownership marker, the sanitized environment key, the sanitized task key, the mode, the project identity, the role, the instance identifier, the claim epoch and a commit id

#### Scenario: Every object of a box carries the same stamp
- **WHEN** a box is created
- **THEN** its container, volume, network and guard carry the same task key, instance, claim epoch and served round or commit, so a remnant of a failed disposal is judged like the box it belonged to

#### Scenario: The stamped instance is the one the claim was issued under
- **WHEN** a process claims a task and creates a box for it
- **THEN** the instance label of every object of the box equals the instance the claim marker names, and every other object the process creates carries the same instance

#### Scenario: A tracked object is not created without its tenure's epoch
- **WHEN** a `tracked` creation is asked for a task whose tenure holds no claim epoch
- **THEN** the creation is refused before any object exists

### Requirement: A disposal answers what it left
The removal of a box SHALL answer whether every object of the box is gone. A box SHALL be
reported disposed only when it is. The objects a removal left SHALL be named once, on the plane
of whoever asked for the removal, and a box of which only some objects are gone SHALL be a
remnant.
**Implements**: FR21, G10 of model-task-run-aggregate; FR7 of own-sandbox-box
**Notes**: The answer is judged by what the runtime still lists for the box, so a removal that found some objects already gone is not a failure.

#### Scenario: A disposal that left an object is not reported as disposed
- **WHEN** the runtime refuses to remove the volume of a box a run disposes
- **THEN** no line says the box is disposed, and one coded warning names the task key and the volume left

#### Scenario: A repeated disposal of a box that is gone answers gone
- **WHEN** a box is disposed twice, or by two processes at once
- **THEN** each disposal answers that the box is gone, and no warning is written

#### Scenario: A box the runtime could not list is not reported as gone
- **WHEN** the runtime does not answer the listing that follows the removal steps of a box
- **THEN** the disposal answers that the objects of that kind are left, and no line says the box is disposed

#### Scenario: A sweep that finds no box of a key reports no disposal
- **WHEN** the sweep is to dispose an object that carries a box's role and whose name names no box of its environment key
- **THEN** the object's verdict is that of a refused removal, and no verdict says it was disposed

#### Scenario: A removal by the operator that left an object says so and fails
- **WHEN** the runtime refuses to remove an object of a box the operator removes
- **THEN** the command names the box and the object left, and exits with 4
