package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.git.BaseRefGit;
import com.github.oinsio.gnomish.app.port.git.BaseRefreshOutcome;
import com.github.oinsio.gnomish.app.port.git.BaseRefusal;
import com.github.oinsio.gnomish.app.port.git.BaseRefusalReader;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.app.port.git.DefaultBranchDiscovery;
import com.github.oinsio.gnomish.app.port.pipeline.BoundConfiguration;
import com.github.oinsio.gnomish.app.port.pipeline.ConfiguredDesignatorKinds;
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource;
import com.github.oinsio.gnomish.baseref.BaseDefinition;
import com.github.oinsio.gnomish.baseref.DefaultBranch;
import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The startup read of {@code serve} and {@code take} (FR13, design D14, D15 of
 * add-base-ref-resolution): discover the repository default branch from {@code origin}, refresh it
 * with a narrow fetch, and load the whole definition from git objects at the refreshed tip — the
 * fail-fast validation of the common case, the source of the trusted configuration tier held for
 * the process lifetime, and the definition {@code board}/{@code dashboard} display. The clone's
 * working tree and checkout play no part: an uncommitted edit in the factory clone is not law for
 * an autonomous mode (NFR-S1).
 *
 * <p>Three ways to end before any claim: a definition that fails to load keeps the exit-3 shape
 * every command has ({@link PipelineLoadFailedException}, located errors printed as is); a default
 * branch that cannot be established or refreshed — no remote, no default branch, a refused refresh
 * (refusals, FR5), or an origin that never answered (an infrastructure failure outside a claimed
 * run) — ends with {@link DefaultBranchUnboundException}, exit code 1. The remote outage gate is a
 * later concern; at startup an outage is simply a daemon that did not come up.
 *
 * <p>A default branch the clone itself cannot read is the same startup failure with its own cause. The
 * startup says itself that the ref is the clone's own, because the refusal it quotes names the ref and
 * git's words and no place. It says nothing of an origin that answered. A read that was cut off
 * established nothing, so its refusal is thrown on unchanged (design D13 of fix-torn-pair-read).
 *
 * <p>Implements FR5, FR13 of add-base-ref-resolution; FR14 of fix-torn-pair-read.
 */
final class TrustedTierStartup {

    private static final Logger log = LoggerFactory.getLogger(TrustedTierStartup.class);

    private TrustedTierStartup() {}

    /**
     * What startup bound: the definition, the trusted tier, and where they came from.
     *
     * @param definition the validated definition, the daemon's own for the process lifetime
     * @param base the trusted tier's base policy, bound once here and never re-read per claim
     * @param defaultBranch the branch origin named as its default, typed so no later holder can
     *     stand in a value origin never reported (FR4, FR10, M2)
     * @param lawCommit the refreshed tip the definition was read from
     * @param accounts the factory's provider accounts, graded against {@code definition} (FR12 of
     *     add-subscription-limit-gate)
     */
    record StartupLaw(
            PipelineDefinition definition,
            BaseDefinition base,
            DefaultBranch defaultBranch,
            ObjectId lawCommit,
            ProviderAccounts accounts) {}

