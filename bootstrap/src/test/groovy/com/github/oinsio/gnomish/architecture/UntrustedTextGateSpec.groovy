package com.github.oinsio.gnomish.architecture

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses

import com.github.oinsio.gnomish.testsupport.CarrierAccessors
import com.github.oinsio.gnomish.testsupport.ParserPassThrough
import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import com.github.oinsio.gnomish.untrustedtext.UntrustedExit
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.AccessTarget
import com.tngtech.archunit.core.domain.JavaAccess
import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.domain.JavaMethod
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import java.lang.annotation.Annotation
import spock.lang.Shared
import spock.lang.Specification

/**
 * The type half of the untrusted-text gate (FR3, FR7, design D2 of type-untrusted-text), in the
 * two rules ArchUnit can decide from bytecode:
 *
 * <ul>
 *   <li><b>Rule (a)</b> — {@link UntrustedText#raw()} is read only inside a class marked
 *       {@link UntrustedExit}. Raw access is the one way text leaves the carrier without passing
 *       an exit, so the allowlist is the annotation, and the annotated set itself is pinned below:
 *       a class that joins it fails this spec until the growth is acknowledged.
 *   <li><b>Rule (a2)</b> — {@link UntrustedText#forParsing()} is read only inside a class marked
 *       {@link UntrustedParser}. Machine-readable capture is read for the opposite reason prose is
 *       — to become a value, not to be shown — so it leaves through its own way out with its own
 *       allowlist, rather than widening rule (a)'s nine classes to thirty-six and leaving them
 *       meaning nothing (design D11). The pinned set is a map, class to what it converts the text
 *       into, so the warrant is read beside the name; and the one mechanical half of the
 *       membership criterion — a "parser" that hands the text straight back — is checked on the
 *       source by {@link ParserPassThrough}.
 *   <li><b>Rule (b)</b> — every accessor in the capture vocabulary returns the carrier rather than
 *       a {@code String}. A family whose accessor still yields a plain string has no mint, and
 *       every rule downstream of the type is vacuous for it.
 * </ul>
 *
 * <p>The third rule — no carrier passed straight into a sink — cannot be decided here: ArchUnit
 * sees call targets and parameter types, never the static type of an argument expression. It is a
 * source scan, in {@link UntrustedTextSinkGateSpec}.
 *
 * <p>Rule (b)'s vocabulary is declared <b>per capture family</b> (design D9), so the rule runs
 * over exactly the families the current cut migrates and is never red over one it does not. The
 * table below holds cut A's families — git, docker, in-box exec and agent, plus the one domain
 * carrier the agent adapter constructs — and, since task 5.0, cut B's: tracker, manifest label,
 * branch document, and the report and status text they reach. The one answer read's refusal
 * ({@code AnswerFileReading.Refused}) is listed for the text it took of a refused file; the answer
 * it reads is the contract's, whose fields the result reader mints.
 *
 * <p>Lives in {@code :bootstrap} for the same reason as {@link AtomicWriteBoundarySpec}: this is
 * the module whose test classpath sees every layer at once.
 */
class UntrustedTextGateSpec extends Specification {

    /** Seeded subjects live here; the production import never reaches them. */
    private static final String SEEDED_PACKAGE = 'com.github.oinsio.gnomish.architecture.seeded'

    /** The seeded pass-through parser's own source, read by the scan that must catch it. */
    private static final String PASS_THROUGH_SEED = 'bootstrap/src/test/groovy/com/github/oinsio/gnomish/' +
    'architecture/seeded/PassThroughParserSeed.java'

