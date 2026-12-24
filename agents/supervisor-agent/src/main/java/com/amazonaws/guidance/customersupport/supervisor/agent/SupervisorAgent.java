package com.amazonaws.guidance.customersupport.supervisor.agent;

import com.amazonaws.guidance.customersupport.supervisor.auth.CognitoUser;
import com.amazonaws.guidance.customersupport.supervisor.auth.CognitoUserService;
import com.amazonaws.guidance.customersupport.supervisor.prompt.SystemPromptTemplate;
import com.amazonaws.guidance.customersupport.supervisor.tools.AgentCoreToolContext;
import com.amazonaws.guidance.customersupport.supervisor.tools.SubAgentTool;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springaicommunity.agentcore.context.AgentCoreHeaders;
import org.springaicommunity.agentcore.memory.longterm.AgentCoreMemory;
import org.springaicommunity.agentcore.memory.shortterm.AgentCoreShortTermMemoryRepository;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The supervisor's agent logic: it renders the system prompt, resolves who is asking, and runs
 * the model with the sub-agent tools and the conversation's memory attached.
 *
 * <p>
 * The prompt's wording is not here. It lives in Bedrock Prompt Management, deployed and
 * versioned by the CDK stack that owns this agent and reached through
 * {@link SystemPromptTemplate}; all this class contributes to it is the customer's name.
 *
 * <p>
 * Answers as a stream of text deltas rather than as one finished string, so the client can show
 * the answer being written. Everything about how the answer is produced is unchanged; only the
 * shape it leaves in differs. Turning those deltas into wire frames belongs to
 * {@link ConverseEventStream}, and being the runtime's entry point belongs to
 * {@link SupervisorInvocations}.
 */
@Component
public class SupervisorAgent {

    private final ChatClient chatClient;
    private final ChatMemory chatMemory;
    private final List<Advisor> longTermMemoryAdvisors;
    private final CognitoUserService cognitoUserService;
    private final SystemPromptTemplate systemPromptTemplate;
    private final Counter invocationCounter;
    private static final Logger logger = LoggerFactory.getLogger(SupervisorAgent.class);

    /**
     * The tool set is the same for every request, so it is registered once here; the
     * per-request half of the wiring is the tool context attached in {@link #stream}.
     * <p>
     * Every {@link SubAgentTool} bean is registered, so adding one is a matter of writing the
     * class alone -- but the model only reaches for tools the system prompt names, so a new
     * one has to be listed in the prompt too. That prompt is now a deployed resource, so the
     * place to add it is the {@code SupervisorSystemPrompt} construct in the CDK app.
     *
     * @param agentCoreMemory the memory module's long term half, present only when the
     * runtime configured a strategy for it to read. Absent leaves this agent on short term
     * memory alone, which is what a container run outside the stack gets.
     */
    public SupervisorAgent(ChatClient.Builder chatClientBuilder,
                           AgentCoreShortTermMemoryRepository memoryRepository,
                           Optional<AgentCoreMemory> agentCoreMemory,
                           MeterRegistry meterRegistry,
                           CognitoUserService cognitoUserService,
                           SystemPromptTemplate systemPromptTemplate,
                           List<SubAgentTool> subAgentTools) {
        this.chatMemory = MessageWindowChatMemory.builder()
                .chatMemoryRepository(memoryRepository)
                .maxMessages(20)
                .build();
        // Only the long term advisors are taken. The bean also carries a short term advisor,
        // built on a default message window rather than the twenty above, and attaching both
        // would replay the conversation twice.
        this.longTermMemoryAdvisors = agentCoreMemory
                .<List<Advisor>>map(memory -> List.copyOf(memory.longTermMemoryAdvisors))
                .orElseGet(List::of);
        logger.info("Long term memory advisors attached: {}", this.longTermMemoryAdvisors.size());
        this.cognitoUserService = cognitoUserService;
        this.systemPromptTemplate = systemPromptTemplate;
        this.chatClient = chatClientBuilder.defaultTools(subAgentTools.toArray())
                // The model has no image to show, so one in its answer is invented; taken out
                // before memory stores the turn, where the next turn would copy it.
                .defaultAdvisors(new InventedImageAdvisor())
                .build();
        this.invocationCounter = Counter.builder("custom.agent.invocations")
                .description("Number of agent invocations")
                .tag("agent", "observability-demo")
                .register(meterRegistry);
    }

