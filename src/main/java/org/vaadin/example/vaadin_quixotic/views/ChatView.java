package org.vaadin.example.vaadin_quixotic.views;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.vaadin.example.vaadin_quixotic.ai.CancelableLLMProvider;
import org.vaadin.example.vaadin_quixotic.ai.ChatModelService;
import org.vaadin.example.vaadin_quixotic.ai.TimingLLMProvider;
import org.vaadin.example.vaadin_quixotic.ui.ModelStatusBanner;

import com.vaadin.flow.component.Key;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.UIDetachedException;
import com.vaadin.flow.component.ai.orchestrator.AIOrchestrator;
import com.vaadin.flow.component.ai.orchestrator.ResponseListener;
import com.vaadin.flow.component.ai.provider.SpringAILLMProvider;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.button.ButtonVariant;
import com.vaadin.flow.component.icon.VaadinIcon;
import com.vaadin.flow.component.messages.MessageList;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.router.PageTitle;
import com.vaadin.flow.router.Route;

/**
 * Chat with a local, in-JVM LLM via Vaadin's {@link AIOrchestrator} (a 25.3 preview feature,
 * enabled with the {@code com.vaadin.experimental.aiComponents} flag). Uses a custom input
 * field and a Send/Stop toggle, cancelling in-flight generation through
 * {@link CancelableLLMProvider} — a Stop capability the preview does not offer.
 */
@Route("")
@PageTitle("Chat · Quixotic AI")
public class ChatView extends ExampleView {

	private static final Logger log = LoggerFactory.getLogger(ChatView.class);

	private static final String AGENT_NAME = ChatModelService.AGENT_NAME;

	private final transient ChatModelService chatModelService;

	private volatile long turnStartNanos;

	private transient AIOrchestrator orchestrator;
	private transient CancelableLLMProvider provider;
	private transient TimingLLMProvider timing;

	private final TextField messageField = new TextField();
	private final Button actionButton = new Button("Send", VaadinIcon.PAPERPLANE.create(), e -> onAction());
	private boolean generating;

	public ChatView(ChatModelService chatModelService) {
		super("Chat", "Chat with a large language model running entirely on the JVM. "
				+ "Responses stream in token by token.");

		this.chatModelService = chatModelService;
		if (!chatModelService.isConfigured()) {
			add(missingModelNotice("app.chat.model"));
			return;
		}

		MessageList messageList = new MessageList();
		messageList.setSizeFull();
		messageList.setMarkdown(true);

		messageField.setPlaceholder("Message " + AGENT_NAME + "…");
		messageField.setWidthFull();
		messageField.setEnabled(false);

		actionButton.setWidth("7em");
		actionButton.addThemeVariants(ButtonVariant.LUMO_PRIMARY);
		actionButton.setEnabled(false);
		actionButton.addClickShortcut(Key.ENTER).listenOn(messageField);

		HorizontalLayout inputRow = new HorizontalLayout(messageField, actionButton);
		inputRow.setWidthFull();
		inputRow.setAlignItems(Alignment.BASELINE);
		inputRow.expand(messageField);

		chatModelService.startLoading();
		ModelStatusBanner banner = new ModelStatusBanner(chatModelService)
				.onReadyRun(() -> onModelReady(messageList));

		addAndExpand(messageList);
		add(banner, inputRow);
	}

	private void onModelReady(MessageList messageList) {
		SpringAILLMProvider springProvider = new SpringAILLMProvider(chatModelService.getModel());
		springProvider.setBackgroundExecution(true);
		this.timing = new TimingLLMProvider(springProvider);
		this.provider = new CancelableLLMProvider(timing);

		UI ui = messageList.getUI().orElseGet(UI::getCurrent);

		this.orchestrator = AIOrchestrator.builder(provider, ChatModelService.SYSTEM_PROMPT)
				.withMessageList(messageList)
				.withUserName("You")
				.withAssistantName(AGENT_NAME)
				// The date comes from a tool call instead of the default per-turn date stamp,
				// which costs prompt tokens every turn and makes small models talk about dates.
				// Keep tools and system prompt in sync with ChatModelService.warmUp.
				.withTools(chatModelService.tools())
				.withMetadata(() -> "")
				// Runs on the UI thread.
				.withRequestListener(event -> {
					turnStartNanos = System.nanoTime();
					setGenerating(true);
				})
				// Runs on a background thread — marshal UI updates via ui.access.
				.withResponseListener(event -> {
					logTurn(event);
					try {
						ui.access(() -> {
							setGenerating(false);
							messageField.focus();
						});
					} catch (UIDetachedException e) {
						// The user navigated away or closed the tab while generation was in
						// flight; there's no UI left to update.
					}
				})
				.build();

		messageField.setEnabled(true);
		actionButton.setEnabled(true);
		messageField.focus();
	}

