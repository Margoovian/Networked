package dev.networked.selftest;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks a static method as a game test. {@link GameTests} registers it. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@interface GameTest {
    int DEFAULT_TIMEOUT_TICKS = 100;

    /** For what takes real time. The test server does not wait between ticks, so there can be thousands of them in a second. */
    int NO_TICK_LIMIT = 10_000_000;

    /** Tests of one batch run at the same time, and batches one after the other. */
    String batch();

    int timeoutTicks() default DEFAULT_TIMEOUT_TICKS;
}
