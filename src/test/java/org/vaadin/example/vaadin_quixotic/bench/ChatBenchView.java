package org.vaadin.example.vaadin_quixotic.bench;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.metadata.Usage;
import org.vaadin.example.vaadin_quixotic.ai.AbstractModelService.Phase;
import org.vaadin.example.vaadin_quixotic.ai.AbstractModelService.Status;
import org.vaadin.example.vaadin_quixotic.ai.ChatModelService;

import com.qxotic.jinfer.spring.ai.JinferChatModel;
import com.vaadin.flow.component.AttachEvent;
import com.vaadin.flow.component.Key;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.UIDetachedException;
import com.vaadin.flow.component.ai.common.AiAttachment;
import com.vaadin.flow.component.ai.provider.LlmProvider;
import com.vaadin.flow.component.ai.provider.SpringAiLlmProvider;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.button.ButtonVariant;
import com.vaadin.flow.component.grid.ColumnTextAlign;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.grid.GridVariant;
import com.vaadin.flow.component.html.H2;
import com.vaadin.flow.component.html.Paragraph;
import com.vaadin.flow.component.html.Pre;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.markdown.Markdown;
import com.vaadin.flow.component.orderedlayout.FlexComponent;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.router.PageTitle;
import com.vaadin.flow.router.Route;

/**
 * Test-only view that measures chat speed in a plain TextField + response setup, through the
 * same provider chain as the Chat view ({@link SpringAiLlmProvider} with background execution
 * over the jinfer model), wrapped in a {@link SpeedProbeChatModel} that times every turn.
 * <p>
 * Start it with {@code ./mvnw spring-boot:test-run} and open {@code /bench}.
 * {@code ChatSpeedBenchIT} drives the same controls without a browser.
 */
@Route("bench")
@PageTitle("Chat bench · java -jar ai")
public class ChatBenchView extends VerticalLayout {

	private static final Logger log = LoggerFactory.getLogger(ChatBenchView.class);

	private record Request(String userMessage, String systemPrompt, Object[] tools)
			implements LlmProvider.LlmRequest {
		@Override
		public List<AiAttachment> attachments() {
			return List.of();
		}
	}

	private final transient BenchModels models;
	private final List<TurnMetrics> results = new CopyOnWriteArrayList<>();

	private final Button loadCold = new Button("Load cold", e -> load(false));
	private final Button loadWarmed = new Button("Load warmed", e -> load(true));
	private final Button unload = new Button("Unload", e -> unload());
	private final Span modelStatus = new Span();
	private final Span nextTurn = new Span();

	private final Select<BenchPrompts> preset = new Select<>();
	private final Select<ContextMode> context = new Select<>();
	private final IntegerField runs = new IntegerField("Runs per mode");
	private final Button runSuite = new Button("Run cold/warm suite", e -> runSuite());

	private final TextField prompt = new TextField("Prompt");
	private final Button send = new Button("Send", e -> send(new CompletableFuture<>()));

	private final Span live = new Span();
	private final Markdown response = new Markdown();
	private final Grid<TurnMetrics> grid = new Grid<>();
	private final Pre summary = new Pre();

	private transient BenchModels.Loaded loaded;
	private transient SpeedProbeChatModel probe;
	private transient LlmProvider provider;
	private boolean busy;
	private boolean suiteRunning;