	private void onAction() {
		if (generating) {
			if (provider != null) {
				provider.cancel();
			}
		} else {
			send();
		}
	}

	private void send() {
		String text = messageField.getValue();
		if (orchestrator == null || generating || text == null || text.isBlank()) {
			return;
		}
		messageField.clear();
		orchestrator.prompt(text);
	}

	private void setGenerating(boolean value) {
		generating = value;
		messageField.setEnabled(!value);
		if (value) {
			actionButton.removeThemeVariants(ButtonVariant.LUMO_PRIMARY);
			actionButton.addThemeVariants(ButtonVariant.LUMO_ERROR);
			actionButton.setIcon(VaadinIcon.STOP.create());
			actionButton.setText("Stop");
		} else {
			actionButton.removeThemeVariants(ButtonVariant.LUMO_ERROR);
			actionButton.addThemeVariants(ButtonVariant.LUMO_PRIMARY);
			actionButton.setIcon(VaadinIcon.PAPERPLANE.create());
			actionButton.setText("Send");
		}
	}

	/**
	 * Logs one turn split into its phases, so a slow turn shows where the time went:
	 * queue (send until inference starts), time to the first visible token, and the visible
	 * stream (first to last chunk). Only the visible answer is streamed: with a thinking model
	 * the hidden reasoning tokens fall inside "first visible token", and chunks are not tokens,
	 * so the only reliable rate is the overall one — all output tokens (reasoning included)
	 * over the whole inference time, prefill included.
	 */
	private void logTurn(ResponseListener.ResponseEvent event) {
		long end = System.nanoTime();
		Integer out = null;
		Integer in = null;
		var metadata = event.getMetadata().orElse(null);
		if (metadata != null && metadata.tokenUsage() != null) {
			out = metadata.tokenUsage().outputTokens();
			in = metadata.tokenUsage().inputTokens();
		}
		TimingLLMProvider.Timings t = timing != null ? timing.lastTimings() : null;

		StringBuilder sb = new StringBuilder("Chat inference: total ").append(ms(turnStartNanos, end)).append(" ms");
		if (in != null && in > 0) {
			sb.append(", ").append(in).append(" in tok");
		}
		if (out != null && out > 0) {
			sb.append(", ").append(out).append(" out tok");
		}
		if (t != null && t.subscribedNanos() != 0) {
			sb.append(" | queue ").append(ms(turnStartNanos, t.subscribedNanos())).append(" ms");
			if (t.firstChunkNanos() != 0) {
				sb.append(" | first visible token ").append(ms(t.subscribedNanos(), t.firstChunkNanos())).append(" ms");
				sb.append(" | visible stream ").append(ms(t.firstChunkNanos(), t.lastChunkNanos()))
						.append(" ms, ").append(t.chunks()).append(" chunks");
				long inferenceMs = ms(t.subscribedNanos(), t.lastChunkNanos());
				if (out != null && out > 0 && inferenceMs > 0) {
					sb.append(String.format(" | overall %.1f out tok/s", out / (inferenceMs / 1000.0)));
				}
			} else {
				sb.append(" | no tokens streamed");
			}
		}
		event.getError().ifPresent(err -> sb.append(" [error: ").append(err.getMessage()).append("]"));
		log.info(sb.toString());
	}

	private static long ms(long fromNanos, long toNanos) {
		return (toNanos - fromNanos) / 1_000_000;
	}
}