    /**
     * Every production class allowed to read the raw text, by design D2: the carrier itself, the
     * machine writers whose media carry raw bytes bounded by their own encoding — the two branch
     * documents and the {@code --json} mappers that write a check's own words into a parser's
     * input (found at task 3.3, when the verdict became a carrier; its {@code status.json}
     * siblings {@code EscalationMapper} and {@code StatusReportJsonMapper} joined them at tasks
     * 5.0 and 5.1, when the escalation report and the task title became carriers, and
     * {@code BoardJsonMapper} with them — {@code board --json} is the same machine plane) — and
     * the funnel entry that builds a {@code Finding} from a judge's own words.
     *
     * <p>Membership is the fact, not the family: a class that never reads {@code raw()} widens
     * the allowlist for nothing by being annotated, whatever family its text belongs to (D2).
     * Three classes held the marker on the family argument alone while reading no raw text —
     * {@code GithubWorkflowJobsFetcher}, whose job log arrives as a plain {@code String} from the
     * request cache, and the two serve-observability writers, whose every field is a {@code
     * String}, a number or a wire token — and all three left the set. The spec below now checks
     * that reason for every member rather than trusting this list.
     */
    private static final List<String> ANNOTATED_EXITS = [
        // JudgeVerdictExtractor left at task 2.4 of extract-agent-round-runner: its final-text read
        //     moved to the parser FinalTextObject; since task 4.3 it holds only the SARIF conversion.
        // Joined at task 7.1 of define-executor-contract: the program executor's result mapped onto
        //     the engine's shape — the executor's quality reason and denial texts become domain
        //     Findings, which hold plain text (the CheckFindings precedent).
        'com.github.oinsio.gnomish.adapter.agent.program.ProgramResultMapping',
        // Joined at task 4.4 of define-executor-contract: the executor version pin's describe
        //     versions are written verbatim into state.json — split out of StateJsonMapper.
        // Joined at task 9.1 of harden-verification-integrity: a check's label and a cannot-verify's
        //     reason and details are written verbatim into state.json — split out of StateJsonMapper
        //     when the check result gained its severity, the same branch-document writer.
        'com.github.oinsio.gnomish.adapter.git.state.StateCheckMapper',
        // Joined at task 4.4a of add-decision-arbiter: a decisionNeeded stop's recorded consult — the
        //     chosen option, rationale and reason — is written verbatim into state.json, split out of
        //     StateStopMapper as its own wire table, the same branch-document writer.
        'com.github.oinsio.gnomish.adapter.git.state.StateConsultMapper',
        'com.github.oinsio.gnomish.adapter.git.state.StateExecutorVersionsMapper',
        'com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper',
        // Joined at task 4.1 of migrate-verify-to-executor-contract (moved to the root
        //     `pendingPolls` array at task 4.1r, D21): each entry's check label is written verbatim
        //     into state.json — split out of StateJsonMapper, the same branch-document writer.
        // Joined at task 7.2 of add-signal-transitions: the option texts of a decision request, the
        //     gnome's and the law's, are written verbatim into state.json and task.json, one table for
        //     the three records that hold them.
        'com.github.oinsio.gnomish.adapter.git.state.StateLawOptionMapper',
        'com.github.oinsio.gnomish.adapter.git.state.StatePendingPollMapper',
        // Joined at task 2.1 of make-checkpoint-gate-durable: the attempt `stop` object's
        //     question, options, reason and details are written verbatim into state.json —
        //     split out of StateJsonMapper, the same branch-document writer.
        'com.github.oinsio.gnomish.adapter.git.state.StateStopMapper',
        // Joined at task 2.5a of extract-agent-round-runner: the task.json decision entries' question
        //     and options, split out of TaskJsonMapper when the entries gained them.
        'com.github.oinsio.gnomish.adapter.git.state.TaskDecisionMapper',
        // Joined at task 4.2 of define-executor-contract: the task.json escalation reports' carried
        //     text, split out of TaskJsonMapper when the sixth report kind arrived.
        'com.github.oinsio.gnomish.adapter.git.state.TaskEscalationMapper',
        'com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper',
        // Joined at task 4.0b of migrate-verify-to-executor-contract, taking the place ShellResult held
        //     since task 3.2 of that change (and CheckFindings before it): the one reading of a SARIF
        //     result onto the engine's verdict answer, extracted from ShellResult's engine-port reading
        //     (deleted at the task 7.2 sweep) for ProgramResultMapping's verdict branch — the result's texts arrive as
        //     carriers and the domain Finding holds plain text. ShellResult left: it reads no raw text
        //     of its own any more. (The fold of a result's details into its message, and the http
        //     built-in's HttpResults, which joined at task 3.4 for the same fold, left at task 4.0a:
        //     details travel as their own carriers, design D19.)
        'com.github.oinsio.gnomish.app.port.check.SarifResultReading',
        'com.github.oinsio.gnomish.board.json.BoardJsonMapper',
        // Joined at task 3.1 of define-executor-contract: the executor contract's two machine
        //     writers. A result, describe or answer document carries the executor's own text as the
        //     JSON string it was read from, and is read back only through ResultFileReader, which
        //     mints it again — the AnswerWriter for the answer's tree, the serializer for every
        //     other carrier field.
        'com.github.oinsio.gnomish.executorcontract.AnswerWriter',
        'com.github.oinsio.gnomish.executorcontract.UntrustedTextSerializer',
        // Joined at task 4.5 of define-executor-contract: the ledger's roundOutcome line writes the
        //     executor's describe version verbatim into the JSONL ledger — split out of
        //     LedgerJsonMapper, whose every other field the factory minted.
        'com.github.oinsio.gnomish.serveobservability.json.RoundOutcomeLineMapper',
        // Joined at task 3.4 of harden-verification-integrity: the ledger's sweepAction line writes the
        //     stamped instance — an object label's value, captured from the runtime's listing —
        //     verbatim into the JSONL ledger; split out of LedgerJsonMapper as RoundOutcomeLineMapper was.
        'com.github.oinsio.gnomish.serveobservability.json.SweepActionLineMapper',
        'com.github.oinsio.gnomish.status.json.AttemptMapper',
        'com.github.oinsio.gnomish.status.json.EscalationMapper',
        // Joined at task 7.2 of add-signal-transitions: the same option texts in the status document.
        'com.github.oinsio.gnomish.status.json.LawOptionMapper',
        'com.github.oinsio.gnomish.status.json.StatusReportJsonMapper',
        'com.github.oinsio.gnomish.untrustedtext.UntrustedText',
        'com.github.oinsio.gnomish.usage.json.UsageReportJsonMapper',
    ]

