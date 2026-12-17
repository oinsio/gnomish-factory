# Cleanup stage

This stage has no agent. Its executor is of type `command`: the factory removes
`temporary-docs/gnomish/<task>/` from the task working copy itself, and nobody reads this file.
It exists only because the pipeline loader requires an `instructions` field on every stage.
