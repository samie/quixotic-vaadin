package org.vaadin.example.vaadin_quixotic.ai;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.qxotic.jinfer.spring.ai.JinferChatModel;
import com.qxotic.jinfer.spring.ai.JinferChatOptions;

@Service
public class ChatModelService extends AbstractModelService<JinferChatModel> {

	public static final String AGENT_NAME = "Agent";

	public static final String SYSTEM_PROMPT = "You are " + AGENT_NAME
			+ ", a concise and helpful assistant running fully locally on the JVM.";

	/**
	 * Output tokens generated during warm-up. More than one, so the decode loop runs often
	 * enough for C2 to compile it before the first real turn; small, so warm-up stays short.
	 */
	private static final int WARM_UP_TOKENS = 16;

	private final Object[] tools = { new DateTimeTools() };

	private final int contextCapacity;
	private final int maxTokens;
	private final double temperature;
	private final boolean thinking;
	private final Integer maxReasoningTokens;
	private final boolean warmUpEnabled;

	@Autowired
	public ChatModelService(
			@Value("${app.chat.model:}") String modelRef,
			@Value("${app.chat.context-capacity:4096}") int contextCapacity,
			@Value("${app.chat.max-tokens:512}") int maxTokens,
			@Value("${app.chat.temperature:0.7}") double temperature,
			@Value("${app.chat.thinking:false}") boolean thinking,
			@Value("${app.chat.max-reasoning-tokens:#{null}}") Integer maxReasoningTokens,
			@Value("${app.chat.warm-up:true}") boolean warmUpEnabled) {
		super(modelRef);
		this.contextCapacity = contextCapacity;
		this.maxTokens = maxTokens;
		this.temperature = temperature;
		this.thinking = thinking;
		this.maxReasoningTokens = maxReasoningTokens;
		this.warmUpEnabled = warmUpEnabled;
	}

	/** Same as the full constructor, with warm-up on. */
	public ChatModelService(String modelRef, int contextCapacity, int maxTokens, double temperature,
			boolean thinking, Integer maxReasoningTokens) {
		this(modelRef, contextCapacity, maxTokens, temperature, thinking, maxReasoningTokens, true);
	}

	@Override
	protected JinferChatModel buildModel() {
		return JinferChatModel.builder()
				.model(modelRef())
				.contextCapacity(contextCapacity)
				.options(JinferChatOptions.builder()
						.temperature(temperature)
						.maxTokens(maxTokens)
						.thinking(thinking)
						.maxReasoningTokens(maxReasoningTokens)
						.build())
				.build();
	}

	/** Whether the model thinks before answering ({@code app.chat.thinking}). */
	public boolean isThinking() {
		return thinking;
	}

	/** Whether loading ends with a warm-up turn ({@code app.chat.warm-up}). */
	public boolean isWarmUpEnabled() {
		return warmUpEnabled;
	}

	/** Tools the chat offers the model; pass the same instances to the orchestrator. */
	public Object[] tools() {
		return tools;
	}

	/**
	 * Sends a short turn shaped like the chat's real first turn: the same system prompt and
	 * tools, sent the way Vaadin's {@code SpringAiLlmProvider} sends them (through a
	 * {@link ChatClient}). The rendered prompt then starts with the same tokens as the first
	 * real turn, so jinfer's retained prompt cache can reuse that prefix. Generating a few
	 * tokens also gets the decode loop JIT-compiled before the user's first message.
	 * Skipped when {@code app.chat.warm-up} is false, to measure a cold first turn.
	 */
	@Override
	protected void warmUp(JinferChatModel model) {
		if (!warmUpEnabled) {
			return;
		}
		ChatClient.create(model).prompt()
				.system(SYSTEM_PROMPT)
				.user("Hi")
				.tools(tools)
				.options(JinferChatOptions.builder().maxTokens(WARM_UP_TOKENS))
				.call()
				.content();
	}
}
