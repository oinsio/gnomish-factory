# Spec Delta: git/git-library-boundary

## Purpose

Which part of the factory's git code is a library that knows git and no task, which modules it
is, what that part may depend on, and what the factory hands to it. The boundary is what lets
the git code leave the factory's build as a library of its own.

## ADDED Requirements

### Requirement: Every class of the git adapter belongs to one of three layers
Every production class of the git code SHALL belong to exactly one layer: generic git, the pair of a branch and its register, or the factory's record on the branch. Each layer SHALL be a package of its own. While a class of the first two layers still lies in the adapter's package, the build SHALL fail when it has no assignment, and when an assignment names a class that is gone.
**Implements**: FR11, G3 of model-branch-register-pair
**Notes**: The first two layers are the library. The third is the factory's adapter over it, and it is where the task, the envelope, the round and the lifecycle are known.

#### Scenario: A new class without a layer fails the build
- **WHEN** a production class is added to the git adapter and no layer is written for it
- **THEN** the architecture spec fails and names the class

#### Scenario: A deleted class leaves no assignment behind
- **WHEN** a production class of the git adapter is deleted and its assignment stays
- **THEN** the architecture spec fails and names the stale assignment

#### Scenario: The adapter's package holds the record layer alone
- **WHEN** the production classes of the adapter's package are listed after the change
- **THEN** none of them is assigned to the generic layer or to the pair layer

### Requirement: The library layers do not depend on the factory
A class of the generic layer or of the pair layer SHALL import no type of the domain, of the application, of the sandbox, of the event catalog or of another factory module. The packages of the library that a class may import SHALL be those of the library's own modules and of its two leaves.
**Implements**: FR12, G2, G3, G4 of model-branch-register-pair
**Notes**: The two leaves are the subprocess leaf and the untrusted-text leaf. Both are JDK-only and name no concept of the factory.

#### Scenario: A factory import in the pair model fails the build
- **WHEN** a class of the package of the pair model imports a type of the domain or of the application
- **THEN** the architecture spec fails and names the class and the import

#### Scenario: A new factory import in a library layer fails the build
- **WHEN** a class of the generic layer or of the pair layer gains an import of a factory type
- **THEN** the architecture spec fails and names the class and the import

#### Scenario: A listed import that is gone fails the build
- **WHEN** a class of a library layer no longer has an import the committed list holds for it
- **THEN** the architecture spec fails until the entry is removed

#### Scenario: The library names no ref namespace of the factory
- **WHEN** the production sources of the library's modules are scanned for the factory's register namespace and quarantine namespace
- **THEN** neither is found

### Requirement: A lower layer does not name a higher one
A class of the generic layer SHALL name no class of the pair layer or of the record layer, and a class of the pair layer SHALL name no class of the record layer.
**Implements**: FR12 of model-branch-register-pair

#### Scenario: A generic class that names a record class fails the build
- **WHEN** a class of the generic layer uses a class of the record layer that the committed list does not hold
- **THEN** the architecture spec fails and names both classes

#### Scenario: A pair class that needs a fact of the record takes it through a port
- **WHEN** the reconcile of the pair needs to know whether a local line may be given up
- **THEN** it asks a port of the pair layer, and it names no class of the record layer

### Requirement: The boundary's lists only shrink
The factory imports of the two library layers and the references from a lower layer to a higher one SHALL each be a committed list that the build compares with the code for equality. For each list a committed record SHALL hold the lengths the list had, one line for every lowering. The build SHALL fail when a length in a record is higher than the one before it, or when the last length is not the length of its list. Both lists SHALL be empty when the change is complete.
**Implements**: FR23, G3 of model-branch-register-pair
**Notes**: Equality of a list alone lets an import and its line be added together. The record makes a raise a line whose number is higher than the line above it, which the build refuses without reading the history of commits.

#### Scenario: An added line with an unchanged recorded length fails the build
- **WHEN** a factory import is added to a class of a library layer together with its line in the committed list
- **THEN** the architecture spec fails, because the length of the list no longer equals the last recorded length

#### Scenario: A recorded length that rises fails the build
- **WHEN** a line is added to a record of lengths with a number higher than the line before it
- **THEN** the architecture spec fails and names the record and the two numbers