    /**
     * Every production class allowed to read the captured bytes for parsing, and — the reason it
     * may — what it turns them into (design D11). A map rather than a list so the warrant is read
     * beside the name: a class joining the set fails this spec until the growth is acknowledged
     * <em>with its conversion</em>. Cut A's git family fills it at task 3.1, the docker and in-box
     * families at 3.2, and the agent family's one parser at 3.3.
     *
     * <p>Two entries differ from design D11's list, both found by writing the code:
     * {@code WorktreeSalvage} is absent — its only captured read is the dirty-tree question, which
     * the carrier's own {@code isBlank()} answers with no text leaving it — and
     * {@code ContainerHarvestFetch} is present, because it classifies a fetch's <em>stderr</em>
     * case-insensitively into a failure class, which D11's stdout-derived list did not consider.
     *
     * <p>A third joined at task 6.1, when the designator chain was typed: {@code
     * BaseDesignator$Single} matches a tracker's base label against the allowed bases, and the
     * match is {@code RefNameSyntax}-gated by {@code BasePattern.matches} — the named-syntax-gate
     * warrant of D11, applied in the module whose whole point is that it can reach nothing.
     */
    private static final Map<String, String> PARSER_CONVERSIONS = [
        'com.github.oinsio.gnomish.app.describe.ProgramDescribe':
        'a describe answer\'s version into the verdict that it carries no control character',
        'com.github.oinsio.gnomish.adapter.git.ContainerHarvestFetch':
        'a failed harvest fetch\'s stderr into the failure class it belongs to',
        // FR5 of add-signal-transitions (design D22): the host boundary's uncommitted half permits one path.
        'com.github.oinsio.gnomish.adapter.git.EnvelopeRestore':
        'git status -z entries into the state-directory paths changed in the worktree, compared whole with' +
        ' the permitted path; a refused one goes back into a carrier through the log exit',
        // FR3, NFR-S1 of fix-torn-pair-read (design D2): what a touchpoint fetch itself said it landed.
        'com.github.oinsio.gnomish.adapter.git.FetchReport':
        'a fetch --porcelain line into the new object id of the one local ref asked for, held to the' +
        ' shape of a full object id, or empty',
        'com.github.oinsio.gnomish.adapter.git.FetchRefusal':
        'a transfer\'s stderr into the fsck message id and object git refused, or empty',
        'com.github.oinsio.gnomish.sandbox.environment.BoxGitFloor':
        'the image\'s git --version output into the transfer leaf\'s typed GitVersion, judged against the floor',
        'com.github.oinsio.gnomish.sandbox.environment.DockerRuntimeDiskProbe':
        'the probe volume\'s two df reports into the typed DiskHeadroom of free and total bytes and inodes',
        'com.github.oinsio.gnomish.adapter.git.FactoryCloneRefFormat':
        'rev-parse --show-ref-format output into the verdict that the clone is on the required ref backend',
        'com.github.oinsio.gnomish.adapter.git.GitProcessRunner':
        'rev-parse --git-common-dir output into the Path the mutation lock keys on',
        'com.github.oinsio.gnomish.adapter.git.GitVersionCheck':
        'git --version output into the transfer leaf\'s typed GitVersion, judged against the floor',
        'com.github.oinsio.gnomish.adapter.git.HooksPathLeftover':
        'git config --local --get core.hooksPath output into whether it is the leftover line (a' +
        ' boolean); the value it quotes stays a carrier',
        'com.github.oinsio.gnomish.adapter.git.GitShowTip':
        'the registered commit\'s subject into whether it is the cleanup commit (a boolean); the file' +
        ' content it reads there is the document itself and stays a carrier',
        'com.github.oinsio.gnomish.adapter.git.GnomeRangeInspection':
        'log lines into each commit\'s parents, subject and state-directory paths, judged into a' +
        ' verdict; the subjects and paths it quotes go back into a carrier through the log exit',
        // FR20 of migrate-verify-to-executor-contract (design D21): the host pending commit opens the
        // bare-object library over the clone's .git, which only git can name from a worktree.
        'com.github.oinsio.gnomish.adapter.git.HostPendingCommit':
        'rev-parse --git-common-dir output into the absolute Path handed back to git as its git directory,' +
        ' never shown to a reader',
        // FR8, NFR-R1 of add-decision-arbiter (design D9, D12 step 5): the decision commit of the advisory note.
        'com.github.oinsio.gnomish.adapter.git.DecisionCommitWalk':
        'a --format=%H log into the list of task.json-touching commit ids, handed back to git as revisions;' +
        ' the one named in the note is the object id git printed',
        // FR12, NFR-S1 of fix-torn-pair-read (design D11): the read of HEAD behind RefLookup.
        'com.github.oinsio.gnomish.adapter.git.HeadRead':
        'symbolic-ref output into the full ref name HEAD names, handed back to git or compared with the' +
        ' factory\'s own name of the task branch',
        'com.github.oinsio.gnomish.adapter.git.OriginRemote':
        'remote get-url output into the origin URL, or empty',
        // FR20 of migrate-verify-to-executor-contract (design D21): the walk from a registered pending
        // commit down to the snapshot of its round.
        'com.github.oinsio.gnomish.adapter.git.PendingChain':
        'a log line into a commit\'s parent ids, handed back to git, and its subject, compared whole with' +
        ' the writer\'s own rendering of the round\'s subjects, never shown',
        'com.github.oinsio.gnomish.adapter.git.RemoteBaseRef':
        'ls-remote lines into the commit id each named ref points at',
        'com.github.oinsio.gnomish.adapter.git.RemoteBranchTip':
        'an ls-remote line into origin\'s tip commit id for the branch',
        'com.github.oinsio.gnomish.adapter.git.RemoteDefaultBranch':
        'an ls-remote --symref answer into the default branch name, gated by DefaultBranch\'s rules',
        // FR17 of harden-verification-integrity (design D21): the factory writes a box's salvage commit
        // from its content, and recognises it by its trailer.
        'com.github.oinsio.gnomish.adapter.git.SalvageCommit':
        'log subjects of the commits whose trailer names the box HEAD into whether one is the salvage' +
        ' commit (a boolean), compared whole with the factory\'s own subject, never shown',
        'com.github.oinsio.gnomish.adapter.git.SalvageMerge':
        'hash-object and merge-tree output into the empty tree\'s and the merged tree\'s object ids,' +
        ' handed back to git, and the conflicted paths, which go back into a carrier through the log exit',
        // FR12, NFR-S1 of fix-torn-pair-read (design D11): the read of one exact name behind RefLookup.
        'com.github.oinsio.gnomish.adapter.git.ShownRef':
        'a show-ref --verify line into the object id of the one name asked for, held to the shape of a' +
        ' full object id and to the exact name',
        // FR1, NFR-S1 of fix-torn-pair-read (design D1): the one read of a task's branch and register.
        'com.github.oinsio.gnomish.adapter.git.ShownPair':
        'show-ref output into the two object ids of a task\'s branch and its register, each held to the' +
        ' shape of a full object id and to the exact ref name asked for',
        'com.github.oinsio.gnomish.adapter.git.SnapshotTipCheck':
        'a registered commit\'s subject into the snapshot\'s or pending commit\'s stage, round and round token; the answer' +
        ' file it reads at the token path is the document itself, handed raw to the one answer read that mints it',
        'com.github.oinsio.gnomish.adapter.git.TaskBranchLister':
        'for-each-ref output into the list of task-branch refs, each held to the factory\'s own prefix',
        'com.github.oinsio.gnomish.adapter.git.TaskWorktreeManager':
        'worktree list --porcelain output into whether this worktree is registered (a boolean)',
        // D20 of model-task-run-aggregate: the one state.json walk, shared by usage and the kept guard.
        'com.github.oinsio.gnomish.adapter.git.TaskStateWalk':
        'a --format=%H log into the list of state-touching commit ids',
        'com.github.oinsio.gnomish.adapter.git.WorktreeClosingCommit':
        'symbolic-ref, rev-parse, write-tree and commit-tree output into object ids, compared and' +
        ' passed back to git as arguments, never shown to a reader',
        'com.github.oinsio.gnomish.adapter.git.VerifiedTip':
        'rev-parse output into the commit id a resolution established, or empty',
        'com.github.oinsio.gnomish.sandbox.environment.EgressGuard':
        'a guard inspect answer into whether the guard container is running (a boolean)',
        'com.github.oinsio.gnomish.sandbox.environment.EgressSelfCheckProbes':
        'an in-box probe\'s output into whether the guard answered its own 403 (a boolean)',
        'com.github.oinsio.gnomish.sandbox.environment.EnvironmentSelfCheck':
        'the in-box uid and two inspect answers into the booleans the self-check decides on',
        // design D13 of fix-egress-denial-channel: the one read of a guard's record stream.
        'com.github.oinsio.gnomish.sandbox.environment.GuardRecords':
        'the guard log\'s record stream into capped denial findings, (start, seq) identities and loss' +
        ' and overflow counts, through GuardRecordParse',
        // FR9 of harden-verification-integrity (task 2.3): the stamped listing an existing box is
        //     found by.
        'com.github.oinsio.gnomish.sandbox.environment.KeptBoxes':
        'a stamped listing into box names, each held to a factory prefix and the minted-suffix' +
        ' grammar, and the host listing of the box inventory into names and labels, a box\'s project' +
        ' held to the label-safe grammar before the inventory shows it',
        'com.github.oinsio.gnomish.sandbox.environment.ImageContractCheck':
        'the sandbox image\'s contract label into whether it names the required version (a boolean)',
        'com.github.oinsio.gnomish.sandbox.environment.ImageFacts':
        'an image inspect answer into the declared volume paths, which travel back to docker as' +
        ' mount destinations and are never rendered to a reader, and the labels, each value' +
        ' re-minted in its own carrier',
        'com.github.oinsio.gnomish.sandbox.environment.OomAnnotatedExecHandle':
        'a container state line into whether the cgroup OOM killer fired (a boolean)',
        'com.github.oinsio.gnomish.sandbox.environment.SandboxLifecycleObjectReader':
        'docker listings and inspect lines into listed objects with their labels, and into the' +
        ' timing Instants the sweep decides on',
        // FR3 of extract-agent-round-runner (task 2.4): the one read of the Claude dialect's final-text
        //     fallback, moved out of JudgeVerdictExtractor (whose own reader left at task 4.3).
        'com.github.oinsio.gnomish.adapter.agent.claude.FinalTextObject':
        'an agent\'s final text into the JSON tree of the one object it carries, whose texts its readers' +
        ' mint again in the agent family',
        'com.github.oinsio.gnomish.adapter.agent.claude.TokenUsageMapper':
        'the round\'s model id into a telemetry key, held to ModelIdSyntax',
        // FR1, design D1 of add-subscription-limit-gate (task 3.2): the scope a rejected rate-limit
        //     event's limit type names.
        'com.github.oinsio.gnomish.adapter.agent.claude.RateLimitScope':
        'a rejected rate-limit event\'s limit type into a ModelScope whose one word is held to the' +
        ' contract\'s family grammar (ProviderHold.FAMILY_PATTERN)',
        // FR5, NFR-S1 of add-subscription-limit-gate (task 7.3): the record line of a condition issue,
        //     whose body a human may edit.
        'com.github.oinsio.gnomish.adapter.tracker.github.GithubConditionRecord':
        'a condition issue body\'s first line into a ConditionRecord whose executor, account, reason and' +
        ' families are held to one token grammar, its instance to InstanceIdSyntax and its instants to' +
        ' ISO-8601, or into Unreadable',
        // FR11, NFR-S4 of define-executor-contract: the working-copy-unchanged check's view, read
        // once BoundedCapture minted it at capture instead of handing the check a String.
        'com.github.oinsio.gnomish.adapter.agent.program.StatusEntries':
        'git status --porcelain=v2 -z output into status entries compared whole, never shown to a' +
        ' reader; a path a refusal names is re-minted as a subprocess carrier and leaves through the' +
        ' log exit\'s excerpt',
        'com.github.oinsio.gnomish.baseref.BaseDesignator$Single':
        'a task\'s base designator label into the accepted ref name, held to RefNameSyntax by' +
        ' BasePattern.matches — a value no pattern accepts is converted into nothing, since the' +
        ' refusal carries the carrier itself',
    ]

