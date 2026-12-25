package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import java.lang.reflect.Modifier
import spock.lang.Specification

/**
 * Design D7 of make-checkpoint-gate-durable: a consumed outcome is cleared only by a lifecycle write
 * that lands the cleared outcome and the state the continuation runs from in one commit. Computing
 * that state in memory and running from it with no write is the defect the resumed write closed: a
 * kill after the run started granted the budget again on the next pickup.
 *
 * <p>Since task 9.6 of model-task-run-aggregate the declarations alone keep it. The three
 * visit-opening transitions of {@code TaskState} ({@code resumed()}, {@code decided()} and {@code
 * approved(PipelineDefinition)}) are package-private, so only {@code domain.engine} can call them,
 * and there the one caller is {@code TaskRun.handle}, whose answer a lifecycle write lands (design
 * D12, row "{@code TaskState}, visit-opening transitions"; D17, D20, D23). No file outside {@code
 * :domain} calls a transition, and the compiler, not a scan, keeps it so. This spec pins the
 * visibility that does the keeping.
 *
 * <p>FR7 of make-checkpoint-gate-durable; FR6 of model-task-run-aggregate.
 */
class OutcomeConsumptionGateSpec extends Specification {

    // FR7: the attempts reset lives only where its hand-off to a lifecycle writer is visible
    // Scenario: lifecycle/task-branch-contract / No in-memory attempt reset precedes its write
    def "FR7: the visit-opening transition #name is package-private, so no file outside domain.engine computes it"() {
        when:
        def method = TaskState.getDeclaredMethod(name, parameters as Class<?>[])

        then: 'declared, returning a state'
        method.returnType == TaskState

        and: 'neither public, protected nor private: callable from domain.engine alone'
        !Modifier.isPublic(method.modifiers)
        !Modifier.isProtected(method.modifiers)
        !Modifier.isPrivate(method.modifiers)

        where:
        name | parameters
        'resumed' | []
        'decided' | []
        'approved' | [PipelineDefinition]
    }
}
