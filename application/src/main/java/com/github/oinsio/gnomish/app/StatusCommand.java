package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.branch.BranchShapeDiagnosis;
import com.github.oinsio.gnomish.app.git.TaskWorktreePath;
import com.github.oinsio.gnomish.app.port.console.ConsoleIO;
import com.github.oinsio.gnomish.app.port.git.BranchStateResult;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource;
import com.github.oinsio.gnomish.app.project.RegisteredClone;
import com.github.oinsio.gnomish.domain.branch.BranchShape;
import com.github.oinsio.gnomish.domain.branch.RecoveryDisposition;
import com.github.oinsio.gnomish.status.RecordedTaskReport;
import com.github.oinsio.gnomish.status.StatusReport;
import com.github.oinsio.gnomish.status.StatusTextRenderer;
import com.github.oinsio.gnomish.status.json.StatusReportJsonMapper;
import java.nio.file.Path;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

/**
 * {@code gnomish status --dir <clone> [<task>] [--json]} (FR13 of add-git-workflow): a read-only
 * reader over task branches — with a task id, the branch state at its tip; without one, a minimal
 * table over every {@code gnomish/*} branch (task 5.4). Argument parsing is {@link
 * StatusArgumentsParser}; branch reading is {@code BranchStateReader} (task 5.2) for the
 * single-task case and {@code TaskBranchLister} (task 5.4) for list mode; rendering reuses the
 * status-report v1 text/JSON machinery verbatim for the single-task case (FR13) — {@link
 * StatusTextRenderer} for text, {@link StatusReportJsonMapper} for {@code --json}, the only status
 * path since a {@code run} no longer intercepts {@code status} at a prompt (design D4 of
 * make-run-headless) — and {@link TaskListRenderer} for list mode.
 * The worktree path (FR6, UX1) is printed via {@link TaskWorktreePath}'s pure formula over the
 * registered clone (FR9 of add-project-registry) — never materialized, never touched.
 *
 * <p>The report of a single task joins what the branch records with the law the task is pinned to,
 * read once by {@link StatusLawReader} from the clone as it is (design D21 of
 * add-signal-transitions). A law that cannot be read changes neither the recorded facts nor the exit
 * code. List mode shows no limit, so it reads no law.
 *
 * <p>"Task not found" for the single-task case (task 5.7, FR13, UX3, design D15): a merged PR's
 * branch deletion is a normal end state, not a tool failure, so the reader's {@link
 * BranchStateResult.NotFound} case prints a calm, single-line message and then signals {@link
 * TaskNotFoundException} — never a stack trace, never a WARN log — for {@link RunExitCodeMapper}
 * to settle on its own exit code (6), distinct from a clean report (0) and from the generic
 * internal-error fallback (1). A clone that still holds a tracking ref of the deleted branch is not
 * this case: its earlier copy is shown, with a WARN that the fetch did not refresh it.
 *
 * <p>Every legal shape renders (FR16, UX4 of harden-task-branch-contract): a branch whose tip
 * carries no report — delivered, bare, pre-contract — prints its shape through {@link
 * BranchShapeReportRenderer}, and a quarantine shape prints its diagnosis and then signals {@link
 * BranchShapeRefusedException} for exit code 7, the same calm protocol "task not found" follows.
 *
 * <p>List mode degrades per branch, never per listing (FR13 of harden-logging-observability): one
 * unreadable branch renders as its own diagnostic row, but a ref enumeration that failed
 * established nothing about which branches exist, so {@link
 * com.github.oinsio.gnomish.app.port.git.TaskListingFailedException} propagates and the command
 * fails with the git evidence — an empty table means "verified: no tasks", never "could not look".
 * So does {@link com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException}, which the
 * listing throws for a clone whose ref store git took for an empty one (FR12 of fix-torn-pair-read).
 *
 * <p>Every byte this command writes goes through the {@link ConsoleIO} the composition root
 * hands it (FR5, FR6 of harden-untrusted-text-sinks): the rendered tables and reports on the
 * human path, whose reader is a person at a terminal, and the {@code --json} surfaces on the
 * machine path, byte for byte, because their reader is a parser (UX3 of that change).
 *
 * <p>Implements FR13, FR6, UX3 of add-git-workflow; FR16, UX4 of harden-task-branch-contract;
 * FR13 of harden-logging-observability; FR5 of harden-untrusted-text-sinks; FR3, FR9 of
 * add-project-registry; FR23 of harden-verification-integrity; FR12 of fix-torn-pair-read;
 * FR16, UX4 of add-signal-transitions.
 */
@Component
final class StatusCommand {

