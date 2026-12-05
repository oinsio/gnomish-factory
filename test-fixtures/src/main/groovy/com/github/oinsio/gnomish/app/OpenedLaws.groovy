package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw
import com.github.oinsio.gnomish.testfixtures.TestLaws

/**
 * An {@link OpenedLaw} for a spec of the use-case layer, whose run assembly is a fake: the binding the
 * spec names, the commit it says the binding peeled to, and a {@link TestLaws} environment law. The
 * composition root refuses such a law at its engine assembly (design D8 as amended 2026-12-04 of
 * harden-verification-integrity), so a spec that assembles through the root opens its law through
 * the root's own {@code openLaw} instead.
 */
final class OpenedLaws {

    private OpenedLaws() {}

    static OpenedLaw of(LawBinding binding, ObjectId lawCommit = null, EnvironmentLaw environmentLaw = TestLaws.empty()) {
        new Fake(binding, lawCommit, environmentLaw)
    }

    private static final class Fake implements OpenedLaw {

        private final LawBinding binding
        private final ObjectId lawCommit
        private final EnvironmentLaw environmentLaw

        Fake(LawBinding binding, ObjectId lawCommit, EnvironmentLaw environmentLaw) {
            this.binding = binding
            this.lawCommit = lawCommit
            this.environmentLaw = environmentLaw
        }

        @Override
        LawBinding binding() {
            binding
        }

        @Override
        ObjectId lawCommit() {
            lawCommit
        }

        @Override
        EnvironmentLaw environmentLaw() {
            environmentLaw
        }

        @Override
        String toString() {
            "OpenedLaws.of(${binding})"
        }
    }
}
