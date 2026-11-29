package com.github.oinsio.gnomish.sandbox.environment;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The daemon's live set (design D10, D15, D18 of harden-verification-integrity; ADR 0021, the
 * state "Reserved"): the {@link BoxName}s this process is using. A box's name enters the set before
 * the first of its objects is created and leaves it after the box is disposed or kept (NFR-R3), so
 * a sweep pass that lists the objects first and reads the set afterwards finds every object it saw
 * of a box still in use named here.
 *
 * <p>One per process: built once, by the process's one {@code ContainerSupports} component, and
 * handed to both ownership modes' box equipment, so {@code serve}'s slots, {@code take} and {@code
 * run} each have exactly the set of the process they run in, the identity scope of the instance id
 * their objects are stamped with (design D18, the process instance id row). Safely published: the
 * reference is final wherever it is held, and the set itself is concurrent.
 *
 * <p>Its writers are the creation and the end of a box (design D18): {@link
 * ContainerTaskExecutionEnvironment} reserves the name it mints before it creates and releases it
 * after it disposes or when its creation failed; {@link SelfCheckedEnvironment} releases a box its
 * self-check rejected once it is kept, or one whose self-check could not run; {@link
 * KeptBoxSettlement} releases the round boxes it stopped at a keep or disposed; {@link
 * SalvageHelpers} reserves a salvage helper's name before it creates it, and {@link SalvageHelper}
 * releases it after its removal. {@code LiveBoxesWriterBoundarySpec} pins that list.
 *
 * <p><b>Lock scope</b> ({@code lock-scope.md}, design D10): no lock at all. The set is a concurrent
 * set written by the slot threads and read by the sweep thread; neither a write nor the read waits
 * on anything, so no lock can span a Docker or a tracker call.
 *
 * <p>Implements NFR-R3, FR12 of harden-verification-integrity.
 */
public final class LiveBoxes {

    private final Set<BoxName> names = ConcurrentHashMap.newKeySet();

    /**
     * Enters {@code name} before the first object of its box is created.
     *
     * @throws IllegalStateException when the name is already in use: two creations would share
     *     every object name, so the second is refused before it creates anything
     */
    void reserveBox(BoxName name) {
        if (!names.add(name)) {
            throw new IllegalStateException("box name " + name.stem() + " is already in use by this process");
        }
    }

    /** Removes {@code name} once its box is disposed or kept; idempotent. */
    void releaseBox(BoxName name) {
        names.remove(name);
    }

    /**
     * The names in use now, as one read: what a sweep pass reads after it has listed the objects
     * (design D15). Every name reserved before the read began and not released since is in it.
     *
     * @return an immutable snapshot; never null
     */
    Set<BoxName> names() {
        return Set.copyOf(names);
    }
}
