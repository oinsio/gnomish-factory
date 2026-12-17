# Rule: domain-driven design

Applies to every change that adds or changes behaviour of the domain: the task, its run through
the pipeline, stages, rounds, decisions, escalations, the pipeline law. It governs how the
proposal, the delta specs and `design.md` are written, and where the code goes. A change that
only touches build scripts, CI or documentation is out of scope.

## The rule

**The domain is modelled before it is coded, in the words of the glossary, and the model lives in
`:domain`.** A change in scope answers the items below in its artifacts. The order matters: the
language first, then the rules, then the shape of the code.

1. **Language.** Every concept the change introduces or changes has a glossary entry with one
   meaning. One word names one thing, and one thing has one word. The entry names the banned
   synonyms, the names the code still carries for the concept, and what the term is not. The
   owner of the glossary rule is the section "No jargon; domain terminology is welcome" of
   `process-invariants.md`, and the entry's form is in the head of `docs/glossary.md`.
2. **Events and commands.** The proposal names what happens in the domain in the past tense
   ("the round passed", "the task was parked") and what is asked for ("approve the gate"). A
   scenario's WHEN is a command or an event, and its THEN is an event.
3. **Business rules, one statement each.** A rule is either a definition ("a round counts as
   passed when every check passed") or a constraint that can be broken ("a signal is honoured
   only from a round that passed"). An exception to a rule is another rule. Each rule becomes a
   requirement.
4. **Invariants.** What must never happen is written as a requirement of the form "always
   true". The invariant belongs to the spec. Which object keeps it belongs to `design.md`.
5. **A state model for every entity with states.** When an entity has a status, a position or a
   lifecycle, the change carries a state table: from state, event, condition, action, to state.
   Three checks go with it. Every state but the first has a row that enters it. Every state but
   the terminal ones has a row that leaves it. Every pair of state and event with no row is named
   as impossible, forbidden or forgotten. Each row becomes a scenario, a forbidden pair included.
6. **The tactical model, in `design.md`.** The section "Domain model" names, for the concepts
   the change touches:

   | Pattern        | The question that identifies it                                              |
   |----------------|------------------------------------------------------------------------------|
   | Entity         | Does the object stay the same when its properties change?                    |
   | Value object   | Are the properties enough for two objects to count as equal?                 |
   | Aggregate      | Which objects must change together so that an invariant is not broken?       |
   | Domain service | Does the action belong to the domain and to no single object?                |
   | Domain event   | What happened that other parts must learn about?                             |
   | Repository     | How is an aggregate loaded and stored without knowing the storage?           |

## What follows for the code

- **An aggregate has one entry.** Its state changes only through methods named after the events
  of its state table. A method that accepts an arbitrary target state is an escape hatch
  (`implementation.md`, item 3): the caller then holds the rule.
- **A rule of the domain is decided in `:domain`.** Code in `:application`, `:bootstrap` or an
  adapter that decides whether a transition is legal, which state comes next or which limit
  applies is a finding. It hands the question to the aggregate or to a domain service.
- **A fact is recorded, never inferred.** When a later reader needs to know that something
  happened (a position changed, a stage was entered again), the writer records it. A reader that
  deduces it from the shape of other data is a second owner of the rule. `crash-consistency.md`,
  item 13, states the same for liveness.
- **One owner per decision.** "Where does the task go next", "is this a new visit", "is the limit
  spent" each have one owner, named in the single-owner table of `design.md`
  (`design-decisions.md`, "Mandatory decision: single-owner mechanisms").
- **Mutually implied facts are one aggregate.** Facts that are only true together are loaded,
  changed and stored together, whatever number of files they are stored in.

## What this rule does not say

- It does not ask for a model of a simple thing. An entity with two states and one transition
  needs no state table, and a record that is only created, read and deleted needs no aggregate.
- It does not ask to refactor code a change does not touch. A change that works in an area brings
  that area in line, as a preparatory change of its own when the refactoring is large.
- It does not replace the other rules. Ports and adapters, single owners, crash consistency and
  the glossary keep their own files. This rule says in which order to think.

## The failure this rule exists for

The escalation analysis of 2026-12-17 looked at the code that moves a task between stages, before
transitions by signal were designed. The task's run state had no aggregate root. It was split
into `TaskState`, `TaskContext` and `RecordedOutcome`, and the last of these lived in an
application port. `TaskState.advanceTo` accepted any position. "Where does the task go next" was
decided in seven places, and "is this a new visit of the stage" was inferred in four different
ways, one of them from an empty round list plus the presence of any decision. The word "attempt"
meant three things: the burned counter, the round number and the round list. The glossary had no
entry for position, stage visit, signal or transition. Every component was correct in isolation
and every spec was green.

## How this is checked

No build gate judges a model, so review owns it.

- A change in scope whose `design.md` has no "Domain model" section, or whose entity with states
  has no state table, is reported by the artifact review as a finding.
- The implementation audit reports a rule of the domain decided outside `:domain`, a method that
  accepts an arbitrary state, and a fact inferred where it could be recorded.
- `grep -c "advanceTo("` and similar counts of an escape hatch are named in the change that
  removes it, as its old-way sweep (`implementation.md`, item 2).
