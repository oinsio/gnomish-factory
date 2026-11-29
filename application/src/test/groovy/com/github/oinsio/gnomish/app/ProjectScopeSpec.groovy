package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.project.RegisteredClone
import java.nio.file.Path
import org.springframework.beans.factory.support.DefaultListableBeanFactory
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import spock.lang.Specification

/**
 * FR3, FR10 of add-project-registry: {@link ProjectScope} hands every project-scoped command the
 * registered clone the configuration loader resolved. FR11, design D14 as amended and D18 of
 * harden-verification-integrity: the instance id it reads is the process's one id, the lazy
 * singleton {@link ProcessInstanceConfiguration} joins from the project and instance names — two
 * reads in one process answer one id, in a real Spring context as in the fixture.
 */
class ProjectScopeSpec extends Specification {

    private static final RegisteredClone CLONE =
    RegisteredCloneFixture.unregistered(Path.of('/tmp/gnomish-home'), Path.of('/tmp/widgets'), 'widgets')

    // FR3, D9: the clone is the loader's bean, read when the command runs
    def "FR3: the registered clone is the one the loader registered"() {
        expect:
        RegisteredCloneFixture.scope(CLONE).registeredClone().is(CLONE)
    }

    // FR3, D9: a command running with no resolved project is a wiring defect — refused loudly, never
    // a fallback to a directory of the command's own
    def "FR3: a process with no registered clone refuses instead of falling back"() {
        given:
        def noClone = new DefaultListableBeanFactory().getBeanProvider(RegisteredClone)
        def scope = new ProjectScope(noClone, new DefaultListableBeanFactory().getBeanProvider(InstanceId))

        when:
        scope.registeredClone()

        then:
        def e = thrown(IllegalStateException)
        e.message.contains('no registered clone')
    }

    // FR10 of add-project-registry (serve-observability, "begin with the project name"): the id is
    // <project>-<instance>-<suffix>, so a tracker comment names the project
    // Scenario: observability/serve-observability / The instance id names the project
    def "FR10 of add-project-registry: the instance id begins with <project>-<instance>-"() {
        when:
        def id = RegisteredCloneFixture.scope(CLONE, 'laptop').instanceId()

        then:
        id.name() == 'widgets-laptop'
        id.value().startsWith('widgets-laptop-')
        id.value() ==~ /widgets-laptop-[0-9a-z]{6}/
    }

    // FR11, D14 as amended, D18: the id is one singleton bean of the process, read lazily — the
    //     context below wires it exactly as the booted factory does, with the loader's clone bean
    def "FR11: two reads in one process answer one id"() {
        given:
        def context = contextWith(CLONE)

        when:
        def scope = context.getBean(ProjectScope)
        def first = scope.instanceId()
        def second = scope.instanceId()

        then:
        first.is(second)
        first.name() == 'widgets-laptop'
        context.getBean(InstanceId).is(first)

        cleanup:
        context?.close()
    }

    // FR11, D14 as amended: the fixture's scope builds the id through the same bean method, once
    def "FR11: the fixture's scope answers one id on every read"() {
        given:
        def scope = RegisteredCloneFixture.scope(CLONE, 'laptop')

        expect:
        scope.instanceId().is(scope.instanceId())
    }

    // FR3, D9 of add-project-registry: a context with no resolved project boots — the id bean is
    //     lazy — and refuses the read loudly, as the clone's own read does
    def "FR11: a process with no registered clone refuses the instance id loudly"() {
        given:
        def context = contextWith(null)

        when:
        context.getBean(ProjectScope).instanceId()

        then:
        def e = thrown(IllegalStateException)
        e.message.contains('no registered clone')

        cleanup:
        context?.close()
    }

    private static AnnotationConfigApplicationContext contextWith(RegisteredClone clone) {
        def context = new AnnotationConfigApplicationContext()
        context.beanFactory.registerSingleton('factoryProperties', new FactoryProperties('laptop', null, null, null))
        if (clone != null) {
            context.beanFactory.registerSingleton('registeredClone', clone)
        }
        context.register(ProcessInstanceConfiguration, ProjectScope)
        context.refresh()
        context
    }
}
