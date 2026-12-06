package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition

/**
 * The tree of the {@code decisions:} section specs (FR1 of add-decision-arbiter): the invalid-fixture
 * baseline whose {@code plan} stage declares a section, with a decision-rules file beside it.
 */
trait DecisionsFixtureSupport implements InvalidFixtureSupport {

    static final String MANIFEST = 'stages/plan/stage.yaml'

    /** The baseline tree whose plan stage declares a {@code decisions:} section with {@code body}. */
    void writeDecisions(String body) {
        writeValidBaseline()
        write('stages/plan/decision-rules.md', 'decide by the plan\n')
        write('stages/plan/stage.yaml', planManifest() + 'decisions:\n' + body)
    }

    /** Loads the built tree, asserts it loaded, and returns its single stage. */
    StageDefinition loaded() {
        def outcome = PipelineLoader.load(getRoot(), [:], TrackerValidatorStub.acceptingGithubActions())
        assert outcome instanceof LoadOutcome.Loaded
        (outcome as LoadOutcome.Loaded).definition().stages()[0]
    }
}
