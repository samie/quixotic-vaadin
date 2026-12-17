package org.vaadin.example.vaadin_quixotic.bench;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.vaadin.example.vaadin_quixotic.ai.AbstractModelService;
import org.vaadin.example.vaadin_quixotic.ai.AbstractModelService.Phase;
import org.vaadin.example.vaadin_quixotic.ai.ChatModelService;

import com.qxotic.jinfer.hub.ModelStore;

import jakarta.annotation.PreDestroy;

/**
 * Loads and unloads the bench's own chat model, separate from the app's shared
 * {@link ChatModelService} bean, so that "unload, load cold, load warmed" can repeat without a
 * restart. Holds one model at a time and tells which {@link Temperature} the next turn has.
 * <p>
 * Settings come from {@code bench.*} properties and fall back to the {@code app.chat.*} ones:
 * {@code bench.model}, {@code bench.thinking}, {@code bench.max-tokens},
 * {@code bench.context-capacity}. Pass them as {@code -D} flags or Spring arguments.
 */
@Component
public class BenchModels {

	/** A loaded (or loading) bench model. */
	public static final class Loaded {
		private final ChatModelService service;
		private final boolean warmedUp;
		private final AtomicInteger turns = new AtomicInteger();
		private final CompletableFuture<Void> ready = new CompletableFuture<>();
		private final long startNanos = System.nanoTime();
		private volatile long loadNanos = -1;

		private Loaded(ChatModelService service, boolean warmedUp) {
			this.service = service;
			this.warmedUp = warmedUp;
		}

		public ChatModelService service() {
			return service;
		}

		public boolean warmedUp() {
			return warmedUp;
		}

		public int turns() {
			return turns.get();
		}

		/** Completes when the model is ready; fails when it fails to load. */
		public CompletableFuture<Void> ready() {
			return ready;
		}

		/** Load time (including warm-up when on), or -1 while loading. */
		public long loadNanos() {
			return loadNanos;
		}
	}

	private static final AtomicBoolean JVM_HAS_RUN_INFERENCE = new AtomicBoolean();

	private final String modelRef;
	private final int contextCapacity;
	private final int maxTokens;
	private final double temperature;
	private final boolean thinking;
	private final Integer maxReasoningTokens;
	private final List<AbstractModelService<?>> appServices;
	private volatile Loaded current;

	public BenchModels(
			@Value("${bench.model:${app.chat.model:}}") String modelRef,
			@Value("${bench.context-capacity:${app.chat.context-capacity:4096}}") int contextCapacity,
			@Value("${bench.max-tokens:${app.chat.max-tokens:512}}") int maxTokens,
			@Value("${app.chat.temperature:0.7}") double temperature,
			@Value("${bench.thinking:${app.chat.thinking:false}}") boolean thinking,
			@Value("${bench.max-reasoning-tokens:${app.chat.max-reasoning-tokens:}}") String maxReasoningTokens,
			List<AbstractModelService<?>> appServices) {
		this.modelRef = modelRef == null ? "" : modelRef.trim();
		this.contextCapacity = contextCapacity;
		this.maxTokens = maxTokens;
		this.temperature = temperature;
		this.thinking = thinking;
		this.maxReasoningTokens = StringUtils.hasText(maxReasoningTokens)
				? Integer.valueOf(maxReasoningTokens.trim()) : null;
		this.appServices = appServices;
	}

	public String modelRef() {
		return modelRef;
	}

	public boolean isConfigured() {
		return !modelRef.isEmpty();
	}

	public Loaded current() {
		return current;
	}

	/** Downloads the model if it isn't cached yet, so download time never counts as "cold". */
	public void ensureDownloaded() {
		ModelStore store = ModelStore.standard();
		if (store.find(modelRef).isEmpty()) {
			store.pullAll(List.of(modelRef), false);
		}
	}

	/** Unloads the current model and starts loading a new one, with or without the warm-up turn. */
	public synchronized Loaded load(boolean warmUp) {
		unload();
		ChatModelService service = new ChatModelService(modelRef, contextCapacity, maxTokens, temperature,
				thinking, maxReasoningTokens, warmUp);
		Loaded loaded = new Loaded(service, warmUp);
		service.addStatusListener(status -> {
			if (status.phase() == Phase.READY && !loaded.ready.isDone()) {
				loaded.loadNanos = System.nanoTime() - loaded.startNanos;
				if (warmUp) {
					JVM_HAS_RUN_INFERENCE.set(true);
				}
				loaded.ready.complete(null);
			} else if (status.phase() == Phase.FAILED) {
				loaded.ready.completeExceptionally(new IllegalStateException(service.statusMessage()));
			}
		});
		current = loaded;
		service.startLoading();
		return loaded;
	}

	public synchronized void unload() {
		Loaded loaded = current;
		current = null;
		if (loaded != null) {
			loaded.service.close();
		}
	}

	/**
	 * The temperature the next turn on the current model has. {@code JVM_COLD} also requires
	 * that none of the app's own model services has loaded a model in this JVM.
	 */
	public Temperature nextTemperature() {
		Loaded loaded = current;
		if (loaded == null) {
			return null;
		}
		if (loaded.turns() > 0) {
			return Temperature.WARM;
		}
		if (loaded.warmedUp) {
			return Temperature.WARMED;
		}
		boolean appIdle = appServices.stream().allMatch(s -> s.phase() == Phase.IDLE);
		return !JVM_HAS_RUN_INFERENCE.get() && appIdle ? Temperature.JVM_COLD : Temperature.MODEL_COLD;
	}

	/** Records that a turn ran on the current model. */
	void markTurn(Loaded loaded) {
		loaded.turns.incrementAndGet();
		JVM_HAS_RUN_INFERENCE.set(true);
	}

	@PreDestroy
	void close() {
		unload();
	}
}
