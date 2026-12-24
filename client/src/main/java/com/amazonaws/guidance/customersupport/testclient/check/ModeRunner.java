package com.amazonaws.guidance.customersupport.testclient.check;

import org.springframework.boot.CommandLineRunner;

/**
 * A mode of the harness: one flag, one thing it does.
 *
 * <p>
 * Every mode is a {@link CommandLineRunner} that stands aside unless its own flag was given, so
 * a run of the jar executes exactly one of them. What this interface adds is the flag itself,
 * asked rather than assumed -- which is what lets the harness check its own wiring instead of
 * trusting that each new mode was registered in both of the places it has to be.
 */
public interface ModeRunner extends CommandLineRunner {

    /** @return the option that selects this mode, without its leading dashes */
    String option();
}
