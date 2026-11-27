package me.raph.anticheat.check;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Describes a check. Every concrete {@link Check} subclass must carry this annotation,
 * otherwise its constructor throws {@link IllegalStateException}.
 *
 * <p>The check id is {@code name + type}, for example {@code @CheckInfo(name = "Speed", type = "A")}
 * gives the id {@code "SpeedA"}. The id is the key under {@code checks:} in {@code config.yml}
 * and the name shown in alerts and commands, so keep it stable once released.
 *
 * <pre>{@code
 * @CheckInfo(name = "Speed", category = CheckCategory.MOVEMENT,
 *            description = "Horizontal speed on the ground")
 * public final class SpeedA extends Check implements MovementHandler { ... }
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface CheckInfo {

    /** Name of the check family, for example {@code "Speed"}. */
    String name();

    /** Variant letter inside the family, for example {@code "A"}, {@code "B"}. */
    String type() default "A";

    /** Category, which also selects the exemptions that apply. */
    CheckCategory category();

    /** One line, human readable explanation of what the check detects. */
    String description();

    /**
     * Buffer threshold. {@link Check#increaseBuffer(double)} returns {@code true} once the buffer
     * goes above this value. The buffer itself is capped at twice this value.
     */
    double maxBuffer() default 5.0;

    /**
     * Experimental checks still alert, but never trigger punishments.
     */
    boolean experimental() default false;
}
