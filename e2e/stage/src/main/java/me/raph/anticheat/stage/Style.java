package me.raph.anticheat.stage;

/**
 * How a run through a station was played, from what the stage saw during it.
 */
public enum Style {
    ANY(""),
    WALK("walking"),
    SPRINT("sprinting"),
    SPRINT_JUMP("sprint-jumping"),
    SNEAK("sneaking");

    private final String label;

    Style(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /**
     * Whether {@code run} counts as played this way.
     */
    public boolean matches(Tester.Run run) {
        double moving = Math.max(1, run.moving);
        double sprint = run.sprinting / moving;
        double sneak = run.sneaking / moving;
        return switch (this) {
            case ANY -> true;
            case WALK -> sprint < 0.2 && sneak < 0.2 && run.jumps == 0;
            case SPRINT -> sprint >= 0.7;
            case SPRINT_JUMP -> sprint >= 0.7 && run.jumps >= 1;
            case SNEAK -> sneak >= 0.7;
        };
    }
}
