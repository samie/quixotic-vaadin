package org.vaadin.example.vaadin_quixotic.ui;

import java.util.List;

import org.vaadin.example.vaadin_quixotic.ai.ThinkingChatModel;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.UIDetachedException;
import com.vaadin.flow.component.messages.MessageList;
import com.vaadin.flow.component.messages.MessageListItem;

/**
 * Shows the model's reasoning as a collapsible item in a Markdown {@link MessageList}: open and
 * streaming while the model thinks (in place of the typing indicator), collapsed to
 * "Thought for N s" once the answer starts. Workaround until Message List supports reasoning
 * natively.
 * <p>
 * The orchestrator adds the answer's item only on the first answer token, so this item sits
 * right above it. It is not in the orchestrator's history, so it never goes back to the model.
 * <p>
 * One instance per view: call {@link #reset()} at the start of each turn and {@link #finish()}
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
	private boolean finished;

	public ThinkingPanel(MessageList messageList, UI ui, String userName) {
		this.messageList = messageList;
		this.ui = ui;
		this.userName = userName;
	}

	/** Starts a new turn. Call on the UI thread. */
	public void reset() {
		item = null;
		text.setLength(0);
		finished = false;
	}

	@Override
	public void onReasoning(String chunk) {
		String escaped = escape(chunk);
		access(() -> {
			if (finished) {
				return;
			}
			if (item == null) {
				startNanos = System.nanoTime();
				item = new MessageListItem("<details open><summary>Thinking…</summary>\n\n", userName);
				item.addClassNames("thinking");
				// The panel shows the model is working; the typing indicator below it would
				// only claim the answer is being typed.
				messageList.setTypingUsers(List.of());
				messageList.addItem(item);
			}
			text.append(escaped);
			item.appendText(escaped);
		});
	}

	@Override
	public void onAnswerStart() {
		finish();
	}

	/** Collapses the panel. Safe to call more than once and from any thread. */
	public void finish() {
		access(() -> {
			if (!finished && item != null) {
				long seconds = Math.max(1, Math.round((System.nanoTime() - startNanos) / 1e9));
				item.setText("<details><summary>Thought for " + seconds + " s</summary>\n\n"
						+ text.toString().strip() + "\n\n</details>");
			}
			finished = true;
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
