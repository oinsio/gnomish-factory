package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.console.ConsoleIO;
import com.github.oinsio.gnomish.app.port.git.BranchAdoption;
import com.github.oinsio.gnomish.app.port.git.OperatorAdmission;
import com.github.oinsio.gnomish.app.port.git.OperatorAdmissionGit;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.project.RegisteredClone;
import java.nio.file.Path;
import java.util.Optional;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

/**
 * {@code gnomish admit --dir <clone> <task>} (design D27 of harden-verification-integrity): the
 * operator's admission of a foreign range — commits pushed onto the branch of a task that awaits a
 * human — so the next resume continues over them instead of parking the task again.
 *
 * <p>First it reconciles with origin as a resume of the task does, holding no claim: through the
 * task's worktree when the clone has one (host mode, as {@code TakeResumeBootstrap} reconciles),
 * through the clone's refs otherwise (container mode, and a host task with no worktree, as {@code
 * ContainerResumeBranch} does). A diverged pair ends the command as it ends a claimless {@code run
 * --resume} ({@code DivergedBranchException}), since the discard is the claim protocol's. Then
 * {@link OperatorAdmissionGit} reads, classifies, judges, lands and pushes; this command prints the
 * one line and chooses the exit ({@link AdmissionStoppedException}).
 *
 * <p>Implements FR22, UX5, UX6 of harden-verification-integrity.
 */
@Component
final class AdmitCommand {

    private final AdmitArgumentsParser argumentsParser = new AdmitArgumentsParser();
    private final TaskGit git;
    private final OperatorAdmissionGit admission;
    private final ProjectScope scope;
    private final ConsoleIO console;

    /**
     * @param git the task-git bundle whose ports reconcile the task as a resume does
     * @param admission the write half of the command
     * @param scope the registered clone {@code --dir} names
     * @param console the operator console the line is printed on
     */
    AdmitCommand(TaskGit git, OperatorAdmissionGit admission, ProjectScope scope, ConsoleIO console) {
        this.git = git;
        this.admission = admission;
        this.scope = scope;
        this.console = console;
    }

    /**
     * @param args the raw application arguments, including the leading {@code admit} token
     * @throws UsageException if an option is unknown or the task id is missing
     * @throws TaskNotFoundException if no branch of the task exists anywhere
     * @throws AdmissionStoppedException if nothing was admitted, or the pair did not reach origin
     */
    void run(ApplicationArguments args) {
        RegisteredClone clone = scope.registeredClone();
        AdmitArguments arguments = argumentsParser.parse(args, clone);
        String taskId = arguments.task();
        Path cloneDir = arguments.dir();
        reconcile(clone, cloneDir, taskId);
        OperatorAdmission outcome = admission.admit(cloneDir, taskId);
        console.print(AdmissionLine.of(taskId, outcome) + ConsoleIO.LINE_END);
        if (AdmissionLine.undelivered(outcome)) {
            throw AdmissionStoppedException.undelivered(taskId);
        }
        if (AdmissionLine.refused(outcome)) {
            throw AdmissionStoppedException.refused(taskId);
        }
    }

    private void reconcile(RegisteredClone clone, Path cloneDir, String taskId) {
        git.branches().requireRefFormat(cloneDir);
        Optional<Path> worktree = git.worktrees().existingWorktree(clone, taskId);
        if (worktree.isPresent()) {
            git.worktrees().reconcile(worktree.get(), taskId, TaskIdSanitizer.branchName(taskId));
            return;
        }
        if (git.branches().ensureLocalTaskBranch(cloneDir, taskId) instanceof BranchAdoption.Nowhere) {
            console.print("task not found: " + taskId + ConsoleIO.LINE_END);
            throw new TaskNotFoundException(taskId);
        }
    }
}
