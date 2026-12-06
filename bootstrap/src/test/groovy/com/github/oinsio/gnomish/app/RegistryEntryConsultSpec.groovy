package com.github.oinsio.gnomish.app

import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.github.oinsio.gnomish.adapter.agent.program.DescribedProgram
import com.github.oinsio.gnomish.adapter.agent.program.PendingRuns
import com.github.oinsio.gnomish.adapter.agent.program.ProgramCheckBinding
import com.github.oinsio.gnomish.adapter.agent.program.ProgramRoundEquipment
import com.github.oinsio.gnomish.adapter.agent.program.RoundExecutorFactory
import com.github.oinsio.gnomish.app.describe.ProgramBounds
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.port.git.LastRegisteredCommit
import com.github.oinsio.gnomish.app.workspace.fake.AttemptCommitWorkspaces
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyingStages
import com.github.oinsio.gnomish.executorcontract.Describe
import com.github.oinsio.gnomish.executorcontract.EnforcementLevel
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * A program entry's consult binding (FR7, design D3 of add-decision-arbiter): a consult binds through
 * the entry's check half in a judge box of its own at the round's commit, a check in a verification
 * box; an entry of a run with no fresh boxes binds no consult.
 */
class RegistryEntryConsultSpec extends Specification {

    static final String COMMIT = 'c' * 40
    static final Describe DESCRIBE = new Describe(1, UntrustedText.subprocess('1'), [Role.DECISION], [],
    JsonNodeFactory.instance.objectNode(), [], [], null, [], EnforcementLevel.PROMPT_ONLY, true, false)

    @TempDir
    Path tempDir

    /** Every box the source built, by the role it was asked under and the commit it was put on. */
    List<String> asked = []

    int released

    TaskExecutionEnvironment box = Stub()

    private FreshBoxSource boxes() {
        def acquired = { String role, String commit ->
            asked << "${role}@${commit}".toString()
            new CheckEnvironmentSource.Acquired() {
                        TaskExecutionEnvironment environment() {
                            box
                        }

                        void close() {
                            released++
                        }
                    }
        }
        [
            freshBox: { String commit, List<String> egress ->
                acquired('verification', commit)
            },
            judgeBox: { String commit, List<String> egress ->
                acquired('judge', commit)
            }
        ] as FreshBoxSource
    }

    private RegistryEntry program(boolean withBoxes) {
        def declaration = new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, ['acme'], [:], [], [])
        def equipment = new ProgramRoundEquipment(ProgramBounds.DEFAULTS, VirtualTimeEquipment.create(),
                ChildEnvAllowlist.none().programGrant(), tempDir, LastRegisteredCommit.NONE)
        def checks = withBoxes
                ? new ProgramCheckBinding(new DescribedProgram(declaration, DESCRIBE, []), equipment, new PendingRuns(), boxes())
                : null
        RegistryEntry.program(DESCRIBE, Stub(RoundExecutorFactory) {
            name() >> 'acme'
        }, checks)
    }

    // FR7, D3: a consult's box is a judge box at the round's commit, one per consult, released when it ends
    def "FR7, D3: a program's consult binds a judge box at the round's commit, its check a verification box"() {
        given:
        def entry = program(true)
        def check = VerifyChecks.command('lint')

        when:
        def consult = entry.consulted(AttemptCommitWorkspaces.at(COMMIT))
        consult.release().run()
        def verdict = entry.bound(check, CheckRef.of(0, check), AttemptCommitWorkspaces.at(COMMIT), VerifyingStages.of([]))
        verdict.release().run()

        then:
        asked == [
            "judge@${COMMIT}",
            "verification@${COMMIT}"
        ]*.toString()
        released == 2
    }

    def "FR7: a program entry of a run with no fresh boxes binds no consult, and still names its describe"() {
        given:
        def entry = program(false)

        expect:
        entry.describe().is(DESCRIBE)

        when:
        entry.consulted(AttemptCommitWorkspaces.at(COMMIT))

        then:
        def refused = thrown(IllegalStateException)
        refused.message == "executor 'acme' binds no decision round in this run"
        asked.isEmpty()
    }
}
