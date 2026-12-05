package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The finder of the boxes that already exist, by their stamp (design D12 of
 * harden-verification-integrity; ADR 0021, "A box is never entered again"): it lists the objects
 * whose labels a {@link StampSelector} names and groups them by the suffix their creation minted, so
 * each group becomes one {@link KeptBox}. A container, a guard, a volume or a network alone is
 * enough, so a remnant whose container is gone is found too. It is the one place that lists stamped
 * objects and the one place, besides {@link KeptBox#rejected}, that builds a {@link KeptBox};
 * {@code BoxReentryBoundarySpec} pins both.
 *
 * <p>Implements FR9, NFR-R4 of harden-verification-integrity.
 */
@UntrustedParser
final class KeptBoxes {

    private static final Logger log = LoggerFactory.getLogger(KeptBoxes.class);

    private static final List<String> PREFIXES = List.of(
            FactoryDockerLabels.CONTAINER_PREFIX,
            FactoryDockerLabels.GUARD_PREFIX,
            FactoryDockerLabels.VOLUME_PREFIX,
            FactoryDockerLabels.NETWORK_PREFIX);

    private final DockerCli docker;

    /**
     * @param docker the docker subprocess seam the listings run through, and the found boxes act
     *     through; never null
     */
    KeptBoxes(DockerCli docker) {
        this.docker = docker;
    }

    /**
     * The boxes whose objects carry the labels {@code selector} names, one per minted suffix, in the
     * order the runtime lists them. A selector that excepts a tenure ({@link
     * RunOwnership#boxesBefore}) leaves out every object its excepted selector also lists.
     * Best-effort: a listing the runtime refuses or cannot answer finds nothing of that kind, with a
     * trace naming the key.
     */
    List<KeptBox> find(StampSelector selector) {
        String key = selector.environmentKey();
        Map<String, Integer> suffixes = new LinkedHashMap<>();
        for (ObjectKind kind : ObjectKind.values()) {
            List<String> names = new ArrayList<>(listed(kind, selector));
            selector.excluded().ifPresent(present -> names.removeAll(listed(kind, present)));
            for (String listed : names) {
                for (String prefix : PREFIXES) {
                    String head = prefix + key + "-";
                    String suffix = listed.startsWith(head) ? listed.substring(head.length()) : "";
                    if (BoxName.SUFFIX.matcher(suffix).matches()) {
                        suffixes.merge(suffix, objectOf(prefix), (a, b) -> a | b);
                    }
                }
            }
        }
        return suffixes.entrySet().stream()
                .map(e -> new KeptBox(docker, BoxName.of(key, e.getKey()), e.getValue()))
                .toList();
    }

    private static int objectOf(String prefix) {
        return prefix.equals(FactoryDockerLabels.CONTAINER_PREFIX)
                ? KeptBox.CONTAINER
                : prefix.equals(FactoryDockerLabels.VOLUME_PREFIX) ? KeptBox.VOLUME : 0;
    }

    /**
     * @return the names of the objects of {@code kind} the selector names, each held to a factory
     *     prefix by the caller before it is read as a box's name; empty when the listing failed
     */
    private List<String> listed(ObjectKind kind, StampSelector selector) {
        DockerResult answer;
        try {
            answer = docker.run(DockerLifecycleCommands.listStamped(kind, selector));
        } catch (RuntimeException e) {
            log.debug("could not list the {} objects of {}; none is reached", kind, selector.environmentKey(), e);
            return List.of();
        }
        if (!answer.ok()) {
            log.debug(
                    "the listing of the {} objects of {} was refused; none is reached: {}",
                    kind,
                    selector.environmentKey(),
                    answer.stderr().forLog());
            return List.of();
        }
        // @UntrustedParser warrant (design D11): the listing becomes box names, each held to a
        //     factory prefix and the minted-suffix grammar before it goes back to docker as an
        //     argument; none is shown to a reader.
        return answer.stdout().forParsing().lines().map(String::strip).toList();
    }
}
