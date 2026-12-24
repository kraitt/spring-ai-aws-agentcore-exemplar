package com.amazonaws.guidance.customersupport.browser;

import org.springframework.aot.hint.BindingReflectionHintsRegistrar;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.core.type.classreading.CachingMetadataReaderFactory;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.util.ClassUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Registers the reflection the browser stack needs, by scanning it rather than listing it.
 *
 * <p>
 * Two layers, both invisible to GraalVM's closed-world analysis for the same underlying
 * reason: a JSON document at the boundary, bound onto Java classes by walking them at
 * runtime.
 *
 * <p>
 * <b>Playwright.</b> It talks to the browser by writing JSON to a Node process and reading
 * JSON back, and both directions go through Gson binding straight onto Java classes - the
 * option objects a call carries out ({@code Page.ScreenshotOptions},
 * {@code BrowserType.ConnectOverCDPOptions} and their like) and the result objects it reads
 * back in. Gson does that by walking declared fields, which is exactly what a native image
 * resolves at build time instead, and Playwright ships no reachability metadata saying which
 * classes to keep. So they are all kept: every class under {@code com.microsoft.playwright},
 * rather than the handful this agent appears to touch, because the ones that matter are not
 * the ones this code names. The browser module calls four or five entry points and Playwright
 * binds a long tail of nested option and result types beneath them. Listing that tail by hand
 * would mean a build that succeeds and an agent that fails on the first screenshot with a
 * field silently missing from the JSON, and the list would go stale on the next upgrade.
 *
 * <p>
 * <b>The tool arguments.</b> Above Playwright, the AgentCore browser module publishes its
 * tools with typed record arguments - {@code ScreenshotRequest} and its siblings - and Spring
 * AI fills one in from the JSON the model produced for a tool call. Jackson reads a record
 * through {@code getRecordComponents()}, which a native image answers only for records whose
 * accessors were all registered. Unregistered, the agent starts clean, answers {@code /ping},
 * calls the model, and fails the moment the model actually asks for a screenshot.
 *
 * <p>
 * Both scans run during {@code process-aot}, on the JVM, with the full compile classpath in
 * front of them, so they see the same libraries the image is about to be built from. Neither
 * can drift, which is the point of scanning.
 *
 * <p>
 * Reflection is only half of what Playwright needs. The other half is the driver - the Node
 * binary and the JavaScript it runs - which it normally unpacks out of its own jars into a
 * temp directory on first use. A native image has no jars to unpack, so
 * {@code Dockerfile.native} lays the driver out in the image instead and
 * {@link BrowserAgentApplication} points Playwright at it.
 */
class BrowserRuntimeHints implements RuntimeHintsRegistrar {

    /** Every compiled class in Playwright, including the nested option and result types. */
    private static final String PLAYWRIGHT_CLASSES = "classpath*:com/microsoft/playwright/**/*.class";

    /** The AgentCore browser module, scanned for the records its tools take as arguments. */
    private static final String BROWSER_MODULE_CLASSES =
            "classpath*:org/springaicommunity/agentcore/browser/**/*.class";

    /**
     * Playwright's JUnit integration, which this agent has no use for.
     * <p>
     * Excluded because registering a class also makes it reachable, and these reach for
     * {@code org.junit.jupiter} types that are not on the runtime classpath. Everything else
     * in the library is registered whether or not it looks used.
     */
    private static final String JUNIT_SUPPORT_PACKAGE = ".junit.";

    /**
     * What Gson asks of a class it binds.
     * <p>
     * Fields because that is what it reads and writes; constructors because it builds the
     * object first. {@link MemberCategory#UNSAFE_ALLOCATED} covers the classes it cannot
     * build - Gson falls back to allocating without a constructor for anything lacking a
     * no-argument one, and that fallback needs declaring too.
     */
    private static final MemberCategory[] GSON_BINDING = {
        MemberCategory.ACCESS_DECLARED_FIELDS,
        MemberCategory.INVOKE_DECLARED_CONSTRUCTORS,
        MemberCategory.INVOKE_DECLARED_METHODS,
        MemberCategory.UNSAFE_ALLOCATED,
    };

    /**
     * Knows what Jackson asks of a record: the canonical constructor and every accessor,
     * which together are what {@code getRecordComponents()} needs to answer at runtime.
     */
    private final BindingReflectionHintsRegistrar bindingRegistrar = new BindingReflectionHintsRegistrar();

    @Override
    public void registerHints(final RuntimeHints hints, final ClassLoader classLoader) {
        var resolver = new PathMatchingResourcePatternResolver(classLoader);

        for (String playwrightClass : scan(resolver, PLAYWRIGHT_CLASSES)) {
            if (playwrightClass.contains(JUNIT_SUPPORT_PACKAGE)) {
                continue;
            }
            hints.reflection().registerTypeIfPresent(classLoader, playwrightClass, GSON_BINDING);
        }

        for (String browserClass : scan(resolver, BROWSER_MODULE_CLASSES)) {
            Class<?> type = ClassUtils.resolveClassName(browserClass, classLoader);
            // Records only. The rest of the module is beans and clients, which Spring's own
            // AOT processing already covers, and handing one of those to the binding
            // registrar would have it walk every property type it exposes - down into the
            // AWS SDK client it holds - registering far more than anything reads.
            if (type.isRecord()) {
                this.bindingRegistrar.registerReflectionHints(hints.reflection(), type);
            }
        }
    }

    /**
     * Names every class matching a classpath pattern.
     *
     * @throws IllegalStateException if the scan reads nothing or fails. Thrown rather than
     * logged: a scan that quietly comes back empty produces an image that builds cleanly and
     * then fails on its first browser call, which is a far more expensive way to find out
     * than failing the build here.
     */
    private static List<String> scan(final ResourcePatternResolver resolver, final String pattern) {
        MetadataReaderFactory metadata = new CachingMetadataReaderFactory(resolver);
        var classNames = new ArrayList<String>();

        try {
            for (Resource classFile : resolver.getResources(pattern)) {
                classNames.add(metadata.getMetadataReader(classFile).getClassMetadata().getClassName());
            }
        }
        catch (IOException ex) {
            throw new IllegalStateException("Could not scan " + pattern + " for reflection hints", ex);
        }

        if (classNames.isEmpty()) {
            throw new IllegalStateException(
                    "Found no classes matching " + pattern + "; the native image would have no browser");
        }
        return classNames;
    }
}