    /**
     * The capture vocabulary: the accessor names of each family, by their owning record. Cut A's
     * families come first (git, docker, in-box exec, agent, and the one domain carrier the agent
     * adapter constructs), then cut B's, added at task 5.0: tracker, manifest label, branch
     * document and the report/status text those two families reach.
     *
     * <p>Two names design D9 lists for cut B have no owner here, and both absences are the
     * table's own rule — a vocabulary entry names a class that exists and a method it declares:
     * {@code message} belongs to {@code ConfigError}, which stays a {@code String} record whose
     * {@code render()} is the manifest mint (design D10), and {@code humanText}'s owner
     * {@code ParsedMarker} is listed below with only {@code humanText}: its {@code instance} is an
     * identity compared against this process's own configured id and against a claim holder, so
     * task 5.1 held it to {@code InstanceIdSyntax} instead, the third time design D11's
     * "make it parsed, do not type it" answer applied. The executor's
     * {@code DecisionRequest} answer and the {@code DecisionNeeded} report are listed although D9's cut B sentence does not repeat
     * {@code question}/{@code options}: task 5.0 types both ports when it deletes the cut
     * boundary's {@code forConsole()} renderings (design D6), and an accessor typed with no rule
     * over it is exactly the vacuous family rule (b) exists to prevent.
     */
    private static final Map<String, List<String>> CAPTURE_VOCABULARY = [
        'com.github.oinsio.gnomish.adapter.git.GitCommandResult': ['stdout', 'stderr'],
        'com.github.oinsio.gnomish.adapter.git.InBoxGitCommand$Outcome': ['output'],
        'com.github.oinsio.gnomish.sandbox.environment.DockerResult': ['stdout', 'stderr'],
        'com.github.oinsio.gnomish.sandbox.environment.EgressSelfCheckProbes$Probe': ['output'],
        'com.github.oinsio.gnomish.sandbox.CapturedExec': ['output'],
        // Design D9 of define-executor-contract: the one bounded capture of an exec (a describe, a
        // non-streaming program run, git's view of a working copy) mints its output at capture.
        'com.github.oinsio.gnomish.sandbox.BoundedCapture': ['output'],
        'com.github.oinsio.gnomish.adapter.agent.claude.AgentEvent$InitEvent': ['sessionId', 'model'],
        'com.github.oinsio.gnomish.adapter.agent.claude.AgentEvent$AssistantEvent': ['sessionId', 'model'],
        'com.github.oinsio.gnomish.adapter.agent.claude.AgentEvent$UserEvent': ['sessionId'],
        'com.github.oinsio.gnomish.adapter.agent.claude.AgentEvent$ResultEvent': ['sessionId'],
        // FR21 of extract-agent-round-runner: what the one answer read took of a refused answer file.
        'com.github.oinsio.gnomish.app.port.agent.AnswerFileReading$Refused': ['written'],
        'com.github.oinsio.gnomish.domain.engine.Verdict$CannotVerify': ['reason', 'details'],
        'com.github.oinsio.gnomish.domain.engine.ExecutionResult$DecisionRequest': ['question', 'options'],
        'com.github.oinsio.gnomish.domain.engine.ExecutionResult$Failed': ['reason'],
        'com.github.oinsio.gnomish.domain.engine.EscalationReport$DecisionNeeded': ['question'],
        // Task 7.2 of add-signal-transitions: the options of a report, a stop and a decision are one
        //     typed list; the texts are the gnome's part of it and each option's wording.
        'com.github.oinsio.gnomish.domain.engine.ConsultOptions': ['gnome'],
        'com.github.oinsio.gnomish.domain.engine.ConsultOption': ['wording'],
        'com.github.oinsio.gnomish.domain.engine.ConsultOption$Gnome': ['wording'],
        'com.github.oinsio.gnomish.domain.engine.ConsultOption$Law': ['wording'],
        'com.github.oinsio.gnomish.domain.engine.EscalationReport$CannotVerify': ['reason', 'details'],
        'com.github.oinsio.gnomish.domain.engine.EscalationReport$CannotExecute': ['cause'],
        // Task 4.4 of define-executor-contract: the mismatch's text moved onto its two causes.
        'com.github.oinsio.gnomish.domain.engine.MismatchCause$StaleStage': ['stage'],
        'com.github.oinsio.gnomish.domain.engine.MismatchCause$ExecutorVersion': [
            'executor',
            'recorded',
            'current'
        ],
        'com.github.oinsio.gnomish.domain.engine.PollStatus$CannotVerify': ['reason', 'details'],
        'com.github.oinsio.gnomish.domain.engine.TaskOutcome$Aborted': ['cause'],
        'com.github.oinsio.gnomish.domain.engine.TaskContext': ['title', 'body'],
        'com.github.oinsio.gnomish.domain.engine.CheckRef': ['label'],
        'com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot': ['title', 'body'],
        'com.github.oinsio.gnomish.app.port.tracker.AbortRecord': ['cause'],
        'com.github.oinsio.gnomish.adapter.tracker.github.ParsedMarker': ['humanText'],
        'com.github.oinsio.gnomish.status.StatusReport': ['title', 'body'],
    ]