#### Scenario: A removed import lowers the recorded length
- **WHEN** a factory import is removed from a class of a library layer
- **THEN** the architecture spec fails until the line is deleted and a lower length is recorded

#### Scenario: Both lists are empty when the library is cut out
- **WHEN** the two library layers are built as modules of their own
- **THEN** the list of factory imports and the list of upward references are empty and the last recorded length of each is zero

### Requirement: The architecture gates see the git code wherever it lies
Every architecture spec that walks the sources of the git code SHALL take its directories from one owner of the roots of the git code, and that owner SHALL hold every directory that holds a class of the three layers. The build SHALL fail when a class of the three layers lies outside those roots, when a spec spells a source directory of the git code itself, and when a spec names a source file of the git code that does not exist.
**Implements**: FR26, G3 of model-branch-register-pair
**Notes**: A spec that walks one directory stays green when a class leaves that directory, and then checks less. The move of the two library layers into packages and modules of their own would do that to every such spec.

#### Scenario: A class outside the roots fails the build
- **WHEN** a production class or a test of the three layers of the git code lies in a directory that the owner of the roots does not hold
- **THEN** the architecture spec fails and names the file

#### Scenario: A spec that walks a directory of its own fails the build
- **WHEN** an architecture spec spells the path of a source directory of the git code and is not listed as a spec about the record layer alone
- **THEN** the architecture spec fails and names that spec and the path

#### Scenario: A path to a moved file fails the build
- **WHEN** an architecture spec names a source file of the git code by a path where no file lies
- **THEN** the architecture spec fails and names that spec and the path

#### Scenario: A gate sees a class of a library module
- **WHEN** a seeded offender is placed in a library module after the module split
- **THEN** every spec that walks the git code reads it

### Requirement: The library answers with its own types
The types that the library answers with SHALL be declared in the library: the relation of two commits, the standing of a tip against its register, the verdict of a range, the move of the pair, the outcome of a delivery, where a branch was found, what an adoption and a reconcile came to, and what the fetch of a base came to. The domain and the application SHALL keep answer types in their own words, and one mapper in the record layer SHALL build each of them.
**Implements**: FR13, G2 of model-branch-register-pair
**Notes**: The answer types of the application and of the domain keep the names and the members they had before model-branch-register-pair.

#### Scenario: The application holds no relation of two commits
- **WHEN** the production sources of the application are scanned for a type that names how two commits relate
- **THEN** none is found

#### Scenario: The pair layer does not use the factory's branch fact
- **WHEN** the production classes of the generic layer and of the pair layer are scanned for the domain's fact about a branch tip
- **THEN** none imports it

#### Scenario: Every answer of the library has a word of the port
- **WHEN** each member of an answer type of the library is given to its mapper
- **THEN** the mapper answers one value of the port's type or throws the port's exception, and no member is left without either

#### Scenario: A location survives the way to the port and back
- **WHEN** a location of a branch that the library answered is mapped to the port's type and handed back for an adoption
- **THEN** the library receives the location it answered

#### Scenario: One file builds each word of a port
- **WHEN** the production sources are scanned for the construction of a port's answer type that a mapper builds
- **THEN** the mapper and the listed files of the record layer are the only ones that construct it

### Requirement: A refused base reads as before
The report of a refused base and its remedy for the operator SHALL be built in the record layer from the cause the library answers. For every cause the report and the remedy SHALL be those the factory gave before the change, word for word.
**Implements**: FR13, UX5 of model-branch-register-pair
**Notes**: The remedy is advice to the operator of the factory, so the library does not hold it.

#### Scenario: Every cause of a refused base keeps its report
- **WHEN** each cause for which git refused a base is mapped to the port's refusal
- **THEN** its text and its remedy equal those of the same refusal before model-branch-register-pair

#### Scenario: A cause carries the facts its report prints
- **WHEN** a base is refused because its name is a branch and a tag at origin
- **THEN** the cause the library answers carries both commits, and the report names both as before

