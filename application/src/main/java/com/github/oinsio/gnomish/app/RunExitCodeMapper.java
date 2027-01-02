package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.branch.BranchQuarantineException;
import com.github.oinsio.gnomish.app.port.git.BoxGitVersionRefusedException;
import com.github.oinsio.gnomish.app.port.git.CloneRefFormatRefusedException;
import com.github.oinsio.gnomish.app.port.git.DivergedBranchException;
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException;
import com.github.oinsio.gnomish.app.port.run.ImageContractRefusedException;
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal;
import org.springframework.boot.ExitCodeExceptionMapper;
import org.springframework.stereotype.Component;

/**
 * Maps every exception a command ends with to its exit code (FR12, design D10) through Spring
 * Boot's {@link ExitCodeExceptionMapper}. It answers for every command: {@code run}, {@code take},
 * {@code serve}, {@code admit}, {@code boxes rm}, {@code status}, {@code usage}, {@code doctor}
 * and {@code dashboard}. {@link ExitCodeExceptionMapper#getExitCode(Throwable)} returns a plain
 * {@code int}, and 0 is how a mapper says it has no answer.
 *
 * <p>Boot asks the mappers in the order the context registered them, and keeps the first code
 * that is not 0. It reads no {@code @Order}: it sorts its own wrappers of the mappers, and they
 * carry no order (Spring Boot 4.1.2, {@code ExitCodeGenerators}). The beans come from a component
 * scan, so with several mappers the alphabet of their class names would decide which one is
 * heard. That is why one mapper exists. It claims every {@link Throwable}, with a final fallback
 * to 1 for anything unrecognized, so Boot's own default is never needed. {@code
 * ExitCodeMapperOwnerSpec} keeps it the only implementor (design D21 of model-task-run-aggregate).
 *
 * <table>
 *   <caption>Exception to exit code</caption>
 *   <tr><th>Exception</th><th>Exit code</th><th>Meaning</th></tr>
 *   <tr><td>{@link UsageException}</td><td>2</td><td>usage error</td></tr>
 *   <tr><td>{@link PipelineLoadFailedException}</td><td>3</td><td>pipeline load failure</td></tr>
 *   <tr><td>{@link BoxesLeftException}</td><td>4</td><td>{@code boxes rm}: the removal left an
 *       object of some box (FR19, UX5 of model-task-run-aggregate). No run returns it: it was the
 *       MVP's code for stdin ending inside an interactive adapter, retired with the adapters (FR5
 *       of remove-interactive-console)</td></tr>
 *   <tr><td>{@link com.github.oinsio.gnomish.app.port.git.DivergedBranchException}</td><td>5</td>
 *       <td>local/origin branch divergence on a claimless run, which FR8's automatic discard
 *       deliberately does not cover</td></tr>
 *   <tr><td>{@link TaskNotFoundException}</td><td>6</td><td>{@code status}/{@code usage}: no task
 *       branch found (FR13, UX3) — a normal outcome, not a crash</td></tr>
 *   <tr><td>{@link BranchShapeRefusedException}</td><td>7</td><td>{@code status}: the branch
 *       classifies as a quarantine shape and refuses inspection (FR16)</td></tr>
 *   <tr><td>{@link CloneRefFormatRefusedException}, {@link ContainerRuntimeUnavailableException},
 *       {@link BoxGitVersionRefusedException}, {@link ImageContractRefusedException}</td><td>8</td>
 *       <td>an operator precondition the run could not meet, printed with its fix (FR14 of
 *       add-sandbox-base-image; {@code take}'s typed result shares the code)</td></tr>
 *   <tr><td>{@link BranchQuarantineException}</td><td>9</td><td>{@code run --resume}: the branch,
 *       as its reconcile with origin left it, is a foreign range — commits above a register that
 *       awaits a human — which {@code gnomish admit} or a removal at origin resolves (FR23 of
 *       harden-verification-integrity)</td></tr>
 *   <tr><td>{@link RunParkedException}, {@code Escalated}</td><td>10</td><td>the run stopped at an
 *       escalation, parked on its branch (FR1, FR7 of make-run-headless)</td></tr>
 *   <tr><td>{@link DecisionRequiredException}</td><td>10</td><td>a resume without {@code --decision}
 *       met a {@code DecisionNeeded} report; the question was restated and the task stays parked
 *       (FR4 of make-run-headless)</td></tr>
 *   <tr><td>{@link RunParkedException}, {@code Paused}</td><td>11</td><td>the run stopped at a
 *       manual checkpoint, parked on its branch (FR2, FR7 of make-run-headless)</td></tr>
 *   <tr><td>{@link AbortedException}</td><td>12</td><td>persistence failed</td></tr>
 *   <tr><td>{@link AdmissionStoppedException}</td><td>15</td><td>{@code admit}: refused — no foreign
 *       range, or one that fails the gnome range rule; the code of a refused {@code take <ref>} (FR22
 *       of harden-verification-integrity)</td></tr>
 *   <tr><td>{@link AdmissionStoppedException}</td><td>16</td><td>{@code admit}: the pair the command
 *       pushed did not reach origin; the code of an unreachable dependency in {@code take}</td></tr>
 *   <tr><td>{@link ProviderHoldRefusal}</td><td>17</td><td>a provider hold ended the run: the
 *       executor's account is out of quota or credit; no stage attempt was burned and no condition is
 *       recorded, since {@code run} has no tracker; the code of a held {@code take} (FR14 of
 *       add-subscription-limit-gate)</td></tr>
 *   <tr><td>{@link TakeExitCodeException}</td><td>the code it carries</td><td>{@code take}: the code
 *       its result maps to (FR9, FR10, FR15, D16 of add-tracker-port)</td></tr>
 *   <tr><td>{@link ServeExitCodeException}</td><td>the code it carries</td><td>{@code serve}: a
 *       startup gate that ended the daemon (FR12, D7 of add-factory-serve)</td></tr>
 *   <tr><td>{@link InternalErrorException}</td><td>1</td><td>internal error: the task's record is in a state
 *       no path of the factory writes</td></tr>
 *   <tr><td>{@link DashboardDisabledException}</td><td>1</td><td>{@code dashboard --watch}: the render
 *       loop kept dying and was disabled (FR9 of supervise-daemon-loops-and-embed-dashboard)</td></tr>
 *   <tr><td>{@link UsageTotalsMismatchException}</td><td>1</td><td>{@code usage}: the fold of the
 *       walked rounds differs from the tip's recorded totals (FR18 of define-executor-contract)</td></tr>
 *   <tr><td>anything else</td><td>1</td><td>generic internal-error fallback</td></tr>
 * </table>
 *
 * <p>Implements FR9, FR12, FR13, UX3, D10 of add-git-workflow, add-manual-run; FR8, FR16 of
 * harden-task-branch-contract; FR5, FR8 of remove-interactive-console; FR4, FR7 of
 * make-run-headless; FR9 of supervise-daemon-loops-and-embed-dashboard; FR14 of add-sandbox-base-image;
 * FR6 of add-doctor-command; FR22, FR23 of harden-verification-integrity; FR14 of
 * add-subscription-limit-gate; FR9, FR10, FR15, D16 of add-tracker-port; FR12, D7 of
 * add-factory-serve; FR19, UX5, D21 of model-task-run-aggregate.
 */
