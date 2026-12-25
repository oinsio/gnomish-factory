package com.github.oinsio.gnomish.buildlogic

import org.gradle.testkit.runner.GradleRunner

import java.nio.file.Files
import java.nio.file.Path

/**
 * Shared TestKit plumbing for this module's functional specs: the outer build's Gradle user
 * home, a hermetic offline runner, and the tiny file-writing helper every mini fixture needs.
 *
 * <p>Kept here rather than duplicated per spec — {@code build-logic} is a standalone included
 * build, so this cannot move outside {@code build-logic/src/functionalTest}.
 */
final class GradleRunnerSupport {

    /**
     * Every TestKit build runs without file-system watching. A fixture writes a file and starts
     * the next build a few milliseconds later; with watching on, the TestKit daemon trusts its
     * retained file state until the operating system reports the change. Under load macOS
     * reports it late, so the build saw the previous content and reported its tasks
     * UP-TO-DATE (seen in ApiCompatibilityGateFunctionalSpec and
     * TestDockerConventionsFunctionalSpec during a root check). Without watching, every build
     * reads the files it fingerprints.
     */
    static final String NO_WATCH_FS = '--no-watch-fs'

    private GradleRunnerSupport() {
    }

    /** A hermetic, offline runner for {@code projectDir} invoking {@code tasks}. */
    static GradleRunner runner(Path projectDir, String... tasks) {
        GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withPluginClasspath()
                .withArguments([*tasks, '--offline', NO_WATCH_FS, '--stacktrace', '-g', gradleUserHome()])
                .forwardOutput()
    }

    /** The outer build's Gradle user home — shared so `--offline` resolves from a warm cache. */
    static String gradleUserHome() {
        String home = System.getProperty('gnomish.gradleUserHome')
        assert home != null: 'functionalTest must pass -Dgnomish.gradleUserHome (see build-logic/build.gradle)'
        home
    }

    /** A system property {@code functionalTest} must pass (see {@code build-logic/functional-test-inputs.gradle}). */
    static String requiredProperty(String name) {
        String value = System.getProperty(name)
        assert value != null: "functionalTest must pass -D${name} (see build-logic/functional-test-inputs.gradle)"
        value
    }

    /** A path inside a single-quoted Groovy literal: backslashes and quotes escaped. */
    static String quotedPath(String path) {
        path.replace('\\', '\\\\').replace("'", "\\'")
    }

    /** Writes {@code content} to {@code relativePath} under {@code projectDir}, creating parents. */
    static void writeFile(Path projectDir, String relativePath, String content) {
        Path target = projectDir.resolve(relativePath)
        Files.createDirectories(target.parent)
        target.text = content
    }

    /** The build-logic classes TestKit publishes for the build under test, for a mini build's script classpath. */
    static List<String> pluginClasspath() {
        Properties metadata = new Properties()
        GradleRunnerSupport.classLoader
                .getResourceAsStream('plugin-under-test-metadata.properties')
                .withCloseable { metadata.load(it) }
        metadata.getProperty('implementation-classpath').split(File.pathSeparator).toList()
    }
}
