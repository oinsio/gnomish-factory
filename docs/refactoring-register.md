# Refactoring register

The record of refactoring owed: places where a review found a sign of unclear code whose fix
was larger than the change under review. The rule that governs it is
`.claude/rules/code-clarity.md`: the five signs, when a finding becomes an entry here, who
meets an entry and when it leaves. This file holds only the entries.

It lives under `docs/`, not beside the rule, because it is a record of the code and changes
with it. The fix stage of a change adds the entries its audit found. The change that removes
a sign deletes the entry in the same change.

## How to read an entry

```
### <change-name> O<N>: <short title>

- Found: <YYYY-MM-DD>, by the audit of `<change-name>`.
- Sign: the number and name of the sign.
- Evidence: every location that shows it, as `file:line`.
- Cost: what the next change in this area pays while it stays.
- Direction: the shape that removes the sign.
- Pickup: the condition under which a change takes it up.
```

The heading names the change whose audit found the entry and the item's number in that
audit's report, so an entry can be traced to its report in the branch history.

## Entries

None yet.
