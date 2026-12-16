package com.github.oinsio.gnomish.adapter.tracker

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import java.nio.file.Files
import java.nio.file.Path

/**
 * The pipeline of a {@link PickupUsageIdentitySpec} feature, written over the shared project
 * fixture's one stage before any task branch exists, so the branch's law commit is this one: a
 * stage that fails its {@code files_exist} check on every attempt until the file appears, and one
 * that passes on its first.
 */
trait PickupStages implements BareGitRepoFixture {

    abstract Path getProjectDir()

    /** Rewrites the pipeline to {@code stages} (name to {@code stage.yaml} body), in order, and pushes it. */
    void stages(Map<String, String> stages) {
        Files.writeString(projectDir.resolve('.gnomish/pipeline.yaml'),
                'stages:\n' + stages.keySet().collect { "  - $it\n" }.join(''))
        stages.each { String name, String yaml ->
            Path dir = Files.createDirectories(projectDir.resolve(".gnomish/stages/$name"))
            Files.writeString(dir.resolve('instructions.md'), "$name it\n")
            Files.writeString(dir.resolve('stage.yaml'), yaml.replace('STAGE', name))
        }
        commitAll(projectDir, 'the pipeline of this feature')
        pushOrigin(projectDir)
    }

    /** A stage whose check fails until {@code missing-file.txt} exists, with {@code attempts} attempts. */
    static String failing(int attempts, String advancement = 'auto') {
        """\
purpose: STAGE it
executor:
  type: agent-cli
  model: claude-fake-main-1
instructions: stages/STAGE/instructions.md
verify:
  - type: builtin
    name: files_exist
    params:
      files:
        - missing-file.txt
advancement: ${advancement}
autonomy:
  attemptLimit: ${attempts}
"""
    }

    /** A stage with no check: it passes on its first attempt. */
    static String passing() {
        '''\
purpose: STAGE it
executor:
  type: agent-cli
  model: claude-fake-main-1
instructions: stages/STAGE/instructions.md
advancement: auto
'''
    }
}
