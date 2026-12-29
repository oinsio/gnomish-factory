package com.github.oinsio.gnomish.operatorevent;

/**
 * The factory's operator-event catalog (FR14 of harden-logging-observability): one constant per
 * production WARN/ERROR call site, each owning a stable {@code [GFnnn]} code that the site renders
 * as its message head.
 *
 * <p><strong>The code is the contract, the prose is not.</strong> An operator's alert, an
 * operator's grep and a spec's assertion all key on the code, so wording may be rewritten freely
 * without breaking any of them. That is the whole point of the indirection: before it, the only
 * identity a WARN line had was its sentence, and every test that asserted one froze it.
 *
 * <p>Three rules keep the catalog usable as a contract:
 *
 * <ul>
 *   <li><b>One code, one call site.</b> Two emitters of the same fault take two constants — the
 *       code names <em>where</em> the factory degraded, not merely what kind of thing happened.
 *   <li><b>Codes are never reused.</b> A retired line's constant is deleted, its number is not
 *       handed to anything else; a new line takes the next free number.
 *   <li><b>Operator plane only.</b> WARN and ERROR carry codes; INFO and DEBUG never do. Extending
 *       the catalog downward would make every diagnostic line a versioned interface.
 * </ul>
 *
 * <p>A static gate (FR16) fails the build on an uncoded site, a duplicated code or a
 * code no test source names; a runtime gate (FR17) fails a spec that provokes an unasserted one.
 *
 * <p>Implements FR14 of harden-logging-observability, FR4 of split-logtext-leaves.
 */
