# observability/tracker-board

## MODIFIED Requirements

### Requirement: Ready column with eligibility annotations
The Ready column SHALL list ready tasks in the adapter's queue order, each
row carrying the task id, title, and the returned/fresh distinction. When
the feed would not claim a task now, the row SHALL carry an eligibility
annotation naming the reason in the feed's own precedence order: in backoff,
then `finished`, then held by a provider condition, then WIP-held. The column
SHALL be summarized as total queued, eligible now, and the ineligible count
broken down by reason.
**Implements**: FR2 of add-board-command; FR3 of add-board-command; UX2 of add-board-command; FR9 of add-subscription-limit-gate
**Notes**: `finished` is terminal and defensively dropped by the feed; WIP-held is a fresh task skipped while the open-front count is at or above the configured WIP limit. A held task is one whose held fact names a provider condition in force for this factory (`serve/factory-serve`); it is a returned task for the WIP limit. The board's text names the hold in the board's own short form, with the instant as it writes a backoff deadline; the operator's time zone belongs to the lines of `take` and `run`.

#### Scenario: Backed-off task is annotated with its deadline
- **WHEN** the ready queue holds a task with abort facts placing it in
  backoff until instant T
- **THEN** its Ready row is marked as in backoff until T, while eligible
  rows carry no eligibility annotation

#### Scenario: Finished task is not counted eligible
- **WHEN** the ready queue holds a reopened `finished` task that is not in
  backoff
- **THEN** its Ready row is annotated `finished` and it is excluded from the
  eligible-now count, matching the feed's defensive drop

#### Scenario: Fresh task is WIP-held when the front is full
- **WHEN** the open-front count is at or above the WIP limit and the ready
  queue holds a fresh task and a returned task, neither in backoff
- **THEN** the fresh row is annotated WIP-held and excluded from the
  eligible-now count, while the returned row stays eligible

#### Scenario: Summary counts reconcile
- **WHEN** the ready queue holds 7 tasks — 2 in backoff, 1 `finished`, and,
  with the open-front count at the WIP limit, 1 fresh task WIP-held
- **THEN** the Ready summary reads 7 queued, 3 eligible, 2 in backoff, 1
  finished, 1 WIP-held, 0 held

#### Scenario: Returned task is distinguished
- **WHEN** the ready queue holds one returned task and one fresh task
- **THEN** the returned row is visibly marked as returned

#### Scenario: Truncated window is honest
- **WHEN** `listReady` returns exactly as many tasks as the requested limit
- **THEN** the Ready column states that only the first entries are shown
- **AND** the `--json` document carries `truncated: true`, with the summary
  counts describing that shown window

#### Scenario: The backoff deadline is the feed's own
- **WHEN** a ready task is in backoff
- **THEN** its annotated deadline is the one computed by the same core
  backoff policy and parameter resolution the take feed uses

#### Scenario: Each task counts under exactly one reason
- **WHEN** a ready task meets several ineligibility reasons at once
- **THEN** it is annotated and counted under the first reason in the feed's
  precedence order only, so the parts of the summary sum to total queued

#### Scenario: A full window states no truncation
- **WHEN** `listReady` returns fewer tasks than the requested limit
- **THEN** the render states no truncation and the `--json` document carries
  `truncated: false`

#### Scenario: A held task is annotated with its condition
- **WHEN** the ready queue holds a task held by a provider condition in force for this factory with a reset instant T
- **THEN** its Ready row is marked as held, naming the condition's executor, account and model scope and the instant T, and it is excluded from the eligible-now count

#### Scenario: A held task whose condition called a human has no deadline
- **WHEN** the ready queue holds a task held by a condition that has called a human and still names a reset instant
- **THEN** its Ready row is marked as held until a human closes the condition task, and its JSON entry carries no deadline

#### Scenario: A task held by a condition no longer in force is eligible
- **WHEN** the ready queue holds a task whose held fact names a condition that is closed, or one of another account
- **THEN** its Ready row carries no held annotation and it is counted as a returned task

### Requirement: Dual text and JSON rendering of one model
The board SHALL render human-readable text by default and, under
`--json`, a JSON document following the status-report v1 conventions:
`"version": 1`, camelCase fields, ISO-8601 UTC instants, and a
`generatedAt` timestamp. Both renders SHALL be projections of the same
underlying board model — no column, row, or annotation is exclusive to
one surface.
**Implements**: FR6 of add-board-command; NFR-O1 of add-board-command; UX4 of add-board-command; FR9 of add-subscription-limit-gate
**Notes**: The JSON materializes every resolved fact so that consumers need no factory configuration to interpret the document.

#### Scenario: JSON is versioned and self-describing
- **WHEN** `gnomish board --json` runs against a queue with a backed-off
  task
- **THEN** the document carries `"version": 1`, `generatedAt`, and the
  task's backoff deadline as an ISO-8601 UTC instant

#### Scenario: Text and JSON agree
- **WHEN** the same tracker state is rendered as text and as JSON
- **THEN** every task id, title, annotation, and summary count present in
  one render is present in the other

#### Scenario: JSON needs no factory configuration to interpret
- **WHEN** `gnomish board --json` runs
- **THEN** the document materializes each ready entry's resolved eligibility
  (eligible, or the skip reason: backoff, `finished`, held, or WIP-held), its
  backoff deadline, a held entry's condition — executor, account, and the model
  families it covers as the list `families`, empty for every model — with its
  reset instant as the entry's deadline, the count of held entries,
  the observed open-front count against the WIP limit,
  claim-version update instants (or an explicit unknown when the marker is
  absent), and a `truncated` flag for the ready window

#### Scenario: JSON is byte-stable for a fixed tracker state
- **WHEN** the same tracker state is rendered as JSON twice
- **THEN** the rows of every column appear in the adapter's list order and
  the two documents are byte-identical, so a reference fixture can pin them

### Requirement: Two list port calls, no per-row fetch
A board invocation SHALL perform exactly one `listReady` port call, one
`listOpen` port call and one `listConditions` port call, and SHALL NOT issue
any per-row `fetchTask`, regardless of queue size. Title enrichment SHALL add
no tracker request over each list operation's pre-enrichment shape.
**Implements**: NFR-P1 of add-board-command; NFR-P1 of add-subscription-limit-gate
**Notes**: The requirement keeps its name; the third list call is the one read of the open provider conditions the held annotation needs, made once whatever the queue holds. The board adds no read cost beyond those three list operations; the HTTP-request count of the operations themselves is the adapter's existing behavior (for GitHub, internal per-task comment fetches absorbed by conditional `304`s) and not a board concern.

#### Scenario: No per-row fetch beyond the two list calls
- **WHEN** the board renders a tracker holding 30 ready and 5 open tasks
- **THEN** exactly one `listReady`, one `listOpen` and one `listConditions`
  are invoked and no `fetchTask` is called
- **AND** on the GitHub adapter fixture the recorded requests after title
  enrichment match those the two list operations already made before it,
  with no issue-detail request added

#### Scenario: The ready window defaults to 50
- **WHEN** `gnomish board` runs without `--limit`, and again with `--limit=10`
- **THEN** the first invocation's `listReady` window is 50 and the second's
  is 10