    /**
     * Binds the trusted tier from the refreshed default branch of the clone at {@code dir}.
     *
     * @param dir the factory clone; never null
     * @param baseRefs the clone's base-ref operations; never null
     * @param pipelineSource where the definition is read from by binding; never null
     * @param registry known tracker adapter factories, asked which designator kinds the configured
     *     adapter extracts once the {@code tracker} section is mapped; never null
     * @param configuredAccounts the operator's {@code factory.provider-accounts}, graded against the
     *     loaded definition; never null
     * @return the bound startup law; never null
     * @throws DefaultBranchUnboundException if the default branch cannot be established or
     *     refreshed, or the clone could not read its own ref of it
     * @throws BranchTipUnavailableException if the read of that ref was cut off
     * @throws PipelineLoadFailedException if the definition at the refreshed tip fails to load, or
     *     the operator's provider accounts name an executor it does not know or an invalid account
     * @throws IOException if the law cannot be read at all — an I/O fault
     */
    static StartupLaw bind(
            Path dir,
            BaseRefGit baseRefs,
            PipelineSource pipelineSource,
            Map<String, TrackerAdapterFactory> registry,
            Map<String, String> configuredAccounts)
            throws IOException {
        DefaultBranch branch = discover(dir, baseRefs);
        String tip = refresh(dir, baseRefs, branch);
        BoundConfiguration bound = pipelineSource.bindConfiguration(
                LawBinding.atRevision(dir, tip), ConfiguredDesignatorKinds.fromRegistry(registry));
        return switch (bound.outcome()) {
            case LoadOutcome.Loaded(var definition) ->
                new StartupLaw(
                        definition,
                        bound.base(),
                        branch,
                        bound.lawCommit(),
                        ProviderAccounts.graded(configuredAccounts, definition));
            case LoadOutcome.Invalid(List<ConfigError> errors) ->
                throw new PipelineLoadFailedException(errors.stream()
                        .map(error -> error.render().forConsole())
                        .toList());
        };
    }

    private static DefaultBranch discover(Path dir, BaseRefGit baseRefs) {
        return switch (baseRefs.discoverDefaultBranch(dir)) {
            case DefaultBranchDiscovery.Discovered(DefaultBranch branch) -> branch;
            case DefaultBranchDiscovery.NoRemote() ->
                throw unbound(
                        dir,
                        "the clone has no 'origin' remote to read the default branch from; an autonomous"
                                + " mode binds its configuration from origin's default branch, never from the"
                                + " clone's local state");
            case DefaultBranchDiscovery.Undetermined(UntrustedText reason) -> throw unbound(dir, reason.forLog());
            case DefaultBranchDiscovery.Unavailable(UntrustedText reason) ->
                throw unbound(dir, "origin did not answer the default-branch read: " + reason);
        };
    }

    private static String refresh(Path dir, BaseRefGit baseRefs, DefaultBranch branch) {
        // FR4 of signal-outage-gate-on-origin-contact: the origin-contact fact is ignored here by
        // design — the trusted-tier startup read precedes the gate (NG4) and takes the same commit
        // whichever path the adapter took.
        return switch (refreshed(dir, baseRefs, branch)) {
            case BaseRefreshOutcome.Refreshed(var ignored, String commit, var _, var _) -> commit;
            case BaseRefreshOutcome.Refused(BaseRefusal refusal) ->
                throw unbound(
                        dir,
                        BaseRefusalReader.STARTUP.reasonAndInstruction(refusal).forLog());
            case BaseRefreshOutcome.Unavailable(UntrustedText reason) ->
                throw unbound(
                        dir, "origin did not answer the refresh of default branch '" + branch.name() + "': " + reason);
        };
    }

    /** The refresh's answer; a ref the clone could not read is this startup's own failure, not origin's. */
    private static BaseRefreshOutcome refreshed(Path dir, BaseRefGit baseRefs, DefaultBranch branch) {
        try {
            return baseRefs.refresh(dir, branch.name());
        } catch (BranchTipUnavailableException unread) {
            if (unread.cutOff().isPresent()) {
                throw unread;
            }
            throw unbound(
                    dir,
                    "the clone's own ref of default branch '" + branch.name() + "' is unreadable: "
                            + unread.getMessage(),
                    unread);
        }
    }

    private static DefaultBranchUnboundException unbound(Path dir, String cause) {
        return unbound(dir, cause, null);
    }

    /** The one ERROR of this failure class: logged here, printed by the command that ends on it. */
    private static DefaultBranchUnboundException unbound(Path dir, String cause, @Nullable Throwable refusal) {
        log.error(
                OperatorEvent.STARTUP_DEFAULT_BRANCH_UNBOUND.head()
                        + "startup cannot bind the configuration of {} from origin's default branch: {}",
                dir,
                cause,
                refusal);
        return new DefaultBranchUnboundException(
                "cannot bind the configuration of " + dir + " from origin's default branch: " + cause, refusal);
    }
}