public enum OperatorEvent {
    // agent executor and judge adapters
    AGENT_PROGRESS_LISTENER_THREW("GF001"),
    COMPOSITE_PROGRESS_LISTENER_THREW("GF002"),
    // GF003 and GF004 are retired (extract-agent-round-runner, task 5.4): the decision file's
    // tolerant read and its empty-file and raw-text fallbacks are gone; an answer file that is not a
    // valid answer is refused by the one answer read and becomes the round's result. Retired, not
    // refilled.
    ROUND_DENIALS_UNREADABLE_ON_FINISH("GF005"),
    ROUND_DENIALS_ORPHANED_ON_FAILURE("GF006"),
    ROUND_DENIALS_UNREADABLE_ON_FAILURE("GF007"),
    // GF008 and GF010 are retired (extract-agent-round-runner, task 4.1): a judge check is a check
    // round, so its criteria preflight and its round's failures are its answer, and the engine's one
    // line for a judge that cannot verify is GF009, written where the verdict is derived. A retired
    // code stays retired — the gap is not filled.
    JUDGE_CANNOT_VERIFY_BY_DECISION("GF009"),
    // GF011 is retired (extract-agent-round-runner, task 4.3): a judge's reply is the Claude
    // dialect's schema-judged answer, a reply it cannot read is a malformed answer whose reason
    // quotes the final text, and the operator's line for it is GF009. Retired, not refilled.
    TOKEN_USAGE_UNREPORTED("GF012"),
    // git adapter
    PUSH_SKIPPED_HEAD_OFF_BRANCH("GF013"),
    PUSH_SKIPPED_TIP_NOT_ANCESTOR("GF014"),
    PUSH_FAILED("GF015"),
    BRANCH_PUSH_FAILED("GF016"),
    // GF017 and GF019 are retired (harden-verification-integrity, task 4.3): the sandboxed salvage's
    // leftover probe and in-box discard had no production caller — owed-ness is read from the box's
    // HEAD (D21) and --discard-work disposes the box unsalvaged. Retired, not refilled.
    SALVAGE_SKIPPED_ENVIRONMENT_LOST("GF018"),
    SALVAGE_HARVEST_FAILED("GF020"),
    GIT_NETWORK_COMMAND_TIMED_OUT("GF021"),
    GIT_COMMAND_KILLED("GF022"),
    LIFECYCLE_PUSH_FAILED("GF023"),
    MID_ROUND_POLL_SKIPPED("GF024"),
    MID_ROUND_POLL_SKIPPED_ROLLUP("GF025"),
    ORIGIN_RECONCILIATION_SKIPPED("GF026"),
    ORIGIN_RECONCILIATION_FAILED("GF027"),
    PARK_FENCE_TIP_UNREADABLE("GF028"),
    PARK_FENCE_EXHAUSTED("GF029"),
    PARK_FENCE_INTERRUPTED("GF030"),
    PARK_FENCE_TIMED_OUT_ORIGIN_BEHIND("GF031"),
    PARK_FENCE_TIMED_OUT_ORIGIN_SILENT("GF032"),
    REPLICA_RESET_LOST_CAS("GF033"),
    REPLICA_LOCAL_BRANCH_DISCARDED("GF034"),
    WORKTREE_REMOVE_FAILED("GF035"),
    USAGE_HISTORY_LISTING_FAILED("GF036"),
    USAGE_HISTORY_COMMIT_UNREADABLE("GF037"),
    WORKTREE_DISCARD_STEP_FAILED("GF038"),
    // GitHub tracker and check adapters
    GITHUB_WORKFLOW_CANNOT_VERIFY("GF039"),
    GITHUB_WORKFLOW_CANNOT_VERIFY_ROLLUP("GF040"),
    CLAIM_COMMENT_DELETE_FAILED("GF041"),
    MARKER_COMMENT_DROPPED("GF042"),
    // check, http and secrets adapters
    COMMAND_CHECK_TIMED_OUT("GF043"),
    COMMAND_CHECK_INTERRUPTED("GF044"),
    FINDINGS_FILE_MISSING_ARRAY("GF045"),
    FINDINGS_FILE_BLANK_ENTRY("GF046"),
    FINDINGS_FILE_MALFORMED("GF047"),
    EXTERNAL_CHECK_PIN_MISMATCH("GF048"),
    COMMAND_CHECK_NO_ENVIRONMENT("GF049"),
    COMMAND_CHECK_PROCESS_START_FAILED("GF050"),
    HTTP_CHECK_REFUSED_BY_EGRESS("GF051"),
    SECRET_FILE_UNREADABLE("GF052"),
    // application: commands, lease, serve, take
    CONTEXT_CLOSE_UNCLEAN("GF053"),
    RUN_UNHANDLED_EXCEPTION("GF054"),
    SERVE_TRACKER_PROVISION_FAILED("GF055"),
    BATCH_TAKE_REF_TOOL_ERROR("GF056"),
    BRANCH_REPAIR_REPEATED("GF057"),
    HEARTBEAT_BEAT_FAILED("GF058"),
    HEARTBEAT_THREAD_STOPPED_BY_SHUTDOWN("GF059"),
    HEARTBEAT_THREAD_DIED("GF060"),
    HEARTBEAT_TICK_FAILED("GF061"),
    HEARTBEAT_STATE_LISTENER_FAILED("GF062"),
    CLAIM_UNCONFIRMED_WRITES_FROZEN("GF063"),
    REAPER_SWEEP_LISTING_FAILED("GF064"),
    REAPER_FOREIGN_BRANCH_UNOWNED("GF065"),
    REAPER_REPAIR_FAILED("GF066"),
    // GF067, GF068 and GF069 are retired (supervise-daemon-loops-and-embed-dashboard, design D6):
    // the standing reaper's own tick-failed, worker-died and backoff-sleep-failed lines are now
    // the supervised loop's DAEMON_LOOP_TICK_FAILED, DAEMON_LOOP_WORKER_DIED and
    // DAEMON_LOOP_BACKOFF_SLEEP_FAILED with component=reaper. A retired code stays retired — the
    // gap is not filled.
    DIRTY_NOTIFIER_FAILED("GF070"),
    FEED_CANDIDATE_OCCUPIES_SLOT("GF071"),
    FEED_TRACKER_OUTAGE_SUSPECTED("GF072"),
    // GF073 is retired (supervise-daemon-loops-and-embed-dashboard, design D6): the sandbox
    // lifecycle tick's own tick-failed line is now the supervised loop's DAEMON_LOOP_TICK_FAILED
    // with component=sweep. A retired code stays retired — the gap is not filled.
    SLOT_SKIPPED("GF074"),
    SLOT_STOPPED_BY_SHUTDOWN("GF075"),
    SLOT_CRASHED_UNCAUGHT("GF076"),
    // GF077 is retired (supervise-daemon-loops-and-embed-dashboard, design D6): the worktree
    // janitor's own tick-failed line is now the supervised loop's DAEMON_LOOP_TICK_FAILED with
    // component=janitor. A retired code stays retired — the gap is not filled.
    WORKTREE_JANITOR_SCAN_FAILED("GF078"),
    WORKTREE_JANITOR_REF_UNSANITARY("GF079"),
    INFRASTRUCTURE_ABORT("GF080"),
    ABORT_PARK_FAILED("GF081"),
    ABORT_RECORD_FAILED("GF082"),
    DECISION_ACK_UNVERIFIED("GF083"),
    FINISH_LANDING_UNVERIFIED("GF084"),
    FINISH_SKIPPED_CLAIM_LOST("GF085"),
    FINISH_UNWRITTEN_AFTER_RETRIES("GF086"),
    DECLINE_FINISHED_FAILED("GF087"),
    PARK_LANDING_UNVERIFIED("GF088"),
    PARK_SKIPPED_CLAIM_LOST("GF089"),
    PARK_UNWRITTEN_AFTER_RETRIES("GF090"),
    RECORD_PROGRESS_FAILED("GF091"),
    ABORT_FACTS_UNREADABLE("GF092"),
    TASK_QUARANTINED("GF093"),
    QUARANTINE_PARK_FAILED("GF094"),
    // dashboard
    SWEEP_ACTION_LEDGER_UNAGGREGATABLE("GF095"),
    OUTCOME_LEDGER_UNAGGREGATABLE("GF096"),
    DASHBOARD_RENDER_WRITE_FAILED("GF097"),
    DAEMON_SNAPSHOT_UNREADABLE("GF098"),
    // observability writers
    LEDGER_RETENTION_LIST_FAILED("GF099"),
    LEDGER_RETENTION_DELETE_FAILED("GF100"),
    LIFECYCLE_LEDGER_APPEND_FAILED("GF101"),
    RUN_SUMMARY_LEDGER_APPEND_FAILED("GF102"),
    SNAPSHOT_WRITE_FAILED("GF103"),
    SNAPSHOT_RETENTION_SWEEP_FAILED("GF104"),
    // GF105 is retired (supervise-daemon-loops-and-embed-dashboard, design D6): the snapshot
    // writer's own tick-failed line is now the supervised loop's DAEMON_LOOP_TICK_FAILED with
    // component=snapshot. A retired code stays retired — the gap is not filled.
    SWEEP_LEDGER_APPEND_FAILED("GF106"),
    TASK_OUTCOME_SLOT_MISSING("GF107"),
    TASK_OUTCOME_LEDGER_APPEND_FAILED("GF108"),
    // status anchors
    TASK_SUMMARY_WORTH_LOOKING_AT("GF109"),
    // domain engine (reached through :domain's :operatorevent edge, split-logtext-leaves)
    ATTEMPT_PERSIST_FAILED("GF110"),
    ENGINE_EVENT_LISTENER_THREW("GF111"),
    EXECUTOR_THREW("GF112"),
    CHECK_ADAPTER_THREW("GF113"),
    // sandbox backend
    CONTAINER_CHANNEL_FILE_TRUNCATED("GF114"),
    DOCKER_COMMAND_TIMED_OUT("GF115"),
    DOCKER_COMMAND_KILLED("GF116"),
    EGRESS_GUARD_RECREATED("GF117"),
    // GF118 is retired (fix-egress-denial-channel, design D7): the guard caps its own records and
    // the reader holds no count limit, so no read truncates; a start that reached the cap is
    // GUARD_DENIAL_CAP_REACHED. A retired code stays retired — the gap is not filled.
    GUARD_DENIAL_EVENTS_DROPPED("GF119"),
    GUARD_DENIAL_LOG_UNREADABLE("GF120"),
    GUARD_DENIAL_LOG_READ_FAILED("GF121"),
    // GF122 is retired (fix-egress-denial-channel, task 3.1): loss is counted from the guard's
    // numbering (GUARD_DENIAL_RECORDS_LOST), never inferred from a read that filled its window.
    HOST_CHANNEL_FILE_TRUNCATED("GF123"),
    SCRATCH_AREA_REMOVAL_INCOMPLETE("GF124"),
    SCRATCH_AREA_ENTRIES_LEFT("GF125"),
    // sustained-outage roll-ups (FR4): the periodic counted reminder beside each first-occurrence
    FEED_TRACKER_OUTAGE_ROLLUP("GF126"),
    HEARTBEAT_BEAT_FAILING_ROLLUP("GF127"),
    HEARTBEAT_TICK_FAILING_ROLLUP("GF128"),
    // sandbox forensics (polish-sandbox-forensics)
    CONTAINER_EXEC_LIKELY_OOM_KILLED("GF129"),
    SELF_CHECK_BOX_KEEP_FAILED("GF130"),
    // GF131 is retired (fix-egress-denial-channel, design D10): a cannotExecute park no longer asks
    // the environment for a denial read position, so the read that could fail is gone. Retired,
    // not refilled.
    // law by ref (add-base-ref-resolution): a base whose .gnomish/ fails to load parks its task,
    // and a default branch that cannot be bound at startup ends serve/take before any claim
    TASK_BASE_LAW_INVALID("GF132"),
    BASE_LAW_PARK_FAILED("GF133"),
    STARTUP_DEFAULT_BRANCH_UNBOUND("GF134"),
    // resume law binding (add-base-ref-resolution): the pinned ref's current tip is rebound on
    // resume (D13) — a ref that no longer resolves parks the task, an unreachable-but-configured
    // remote releases the claim
    RESUME_PINNED_REF_UNRESOLVED("GF135"),
    RESUME_BASE_PARK_FAILED("GF136"),
    RESUME_BASE_REFRESH_UNAVAILABLE("GF137"),
    RESUME_BASE_RELEASE_FAILED("GF138"),
    // fresh-claim base binding (add-base-ref-resolution, task 6.2): the resolve+refresh step a
    // fresh claim runs before its branch is created — an underdetermined base or a refused
    // refresh parks the task, an unreachable-but-configured remote releases the claim
    FRESH_CLAIM_BASE_UNDERDETERMINED("GF139"),
    FRESH_CLAIM_BASE_REFUSED("GF140"),
    FRESH_CLAIM_BASE_PARK_FAILED("GF141"),
    FRESH_CLAIM_BASE_REFRESH_UNAVAILABLE("GF142"),
    FRESH_CLAIM_BASE_RELEASE_FAILED("GF143"),
    // GF144 is retired: the slot's own "released for infrastructure" line duplicated the
    // FRESH_CLAIM_BASE_REFRESH_UNAVAILABLE / RESUME_BASE_REFRESH_UNAVAILABLE WARN the deciding
    // layer already wrote for the same fault ("One failure, one log", .claude/rules/logging.md),
    // and is now DEBUG detail in SlotOutcomeLog. A retired code stays retired — the gap is not
    // filled.
    // remote outage gate observability (add-base-ref-resolution, task 7.4): the gate's own two
    // state-transition-shaped events — opening once per outage, and a one-shot escalation for an
    // outage that outlives the configured sustained-open duration. Every failed probe in between
    // is DEBUG through a RepeatSuppressor roll-up and carries no code of its own (INFO/DEBUG never
    // take codes); the close is one uncoded INFO recovery line.
    REMOTE_OUTAGE_GATE_OPENED("GF145"),
    REMOTE_OUTAGE_GATE_SUSTAINED_OPEN("GF146"),
    // remote outage gate observability (add-base-ref-resolution, task 7.4): the ledger write point
    // for the closed-outage `remoteOutage` line, mirroring SWEEP_LEDGER_APPEND_FAILED's shape.
    REMOTE_OUTAGE_LEDGER_APPEND_FAILED("GF147"),
    // The with-throwable twin of INFRASTRUCTURE_ABORT (harden-untrusted-text-sinks, design D7):
    // an abort triggered by an uncaught exception has the exception itself in hand, so it is
    // logged in the throwable slot with its stack and cause chain rather than as a rendered
    // string in the message. Two emitters of one fault are two codes (.claude/rules/logging.md).
    INFRASTRUCTURE_ABORT_UNCAUGHT("GF148"),
    // git version floor (own-git-transfer-argv, design D8): the one ERROR of the startup check
    // that refuses to run below the floor the seed clone's protections need, or on a git that
    // cannot report its version at all; the command that ends on it prints the same sentence.
    STARTUP_GIT_VERSION_REFUSED("GF149"),
    // product version (add-release-pipeline, design D2): the jar's build info is present but
    // unreadable, malformed or without a version, so the factory reports itself as the
    // development version; the release workflow's identity check is where such a jar is stopped.
    FACTORY_VERSION_UNREADABLE("GF150"),
    // checkpoint approval (make-checkpoint-gate-durable, design D2, NFR-O1): the approval write was
    // asked to open a gate the branch tip is not at — another gate, a stage, the pipeline end — or
    // to move it onto another gate; it refuses, writing nothing, and names the tip's position.
    CHECKPOINT_APPROVAL_REFUSED("GF151"),
    // supervised daemon loop (supervise-daemon-loops-and-embed-dashboard, design D6): the five
    // events of the one component that runs every long-lived daemon loop. The loop is named by the
    // `component` MDC key every line carries, not by the code, so each code has exactly one site.
    // They replace the per-loop GF067, GF068, GF069, GF073, GF077 and GF105 (retired, never reused).
    // A tick or its wait threw: logged as an edge (repeats suppressed), and the loop goes on.
    DAEMON_LOOP_TICK_FAILED("GF152"),
    // An interrupt reached the loop while no stop was requested: absorbed, the loop goes on.
    DAEMON_LOOP_STRAY_INTERRUPT("GF153"),
    // The loop's thread ended abnormally: respawned after the policy's backoff (restart count).
    DAEMON_LOOP_WORKER_DIED("GF154"),
    // A bounded policy exceeded its restarts within its window: the loop is disabled, no respawn.
    DAEMON_LOOP_GAVE_UP("GF155"),
    // The backoff sleep before a respawn failed: the respawn proceeds without further delay.
    DAEMON_LOOP_BACKOFF_SLEEP_FAILED("GF156"),
    // dashboard final render (supervise-daemon-loops-and-embed-dashboard, design D9, NFR-R1): the
    // render on serve's stop path failed; swallowed so the teardown after it still runs, and the
    // page keeps its last render.
    DASHBOARD_FINAL_RENDER_FAILED("GF157"),
    // claim-time task-branch lookup (tighten-spec-contract, finding F6): origin never answered
    // whether the claimed task's branch exists, so the claim is released plain, outside the abort
    // accounting, as a base-refresh outage is (FR9 of add-base-ref-resolution) — and the release
    // write itself may fail.
    TASK_BRANCH_LOOKUP_UNAVAILABLE("GF158"),
    TASK_BRANCH_LOOKUP_RELEASE_FAILED("GF159"),
    // GF160 is retired (tighten-spec-contract, design D13 as amended 2026-10-13): the register no
    // longer moves in a step of its own that can fail after its closing commit landed — the commit
    // and the register land in one ref transaction, whose refusal is the closing writer's own
    // failure. A retired code stays retired — the gap is not filled.
    // factory register (tighten-spec-contract, design D13): a best-effort closing push of a salvage
    // or a sandboxed round failed.
    CLOSING_PUSH_FAILED("GF161"),
    // GF162 and GF163 are retired (add-sandbox-base-image, design D19): the factory clone's ref
    // format check and the box's git floor no longer log their own refusals; the layer that decides
    // on the refusal writes the one line — the take (GF171), the command (GF172), and the startup
    // assessment and the daemon condition under their own codes. A retired code stays retired —
    // the gap is not filled.
    // worktree janitor branch pass (fix-terminal-receipt-convergence, design D2): one or more
    // finished tasks' delivered branches could not be cleaned on this tick; the next tick retries.
    WORKTREE_JANITOR_BRANCH_CLEANUP_FAILED("GF164"),
    // worktree janitor branch pass (fix-terminal-receipt-convergence, design D13, FR12): one or more
    // forwarded branches are still Unregistered after the claimless owner's touchpoint read — a
    // local head the locate does not fetch, or a tracking ref for which origin delivered no
    // register or could not be reached; nothing is written, the quarantine owner keeps them.
    WORKTREE_JANITOR_BRANCH_UNREGISTERED("GF165"),
    // capture-shaped subprocess callers (fix-terminal-receipt-convergence, design D15 as amended
    // 2026-10-17, NFR-O3): a command exited with code 0 but a descendant still held its pipe when
    // the post-exit bound expired, so the capture may be a prefix and is refused (CutCaptureException,
    // rethrown after this line, which attributes the holder). One per caller.
    GIT_CAPTURE_TRUNCATED("GF166"),
    DOCKER_CAPTURE_TRUNCATED("GF167"),
    // agent round scratch directory (fix-terminal-receipt-convergence, design D18, FR20): the host
    // directory a round's CLI wrote its stderr into could not be removed when the round ended; the
    // round's outcome stands, the directory is left on the host and named.
    ROUND_SCRATCH_REMOVAL_FAILED("GF168"),
    // GF169 is retired (add-sandbox-base-image, design D19): the image contract check no longer logs
    // its own refusal; the deciding layer writes the line, as for GF162 and GF163. A retired code
    // stays retired — the gap is not filled.
    // claimed-run precondition refusal (add-sandbox-base-image, design D18, FR14): an operator
    // precondition refused a claimed run and the plain release of its claim itself failed; the
    // run still ends on the typed precondition result.
    PRECONDITION_CLAIM_RELEASE_FAILED("GF170"),
    // single-shot take (add-sandbox-base-image, design D18/D19, FR14): the take ends on an operator
    // precondition its claimed run met; the command's one line, with the refusal and its fix, before
    // it exits 8.
    TAKE_OPERATOR_PRECONDITION_UNMET("GF171"),
    // command exception reporting (add-sandbox-base-image, design D19, FR14): a command ends on an
    // operator precondition met outside a claimed run (run, or take before its claim); the
    // command's one line beside the message it prints, before it exits 8.
    COMMAND_OPERATOR_PRECONDITION_REFUSED("GF172"),
    // serve startup assessment (add-sandbox-base-image, design D17/D19, FR13): an operator
    // precondition refused the daemon before its first claim; the startup's one line, with the
    // refusal and its fix, before it exits 1.
    SERVE_OPERATOR_PRECONDITION_REFUSED("GF173"),
    // daemon conditions (add-sandbox-base-image, design D19, FR15, NFR-O2): an operator precondition
    // a slot or the janitor met under a running serve opened its condition — the one WARN with the
    // refusal and its fix — and, past the sustained-open threshold, the one ERROR; one pair per kind.
    CONDITION_CONTAINER_RUNTIME_OPENED("GF174"),
    CONDITION_CONTAINER_RUNTIME_SUSTAINED_OPEN("GF175"),
    CONDITION_CLONE_REF_FORMAT_OPENED("GF176"),
    CONDITION_CLONE_REF_FORMAT_SUSTAINED_OPEN("GF177"),
    CONDITION_IMAGE_CONTRACT_OPENED("GF178"),
    CONDITION_IMAGE_CONTRACT_SUSTAINED_OPEN("GF179"),
    CONDITION_BOX_GIT_FLOOR_OPENED("GF180"),
    CONDITION_BOX_GIT_FLOOR_SUSTAINED_OPEN("GF181"),
    // domain engine, executor outcome classification (define-executor-contract, FR7): the one WARN of
    // a round whose executor REPORTED a failure the stage cannot run past (failed/infrastructure, a
    // pending from an executor declaring no poll, or a pending round's wait ended at the pending
    // ceiling — extract-agent-round-runner, D11), and the one WARN of a round that reported
    // failed/limit. A thrown executor failure keeps its own ERROR, EXECUTOR_THREW.
    EXECUTOR_REPORTED_FAILURE("GF182"),
    EXECUTOR_BUDGET_EXHAUSTED("GF183"),
    // serve ledger (define-executor-contract, NFR-O2, UX3): the roundOutcome line of a finished
    // round could not be appended; the round itself is unaffected.
    ROUND_OUTCOME_LEDGER_APPEND_FAILED("GF184"),
    // gnomish usage history walk (define-executor-contract, FR19, design D13): a state.json on the
    // task's first-parent line carried a round record naming another task; the record is rejected,
    // one WARN per record, naming the commit.
    USAGE_HISTORY_FOREIGN_RECORD("GF185"),
    // describe preflight (define-executor-contract, FR4, FR13, design D5 as revised 2026-10-31): a
    // claimed task whose law declares a program executor that could not be described is parked as an
    // invalid law is, one ERROR naming the law and the count of located errors.
    TASK_LAW_UNDESCRIBED("GF186"),
    // program executor (define-executor-contract, FR5, design D3): a run whose describe declares
    // streams_progress wrote a stdout line that is not JSON, a contract violation, or one the
    // 64 KiB line cap cut so it no longer parses (named as cut); the line is skipped, the first of
    // a run at WARN and the rest at DEBUG.
    PROGRAM_PROGRESS_NOT_JSON("GF187"),
    // daemon conditions (migrate-verify-to-executor-contract, design D16, FR18): the egress guard
    // refused a tracker call — the operator's grant, the daemon's truth — so the EGRESS condition
    // opened with the refusal and the key to edit, and past the sustained-open threshold the ERROR.
    CONDITION_EGRESS_OPENED("GF188"),
    CONDITION_EGRESS_SUSTAINED_OPEN("GF189"),
    // agent round runner (extract-agent-round-runner, FR1, FR8, NFR-R1): an agent CLI's stdout passed
    // its caps — lines cut at the line cap, events dropped between the round's opening and its latest
    // lines past the retained cap; one WARN per round, which is still judged by what was kept.
    AGENT_STDOUT_CAPPED("GF190"),
    // Claude dialect (extract-agent-round-runner, FR3, FR4): a verdict or decision round's result
    // event carried no structured output for the --json-schema it was handed, so its answer is read
    // from the final text instead; one WARN per round.
    AGENT_ANSWER_FROM_FINAL_TEXT("GF191"),
    // salvage import (harden-verification-integrity, FR17, NFR-R6, design D21): a kept box's content
    // cannot be merged with the branch — the branch changed a path the box also changed — so the box
    // is superseded: nothing of it is admitted, it is kept until its retention age, and the resume
    // continues from the branch; one WARN naming the task, the box's HEAD and the paths.
    SALVAGE_SUPERSEDED("GF192"),
    // replica reconcile (harden-verification-integrity, FR20, design D24): the reconcile's own
    // touchpoint fetch did not deliver, so origin's pair was not observed and neither ref moved;
    // the run continues on the clone's pair. One WARN naming the task and the fetch's failure.
    ORIGIN_NOT_OBSERVED("GF193"),
    // replica reconcile (harden-verification-integrity, FR19, FR20, design D23, D24): origin's
    // observed register is not ahead of the clone's, so it is not written and the clone's stays;
    // one WARN naming the task and both values.
    ORIGIN_REGISTER_BELOW_CLONE("GF194"),
    // status / usage read (harden-verification-integrity, FR20, design D24): the task branch is
    // shown from a remote-tracking ref the touchpoint fetch did not refresh, so the pair read is
    // the clone's earlier copy; one WARN naming the task and why the fetch did not deliver.
    TRACKING_PAIR_NOT_REFRESHED("GF195"),
    // daemon condition (harden-verification-integrity, FR14, UX3, design D17): the container
    // runtime had too little free space for a box after the daemon disposed its own unowned
    // leftovers, so the RUNTIME_DISK condition opened with the free and required space and the
    // command to run, and past the sustained-open threshold the ERROR.
    CONDITION_RUNTIME_DISK_OPENED("GF196"),
    CONDITION_RUNTIME_DISK_SUSTAINED_OPEN("GF197"),
    // engine (harden-verification-integrity, FR15, design D17 as amended 2026-12-04): a round ended
    // with a failed result and the runtime's free-space probe could not be read, so the failure keeps
    // its class; one WARN naming the round, the probe's failure as the throwable.
    FAILED_ROUND_DISK_PROBE_UNREAD("GF198"),
    // engine (harden-verification-integrity, FR6, design D5): an advisory check could not verify,
    // so it is recorded as unavailable and the verify chain goes on without it; one WARN naming the
    // check, the reason and the details.
    ADVISORY_CHECK_UNAVAILABLE("GF199"),
    // take (harden-verification-integrity, FR24, design D5 as amended 2026-12-05): the task's round
    // history could not be read for a finish or checkpoint report, so the report names the rounds
    // unavailable and why and the tracker write goes on; one WARN naming the task and the reason.
    TRACKER_REPORT_ROUNDS_UNAVAILABLE("GF200"),
    // engine (add-decision-arbiter, FR5, NFR-R1, design D12): the arbiter decided, but the decision
    // and the attempt-counter reset could not be made durable, so the run ends aborted rather than
    // continue on a decision the branch does not record; one ERROR naming the round, the throwable.
    DECISION_RECORD_FAILED("GF201"),
    // resume (add-decision-arbiter, FR8, FR9, design D8 as amended 2026-12-07): a human's reply opens
    // with a line beginning with `supersedes` (letter case ignored) that is not `Supersedes: #<n>`
    // naming an earlier decision record — `#0`, `#01`, `Supersedes:#1`, text after the number, a
    // number past the records — so the reply is recorded as a decision that overrules none; one
    // WARN naming the task and the line (untrusted text, through the log exit), so a mistyped veto
    // is seen.
    SUPERSEDE_LINE_MISTYPED("GF202"),
    // take (add-decision-arbiter, FR8, design D9, D12 step 5): the advisory note of an arbiter's
    // decision could not be posted — the last decision or its commit could not be read from the
    // branch, or the tracker refused the note; the stage continues (work does not block), and the
    // decision stays on the branch, where `gnomish status` shows it. One WARN naming the task.
    ADVISORY_NOTE_NOT_POSTED("GF203"),
    // tracker port (add-decision-arbiter, NFR-R3, design D16): a text bound for the tracker was
    // longer than the comment budget, so the backstop published its head and tail around one line
    // naming the removed length — a tracker refuses an over-limit comment on every retry. One WARN
    // naming the operation, the task and the lengths; never the text.
    TRACKER_TEXT_CUT_TO_BUDGET("GF204"),
    // take (add-subscription-limit-gate, FR14, design D4): the claimed run met a provider hold and the
    // plain release of its claim failed; the run still ends on the typed result, and the reaper
    // returns the task once the claim is stale. One ERROR naming the task, with the tracker's throwable.
    PROVIDER_HOLD_CLAIM_RELEASE_FAILED("GF205"),
    // single-shot take (add-subscription-limit-gate, FR14, UX4, design D4): the take ends on a provider
    // hold its claimed run met; the command's one line, naming the executor, the reason and the reset
    // time, before it exits 17.
    TAKE_PROVIDER_HELD("GF206"),
    // run (add-subscription-limit-gate, FR14, UX4, design D4): `gnomish run` ends on a provider hold a
    // round, a check or a consult met; the command's one line, naming the executor, the reason and the
    // reset time in the operator's zone and in UTC, before it exits 17. No condition is recorded.
    RUN_PROVIDER_HELD("GF207"),
    // take (add-subscription-limit-gate, FR5, NFR-R1, design D10 step 1): the claimed run met a
    // provider hold and its condition could not be recorded — the listing, a call to a human or the
    // record's write failed — so the task is not marked and the claim is still released; the next
    // round of the task meets the hold again and records it. One ERROR naming the task, the executor
    // and the account, with the tracker's throwable.
    PROVIDER_CONDITION_NOT_RECORDED("GF208"),
    // take (add-subscription-limit-gate, NFR-O2, NFR-R1, design D10 step 2): the condition was
    // recorded but the held marker could not be written on the task, so the task carries no note and
    // the claim is still released; the condition holds it all the same. One ERROR naming the task,
    // the executor and the account, with the tracker's throwable.
    PROVIDER_HOLD_NOT_MARKED("GF209"),
    // take/serve (add-subscription-limit-gate, FR8, NFR-S1, design D11, D18): the round gate could not
    // list the open provider conditions before a round, so the round is admitted with none read: a
    // hold its executor meets is recorded as any other, and nothing it admitted can be closed by it.
    // One WARN naming the round's executor, with the tracker's throwable.
    PROVIDER_CONDITIONS_UNREAD_BEFORE_ROUND("GF210"),
    // take/serve (add-subscription-limit-gate, FR10, NFR-R2, design D18): a round proved the provider
    // answers, but a condition task it covers could not be closed; the task stays open, holds nothing
    // once its time has come, and the next proving round it covers closes it. One WARN per condition
    // task, naming it, the executor and the account, with the tracker's throwable.
    PROVIDER_CONDITION_NOT_CLOSED("GF211"),
    // serve (add-subscription-limit-gate, NFR-O1, design D11): a provider condition first holds the
    // daemon — the feed's listing shows a condition in force for this factory; one WARN naming each
    // condition that holds, its executor, account, reason, models and reset time, and every condition
    // task folded into it (a duplicate two instances recorded is closed by the human too). Repeats
    // are suppressed; a changed set of holding conditions is news and writes the line again.
    PROVIDER_CONDITION_HOLDS("GF212"),
    // serve/take (add-subscription-limit-gate, NFR-S1, design D11): an open condition task's record
    // cannot be read, so it holds nothing; one WARN per condition task per instance, naming it.
    PROVIDER_CONDITION_UNREADABLE("GF213"),
    // serve (add-subscription-limit-gate, NFR-O1, design D11): the periodic roll-up of the hold line
    // (PROVIDER_CONDITION_HOLDS) while the same set of conditions keeps holding the daemon; one WARN
    // per roll-up period, naming the holding conditions and the count of feed reads it covers.
    PROVIDER_CONDITION_HOLDS_ROLLUP("GF214"),
    // single-shot take (add-tracker-port FR9, FR15; add-subscription-limit-gate FR15): the take ends
    // skipped — the task is closed or does not exist (a condition task among them), already done,
    // held by another instance, parked, foreign, or the queue had nothing claimable; the command's one
    // line, naming why, before it exits 15. The batch path names the skip in its INFO checklist and
    // serve in SLOT_SKIPPED instead.
    TAKE_SKIPPED("GF215"),
    // sandbox egress (fix-egress-denial-channel, FR4, NFR-O2, design D5): a read of a box's guard
    // saw a gap in one guard start's numbering, so records the guard wrote were never read; one
    // WARN per gap, naming the box, the start and the count, beside the loss marker on the findings
    // channel. Replaces GF122, the retired tail-window line.
    GUARD_DENIAL_RECORDS_LOST("GF216"),
    // sandbox egress (fix-egress-denial-channel, FR8, NFR-O2, design D7): a read of a box's guard
    // saw that one guard start reached its denial cap; one WARN per start and read, naming the box,
    // the start and the largest suppressed count read, a lower bound, beside the overflow finding.
    // Replaces GF118, the retired truncation line of the old reader.
    GUARD_DENIAL_CAP_REACHED("GF217"),
    // sandbox egress (fix-egress-denial-channel, FR14, NFR-R1, design D14): the read of one check
    // try's egress denials threw; the try records no denial and its check is judged as if the read
    // had answered none. One WARN per try, naming the executor, with the cause.
    CHECK_DENIALS_UNREADABLE("GF218"),
    // sandbox egress (fix-egress-denial-channel, FR23, NFR-R1, design D21): the request of a check's
    // or a consult's try threw after its environment was bound, or the environment's release threw;
    // the try answers an infrastructure failure (reason no-result) that carries the try's denials.
    // One ERROR per try, naming the role and the executor, with the throwable.
    BOUND_TRY_THREW("GF219"),
    // sandbox egress (fix-egress-denial-channel, FR23, design D21): a try whose environment's read
    // returned denials ended in a throw that passes to the run (a refusal that ends the run), so no
    // record carries them; one WARN naming the role, the executor and their number, no destination.
    BOUND_TRY_DENIALS_UNRECORDED("GF220"),
    // sandbox lifecycle (fix-egress-denial-channel, FR18, NFR-O3, design D17): the sweep or the aged
    // reaper read a guard it was about to remove and found denial records; one WARN per guard read,
    // naming the guard, the task key, the number of denials and their destinations. The guard is
    // removed after it, and the removal's ledger line carries the count alone.
    SWEPT_GUARD_HELD_DENIALS("GF221"),
    // sandbox egress (fix-egress-denial-channel, FR16, FR17, design D16): a settlement of kept boxes
    // read guards holding denials no record reports, on a registered commit that takes no denials
    // commit — an interrupted verification (whose resumed round takes them, or a pending round), a
    // tip with no envelope (a delivered task), or a write that adds nothing because a concurrent
    // settlement's denials commit already holds every entry; one WARN per settlement, naming the
    // task key, what becomes of the denials and their destinations, written before the boxes are
    // removed.
    KEPT_GUARD_DENIALS_UNRECORDED("GF222"),
    // take (fix-untruthful-operator-reports, FR16, design D14): a failure arm of the claimed run — a
    // runner crash the abort protocol ends, a quarantine, a boundary violation outside a round —
    // could not read the state the task's registered commit records, so its result carries no
    // state and its summary and ledger line name the outcome and the wall time only; one WARN
    // naming the task, with the failure.
    SUMMARY_STATE_UNREADABLE("GF223"),
    // sandbox (model-task-run-aggregate, FR21, UX1, design D22): a run's own disposal of its box, or the
    // disposal of a box an earlier process kept, left objects the runtime still lists (or could not
    // list); one WARN per box, naming the task key and the objects left. No line says the box was
    // disposed; the sweep removes what is left once it reaches its retention age.
    BOX_DISPOSAL_LEFT_OBJECTS("GF224"),
    // git adapter (fix-torn-pair-read, FR12, design D11): the best-effort push of a host round was
    // skipped because git could not say what HEAD of the worktree names, so nothing is known about
    // the branch; one WARN per push, naming the task, the stage and the round, with git's reason.
    PUSH_SKIPPED_HEAD_UNREAD("GF225"),
    // engine timeline (add-signal-transitions, NFR-O1): a signalled transition was refused because one
    // more would exceed its rule limit or the task limit, or because the rule fired three times in a row
    // with the same blocking finding (FR14, limit=no-progress), so the task stops for a human; one WARN
    // per refusal, written by the logging listener from the engine's TransitionRefused event, naming the
    // task, the rule, the source, the limit and its value.
    TRANSITION_REFUSED_BY_LIMIT("GF226"),
    // resume (add-signal-transitions, FR10, NFR-S2): a human's reply opens with a line beginning with
    // `signal` (letter case ignored) that gives no signal: it is not `Signal: <name>`, or no rule of
    // the task's stage takes that signal from a human. The reply is recorded as an ordinary decision;
    // one WARN naming the task and the line (untrusted text, through the log exit), so a mistyped
    // signal is seen.
    SIGNAL_LINE_UNHONOURED("GF227"),
    // resume (add-signal-transitions, FR10, NFR-S2): a human's reply at a manual checkpoint opens with a
    // line beginning with `signal` (letter case ignored) that gives no signal, so the checkpoint was not
    // approved and nothing was written; one WARN naming the task and the line (untrusted text, through
    // the log exit). An event of its own beside GF227: there the reply is recorded and the task moves on,
    // here the task waits for a corrected reply, so an alert on this code finds a task that stands still.
    GATE_REPLY_REFUSED("GF228");

    private final String code;
    private final String head;

    OperatorEvent(String code) {
        this.code = code;
        this.head = "[" + code + "] ";
    }

    /** This event's stable code, {@code GFnnn} — the identity an alert or a grep keys on. */
    public String code() {
        return code;
    }

    /**
     * The message head this event's call site prepends to its format string, {@code "[GFnnn] "} —
     * trailing space included, so a site concatenates the head and its sentence and nothing else.
     */
    public String head() {
        return head;
    }
}
