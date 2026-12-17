package org.vaadin.example.vaadin_quixotic.bench;

/** What a turn sends besides the prompt, which decides how much the prompt cache can reuse. */
public enum ContextMode {

	/** Keeps the conversation, as the Chat view does. Prompts grow with every turn. */
	CONVERSATION("Conversation"),

	/** Clears the history and starts the prompt with a unique tag: a prompt-cache miss. */
	FRESH("Fresh (cache miss)"),

	/** Clears the history and sends the prompt as it is: a cache hit when it was sent before. */
	REPEAT("Repeat (cache hit)");

	private final String label;

	ContextMode(String label) {
		this.label = label;
	}

	public String label() {
		return label;
	}
}
