package org.vaadin.example.vaadin_quixotic.ui;

import java.util.List;

import org.vaadin.example.vaadin_quixotic.ai.ThinkingChatModel;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.UIDetachedException;
import com.vaadin.flow.component.messages.MessageList;
import com.vaadin.flow.component.messages.MessageListItem;

/**
 * Shows the model's reasoning as a collapsible item in a Markdown {@link MessageList}:
 * "Thinking…" from the start of the turn (in place of the typing indicator), streaming the
 * reasoning, then collapsed to "Thought for N s" once the answer starts. Removed if the answer
 * comes without reasoning. Workaround until Message List supports reasoning natively.
 * <p>
 * The orchestrator adds the answer's item only on the first answer token, so this item sits
 * right above it. It is not in the orchestrator's history, so it never goes back to the model.
 * <p>
 * One instance per view: call {@link #start()} at the start of each turn and {@link #finish()}
 * at its end. The listener methods may be called from any thread.
 */
public final class ThinkingPanel implements ThinkingChatModel.Listener {

	private final MessageList messageList;
	private final UI ui;
	private final String userName;

	// Accessed only on the UI thread.
	private MessageListItem item;
	private final StringBuilder text = new StringBuilder();
	private long startNanos;

	public ThinkingPanel(MessageList messageList, UI ui, String userName) {
		this.messageList = messageList;
		this.ui = ui;
		this.userName = userName;
	}

	/**
	 * Shows "Thinking…" for a new turn. Call on the UI thread, after the orchestrator has shown
	 * its typing indicator (that is, from its request listener).
	 */
	public void start() {
		text.setLength(0);
		startNanos = System.nanoTime();
		item = new MessageListItem("<details open><summary>Thinking…</summary>\n\n", userName);
		item.addClassNames("thinking");
		// The panel shows the model is working; a typing indicator would claim it is answering.
		messageList.setTypingUsers(List.of());
		messageList.addItem(item);
	}

	@Override
	public void onReasoning(String chunk) {
		String escaped = escape(chunk);
		access(() -> {
			if (item != null) {
				text.append(escaped);
				item.appendText(escaped);
			}
		});
	}

	@Override
	public void onAnswerStart() {
		finish();
	}

	/** Collapses the panel, or removes it if no reasoning came. Safe to call more than once. */
	public void finish() {
		access(() -> {
			if (item == null) {
				return;
			}
			if (text.isEmpty()) {
				MessageListItem empty = item;
				messageList.setItems(messageList.getItems().stream().filter(i -> i != empty).toList());
			} else {
				long seconds = Math.max(1, Math.round((System.nanoTime() - startNanos) / 1e9));
				item.setText("<details><summary>Thought for " + seconds + " s</summary>\n\n"
						+ text.toString().strip() + "\n\n</details>");
			}
			item = null;
		});
	}

	private void access(Runnable command) {
		try {
			ui.access(command::run);
		} catch (UIDetachedException e) {
			// The view is gone; nothing to show the reasoning in.
		}
	}

	/** Keeps reasoning text from adding markup or closing the details element early. */
	private static String escape(String s) {
		return s.replace("&", "&amp;").replace("<", "&lt;");
	}
}
