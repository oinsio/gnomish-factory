package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom;
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds;
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The Docker adapter of {@link RuntimeDiskProbe} (design D17 as amended, D18 of
 * harden-verification-integrity): a one-shot {@code run --rm} container of the sandbox image, no
 * network, role {@code probe}, that reports with {@code df} the free bytes and inodes of an
 * anonymous volume mounted for it — the storage a box's working-copy volume takes. The volume
 * carries the probe's labels (its stamp, through {@code volume-label} fields of the {@code --mount})
 * and goes with the container by {@code --rm}, so a probe a killed process left behind is swept as
 * a helper (measured 2026-12-03 on Docker 29.4: the labelled anonymous volume is listed while the
 * probe runs and removed with it).
 *
 * <p>The one file that spells the {@code df} argv ({@code RuntimeDiskProbeOwnerSpec} in {@code
 * :bootstrap}). It judges nothing: the reading carries the thresholds, and the asker decides.
 *
 * <p>Implements FR14 of harden-verification-integrity.
 */
@UntrustedParser
public final class DockerRuntimeDiskProbe implements RuntimeDiskProbe {

    /** Where the probe's anonymous volume is mounted. */
    static final String MOUNT = "/gnomish-probe";

    /** The probe's command: the POSIX {@code df} of the volume, in KiB, then in inodes. */
    static final String SCRIPT = "df -P -k " + MOUNT + " && df -P -i " + MOUNT;

    private static final long KIB = 1024;

    private final DockerCli docker;
    private final String image;
    private final BoxStamp stamp;
    private final DiskThresholds thresholds;

    /**
     * The probe asked for no task, the runtime-disk condition's recovery probe.
     *
     * @param commandTimeout the installation's docker command bound; never null
     * @param image the sandbox image the probe runs; never blank
     * @param stamp the probe's stamp, {@link BoxStamp#readinessProbe}; never null
     * @param thresholds the host's free-space thresholds; never null
     */
    public DockerRuntimeDiskProbe(Duration commandTimeout, String image, BoxStamp stamp, DiskThresholds thresholds) {
        this(new DockerCli(commandTimeout), image, stamp, thresholds);
    }

    DockerRuntimeDiskProbe(DockerCli docker, String image, BoxStamp stamp, DiskThresholds thresholds) {
        this.docker = docker;
        this.image = image;
        this.stamp = stamp;
        this.thresholds = thresholds;
    }

    /**
     * @throws com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException when the
     *     runtime could not run the probe at all, the operator precondition an unreachable runtime is
     * @throws DockerCommandFailedException when the probe ran and failed, or answered no reading
     */
    @Override
    public DiskHeadroom read() {
        DockerResult result;
        try {
            result = docker.run(argv(image, stamp));
        } catch (DockerUnavailableException e) {
            throw DockerImageContractInspection.runtimeUnavailable(image, e);
        }
        if (!result.ok()) {
            throw failed(result.stderr());
        }
        List<long[]> rows = rows(result.stdout());
        if (rows.size() != 2) {
            throw failed(result.stdout());
        }
        long[] bytes = rows.get(0);
        long[] inodes = rows.get(1);
        return new DiskHeadroom(bytes[1] * KIB, bytes[0] * KIB, inodes[1], inodes[0], thresholds);
    }

    /** The probe's argv: {@code run --rm}, its stamp on the container and on its volume, no network. */
    static List<String> argv(String image, BoxStamp stamp) {
        List<String> labels = FactoryDockerLabels.ownershipLabelArgs(stamp);
        StringBuilder mount = new StringBuilder("type=volume,dst=").append(MOUNT);
        // `--label k=v` pairs: each value becomes a quoted `volume-label=k=v` field of the mount.
        for (int i = 0; i < labels.size(); i += 2) {
            mount.append(",\"volume-label=")
                    .append(labels.get(i + 1).replace("\"", "\"\""))
                    .append('"');
        }
        List<String> argv = new ArrayList<>(List.of("run", "--rm"));
        argv.addAll(labels);
        argv.addAll(List.of("--network", "none", "--mount", mount.toString(), image, "sh", "-c", SCRIPT));
        return List.copyOf(argv);
    }

    /** The data rows of the two {@code df} reports, each as {@code [total, available]}. */
    private static List<long[]> rows(UntrustedText stdout) {
        List<long[]> rows = new ArrayList<>();
        for (String line : stdout.forParsing().lines().toList()) {
            String[] fields = line.trim().split("\\s+");
            // Read from the end: a file-system name may hold spaces, the fixed mount point does not.
            if (fields.length < 6 || !fields[fields.length - 1].equals(MOUNT)) {
                continue;
            }
            try {
                long total = Long.parseLong(fields[fields.length - 5]);
                long available = Long.parseLong(fields[fields.length - 3]);
                rows.add(new long[] {total, Math.max(0, available)});
            } catch (NumberFormatException header) {
                // A row whose counts are no numbers is no reading; the count of rows refuses it.
            }
        }
        return rows;
    }

    private DockerCommandFailedException failed(UntrustedText detail) {
        return new DockerCommandFailedException(
                "run free-space probe", stamp.environmentKey() + " on " + image, null, detail);
    }
}