    /**
     * @param request the invocation body, which names what to ask under {@code prompt}
     * @param context the inbound request's headers, carrying the caller's token and session
     * @return the assistant's answer as it is produced, one delta per chunk the model emitted
     * @throws IllegalArgumentException when the request carried no prompt -- thrown here rather
     * than signalled on the stream, so a caller that asked for nothing gets an error status
     * instead of a stream that opens and immediately fails
     */
    public Flux<String> stream(Map<String, Object> request, AgentCoreContext context) {
        String prompt = String.valueOf(request.getOrDefault("prompt", ""));
        String sessionId = context.getHeader(AgentCoreHeaders.SESSION_ID);
        logger.info("Received request request: {}", request);
        logger.info("Session ID {}", sessionId);
        logger.info("User ID {}", context.getHeader(AgentCoreHeaders.USER_ID));

        Optional<CognitoUser> cognitoUserOpt =
                cognitoUserService.resolveUser(context.getHeader(AgentCoreHeaders.AUTHORIZATION));
        cognitoUserOpt.ifPresent(user -> logger.info("customerId = {}", user.customerId()));

        String conversationId = conversationId(cognitoUserOpt, sessionId);
        logger.info("Conversation ID {}", conversationId);

        // Assembled eagerly, before anything is returned: ChatClient.user rejects an empty
        // prompt, and that has to surface as a failed call rather than as a failed stream.
        Flux<String> deltas = this.chatClient.prompt()
                // Rendered per request rather than set as a builder default: the prompt names
                // the customer, and that differs from one invocation to the next. The template
                // behind it was read once, at startup.
                .system(this.systemPromptTemplate.render(describeCustomer(cognitoUserOpt)))
                .user(prompt)
                .advisors(MessageChatMemoryAdvisor.builder(this.chatMemory)
                        // The same scheduler the builder would default to, named here
                        // rather than inherited. The default lives in a static field on
                        // the BaseAdvisor interface, and a GraalVM native image leaves
                        // that field null, which fails every request with "scheduler
                        // cannot be null" while the agent still reports healthy.
                        .scheduler(Schedulers.boundedElastic())
                        .build())
                // One advisor per strategy on the memory resource, each searching its own
                // namespace and prepending what it finds. They read the conversation id
                // below for the actor to search under, the same as the advisor above.
                .advisors(this.longTermMemoryAdvisors)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                // Hands the tools the caller's token and session id without exposing either
                // to the model as a tool argument.
                .toolContext(AgentCoreToolContext.of(context))
                .stream()
                .content();

        // On subscribe rather than here, so the meter counts streams that started rather than
        // the ones that were only built.
        return deltas.doOnSubscribe(subscription -> this.invocationCounter.increment());
    }

    /**
     * Names the conversation for both halves of memory, as {@code actor:session}.
     *
     * <p>
     * The memory module splits this on its first colon: what precedes it is the actor every
     * event is filed under and every long term namespace is keyed by, what follows is the
     * session. The actor has to be the customer rather than the session for any of that to
     * be worth reading twice -- AgentCore extracts facts and preferences into
     * {@code /facts/{actorId}} and {@code /preferences/{actorId}}, so an actor that changed
     * with every session would give each conversation a namespace of its own and nothing to
     * recall from the last one.
     *
     * <p>
     * Falls back to the session as the actor when the caller could not be resolved to a
     * customer, which keeps an unidentified caller's turns together for the one session
     * rather than pooling strangers under a shared actor.
     *
     * @param user the customer the bearer token resolved to, empty when it resolved to none
     * @param sessionId the session the runtime sent, null or empty when it sent none
     * @return the conversation id, never null or empty
     */
    private static String conversationId(Optional<CognitoUser> user, String sessionId) {
        String session = (sessionId != null && !sessionId.isEmpty()) ? sessionId : "default";
        return user.map(CognitoUser::customerId)
                .filter(customerId -> !customerId.isEmpty())
                .map(customerId -> customerId + ":" + session)
                .orElse(session);
    }

    /**
     * Describes the customer for the system prompt, using whichever of their name and
     * customer id the user pool holds.
     * @param user the customer the bearer token resolved to, empty when it resolved to none
     * @return a phrase naming the customer, or a neutral one when they could not be
     * identified
     */
    private static String describeCustomer(Optional<CognitoUser> user) {
        return user.map(resolved -> {
            String name = resolved.fullName();
            String customerId = resolved.customerId();
            if (name != null && customerId != null) {
                return name + " (customer ID: " + customerId + ")";
            }
            if (customerId != null) {
                return "customer " + customerId;
            }
            return name != null ? name : "a customer";
        }).orElse("a customer");
    }

}
