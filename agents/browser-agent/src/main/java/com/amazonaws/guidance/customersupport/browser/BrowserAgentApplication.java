package com.amazonaws.guidance.customersupport.browser;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ImportRuntimeHints;

/**
 * The browser agent.
 *
 * <p>
 * Unlike its siblings this declares no {@code @EnableConfigurationProperties}: it has no
 * gateway to configure, and the browser's own settings are bound by
 * {@code AgentCoreBrowserAutoConfiguration} from {@code agentcore.browser.*}.
 */
@SpringBootApplication
@ImportRuntimeHints({ AgentCoreRuntimeHints.class, BrowserRuntimeHints.class })
public class BrowserAgentApplication {

    /**
     * Where the image has already laid out Playwright's Node driver, when it has.
     *
     * <p>
     * Left alone, Playwright finds its driver by unpacking {@code driver/package} and the
     * bundled Node binary out of its own jars into a temp directory the first time
     * {@code Playwright.create()} is called. That works on the JVM and cannot work in a
     * native image: the jars are gone, and the classpath resources that replace them are
     * reached through a {@code resource:} URL that Playwright's extractor hands to
     * {@code Paths.get}, which has no filesystem to give it.
     *
     * <p>
     * {@code Dockerfile.native} therefore unpacks the driver at build time and names the
     * directory here. Playwright has a supported way in - the {@code playwright.cli.dir}
     * system property, which selects a preinstalled driver and skips extraction entirely -
     * but only as a system property, so something has to bridge the two. That is all this is.
     */
    private static final String DRIVER_DIR_ENVIRONMENT_VARIABLE = "PLAYWRIGHT_DRIVER_DIR";

    /** The property {@link #DRIVER_DIR_ENVIRONMENT_VARIABLE} is bridged onto. */
    private static final String DRIVER_DIR_PROPERTY = "playwright.cli.dir";

    static void main(String[] args) {
        usePreinstalledPlaywrightDriver();
        SpringApplication.run(BrowserAgentApplication.class, args);
    }

    /**
     * Points Playwright at the driver the image unpacked, if this image unpacked one.
     *
     * <p>
     * The JVM image sets no such variable and is untouched by this: it keeps extracting the
     * driver from the classpath the way Playwright intends. Runs from an IDE or a test are
     * untouched for the same reason.
     *
     * <p>
     * Set before the context starts because Playwright reads the property when its first
     * instance is created, and an explicit {@code -Dplaywright.cli.dir} on the command line
     * wins - so a container can still be pointed somewhere else without rebuilding it.
     */
    private static void usePreinstalledPlaywrightDriver() {
        String driverDir = System.getenv(DRIVER_DIR_ENVIRONMENT_VARIABLE);
        if (driverDir != null && !driverDir.isBlank() && System.getProperty(DRIVER_DIR_PROPERTY) == null) {
            System.setProperty(DRIVER_DIR_PROPERTY, driverDir);
        }
    }
}
