# ADR 0022: The observer names an infrastructure reason; one owner retries, above the binding

Status: accepted (2026-12-07). Introduced by `add-decision-arbiter` (design D13 and D14, both
added on 2026-12-06 on the escalation of its task 4.3, and amended 2026-12-06 and 2026-12-07 by
the decision reviews recorded there; this ADR states them as amended, because a change's
`design.md` archives with the change and governs nothing afterwards).

## Context

A `failed/infrastructure` result (ADR 0020, decision 4) was one class with a free-text reason.
No reader could tell a box that did not start from a judge that answered nonsense, so nothing
could decide whether a second request would help. The main specs nevertheless promised a retry
in six places ("retried per existing policy", "after the engine's existing retries", "the guard
is restarted before retry"), and the arbiter's own requirement promised that a consult which
could not be consulted is retried. A grep of `.start(` and of `retry|resilience4j` over every
`src/main` on 2026-12-06 found no component that issued an executor request twice: the promises
had no owner. What happened instead was a park, and a human returning the task — hours of wall
clock for a fault a second box removes in seconds. For a consult the park was worse: a return
without an answer restates the question and does not consult again.

The baseline elsewhere puts the decision "may this be repeated" with the side that saw the
failure (gRPC's server pushback, the `x-should-retry` header of the Anthropic API, the
`retry:when` vocabulary of GitLab CI), and keeps retries at one layer and few (AWS Builders'
Library; the retry budget of the Google SRE book).

## Decision

1. **The component that observes an infrastructure failure names its reason.** The contract
   gains a closed vocabulary, `InfrastructureReason` in `:executor-contract`, and the result an
   optional field for it (`infrastructureReason` on the wire). An unknown token reads as no
   reason; on a result that is not `failed/infrastructure` the field is ignored.

   | Reason | What was observed |
   |---|---|
   | `environment` | the container runtime could not create the box of a check or consult request, or the box's guard was not running around the request |
   | `no-result` | the request ended with no result the factory could read or verify |
   | `deadline` | a time bound the factory enforces ended the run |
   | `refused` | a rule, or a failed protection check, that a repeat would meet again or a human must inspect |
   | `quota` | the provider's account is out of a quota that resets by itself (a provider hold) |
   | `credit` | the provider's account is out of prepaid credit (a provider hold) |

   `quota` and `credit` were added by `add-subscription-limit-gate` (design D2, D3; ADR 0023).
   Unlike `environment`, they are accepted from an executor's own result file, since only the
   executor observes its provider's refusal, and they end the run as a provider hold rather
   than as an escalation; the retry below never acts on them.

   `environment` is the only reason the retry acts on, so its producers are closed and
   factory-only: a site in doubt names one of the other three, a failed self-check and a law
   that could not be sealed are `refused` (the box is kept for inspection), and the read of an
   executor's result file drops an `environment` the executor wrote — the reserved field at a
   trust boundary, as the Kubernetes API server ignores a client's `status` and gRPC reserves
   the `grpc-` metadata prefix. On the host no box and no guard exist, so no host request is
   ever `environment`. The reason is no field of the engine's result: the engine's
   `infrastructure` already burns no attempt and escalates. It reaches the reports as text: the
   two mappings from a contract result to the engine's open the mapped reason with the token
   (`environment: …`), and are its one owner. A consult that could not be consulted and never
   had a result names its cause in words, with no token.

2. **One owner issues a request again, above the binding.** `InfrastructureRetry` in
   `:bootstrap` holds the policy and the loop. It is handed one request as `IssuedRequest` —
   bind a box, `start`, release the box — and issues it again only while the result is
   `failed/infrastructure` with the reason `environment`: at most three tries, after waits of
   2 s and then 10 s on the run's `TimeEquipment`, counted by tries and not by a wall-clock
   window. Its consumers are the two places that run "bind, start, release" as one unit: a
   check round's `start` (a `verdict` request) and a consult (a `decision` request). It sits
   above the binding because the binding creates the box: a retry below it would run in the box
   whose guard just died. Its limits:
   - a stage (`transform`) round is never issued again: it holds a round token and may have
     committed, so a second issue is a resume of the task;
   - a request that continues a pending run (a `poll`, an adopted key) is issued once, and a
     `start` that answered `pending` is never issued again, since a second `start` would launch
     a second external run and orphan the first;
   - a throw is not retried and propagates unchanged; each try releases its own box;
   - an interrupt during a wait returns the last result with no further try.

3. **A retried request reports as one request.** The owner returns a `RetriedResult`: the last
   try's result, with the denials of every earlier try put before its own, and beside it the
   usage of each earlier try, unsummed. When it retried, the failure's reason reads
   `after <n> tries: <the last try's reason>`; the token is not repeated, since the mapping
   prefix owns it, so the operator reads `environment: after 3 tries: …`. Each retry writes one
   INFO line — executor, role, reason, the try's number, the wait — with no catalog code: a
   retry that recovers is not a warning, and the logging policy gives codes to WARN and ERROR
   only. A request that still fails is reported by the round that decides on it. The usage of
   the tries is summed by the usage fold's owner, `UsageFold.sameRequest`, on the engine's type:
   wall time added, tools appended, models merged by id, and the sum reported only when every
   try reported. A try the factory failed before it reached its executor reports the known zero
   (`ProgramFailures.notIssued`), never an absent usage, so it is the sum's identity with no
   special case, while a try that ran and reported nothing leaves the request's usage
   unreported — never understated.

4. **One layer of retries above the agent CLI's own.** The factory retries only the failure it
   saw itself. `no-result` may hide a provider outage the agent CLI has already retried (its
   documentation states up to ten transport retries; the factory configures none, and the claim
   is not checked in code), `deadline` has spent the whole bound, and `refused` repeats by
   definition. Retries inside an executor's own run stay its own: the HTTP client's Resilience4j
   retries of a built-in check, and git's lock retries (`GitInfrastructureRetry`), which serve
   another medium.

5. **A consult that could not be consulted spends no budget.** A consult that still ends in an
   infrastructure failure after the owner's tries is `CannotConsult`. The engine records its
   round as unburned, the consult's participant entry still attached, so it spends neither a
   stage attempt nor the stage's `maxDecisions` budget. No loop opens: every cannot-consult
   parks for a human, and a return without an answer restates the question without a consult.

```mermaid
flowchart LR
    Issue["bind, start, release"] --> Env{"environment?"}
    Env -- "no" --> Done["return result"]
    Env -- "yes, tries left" --> Wait["wait 2 s, then 10 s"]
    Wait --> Issue
    Env -- "yes, third try" --> Done
```

The retry adds no durable step: a kill during a wait or a try is a kill during the request, and
recovers as one (ADR 0003). The owner holds no lock and no box between tries.

## Consequences

- A transient box failure of a check or a consult costs seconds instead of a park.
- Every infrastructure failure a human reads names what was observed, and a retried one says how
  many tries it took.
- Every other infrastructure failure still escalates at once; a stage round, a poll, a malformed
  verdict and a provider outage are not retried. Each is a named non-goal of
  `add-decision-arbiter` (NG5, NG6, NG7) with its pickup condition.
- A request may run three times: the worst case is two extra boxes and 12 s of waiting per
  request.
- The record shows one participant entry per request, so the tries of one request cannot be
  told apart in it.

## Alternatives rejected

- **No reason vocabulary** (alternative zero of decision 1). Every reader keeps guessing from a
  string, and the retry must then repeat every infrastructure failure or match on text.
- **A boolean `retryable`.** It encodes one consumer's policy in the producer; the next consumer
  (a provider outage condition) would add a second boolean.
- **A split of the failure class** (`infrastructure-env`, …). The failure class is mirrored in
  `:domain` and decides attempt accounting; the reason changes none of that.
- **Trusting `environment` from an executor's result file**, or a second, trusted read of a
  factory-written result file so that it round-trips. The one ground for a retry is that the
  factory saw its own box fail; the second reader has no writer and no consumer, and pointed at
  an executor's file it hands the executor the retry. Pickup: the first change in which the
  factory writes an executor result to a file designs that file's reader with it.
- **No retry** (alternative zero of decision 2). Kept for every reason but `environment`;
  rejected for it because the remainder is a park per transient box failure.
- **A retry inside the consult only**, on an owner extracted from git's retry. A second
  implementation beside the check path's identical failure, retrying every infrastructure
  failure as one more layer above the CLI's own, with a lock's backoff instead of a box's.
- **A retry in the engine.** The engine holds no shared mutable state and never retries a port
  call; that purity keeps a run reproducible.
- **A decorator over the bound executor.** It sits below the binding and repeats in the failed
  box.
- **Only rewording the arbiter's requirement to "no retry".** Honest for the consult, but it
  leaves the same false promise in the main specs, which are rewritten either way.
- **A WARN line with an operator event per retry.** A recovered transient on the operator's
  console, with a catalog code no WARN or ERROR emits.
- **A usage sum in the contract module.** A second sum beside the fold's owner; on its first day
  it already priced tokens the owner leaves unpriced.
- **Each try as its own participant entry.** The exact record with no new function, but the
  engine's results carry one usage per request, so it brings the retry into the engine's result
  shape. Pickup: the first reader that must tell the tries of one request apart.
- **The retry owner drops the tries that never ran, or the empty usage is the sum's identity.**
  The owner sees a result, not the binding; and one value would stand for "never reached the
  executor" and "ran and reported nothing", so a retried cost would read as complete.
- **Keeping only the last try's usage.** Spent tokens leave the record.

## Enforcement

- `InfrastructureReasonOwnerSpec` (`:bootstrap`): every production construction of an
  infrastructure failure is on an allowlist and passes a reason, and `environment` is spelled
  only by its producers and by the retry owner.
- `ExecutorReissueOwnerSpec` (`:bootstrap`): the files that call `start` on an executor are an
  allowlist, and a request is issued through `IssuedRequest` only by `InfrastructureRetry`.
- `UsageFoldOwnerBoundarySpec`: no addition of two usages outside `UsageFold`.
- `InfrastructureRetryFlowSpec`: a check in a real box whose guard is killed once passes on the
  second box, and its recorded usage is the fold of both tries.
- `WireVocabularyRoundTripSpec`: every reason token round-trips, and an unknown token reads as
  absent.
