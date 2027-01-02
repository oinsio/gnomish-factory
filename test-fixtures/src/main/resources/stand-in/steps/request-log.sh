# Appends the request the factory handed on standard input, one line, to the file REQUESTS_FILE
# names, a per-run file beside the spec's link (`[transform-scripted]` exports its path): a spec
# reads back what every round of a flow was briefed with, in order. Nothing is written in the
# working copy. Without GNOMISH_ANSWER_FILE there is no factory run and nothing is read, as in
# steps/request-copy.sh.
if [ -n "${GNOMISH_ANSWER_FILE:-}" ]; then
    cat >> "$REQUESTS_FILE"
    printf '\n' >> "$REQUESTS_FILE"
fi
