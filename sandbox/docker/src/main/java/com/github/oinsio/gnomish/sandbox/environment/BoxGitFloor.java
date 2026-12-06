package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.port.git.BoxGitVersionRefusedException;
import com.github.oinsio.gnomish.gittransfer.GitVersion;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The box's git version floor, checked before every seed clone (design D13 of tighten-spec-contract,
 * as amended 2026-10-13). The seed clone runs in a one-shot helper on the sandbox image, with the
 * image's own git, and reads the factory clone — which is on the reftable ref backend, so a git
 * older than 2.45 cannot even open it, and which the clone reads over the local transport whose
 * hook protections the floor stands for. The floor is the factory's one floor,
 * {@link GitVersion#FLOOR} (design D9 of add-sandbox-base-image): the sandbox base image carries a
 * git at it, so an image built {@code FROM} the base passes. An image below it is refused here,
 * before any network, volume or container exists, with a reason naming the image and the remedy,
 * instead of failing later as an opaque seed-clone error.
 *
 * <p>The rule is the host's ({@code GitVersionCheck} in the git adapter): one parser and one
 * floor, owned by the transfer leaf's {@link GitVersion}; this class only asks a different git —
 * {@code docker run --rm --network none <image> git --version}, a probe stamped with the role
 * {@code probe} and the stamp of the box it is asked for (or, for the readiness probe asked for no
 * task, role and instance only — design D14 as amended of harden-verification-integrity), so a
 * probe the process loses is swept like any other helper. It is checked on
 * every materialize that seeds, not once per process: an image tag can be rebuilt between boxes.
 *
 * <p>Only the image is judged here. A runtime that could not start the probe is not a version
 * refusal: {@link DockerCli#run} already throws {@link DockerUnavailableException} for it, and the
 * probe lets that propagate, so the refusal cites only a probe that ran and exited non-zero (design
 * D19 of add-sandbox-base-image). The check logs nothing: the refusal carries the message, and the
 * layer that decides on it — the startup assessment, the command, or the daemon condition — writes
 * the one line.
 *
 * <p>Implements NFR-S2 of tighten-spec-contract (findings F122, F135); FR10 of
 * own-git-invocation-policy; FR11, NFR-R2 of add-sandbox-base-image; FR11 of
 * harden-verification-integrity.
 */
@UntrustedParser
final class BoxGitFloor {

    /** Why the box needs the floor: the factory clone's ref store, then the floor's own reason. */
    static final String REASON =
            "it opens the factory clone's reftable ref store (readable since git 2.45), and " + GitVersion.FLOOR_REASON;

    private final DockerCli docker;

    /** @param docker the docker subprocess seam; never null */
    BoxGitFloor(DockerCli docker) {
        this.docker = docker;
    }

    /**
     * Refuses {@code image} unless its git reports a version at or above {@link GitVersion#FLOOR}.
     *
     * @param image the sandbox image the seed clone is about to run on; never blank
     * @param stamp the probe's stamp, taken by the caller as it asks; never null
     * @throws BoxGitVersionRefusedException below the floor, or when the image's git reports no
     *     version (a missing git, a failed run: its stderr is what the refusal quotes)
     * @throws DockerUnavailableException when the runtime could not run the probe at all
     */
    void require(String image, BoxStamp stamp) {
        DockerResult result = docker.run(versionProbe(image, stamp));
        Optional<GitVersion> reported =
                result.ok() ? GitVersion.parse(result.stdout().forParsing()) : Optional.empty();
        if (reported.isPresent() && !reported.get().isBelow(GitVersion.FLOOR)) {
            return;
        }
        UntrustedText printed = result.ok() ? result.stdout() : result.stderr();
        throw new BoxGitVersionRefusedException(image, GitVersion.FLOOR.toString(), printed, REASON);
    }

    /** The one-shot probe: the image's own git, no network, the probe's stamp. */
    static List<String> versionProbe(String image, BoxStamp stamp) {
        List<String> argv = new ArrayList<>(List.of("run", "--rm"));
        argv.addAll(FactoryDockerLabels.ownershipLabelArgs(stamp));
        argv.addAll(List.of("--network", "none", image, "git", "--version"));
        return List.copyOf(argv);
    }
}