    @Shared
    JavaClasses productionClasses = new ClassFileImporter()
    .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
    .importPackages('com.github.oinsio.gnomish')

    @Shared
    JavaClasses seededClasses = new ClassFileImporter().importPackages(SEEDED_PACKAGE)

    // FR3: raw text leaves the carrier in one place only — otherwise the exits are advice.
    // Scenario: core/untrusted-text / The raw text has one accessor, reserved for exit owners
    def "FR3: rule (a): only an annotated exit owner reads the raw text"() {
        expect: 'no other production class calls it'
        rawAccessRule().check(productionClasses)
    }

    // D2: the detector is the gate — a rule no seeded violation can fail says nothing when green.
    // Scenario: observability/factory-logging / Every bypass shape fails the type gate
    // Scenario: core/untrusted-text / A raw read outside an exit fails the build
    def "FR3: rule (a) fails on a seeded unannotated caller and spares the annotated one"() {
        when: 'the rule runs over the seeded pair'
        rawAccessRule().check(seededClasses)

        then: 'it names the unannotated reader, and only it'
        def failure = thrown(AssertionError)
        failure.message.contains('RawReadingSeed')
        !failure.message.contains('AnnotatedExitSeed')
    }

    // D2: a method reference reaches the same method as a call and launders exactly as well, so a
    //     rule phrased over calls alone would be a gate anyone could step around by writing
    //     `UntrustedText::raw` — two production exits already do (TaskJsonMapper, EscalationMapper).
    // Scenario: core/untrusted-text / A raw read outside an exit fails the build
    def "FR3: rule (a) fails on a seeded method reference to raw()"() {
        when: 'the rule runs over the seeded pair'
        rawAccessRule().check(seededClasses)

        then: 'the class that reaches raw() as a method reference is named too'
        def failure = thrown(AssertionError)
        failure.message.contains('MethodReferenceSeed')
    }

