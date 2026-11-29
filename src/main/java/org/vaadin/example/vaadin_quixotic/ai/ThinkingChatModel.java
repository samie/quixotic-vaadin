package org.vaadin.example.vaadin_quixotic.ai;

import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

import reactor.core.publisher.Flux;

/**
 * A thinking model ({@code app.chat.thinking}) that also passes its reasoning to a
 * {@link Listener} while it streams.
 * <p>
 * Workaround: jinfer streams reasoning as {@link ReasoningPart} chunks, but Vaadin's
 * {@code SpringAILLMProvider} keeps only the answer text. Wrapping the model leaves the
 * provider's memory, tools and metadata untouched. One per view: the model is shared, the
 * listener is not.
 */
public final class ThinkingChatModel implements ChatModel {

	/** Receives one streamed turn's reasoning; called on the inference thread. */
	public interface Listener {

		/** A piece of reasoning text. */
		void onReasoning(String text);

		/** The first answer text of the turn arrived, so reasoning is over. */
		void onAnswerStart();
	}

	private final ChatModel delegate;
	private final Listener listener;

	public ThinkingChatModel(ChatModel delegate, Listener listener) {
		this.delegate = delegate;
		this.listener = listener;
	}

	@Override
	public ChatResponse call(Prompt prompt) {
		return delegate.call(prompt);
	}

	@Override
	public Flux<ChatResponse> stream(Prompt prompt) {
		return Flux.defer(() -> {
			AtomicBoolean answerStarted = new AtomicBoolean();
			return delegate.stream(prompt).doOnNext(response -> {
				var result = response.getResult();
				if (result == null || result.getOutput() == null) {
					return;
				}
				var output = result.getOutput();
				for (ReasoningPart part : output.getReasoning()) {
					if (part.text() != null && !part.text().isEmpty()) {
						listener.onReasoning(part.text());
					}
				}
				String text = output.getText();
				if (text != null && !text.isEmpty() && answerStarted.compareAndSet(false, true)) {
					listener.onAnswerStart();
				}
			});
		});
	}

	@Override
	public ChatOptions getOptions() {
		return delegate.getOptions();
	}
}