### Requirement: The git library is modules of its own
The git library SHALL be the modules of the transfer argv, of the object store, of the generic layer and of the pair layer. The modules of the generic layer and of the pair layer SHALL depend on the library's modules below them, on the subprocess leaf and on the untrusted-text leaf, and on no other module of the factory. The record layer SHALL be the git adapter module, which depends on them.
**Implements**: FR20, G4, G5 of model-branch-register-pair
**Notes**: The permitted edges of each module are scenarios of the requirement "Enforced acyclic dependency direction" of build-system/module-layering.

#### Scenario: A factory import in a library module does not compile
- **WHEN** a class of the module of the generic layer or of the pair layer imports a type of the domain, of the application or of the event catalog
- **THEN** the module does not compile, because it declares no such dependency

#### Scenario: The generic module cannot name the pair
- **WHEN** a class of the module of the generic layer imports a type of the pair layer
- **THEN** the module does not compile

#### Scenario: The application cannot name the two library modules
- **WHEN** the layering gate runs against the application
- **THEN** its allowlist holds neither the module of the generic layer nor the module of the pair layer

### Requirement: The library reports to an observer and writes no coded line
The library SHALL write no line at WARN or ERROR and SHALL name no event code. It SHALL report what happened to an observer it declares, at the moment the line was written before the change, and the record layer SHALL write each line with the code, the level and the facts the line had before the change. An observer that was not supplied SHALL do nothing.
**Implements**: FR21, NFR-O1, UX4 of model-branch-register-pair
**Notes**: Lines at DEBUG and INFO that carry no code may stay in the library when they name no task. A line that names a task is written by the record layer, which knows the task's id.

#### Scenario: A killed git command keeps its coded line
- **WHEN** a git command is killed on its deadline
- **THEN** the log holds the line with the event code and the facts it had before model-branch-register-pair, written by the record layer

#### Scenario: A discarded local line keeps its coded line
- **WHEN** a reconcile gives up a diverged local line under a grant
- **THEN** the log holds the warning with its event code, both tips and the token of the grant, as before

#### Scenario: A coded line names the task by its id
- **WHEN** a reconcile of a task whose id is not its branch key reports that origin's pair was not observed
- **THEN** the line names the task's id as the tracker gave it, and not the key of its refs

#### Scenario: The library holds no warning call
- **WHEN** the production sources of the library's modules are scanned for a call that writes at WARN or ERROR
- **THEN** none is found

#### Scenario: A runner without an observer runs silently
- **WHEN** the generic layer runs a git command and no observer was supplied
- **THEN** the command runs and nothing is reported

### Requirement: A refusal of the library is built by the adapter
A question that git did not answer, and a clone that is not on the required ref backend, SHALL leave the library as the failure that a function handed in by the record layer builds. The exception that reaches the application SHALL be the type it was before the change, on every path.
**Implements**: FR22, NFR-R6 of model-branch-register-pair
**Notes**: The library therefore declares no exception for these two cases, and no port method translates one.

#### Scenario: An unanswered read reaches the application as before
- **WHEN** a read of a ref inside the library is cut off by its deadline during a claimed run
- **THEN** the application receives the exception it received before model-branch-register-pair, and the claim is returned as before

#### Scenario: A read the library guards with a value throws nothing
- **WHEN** a read of the pair is cut off inside a write of a host round commit
- **THEN** the write answers its failure value with the words it had before model-branch-register-pair, and no exception left the library

#### Scenario: One file builds the exception of an unread ref
- **WHEN** the production sources of the git adapter are scanned for the construction of the exception of an unread ref
- **THEN** the adapter's one refusal function and the listed files of the record layer are the only ones that construct it

#### Scenario: A clone on another ref backend is refused as before
- **WHEN** a touchpoint fetch is asked for a clone that is not on the factory's ref backend
- **THEN** nothing is fetched, and the caller receives the refusal it received before model-branch-register-pair

### Requirement: The transfer leaf holds no ref name of the factory
The module that owns the transfer argv SHALL hold no ref namespace of the factory. The factory SHALL hand the namespaces of the register, of its fetched copy and of the harvest quarantine to the git code once, as one value, and every register name and quarantine name SHALL be built through that value.
**Implements**: FR14, G4 of model-branch-register-pair

