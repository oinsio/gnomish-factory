# In-box verdict program of InfrastructureRetryFlowSpec (FR12 of add-decision-arbiter, design D14) — see
# FakeAgentSandboxImage.ensureBuiltWithVerdictProgram. Run as `sh <this file> <operation>`, so it needs
# no interpreter line. Its `start` answers a passing verdict at once: an empty SARIF log, no usage
# reported; any other operation is refused (exit 2).
case "$1" in
    start)
        printf '%s\n' '{"status":"completed","answer":{"kind":"verdict","sarif":{"version":"2.1.0","runs":[{"tool":{"driver":{"name":"judge-bot"}},"results":[]}]}},"usage":{"provenance":"ABSENT"}}' \
            > "$GNOMISH_RESULT_FILE"
        ;;
    *)
        echo "pass-bot: no operation '$1'" >&2
        exit 2
        ;;
esac
