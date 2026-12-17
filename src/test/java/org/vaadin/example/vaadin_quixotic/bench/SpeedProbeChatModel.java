package org.vaadin.example.vaadin_quixotic.bench;

import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

import reactor.core.publisher.Flux;

/**
 * Wraps the chat model and records, for the turn started with {@link #startTurn}, when the
 * model's stream was subscribed, when the first reasoning or answer token and the first answer
 * token arrived, when the last one arrived, and the turn's {@link Usage}. All points are taken
 * on the inference thread. Like {@code ThinkingChatModel}, it sits below Vaadin's
 * {@code SpringAiLlmProvider}, which hides reasoning and usage from the chunks it emits.
 */
final class SpeedProbeChatModel implements ChatModel {

	/** Raw points of one turn in {@link System#nanoTime()} units; 0 means not reached. */
	static final class Turn {
		final long sentNanos;
		volatile long subscribedNanos;
		volatile long firstTokenNanos;
		volatile long firstAnswerNanos;
		volatile long lastTokenNanos;
		volatile Usage usage;

		Turn(long sentNanos) {
			this.sentNanos = sentNanos;
		}
	}

	private final ChatModel delegate;
	private volatile Turn turn = new Turn(System.nanoTime());

	SpeedProbeChatModel(ChatModel delegate) {
		this.delegate = delegate;
	}

	/** Starts recording a turn whose Send was clicked at {@code sentNanos}. */
	Turn startTurn(long sentNanos) {
		Turn t = new Turn(sentNanos);
		turn = t;
		return t;
	}

	@Override
	public ChatResponse call(Prompt prompt) {
		return delegate.call(prompt);
	}

	@Override
	public Flux<ChatResponse> stream(Prompt prompt) {
		return Flux.defer(() -> {
			Turn t = turn;
			if (t.subscribedNanos == 0) {
				// A tool call streams the model again within the same turn; keep the first.
				t.subscribedNanos = System.nanoTime();
			}
			return delegate.stream(prompt).doOnNext(response -> record(t, response));
		});
	}

	private static void record(Turn t, ChatResponse response) {
		long now = System.nanoTime();
		if (response.getMetadata() != null) {
			Usage usage = response.getMetadata().getUsage();
			if (usage != null && usage.getPromptTokens() != null && usage.getPromptTokens() > 0) {
				t.usage = usage;
			}
		}
		var result = response.getResult();
		if (result == null || result.getOutput() == null) {
			return;
		}
		var output = result.getOutput();
		boolean reasoning = output.getReasoning().stream()
				.map(ReasoningPart::text)
				.anyMatch(text -> text != null && !text.isEmpty());
		String text = output.getText();
		boolean answer = text != null && !text.isEmpty();
		if (!reasoning && !answer) {
			return;
		}
		if (t.firstTokenNanos == 0) {
			t.firstTokenNanos = now;
		}
		if (answer && t.firstAnswerNanos == 0) {
			t.firstAnswerNanos = now;
		}
		t.lastTokenNanos = now;
	}

	@Override
	public ChatOptions getOptions() {
		return delegate.getOptions();
	}
}