#### Scenario: The factory's namespaces are spelled outside the transfer leaf
- **WHEN** the production sources of the transfer leaf are scanned for the factory's register namespace and quarantine namespace
- **THEN** neither is found, and one file of the git adapter spells each

#### Scenario: The refs of a task keep their names
- **WHEN** the register and the quarantine of task `T-1` are named after the change
- **THEN** they are `refs/gnomish-factory/T-1` and `refs/gnomish-quarantine/T-1`, as before

### Requirement: A namespace that could name a branch is refused
The value of the namespaces SHALL refuse a register namespace or a quarantine namespace that lies under `refs/heads/`, `refs/tags/` or `refs/remotes/`, or that does not start with `refs/`. A harvest SHALL still take no destination but a quarantine name.
**Implements**: FR14, NFR-S1 of model-branch-register-pair

#### Scenario: A quarantine namespace under the branches is refused
- **WHEN** the namespaces are built with the quarantine namespace `refs/heads/q/`
- **THEN** the value is refused, and no quarantine name can be built

#### Scenario: A harvest cannot be given a branch as its destination
- **WHEN** the harvest fetch is built
- **THEN** its destination type can be made only through the value of the namespaces

### Requirement: The names of one pair are one value
The branch name, the head ref, the tracking ref, the register, the register's fetched copy and the quarantine of one task SHALL be derived once, as one value, from the namespaces and the task's key. A class of the library SHALL take that value or a ref name, and SHALL take no task id.
**Implements**: FR15, NFR-S3 of model-branch-register-pair

#### Scenario: The pair model has no task id in its signatures
- **WHEN** the public methods of the package of the pair model are scanned
- **THEN** none takes a task id as text

#### Scenario: The names of a pair are those the adapter spelled before
- **WHEN** the names of the pair of task `PROJ-42` are derived
- **THEN** the head ref is `refs/heads/gnomish/PROJ-42`, the tracking ref is `refs/remotes/origin/gnomish/PROJ-42`, and the register's fetched copy is `refs/remotes/origin/gnomish-factory/PROJ-42`

### Requirement: The git directory is found by one owner
The git directory of a clone or of a worktree SHALL be found by one owner, which asks git under the factory's invocation policy. A reader over the object store SHALL be opened only over a directory that owner answered. The owner SHALL lie in a module that every opener of the object store already reaches.
**Implements**: FR16, NFR-P3 of model-branch-register-pair

#### Scenario: A worktree answers the clone's git directory
- **WHEN** the git directory is asked for the path of a task worktree
- **THEN** the answer is the git directory of the clone the worktree belongs to

#### Scenario: A directory git cannot answer for opens nothing
- **WHEN** git does not answer where the git directory of a path is
- **THEN** the read is refused with git's words, and no reader over the object store is opened

#### Scenario: The law reader takes the directory from the same owner
- **WHEN** the reader of the law opens the object store of a repository
- **THEN** it takes the git directory from the one owner, and its module declares no edge to the git adapter

#### Scenario: Wiring starts no git process
- **WHEN** a component that opens the object store is constructed
- **THEN** no git process runs until its first read

### Requirement: A line of show-ref has one parser
A line that `git show-ref` prints SHALL be read by one parser for the read of one ref through a worktree, for the read of one ref over the object store, and for the read of the pair. The parser SHALL take a line only when its ref name equals the name asked for.
**Implements**: FR17 of model-branch-register-pair

#### Scenario: A ref that only ends like the asked name is not taken
- **WHEN** `git show-ref` prints `refs/keep/refs/heads/gnomish/x` for the asked name `refs/heads/gnomish/x`
- **THEN** none of the three readers takes that line

### Requirement: The registry of declared pairs matches the git adapter
Each row of the registry of declared pairs that names a class of the git code, and each `Kept in sync with` comment of such a pair, SHALL name members that exist and SHALL state what both ends do.
**Implements**: FR18 of model-branch-register-pair

#### Scenario: A row names no method that is gone
- **WHEN** the rows of the registry that name a class of the git code are compared with the code
- **THEN** every class and method a row names exists

#### Scenario: The two checks of an object id agree
- **WHEN** the same accepted and refused texts are given to the object store's check of a commit id and to the transfer leaf's check
- **THEN** both accept the same texts and refuse the same texts
