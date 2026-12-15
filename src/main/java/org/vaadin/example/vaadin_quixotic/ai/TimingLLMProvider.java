package org.vaadin.example.vaadin_quixotic.ai;

import java.util.List;
import java.util.Map;

import com.vaadin.flow.component.ai.common.AiAttachment;
import com.vaadin.flow.component.ai.common.ChatMessage;
import com.vaadin.flow.component.ai.provider.LlmProvider;

import reactor.core.publisher.Flux;

/**
 * Wraps an {@link LlmProvider} and records when the last streamed turn was subscribed, when
 * its first chunk arrived and when its last chunk arrived. With these, the time spent
 * waiting for inference to start, on prefill and on decode can be reported separately,
 * which a single wall-clock total for the turn cannot show.
 */
public final class TimingLLMProvider implements LlmProvider {

	/**
	 * Timings of one streamed turn, in {@link System#nanoTime()} units; a value of 0 means
	 * that point was never reached.
	 */
	public record Timings(long subscribedNanos, long firstChunkNanos, long lastChunkNanos, int chunks) {
	}

	private final LlmProvider delegate;
	private volatile Timings last = new Timings(0, 0, 0, 0);

	public TimingLLMProvider(LlmProvider delegate) {
		this.delegate = delegate;
	}

	public Timings lastTimings() {
		return last;
	}

	@Override
	public Flux<String> stream(LlmProvider.LlmRequest request) {
		return Flux.defer(() -> {
			long subscribed = System.nanoTime();
			last = new Timings(subscribed, 0, 0, 0);
			return delegate.stream(request).doOnNext(chunk -> {
				long now = System.nanoTime();
				Timings t = last;
				last = new Timings(t.subscribedNanos(),
						t.firstChunkNanos() == 0 ? now : t.firstChunkNanos(), now, t.chunks() + 1);
			});
		});
	}

	@Override
	public void setHistory(List<ChatMessage> history, Map<String, List<AiAttachment>> attachments) {
		delegate.setHistory(history, attachments);
	}
}
