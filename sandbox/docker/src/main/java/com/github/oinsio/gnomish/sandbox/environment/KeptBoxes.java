package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
 * <p>It also answers what of a box the runtime still lists ({@link #remaining}), the judgement of a
 * disposal (design D22 of model-task-run-aggregate), whether one object is still listed by its name
 * ({@link #stillListed}), and lists every factory object of the host for the box inventory ({@link
 * #survey}, design D21).
 *
 * <p>Implements FR9, NFR-R4 of harden-verification-integrity; FR18, FR21 of model-task-run-aggregate.
 */
@UntrustedParser
final class KeptBoxes {

    private static final Logger log = LoggerFactory.getLogger(KeptBoxes.class);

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
                BoxObjectName.parse(listed, key)
                        .ifPresent(object ->
                                suffixes.merge(object.box().suffix(), objectOf(object.prefix()), (a, b) -> a | b));
            }
        }
        return suffixes.entrySet().stream()
                .map(e -> new KeptBox(docker, BoxName.of(key, e.getKey()), e.getValue()))
                .toList();
    }

    /**
     * The objects of the box {@code name} the runtime still lists by the box's stamp, the judgement
     * of a disposal (design D22 of model-task-run-aggregate). An object is gone only when a listing
     * of its kind succeeded and did not name it: a listing the runtime refuses or cannot answer
     * cannot show an object gone, so every object of the box of that kind counts as still there.
     *
     * @return the names of the box's objects still there, in the order container, guard, volume,
     *     network; empty when the box is gone
     */
    List<String> remaining(BoxName name) {
        StampSelector selector = new StampSelector(name.environmentKey(), null);
        List<String> left = new ArrayList<>();
        for (ObjectKind kind : ObjectKind.values()) {
            Optional<List<String>> listed = listing(kind, selector);
            for (String object : objectsOf(name, kind)) {
                if (listed.map(names -> names.contains(object)).orElse(true)) {
                    left.add(object);
                }
            }
        }
        return List.copyOf(left);
    }

    /**
     * Whether the runtime still lists {@code object} by its own name and kind: the read behind {@link
     * SandboxLifecycleActions#stillExists}, judged as {@link #remaining} judges a box. An object is
     * gone only when the listing succeeded and did not name it; a listing the runtime refuses or
     * cannot answer counts it as still there.
     */
    boolean stillListed(ListedDockerObject object) {
        return listing(DockerLifecycleCommands.listByName(object.kind(), object.name()), object.kind(), object.name())
                .map(names -> names.contains(object.name()))
                .orElse(true);
    }

    /**
     * Every object of the host that carries the factory's label, of any key and any project, grouped
     * into boxes by its stamp ({@link StampSelector#everyFactoryObject}): the box inventory's read
     * (design D21 of model-task-run-aggregate). Fail-closed, unlike {@link #find}: a listing the
     * runtime refuses is no empty host, so the inventory shows nothing rather than a part.
     *
     * @throws DockerUnavailableException when the runtime cannot be reached or refuses a listing
     */
    BoxGrouping survey() {
        StampSelector every = StampSelector.everyFactoryObject();
        List<ListedDockerObject> objects = new ArrayList<>();
        for (ObjectKind kind : ObjectKind.values()) {
            DockerResult answer = docker.run(DockerLifecycleCommands.listStamped(kind, every));
            if (!answer.ok()) {
                throw new DockerUnavailableException(
                        "docker could not list the factory's " + kind + " objects", answer.stderr());
            }
            // @UntrustedParser warrant (design D11): each line becomes an object name and its parsed
            //     labels; the grouping holds a name to a factory prefix and the minted-suffix grammar
            //     and a project to the label-safe grammar before either leaves as a box's identity.
            for (String line : DockerOutput.lines(answer.stdout().forParsing())) {
                int tab = line.indexOf('\t');
                String name = tab == -1 ? line : line.substring(0, tab);
                String labels = tab == -1 ? "" : line.substring(tab + 1);
                objects.add(new ListedDockerObject(name, kind, DockerLabelFormat.parse(labels)));
            }
        }
        return BoxGrouping.of(objects);
    }

    /** The names a box's creation minted for its objects of {@code kind}. */
    private static List<String> objectsOf(BoxName name, ObjectKind kind) {
        return switch (kind) {
            case CONTAINER -> List.of(FactoryDockerLabels.containerName(name), FactoryDockerLabels.guardName(name));
            case VOLUME -> List.of(FactoryDockerLabels.volumeName(name));
            case NETWORK -> List.of(FactoryDockerLabels.networkName(name));
        };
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
        return listing(kind, selector).orElse(List.of());
    }

    /**
     * @return the names of the objects of {@code kind} the selector names; empty when the runtime
     *     refused the listing or could not be asked, each with a trace naming the key
     */
    private Optional<List<String>> listing(ObjectKind kind, StampSelector selector) {
        return listing(DockerLifecycleCommands.listStamped(kind, selector), kind, selector.environmentKey());
    }

    /**
     * @param subject what the listing is of, a key or an object's name, for the trace
     * @return the names the listing answered; empty when the runtime refused it or could not be asked
     */
    private Optional<List<String>> listing(List<String> argv, ObjectKind kind, String subject) {
        DockerResult answer;
        try {
            answer = docker.run(argv);
        } catch (RuntimeException e) {
            log.debug("could not list the {} objects of {}; none is reached", kind, subject, e);
            return Optional.empty();
        }
        if (!answer.ok()) {
            log.debug(
                    "the listing of the {} objects of {} was refused; none is reached: {}",
                    kind,
                    subject,
                    answer.stderr().forLog());
            return Optional.empty();
        }
        // @UntrustedParser warrant (design D11): the listing becomes box names, each held to a
        //     factory prefix and the minted-suffix grammar before it goes back to docker as an
        //     argument, or compared with a name the factory minted; none is shown to a reader.
        return Optional.of(
                answer.stdout().forParsing().lines().map(String::strip).toList());
    }
}
