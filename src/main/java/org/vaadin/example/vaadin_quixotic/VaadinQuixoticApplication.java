package org.vaadin.example.vaadin_quixotic;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import com.vaadin.flow.component.dependency.StyleSheet;
import com.vaadin.flow.component.page.AppShellConfigurator;
import com.vaadin.flow.component.page.Push;
import com.vaadin.flow.server.PWA;
import com.vaadin.flow.theme.aura.Aura;

@SpringBootApplication
@Push
// With an AppShellConfigurator present, Aura no longer auto-loads, so name its stylesheet explicitly.
@StyleSheet(Aura.STYLESHEET)
@StyleSheet("context://styles.css")
@PWA(
		name = "java -jar ai",
		shortName = "jar ai",
		description = "Java inference and UI that never leaves the JVM: chat, vision, embeddings "
				+ "and speech samples. Runs on qxotic.ai & vaadin.com.",
		themeColor = "#056ff0",
		backgroundColor = "#f0f4f7",
		display = "standalone",
		offline = false)
public class VaadinQuixoticApplication implements AppShellConfigurator {

	public static void main(String[] args) {
		SpringApplication.run(VaadinQuixoticApplication.class, args);
	}

}
