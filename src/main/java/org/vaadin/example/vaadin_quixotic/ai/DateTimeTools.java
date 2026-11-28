package org.vaadin.example.vaadin_quixotic.ai;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.Locale;

import org.springframework.ai.tool.annotation.Tool;

/**
 * Gives the chat model the current date and time on demand, as a tool call, instead of the
 * date stamp {@code AIOrchestrator} otherwise appends to every user message. The stamp costs
 * prompt tokens on every turn and makes small models comment on the date unprompted; a tool
 * costs nothing until the model actually needs the date.
 */
public class DateTimeTools {

	private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mmXXX");

	@Tool(description = "Get the current date, time, weekday and time zone of the server. "
			+ "Use it whenever the answer depends on today's date or the current time.")
	public String currentDateTime() {
		ZonedDateTime now = ZonedDateTime.now();
		return String.format("%s (%s, %s)", now.format(FORMAT),
				now.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH), now.getZone().getId());
	}
}
