# Keeps the request the factory handed on standard input in the file REQUEST_FILE names, a per-run
# file beside the spec's link (`[verdict-request-kept]` exports its path); nothing is written in the
# working copy. Without GNOMISH_ANSWER_FILE — no factory run, whose input is a file — nothing is read,
# as in steps/request-copy.sh.
if [ -n "${GNOMISH_ANSWER_FILE:-}" ]; then
    cat > "$REQUEST_FILE"
fi