    // D11: same shape for the other way out — the parsing exit is reachable by reference as well.
    def "FR10: rule (a2) fails on a seeded method reference to forParsing()"() {
        when: 'the rule runs over the seeded pair'
        parsingAccessRule().check(seededClasses)

        then: 'the class that reaches forParsing() as a method reference is named too'
        def failure = thrown(AssertionError)
        failure.message.contains('MethodReferenceSeed')
    }

    // D2, risk "a machine writer could be misused as a laundering hatch": the allowlist is the
    //     annotation, so the only thing that keeps it honest is noticing when it grows.
    // Scenario: core/untrusted-text / A machine writer is an exit
    // Scenario: core/untrusted-text / A parser is not admitted as an exit owner
    // Scenario: core/untrusted-text / A new exit owner fails the build until acknowledged
    def "FR3: the annotated exit owners are exactly the pinned set"() {
        expect: 'every annotated production class is one design D2 names'
        productionClasses.findAll { it.isAnnotatedWith(UntrustedExit) }
        .collect { it.fullName }
        .sort() == ANNOTATED_EXITS
    }

    // D2, "annotating it would widen the allowlist for nothing": the pinned list above keeps the
    //     set from growing quietly, but a marker on a class that reads no raw text widens the
    //     allowlist just as far while looking reviewed. Three classes carried one until this spec
    //     was written, each on the family argument rather than on a call.
    def "FR3: every annotated exit really reads raw()"() {
        given: 'the carrier declares raw(), so it is the one member that need not call it'
        def warrantless = warrantlessOwners(productionClasses, UntrustedExit, 'raw')

        expect: 'no annotated class is exempted from a rule it never needed'
        warrantless == []
    }

