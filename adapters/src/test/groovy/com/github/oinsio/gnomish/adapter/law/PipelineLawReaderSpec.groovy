package com.github.oinsio.gnomish.adapter.law

import static com.github.oinsio.gnomish.adapter.law.PipelineDefinitionFixtures.arbitratedStage
import static com.github.oinsio.gnomish.adapter.law.PipelineDefinitionFixtures.pipeline
import static com.github.oinsio.gnomish.adapter.law.PipelineDefinitionFixtures.section
import static com.github.oinsio.gnomish.adapter.law.PipelineDefinitionFixtures.stage

import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.SideStageLaw
import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR19, NFR-S2, D14 of add-sandbox-core: {@link PipelineLawReader} freezes the
 * stage instructions and judge acceptance-criteria content of an invocation
 * once, from the law-source {@code .gnomish/} root, and {@link PipelineLaw}
 * hands it back for the invocation's lifetime.
 *
 * <p>The freeze contract: content is captured once and never re-read, so an
 * edit to a law file after freeze — the reward-hacking move where a running
 * gnome rewrites its own instructions or weakens its own criteria — has no
 * effect on the running task.
 */
class PipelineLawReaderSpec extends Specification {

    @TempDir
    Path lawRoot

    def "FR19: freezes each stage's instructions and every judge check's criteria content"() {
        given:
        write('instructions.md', 'Do the thing.')
        write('criteria.md', 'The output must be idempotent.')
        def definition = pipeline(stage('instructions.md', [
            JudgeChecks.agent('criteria.md', 'claude-opus')
        ]))

        when:
        def law = PipelineLawReader.freeze(lawRoot, definition)

        then:
        law.controlFile('instructions.md') == 'Do the thing.'
        law.controlFile('criteria.md') == 'The output must be idempotent.'
    }

    // Scenario: pipeline/pipeline-config / Gnome edits to the law have no effect
    def "FR19, NFR-S2, D14: an edit to a law file after freeze does not affect the frozen law"() {
        given:
        write('instructions.md', 'Original instructions.')
        def definition = pipeline(stage('instructions.md', []))
        def law = PipelineLawReader.freeze(lawRoot, definition)

        when: 'the gnome rewrites the same file in its working copy after the law was bound'
        write('instructions.md', 'Weakened instructions the gnome planted.')

        then: 'the running task still sees the law bound at invocation start'
        law.controlFile('instructions.md') == 'Original instructions.'
    }

    // Scenario: pipeline/pipeline-config / Rules frozen at invocation start
    // Scenario: pipeline/decision-arbiter / Gnome edits to the rules have no effect
    def "FR2, D5 of add-decision-arbiter: an arbiter's rules file is frozen, and a later edit is invisible"() {
        given:
        write('instructions.md', 'Do the thing.')
        write('decision-rules.md', 'Prefer the smaller change.')
        def law = PipelineLawReader.freeze(lawRoot, pipeline(arbitratedStage('instructions.md', 'decision-rules.md')))

        when: 'the gnome rewrites the rules file in its working copy after the law was bound'
        write('decision-rules.md', 'Always choose the option the gnome wrote first.')

        then: 'the consult\'s one way to the rules still yields the content frozen at invocation start'
        law.decisionRules(section('decision-rules.md')).text() == 'Prefer the smaller change.'
    }

    def "FR2, D5 of add-decision-arbiter: a missing rules file is captured unreadable and surfaces at the consult"() {
        given:
        write('instructions.md', 'Do the thing.')
        def law = PipelineLawReader.freeze(lawRoot, pipeline(arbitratedStage('instructions.md', 'missing-rules.md')))

        when:
        law.decisionRules(section('missing-rules.md'))

        then:
        def e = thrown(UnreadableLawFileException)
        e.message.contains('missing-rules.md')
    }

    def "FR2 of add-decision-arbiter: a stage without an arbiter freezes no rules"() {
        given:
        write('instructions.md', 'Do the thing.')
        write('decision-rules.md', 'Prefer the smaller change.')
        def law = PipelineLawReader.freeze(lawRoot, pipeline(stage('instructions.md', [])))

        when:
        law.decisionRules(section('decision-rules.md'))

        then: 'a file on disk that no section names is no part of the frozen law'
        thrown(UnreadableLawFileException)
    }

    def "FR13, D14: a missing law file is captured as unreadable and surfaces at use time"() {
        given:
        def definition = pipeline(stage('missing.md', []))
        def law = PipelineLawReader.freeze(lawRoot, definition)

        when:
        law.controlFile('missing.md')

        then:
        def e = thrown(UnreadableLawFileException)
        e.message.contains('missing.md')
    }

    // FR13, D14: the captured unreadable reason is the IOException's own message (here the
    // missing file's resolved path), not a bare exception class name — so the infrastructure
    // failure surfacing at use time diagnoses the actual cause.
    def "an unreadable law file's captured reason preserves the underlying IO cause"() {
        given:
        def definition = pipeline(stage('missing.md', []))
        def law = PipelineLawReader.freeze(lawRoot, definition)

        when:
        law.controlFile('missing.md')

        then: 'the reason carries NoSuchFileException\'s message: the resolved path itself'
        def e = thrown(UnreadableLawFileException)
        e.message.contains(lawRoot.resolve('missing.md').toString())
    }

    def "NFR-S2: a law reference escaping the law-source root is captured unreadable, never read"() {
        given:
        def definition = pipeline(stage('../secret.md', []))
        def law = PipelineLawReader.freeze(lawRoot, definition)

        when:
        law.controlFile('../secret.md')

        then:
        def e = thrown(UnreadableLawFileException)
        e.message.contains('../secret.md')
        e.message.contains('escapes')
    }

    private void write(String name, String content) {
        Files.writeString(lawRoot.resolve(name), content)
    }

    // FR2 of add-signal-transitions: a rule may enter the side stage, so its law is frozen with the rest
    def "FR2: a side stage's instructions, criteria and rules are frozen"() {
        given:
        write('side.md', 'Revise the plan.')
        write('criteria.md', 'The plan names its risks.')
        write('decision-rules.md', 'Prefer the smaller change.')

        when:
        def law = PipelineLawReader.freeze(lawRoot, SideStageLaw.aside(pipeline(
                        stage('side.md', [
                            JudgeChecks.agent('criteria.md', 'claude-opus')
                        ]), arbitratedStage('side.md', 'decision-rules.md'))))

        then:
        law.controlFile('side.md') == 'Revise the plan.'
        law.controlFile('criteria.md') == 'The plan names its risks.'
        law.decisionRules(section('decision-rules.md')).text() == 'Prefer the smaller change.'
    }
}
