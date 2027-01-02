package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.app.RunKills
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/**
 * A tracker whose caller dies at the acknowledge of a human's reply, right before the marker is
 * posted or right after it: the two kill windows around it (FR12 of harden-task-branch-contract).
 * Every other call passes through.
 */
final class DyingTracker {

    private DyingTracker() {}

    static Tracker beforeAcknowledge(Tracker tracker) {
        around(tracker) { Closure ignored ->
            throw new RunKills.SimulatedKill('before the acknowledge')
        }
    }

    static Tracker afterAcknowledge(Tracker tracker) {
        around(tracker) { Closure acknowledge ->
            acknowledge.call()
            throw new RunKills.SimulatedKill('after the acknowledge')
        }
    }

    private static Tracker around(Tracker tracker, Closure<?> kill) {
        Proxy.newProxyInstance(Tracker.classLoader, [Tracker] as Class[], { proxy, method, args ->
            def call = {
                ->
                try {
                    method.invoke(tracker, args)
                } catch (InvocationTargetException e) {
                    throw e.cause
                }
            }
            method.name == 'acknowledgeDecision' ? kill.call(call) : call.call()
        }) as Tracker
    }
}