	public ChatBenchView(BenchModels models) {
		this.models = models;
		setSizeFull();
		add(new H2("Chat speed bench"), new Paragraph("Time to first token, prefill and decode speed of "
				+ models.modelRef() + " in a TextField + response setup. Load the model cold (no warm-up) "
				+ "or warmed, then send prompts. Reasoning is timed but not shown. Results also go to "
				+ "target/bench/*.csv."));

		unload.addThemeVariants(ButtonVariant.TERTIARY);
		HorizontalLayout modelRow = new HorizontalLayout(loadCold, loadWarmed, unload, modelStatus, nextTurn);
		modelRow.setAlignItems(FlexComponent.Alignment.BASELINE);
		modelRow.setWrap(true);

		preset.setLabel("Preset");
		preset.setItems(BenchPrompts.values());
		preset.setItemLabelGenerator(BenchPrompts::label);
		preset.addValueChangeListener(e -> {
			if (e.getValue() != null) {
				prompt.setValue(e.getValue().text());
			}
		});
		context.setLabel("Context");
		context.setItems(ContextMode.values());
		context.setItemLabelGenerator(ContextMode::label);
		context.setValue(ContextMode.FRESH);
		runs.setValue(3);
		runs.setMin(1);
		runs.setStepButtonsVisible(true);
		HorizontalLayout optionsRow = new HorizontalLayout(preset, context, runs, runSuite);
		optionsRow.setAlignItems(FlexComponent.Alignment.BASELINE);
		optionsRow.setWrap(true);

		prompt.setWidthFull();
		prompt.setClearButtonVisible(true);
		send.addThemeVariants(ButtonVariant.PRIMARY);
		send.addClickShortcut(Key.ENTER).listenOn(prompt);
		HorizontalLayout inputRow = new HorizontalLayout(prompt, send);
		inputRow.setWidthFull();
		inputRow.setAlignItems(FlexComponent.Alignment.BASELINE);
		inputRow.expand(prompt);

		response.setWidthFull();
		response.getStyle().set("max-height", "12em").set("overflow", "auto");

		configureGrid();
		summary.setWidthFull();
		summary.setVisible(false);

		add(modelRow, optionsRow, inputRow, live, response, grid, summary);
		setFlexGrow(1, grid);
		refreshControls();
	}

	private void configureGrid() {
		grid.addThemeVariants(GridVariant.LUMO_COMPACT, GridVariant.LUMO_ROW_STRIPES);
		grid.setWidthFull();
		grid.addColumn(TurnMetrics::temperature).setHeader("Temperature").setAutoWidth(true);
		grid.addColumn(TurnMetrics::prompt).setHeader("Prompt").setAutoWidth(true);
		grid.addColumn(t -> t.cacheUse() + " (" + t.cacheTier() + ")").setHeader("Cache").setAutoWidth(true);
		number("In tok", t -> t.inTok(), "%.0f");
		number("Restored", t -> t.restoredTok(), "%.0f");
		number("Out tok", t -> t.outTok(), "%.0f");
		number("TTFT ms", TurnMetrics::ttftMs, "%.0f");
		number("TTFA ms", TurnMetrics::ttfaMs, "%.0f");
		number("Prefill ms", TurnMetrics::enginePrefillMs, "%.0f");
		number("Prefill tok/s", TurnMetrics::prefillTokS, "%.1f");
		number("Decode tok/s", TurnMetrics::decodeTokS, "%.1f");
		number("E2E tok/s", TurnMetrics::e2eTokS, "%.1f");
		number("Total ms", TurnMetrics::totalMs, "%.0f");
		grid.addColumn(t -> t.error() == null ? "" : t.error()).setHeader("Error").setAutoWidth(true);
	}

	private void number(String header, Function<TurnMetrics, Number> value, String format) {
		grid.addColumn(t -> String.format(format, value.apply(t).doubleValue()))
				.setHeader(header).setAutoWidth(true).setTextAlign(ColumnTextAlign.END);
	}

	@Override
	protected void onAttach(AttachEvent attachEvent) {
		super.onAttach(attachEvent);
		BenchModels.Loaded current = models.current();
		if (current != null && current != loaded) {
			bind(current, attachEvent.getUI());
		}
	}

	/** Finished turns, oldest first. */
	public List<TurnMetrics> results() {
		return List.copyOf(results);
	}

	private void load(boolean warmUp) {
		bind(models.load(warmUp), UI.getCurrent());
	}

	private void unload() {
		models.unload();
		loaded = null;
		provider = null;
		probe = null;
		modelStatus.setText("Unloaded");
		refreshControls();
	}

	private void bind(BenchModels.Loaded target, UI ui) {
		this.loaded = target;
		this.provider = null;
		this.probe = null;
		renderStatus(target, target.service().status());
		target.service().addStatusListener(status -> ui.access(() -> {
			if (loaded == target) {
				renderStatus(target, status);
			}
		}));
		refreshControls();
	}