    private final StatusArgumentsParser argumentsParser = new StatusArgumentsParser();
    private final TaskGit git;
    private final StatusTextRenderer textRenderer = new StatusTextRenderer();
    private final StatusReportJsonMapper jsonMapper = new StatusReportJsonMapper();
    private final TaskListRenderer taskListRenderer = new TaskListRenderer();
    private final BranchShapeReportRenderer shapeRenderer = new BranchShapeReportRenderer();
    private final ProjectScope scope;
    private final ConsoleIO console;
    private final StatusLawReader lawReader;

    /**
     * @param scope the registered clone {@code --dir} names: the directory the branches are read in
     *     and the worktree path is formed from (FR3, D9 of add-project-registry)
     * @param pipelineSource where the task's law is read from; never null
     */
    StatusCommand(TaskGit git, ProjectScope scope, ConsoleIO console, PipelineSource pipelineSource) {
        this.git = git;
        this.scope = scope;
        this.console = console;
        this.lawReader = new StatusLawReader(pipelineSource);
    }

    /**
     * @param args the raw application arguments, including the leading {@code status} token
     * @throws UsageException if {@code --dir} is missing or malformed
     * @throws TaskNotFoundException if a task id was given and no {@code gnomish/<task>} branch
     *     exists anywhere (FR13, UX3) — printed calmly to the operator console first
     * @throws BranchShapeRefusedException if the branch classifies as a quarantine shape (FR16) —
     *     its diagnosis printed calmly to the operator console first
     * @throws com.github.oinsio.gnomish.app.port.git.TaskListingFailedException if list mode's ref
     *     enumeration failed; nothing is printed, since an empty table would be a false answer
     * @throws com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException if list mode was
     *     given no branch by a ref store git could not read, or a read was cut off; nothing is printed
     */
    void run(ApplicationArguments args) {
        RegisteredClone clone = scope.registeredClone();
        StatusArguments statusArguments = argumentsParser.parse(args, clone);
        String taskId = statusArguments.task();
        if (taskId == null) {
            runList(statusArguments.dir(), statusArguments.json());
            return;
        }
        runForTask(statusArguments.dir(), clone, taskId, statusArguments.json());
    }

    private void runList(Path dir, boolean json) {
        var rows = git.branches().list(dir);
        if (json) {
            console.printMachine(taskListRenderer.renderJson(rows) + ConsoleIO.LINE_END);
        } else {
            console.print(taskListRenderer.renderText(rows) + ConsoleIO.LINE_END);
        }
    }

    private void runForTask(Path dir, RegisteredClone clone, String taskId, boolean json) {
        BranchStateResult result = git.branches().readState(dir, taskId);
        switch (result) {
            case BranchStateResult.NotFound ignored -> reportNotFound(taskId);
            case BranchStateResult.Found found -> printFound(dir, TaskWorktreePath.resolve(clone, taskId), found, json);
            case BranchStateResult.Shaped(BranchShape shape) -> printShape(taskId, shape, json);
        }
    }

    /**
     * Prints the calm "task not found" line (UX3) and signals {@link TaskNotFoundException} —
     * branch death after a merged PR is normal, not a crash (design D15).
     */
    private void reportNotFound(String taskId) {
        console.print("task not found: " + taskId + ConsoleIO.LINE_END);
        throw new TaskNotFoundException(taskId);
    }

    /**
     * Renders a branch that carries no report at its tip (FR16): every legal shape prints calmly,
     * and the four quarantine shapes additionally refuse inspection with their diagnosis — nothing
     * is mutated either way.
     */
    private void printShape(String taskId, BranchShape shape, boolean json) {
        if (json) {
            console.printMachine(shapeRenderer.renderJson(taskId, shape) + ConsoleIO.LINE_END);
        } else {
            console.print(shapeRenderer.renderText(taskId, shape) + ConsoleIO.LINE_END);
        }
        if (shape.disposition() == RecoveryDisposition.QUARANTINE) {
            throw new BranchShapeRefusedException(taskId, shape);
        }
    }

    private void printFound(Path dir, Path worktree, BranchStateResult.Found found, boolean json) {
        StatusReport report = RecordedTaskReport.of(found.record(), found.state(), lawReader.read(dir, found.record()));
        if (json) {
            console.printMachine(jsonMapper.serialize(report) + ConsoleIO.LINE_END);
        } else {
            console.print(textRenderer.renderFull(report) + ConsoleIO.LINE_END);
            printDiagnosis(found.shape());
        }
        console.print("Worktree: " + worktree + ConsoleIO.LINE_END);
    }

    /**
     * A readable report whose shape still needs a word — a foreign range (FR23 of
     * harden-verification-integrity) — gets its diagnosis, so the operator learns what the next
     * pickup will do and which command resolves it.
     */
    private void printDiagnosis(BranchShape shape) {
        String diagnosis = BranchShapeDiagnosis.diagnosisFor(shape);
        if (diagnosis != null) {
            console.print("Branch: " + shape.label() + " — " + diagnosis + ConsoleIO.LINE_END);
        }
    }
}