    // D2: the detector is the gate — an annotated class that reads nothing must be named, or the
    //     spec above would pass just as well over a set it never really inspected.
    def "FR3: a seeded annotated class that reads no raw text is named"() {
        given: 'the seeded exit that carries the marker without a raw() call'
        def warrantless = warrantlessOwners(seededClasses, UntrustedExit, 'raw')

        expect:
        warrantless.contains(SEEDED_PACKAGE + '.WarrantlessExitSeed')
    }

    // D11, risk "@UntrustedParser becomes the laundering hatch @UntrustedExit was kept from being":
    //     rule (a) has carried this warrant half since it was written, and rule (a2) — whose set is
    //     three times the size — did not. A marker on a class that reads no captured bytes widens
    //     the parser allowlist exactly as far as a warranted one, while looking reviewed.
    def "FR10: every annotated parser really reads forParsing()"() {
        given: 'the carrier declares forParsing(), so it is the one member that need not call it'
        def warrantless = warrantlessOwners(productionClasses, UntrustedParser, 'forParsing')

        expect: 'no annotated class is exempted from a rule it never needed'
        warrantless == []
    }

    // D11: the detector is the gate — the seeded twin of rule (a)'s warrantless exit, for the
    //     other way out.
    def "FR10: a seeded annotated class that reads no captured bytes is named"() {
        given: 'the seeded parser that carries the marker without a forParsing() call'
        def warrantless = warrantlessOwners(seededClasses, UntrustedParser, 'forParsing')

        expect:
        warrantless.contains(SEEDED_PACKAGE + '.WarrantlessParserSeed')
    }

    // FR10: the bytes a parse needs are the bytes as captured, so the parsing exit hands them over
    //     uncapped — which makes "who may call it" exactly as much of a question as raw() is.
    def "FR10: rule (a2): only an annotated parser reads the captured bytes"() {
        expect: 'no other production class calls it'
        parsingAccessRule().check(productionClasses)
    }

    // D11: the detector is the gate — the same seeded pair rule (a) carries, for the other way out.
    // Scenario: observability/factory-logging / Every bypass shape fails the type gate
    // Scenario: core/untrusted-text / A new parser fails the build until acknowledged
    def "FR10: rule (a2) fails on a seeded undeclared reader and spares the annotated one"() {
        when: 'the rule runs over the seeded pair'
        parsingAccessRule().check(seededClasses)

        then: 'it names the class that reads the bytes without declaring itself a parser'
        def failure = thrown(AssertionError)
        failure.message.contains('ForParsingSeed')
        !failure.message.contains('AnnotatedParserSeed')
    }

    // D11, risk "@UntrustedParser becomes the laundering hatch @UntrustedExit was kept from being":
    //     27 classes may read the bytes, so the set is only reviewable if it cannot grow quietly.
    // Scenario: core/untrusted-text / A parser is not admitted as an exit owner
    // Scenario: core/untrusted-text / A parser yields a value that is no longer untrusted text
    // Scenario: core/untrusted-text / A new parser fails the build until acknowledged
    def "FR10: the annotated parsers are exactly the pinned set, each with what it converts to"() {
        expect: 'every annotated production class is one design D11 names'
        productionClasses.findAll { it.isAnnotatedWith(UntrustedParser) }
        .collect { it.fullName }
        .sort() == PARSER_CONVERSIONS.keySet().sort()

        and: 'and the warrant beside each name says something'
        PARSER_CONVERSIONS.every { _, conversion -> !conversion.isBlank() }
    }

    // D11: membership is by return type — the one half of that criterion a scan can decide is its
    //     exact negation, a "parser" whose method returns the captured text straight back.
    // Scenario: core/untrusted-text / A parser that hands the text back unchanged fails the gate
    def "FR10: rule (a2): no annotated parser hands the captured text back unchanged"() {
        given: 'every production source, with its comments removed'
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan really reached the source tree'
        sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES

        when:
        def offenders = sources.collectMany {
            ParserPassThrough.handingTextBack(RepoSourceTree.code(it), RepoSourceTree.relative(it))
        }

        then: 'the gate names every offending method'
        offenders == []
    }