	private void renderStatus(BenchModels.Loaded target, Status status) {
		String kind = target.warmedUp() ? "warmed" : "cold";
		if (status.phase() == Phase.READY) {
			if (provider == null) {
				probe = new SpeedProbeChatModel(target.service().getModel());
				SpringAiLlmProvider springProvider = new SpringAiLlmProvider(probe);
				springProvider.setBackgroundExecution(true);
				provider = springProvider;
			}
			modelStatus.setText(String.format("Ready (%s, loaded in %.1f s)", kind, target.loadNanos() / 1e9));
		} else {
			String detail = status.detail();
			modelStatus.setText(status.phase() == Phase.FAILED ? target.service().statusMessage()
					: "Loading " + kind + ": " + status.phase().message()
							+ (detail == null || detail.isBlank() ? "" : " (" + detail + ")"));
		}
		refreshControls();
	}

	private void refreshControls() {
		boolean ready = provider != null;
		boolean configured = models.isConfigured();
		loadCold.setEnabled(configured && !busy && !suiteRunning);
		loadWarmed.setEnabled(configured && !busy && !suiteRunning);
		unload.setEnabled(loaded != null && !busy && !suiteRunning);
		send.setEnabled(ready && !busy);
		runSuite.setEnabled(configured && !busy && !suiteRunning);
		Temperature next = ready ? models.nextTemperature() : null;
		nextTurn.setText(next == null ? "" : "Next turn: " + next);
		if (!configured) {
			modelStatus.setText("No model: set app.chat.model or bench.model");
		} else if (loaded == null && modelStatus.getText().isEmpty()) {
			modelStatus.setText("Not loaded");
		}
	}

	/** Sends the prompt field's text; completes {@code done} when the turn has finished. */
	private void send(CompletableFuture<TurnMetrics> done) {
		String text = prompt.getValue();
		BenchModels.Loaded target = loaded;
		LlmProvider llm = provider;
		if (busy || llm == null || target == null || text == null || text.isBlank()) {
			done.cancel(false);
			return;
		}
		long sent = System.nanoTime();
		Temperature temperature = models.nextTemperature();
		int turnOnModel = target.turns() + 1;
		ContextMode mode = context.getValue() == null ? ContextMode.FRESH : context.getValue();
		String label = BenchPrompts.of(text).map(BenchPrompts::label).orElse("Custom");
		ChatModelService service = target.service();
		if (mode != ContextMode.CONVERSATION) {
			llm.setHistory(List.of(), Map.of());
		}
		String message = mode == ContextMode.FRESH ? "[" + UUID.randomUUID().toString().substring(0, 8) + "] " + text : text;
		SpeedProbeChatModel.Turn turn = probe.startTurn(sent);

		busy = true;
		response.setContent("");
		live.setText("Generating… (" + temperature + ")");
		refreshControls();

		UI ui = UI.getCurrent();
		llm.stream(new Request(message, ChatModelService.SYSTEM_PROMPT, service.tools())).subscribe(
				chunk -> access(ui, () -> response.appendContent(chunk)),
				error -> finish(ui, target, turn, temperature, turnOnModel, label, mode, service, error, done),
				() -> finish(ui, target, turn, temperature, turnOnModel, label, mode, service, null, done));
	}

	/** Runs on the inference thread. */
	private void finish(UI ui, BenchModels.Loaded target, SpeedProbeChatModel.Turn turn, Temperature temperature,
			int turnOnModel, String label, ContextMode mode, ChatModelService service, Throwable error,
			CompletableFuture<TurnMetrics> done) {
		long end = System.nanoTime();
		TurnMetrics metrics = toMetrics(target, turn, end, temperature, turnOnModel, label, mode, service, error);
		models.markTurn(target);
		results.add(metrics);
		BenchReport.append(metrics);
		log.info("Bench turn: {}", metrics.summary());
		done.complete(metrics);
		access(ui, () -> {
			busy = false;
			live.setText(metrics.summary());
			grid.setItems(results());
			refreshControls();
		});
	}