@Component
public final class RunExitCodeMapper implements ExitCodeExceptionMapper {

    /**
     * @param exception the uncaught exception the command terminated with; never null
     * @return the exit code for {@code exception}'s type, or 1 as the generic
     *     internal-error fallback for anything unrecognized
     */
    @Override
    public int getExitCode(Throwable exception) {
        if (OperatorPreconditionRefusals.kindOf(exception).isPresent()) {
            return 8;
        }
        return switch (exception) {
            case UsageException ignored -> 2;
            case PipelineLoadFailedException ignored -> 3;
            case DivergedBranchException ignored -> 5;
            case TaskNotFoundException ignored -> 6;
            case BranchShapeRefusedException ignored -> 7;
            case BranchQuarantineException ignored -> 9;
            case RunParkedException parked -> parked.checkpoint() ? 11 : 10;
            case DecisionRequiredException ignored -> 10;
            case AbortedException ignored -> 12;
            case AdmissionStoppedException stopped -> stopped.exitCode();
            case TakeExitCodeException take -> take.exitCode();
            case ServeExitCodeException serve -> serve.exitCode();
            case BoxesLeftException ignored -> BoxesLeftException.EXIT_CODE;
            case ProviderHoldRefusal ignored -> 17;
            case InternalErrorException ignored -> 1;
            case DashboardDisabledException ignored -> 1;
            case DoctorFailedException ignored -> 1;
            case ExecutorVerifyFailedException ignored -> 1;
            default -> 1;
        };
    }
}
