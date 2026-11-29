package org.vaadin.example.vaadin_quixotic.views;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.vaadin.example.vaadin_quixotic.ai.CancelableLLMProvider;
import org.vaadin.example.vaadin_quixotic.ai.ChatModelService;
import org.vaadin.example.vaadin_quixotic.ai.ThinkingChatModel;
import org.vaadin.example.vaadin_quixotic.ai.TimingLLMProvider;
import org.vaadin.example.vaadin_quixotic.ui.ModelStatusBanner;
import org.vaadin.example.vaadin_quixotic.ui.ThinkingPanel;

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
 * Chat with a local LLM via Vaadin's {@link AIOrchestrator} (25.3 preview, flag
 * {@code com.vaadin.experimental.aiComponents}). Adds Stop ({@link CancelableLLMProvider}) and
 * the model's reasoning ({@link ThinkingPanel}), which the preview lacks.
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
		UI ui = messageList.getUI().orElseGet(UI::getCurrent);

		// Vaadin's provider drops reasoning, so take it from the model.
		ThinkingPanel thinking = new ThinkingPanel(messageList, ui, AGENT_NAME);
		SpringAILLMProvider springProvider = new SpringAILLMProvider(
				new ThinkingChatModel(chatModelService.getModel(), thinking));
		springProvider.setBackgroundExecution(true);
		this.timing = new TimingLLMProvider(springProvider);
		this.provider = new CancelableLLMProvider(timing);

		this.orchestrator = AIOrchestrator.builder(provider, ChatModelService.SYSTEM_PROMPT)
				.withMessageList(messageList)
				.withUserName("You")
				.withAssistantName(AGENT_NAME)
				.withTools(chatModelService.tools())
				.withMetadata(() -> "")
				// Runs on the UI thread.
				.withRequestListener(event -> {
					turnStartNanos = System.nanoTime();
					if (chatModelService.isThinking()) {
						thinking.start();
					}
					setGenerating(true);
				})
				// Runs on a background thread, UI updates via ui.access.
				.withResponseListener(event -> {
					logTurn(event);
					// Also for turns without an answer: Stop, error, tool-only.
					thinking.finish();
					try {
						ui.access(() -> {
							setGenerating(false);
							messageField.focus();
						});
					} catch (UIDetachedException e) {
						// Discard. The user navigated away or closed the tab while generating.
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
	 * Logs where a turn's time went: queue, first visible (answer) token, and answer stream.
	 * Reasoning falls inside the first token time, and chunks are not tokens, so the rate is
	 * all output tokens over the whole inference time.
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