	private static TurnMetrics toMetrics(BenchModels.Loaded target, SpeedProbeChatModel.Turn t, long end,
			Temperature temperature, int turnOnModel, String label, ContextMode mode, ChatModelService service,
			Throwable error) {
		Usage usage = t.usage;
		int in = usage != null && usage.getPromptTokens() != null ? usage.getPromptTokens() : 0;
		int out = usage != null && usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0;
		int restored = usage != null && usage.getCacheReadInputTokens() != null
				? usage.getCacheReadInputTokens().intValue() : 0;
		long prefill = -1;
		long decode = -1;
		int reasoning = 0;
		String tier = "?";
		if (usage != null && usage.getNativeUsage() instanceof JinferChatModel.JinferUsage jinfer) {
			prefill = jinfer.promptNanos();
			decode = jinfer.predictedNanos();
			reasoning = jinfer.reasoningTokens();
			tier = String.valueOf(jinfer.servedFrom());
		}
		return new TurnMetrics(Instant.now(), service.modelRef(), temperature, turnOnModel, label, mode,
				service.isThinking(),
				between(t.sentNanos, t.subscribedNanos), between(t.sentNanos, t.firstTokenNanos),
				between(t.sentNanos, t.firstAnswerNanos), between(t.firstTokenNanos, t.lastTokenNanos),
				end - t.sentNanos, in, restored, out, reasoning, tier, prefill, decode,
				error == null ? null : String.valueOf(error.getMessage()));
	}

	private static long between(long from, long to) {
		return from == 0 || to == 0 ? -1 : to - from;
	}

	private static void access(UI ui, Runnable task) {
		try {
			ui.access(task::run);
		} catch (UIDetachedException ignored) {
			// The tab was closed while generating; the turn is still measured and logged.
		}
	}

	/**
	 * Runs {@link BenchSuite} on a background thread, through the same controls a user clicks:
	 * each step is posted to the UI with {@code ui.access}, then waited for.
	 */
	private void runSuite() {
		UI ui = UI.getCurrent();
		int n = runs.getValue() == null ? 3 : Math.max(1, runs.getValue());
		suiteRunning = true;
		summary.setVisible(false);
		refreshControls();
		Thread.ofVirtual().name("chat-bench-suite").start(() -> {
			String text;
			try {
				List<TurnMetrics> suiteResults = BenchSuite.run(new UiDriver(ui), n, Arrays.asList(BenchPrompts.values()));
				text = BenchReport.summaryTable(suiteResults) + "\nCSV: " + BenchReport.file();
				log.info("Bench suite summary:\n{}", text);
			} catch (RuntimeException e) {
				log.warn("Bench suite failed", e);
				text = "Suite failed: " + e;
			}
			String result = text;
			access(ui, () -> {
				suiteRunning = false;
				summary.setText(result);
				summary.setVisible(true);
				refreshControls();
			});
		});
	}

	/** Drives the view from the suite thread. */
	private final class UiDriver implements BenchSuite.Driver {
		private final UI ui;

		UiDriver(UI ui) {
			this.ui = ui;
		}

		@Override
		public void load(boolean warmUp) {
			CompletableFuture<BenchModels.Loaded> started = new CompletableFuture<>();
			ui.access(() -> {
				ChatBenchView.this.load(warmUp);
				started.complete(loaded);
			});
			BenchModels.Loaded target = started.join();
			target.ready().join();
			// Wait until the view has built its provider for the ready model.
			CompletableFuture<Void> bound = new CompletableFuture<>();
			pollUntil(() -> provider != null, bound);
			bound.join();
		}

		@Override
		public TurnMetrics send(BenchPrompts preset, ContextMode mode) {
			CompletableFuture<TurnMetrics> done = new CompletableFuture<>();
			ui.access(() -> {
				context.setValue(mode);
				prompt.setValue(preset.text());
				ChatBenchView.this.send(done);
			});
			return done.orTimeout(30, TimeUnit.MINUTES).join();
		}

		private void pollUntil(BooleanSupplier condition, CompletableFuture<Void> result) {
			ui.access(() -> {
				if (condition.getAsBoolean()) {
					result.complete(null);
				} else {
					CompletableFuture.delayedExecutor(50, TimeUnit.MILLISECONDS)
							.execute(() -> pollUntil(condition, result));
				}
			});
		}
	}
}
