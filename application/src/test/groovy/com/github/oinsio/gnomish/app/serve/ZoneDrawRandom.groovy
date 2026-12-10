package com.github.oinsio.gnomish.app.serve

/**
 * A {@link Random} that answers one chosen draw of the head-zone pick, so a data-driven feature can
 * run once per value of the zone and draw every one of them (D21 of add-subscription-limit-gate):
 * {@code nextInt(bound)} answers {@code draw % bound} and records the bound it was asked for, so a
 * feature run over {@code draw} in {@code 0..<HEAD_ZONE_K} answers each index the zone holds, the
 * zone's width included, without assuming it. Any jitter ({@code nextDouble}) adds nothing, as with
 * {@link FixedRandom}.
 *
 * <p>Never repeated trials of a real {@link Random}: the draw is the feature's own parameter.
 */
class ZoneDrawRandom extends Random {

    private final int draw
    final List<Integer> bounds = []
    final List<Integer> answers = []

    ZoneDrawRandom(int draw) {
        this.draw = draw
    }

    @Override
    int nextInt(int bound) {
        bounds << bound
        int answer = draw % bound
        answers << answer
        answer
    }

    @Override
    double nextDouble() {
        0.0d
    }
}
