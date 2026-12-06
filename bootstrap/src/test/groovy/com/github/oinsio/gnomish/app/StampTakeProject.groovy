package com.github.oinsio.gnomish.app

import java.nio.file.Files
import java.nio.file.Path

/**
 * The law of the one-stage project {@code LabelStampIdentitySpec} takes: a {@code build} stage run
 * by the fake agent in a box, and a GitHub tracker the spec stands an in-memory one in for.
 */
final class StampTakeProject {

    private StampTakeProject() {}

    /** Writes the project's {@code .gnomish/} law into {@code projectDir}, uncommitted. */
    static void write(Path projectDir) {
        Files.createDirectories(projectDir.resolve('.gnomish/stages/build'))
        Files.writeString(projectDir.resolve('.gnomish/pipeline.yaml'), 'stages:\n  - build\n')
        Files.writeString(projectDir.resolve('.gnomish/stages/build/instructions.md'), 'build it\n')
        Files.writeString(projectDir.resolve('.gnomish/stages/build/stage.yaml'), '''\
purpose: build it
executor:
  type: agent-cli
  model: claude-fake-main-1
instructions: stages/build/instructions.md
advancement: auto
''')
        Files.writeString(projectDir.resolve('.gnomish/config.yaml'), '''\
schemaVersion: "1"
autonomy:
  attemptLimit: 3
tracker:
  type: github
  github:
    api-url: https://api.github.com
    repo: acme/widgets
''')
    }
}
