package com.amazonaws.guidance.customersupport.browser;

import com.amazonaws.guidance.customersupport.browser.agent.BrowserAgentController;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;

/**
 * Registers the reflection Spring's AOT engine cannot infer for the AgentCore runtime starter.
 *
 * <p>
 * A native image resolves reflection at build time, so anything looked up by name while the
 * application runs has to be declared ahead of it. Spring's AOT engine works most of it out,
 * but the AgentCore dependencies below fall outside what it can see. Each was found by
 * building an image and watching where it failed, not by reading ahead:
 *
 * <p>
 * The first four are kept in step with the other agents' copies deliberately - a divergence
 * there would be a silent one. The fifth is this agent's own. What the browser stack needs on
 * top of all of it, which is a great deal more, lives in {@link BrowserRuntimeHints}.
 *
 * <ol>
 * <li>The starter dispatches {@code @AgentCoreInvocation} methods reflectively. AOT registers
 * {@code @RequestMapping} handlers and knows nothing about this annotation.</li>
 * <li>The starter's method registry is injected into a {@code BeanPostProcessor} as a
 * {@code @Lazy} dependency, so Spring routes calls through a CGLIB proxy. AOT generates the
 * proxy class but leaves its fields unregistered.</li>
 * <li>Caffeine chooses a cache implementation class by name at runtime, and the reachability
 * metadata published for it trails the version the starter pulls.</li>
 * <li>The memory module contributes an AWS SDK execution interceptor through a classpath
 * resource that names the class as a string, which the SDK then instantiates.</li>
 * <li>The screenshot record this agent answers with is carried in a {@code Map} value, where
 * nothing in the return type tells Jackson - or AOT - that it is there.</li>
 * </ol>
 */
class AgentCoreRuntimeHints implements RuntimeHintsRegistrar {

    /**
     * The AOT-generated lazy resolution proxy for the starter's method registry.
     * <p>
     * The name is generated rather than declared, so it is not something the compiler will
     * keep honest: {@code $$SpringCGLIB$$0} is CGLIB's per-class counter, stable while the
     * registry is proxied exactly once. If a starter upgrade brings the error above back,
     * check the class named in it against this constant first.
     */
    private static final String METHOD_REGISTRY_PROXY =
            "org.springaicommunity.agentcore.service.AgentCoreMethodRegistry$$SpringCGLIB$$0";

    /**
     * The registry the proxy above stands in for. Calls made through a lazy resolution proxy
     * reach the target reflectively, so its methods have to be invokable by reflection even
     * though nothing in this codebase calls them that way.
     */
    private static final String METHOD_REGISTRY =
            "org.springaicommunity.agentcore.service.AgentCoreMethodRegistry";

    /**
     * The interceptor the AgentCore memory module contributes to every AWS SDK client.
     * <p>
     * The SDK finds execution interceptors by reading
     * {@code software/amazon/awssdk/global/handlers/execution.interceptors} off the classpath
     * and instantiating each class named in it. The resource survives into the image, but the
     * class behind the name is reachable no other way, so without this the first SDK client
     * built fails with {@code ClassNotFoundException} and the agent never starts.
     * <p>
     * This agent does not depend on {@code spring-ai-agentcore-memory} and so does not carry
     * that resource. It is registered regardless: where the module is absent this resolves to
     * nothing and costs nothing, and adding memory here later does not quietly reopen the
     * failure.
     */
    private static final String USER_AGENT_INTERCEPTOR =
            "org.springaicommunity.agentcore.common.AgentCoreUserAgentInterceptor";

    /**
     * Caffeine cache implementations the starter's rate limiting filter reaches.
     * <p>
     * Caffeine does not ship one cache class; it ships a class per combination of builder
     * options and picks one by name at runtime, so which ones a program needs is not visible
     * to the image builder. The GraalVM reachability metadata repository carries a list, but
     * the newest entry it has is for Caffeine 3.1.8 while the starter pulls 3.2.4, and these
     * are not in it. The letters encode the configuration: {@code SS} strong keys and values,
     * {@code MS} bounded by maximum size, {@code A} expiring after access.
     * <p>
     * If the filter's cache configuration changes, the native image fails at startup with a
     * {@code ClassNotFoundException} naming the class to add here.
     */
    private static final String[] CAFFEINE_CACHES = {
        // The cache itself
        "com.github.benmanes.caffeine.cache.SSMSA",
        // The entry node the cache stores, selected by the same scheme
        "com.github.benmanes.caffeine.cache.PSAMS",
    };

    @Override
    public void registerHints(final RuntimeHints hints, final ClassLoader classLoader) {
        // The starter dispatches to the @AgentCoreInvocation method through
        // AgentCoreMethodInvoker, which looks it up and calls it reflectively. Spring's AOT
        // engine registers @RequestMapping handlers on its own but knows nothing about this
        // annotation, so without this every POST /invocations fails with HTTP 500 while the
        // rest of the application, /ping and /actuator/health included, looks healthy.
        hints.reflection().registerType(BrowserAgentController.class, MemberCategory.INVOKE_DECLARED_METHODS);

        // registerTypeIfPresent, not registerType: the proxy exists only in an AOT-processed
        // build, and asking for it by name on the plain JVM path would fail to resolve.
        hints.reflection().registerTypeIfPresent(classLoader, METHOD_REGISTRY_PROXY,
                MemberCategory.ACCESS_DECLARED_FIELDS,
                MemberCategory.INVOKE_DECLARED_METHODS,
                MemberCategory.INVOKE_DECLARED_CONSTRUCTORS);

        hints.reflection().registerTypeIfPresent(classLoader, METHOD_REGISTRY,
                MemberCategory.INVOKE_DECLARED_METHODS,
                MemberCategory.INVOKE_DECLARED_CONSTRUCTORS);

        // The SDK instantiates this through its no-argument constructor.
        hints.reflection().registerTypeIfPresent(classLoader, USER_AGENT_INTERCEPTOR,
                MemberCategory.INVOKE_DECLARED_CONSTRUCTORS);

        for (String cacheClass : CAFFEINE_CACHES) {
            // Caffeine reads the class's static FACTORY field as well as constructing it,
            // so members and fields are both needed.
            hints.reflection().registerTypeIfPresent(classLoader, cacheClass,
                    MemberCategory.INVOKE_DECLARED_CONSTRUCTORS,
                    MemberCategory.ACCESS_DECLARED_FIELDS);
        }

        // Jackson writes this record into the response, and nothing in the signature it is
        // returned through says so: the invocation method's return type is Map<String,
        // Object>, so no static analysis can reach the record from it. Without the accessors
        // registered the agent answers with the text and an empty screenshots array -- a
        // success as far as the caller can tell, with the image quietly gone.
        hints.reflection().registerType(BrowserAgentController.Screenshot.class,
                MemberCategory.INVOKE_DECLARED_METHODS,
                MemberCategory.INVOKE_DECLARED_CONSTRUCTORS);
    }
}