    // D11: and that detector, on the seeded parser written to break it — naming the method, since
    //     the class is a legitimate parser everywhere else the day it gains a second method.
    // Scenario: core/untrusted-text / A parser that hands the text back unchanged fails the gate
    def "FR10: a seeded parser that returns the captured text is detected, by method"() {
        given: 'the seeded offender, read as the production scan reads a source'
        def seed = RepoSourceTree.repoRoot().resolve(PASS_THROUGH_SEED).toFile()

        when:
        def offenders = ParserPassThrough.handingTextBack(RepoSourceTree.code(seed), 'PassThroughParserSeed.java')

        then: 'the one method that launders is named, and nothing else is'
        offenders.size() == 1
        offenders[0].startsWith('PassThroughParserSeed.java:')
        offenders[0].endsWith(' launder')
    }

    // D11: and the shapes that really are conversions — a gate flagging these would be uninstalled.
    def "FR10: converting the captured bytes is not flagged: #shape"() {
        expect:
        ParserPassThrough.handingTextBack("String parse(UntrustedText t) {\n${shape}\n}", 'Ok.java') == []

        where:
        shape << [
            'return Optional.of(captured.forParsing());',
            'return RefNameSyntax.of(result.stdout().forParsing());',
            'return UntrustedText.branchDocument(captured.forParsing());',
            'return captured.forLog();'
        ]
    }

    // FR7: an accessor that still yields a String is a family with no mint — every gate downstream
    //     of the type is vacuous for it, and the family's text reaches sinks as it always did.
    // Scenario: core/untrusted-text / A capture accessor returning a plain string fails the gate
    def "FR7: rule (b): the #accessor accessor of #owner returns the carrier"() {
        given: 'the record the family is captured into'
        def carrier = productionClasses.find { it.fullName == owner }

        expect: 'the vocabulary names a class that still exists'
        carrier != null

        and: 'and a method it still declares'
        def method = carrier.methods.find {
            it.name == accessor && it.rawParameterTypes.isEmpty()
        }
        method != null

        and: 'which yields untrusted text, not a plain string'
        CarrierAccessors.carrierTyped(method)

        where:
        [owner, accessor] << CAPTURE_VOCABULARY.collectMany { name, accessors ->
            accessors.collect { [name, it] }
        }
    }

    // D2: rule (b)'s own detector, on a subject shaped the way the rule wants and one shaped the
    //     way it forbids — a predicate that answered true for everything would look identical.
    // Scenario: observability/factory-logging / Every bypass shape fails the type gate
    // Scenario: core/untrusted-text / A capture accessor returning a plain string fails the gate
    def "FR7: rule (b) accepts a carrier and a list of carriers, and nothing else"() {
        given:
        def seed = seededClasses.find {
            it.fullName == "${SEEDED_PACKAGE}.CarrierAccessorSeed"
        }

        expect:
        CarrierAccessors.carrierTyped(accessorOf(seed, 'stderr'))
        CarrierAccessors.carrierTyped(accessorOf(seed, 'options'))
        !CarrierAccessors.carrierTyped(accessorOf(seed, 'exitCode'))
    }

    /** Rule (a) as an ArchUnit rule, built per check so the two subjects share no state. */
    private static def rawAccessRule() {
        noClasses().that().areNotAnnotatedWith(UntrustedExit).should().accessTargetWhere(reaching('raw'))
    }

    /** Rule (a2) as an ArchUnit rule, built per check so the two subjects share no state. */
    private static def parsingAccessRule() {
        noClasses().that().areNotAnnotatedWith(UntrustedParser).should().accessTargetWhere(reaching('forParsing'))
    }

    /**
     * Any way one of the carrier's two gated ways out is reached from a class: an ordinary call,
     * and — the shape a rule phrased over calls alone misses — a method reference
     * ({@code UntrustedText::raw}), which ArchUnit models as a {@code JavaMethodReference} rather
     * than a {@code JavaMethodCall}. Both are {@code JavaAccess}es, so the predicate is asked of
     * the access target and the rule is {@code accessTargetWhere}.
     */
    private static DescribedPredicate<JavaAccess<? extends AccessTarget>> reaching(String exit) {
        new DescribedPredicate<JavaAccess<? extends AccessTarget>>("a read of UntrustedText.${exit}()") {
                    @Override
                    boolean test(JavaAccess<? extends AccessTarget> access) {
                        access.target.owner.fullName == UntrustedText.name && access.target.name == exit
                    }
                }
    }

    /**
     * Every class carrying {@code marker} that never reaches the gated way out it exempts itself
     * from — the warrant half both rules are held to (design D2, D11), read once so the exit set
     * and the parser set cannot be checked to different standards. The carrier itself declares both
     * ways out, so it is the one member that need not call them.
     */
    private static List<String> warrantlessOwners(
            JavaClasses classes, Class<? extends Annotation> marker, String exit) {
        classes
                .findAll {
                    it.isAnnotatedWith(marker) && it.fullName != UntrustedText.name
                }
                .findAll { owner ->
                    !owner.accessesFromSelf.any {
                        reaching(exit).test(it)
                    }
                }
                .collect { it.fullName }
                .sort()
    }

    /** The no-argument method of that name, which the caller has already asserted exists. */
    private static JavaMethod accessorOf(JavaClass owner, String name) {
        owner.methods.find { it.name == name && it.rawParameterTypes.isEmpty() }
    }
}
