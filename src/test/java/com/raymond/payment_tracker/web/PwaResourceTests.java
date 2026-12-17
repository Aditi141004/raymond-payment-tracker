package com.raymond.payment_tracker.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.raymond.payment_tracker.config.IntegrationTest;

@IntegrationTest
class PwaResourceTests {

	@Autowired
	private MockMvc mockMvc;

	@Test
	void manifestIsPublicAndContainsTheExpectedApplicationConfiguration() throws Exception {
		mockMvc.perform(get("/manifest.webmanifest"))
				.andExpect(status().isOk())
				.andExpect(content().contentType("application/manifest+json"))
				.andExpect(jsonPath("$.name").value("Raymond Payment Tracker"))
				.andExpect(jsonPath("$.start_url").value("/dashboard"))
				.andExpect(jsonPath("$.display").value("standalone"));
	}

	@Test
	void serviceWorkerAndOfflineInformationPageArePublic() throws Exception {
		mockMvc.perform(get("/service-worker.js"))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.valueOf("text/javascript")));

		mockMvc.perform(get("/offline.html"))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("No bill or payment information is available offline.")));
	}

	@Test
	void requiredApplicationIconsArePublicPngResources() throws Exception {
		for (String icon : List.of(
				"/icons/icon-192.png",
				"/icons/icon-512.png",
				"/icons/icon-maskable-512.png",
				"/icons/apple-touch-icon.png",
				"/icons/favicon-32.png")) {
			mockMvc.perform(get(icon))
					.andExpect(status().isOk())
					.andExpect(content().contentTypeCompatibleWith(MediaType.IMAGE_PNG));
		}
	}

	@Test
	void compiledStylesheetAndPublicJavascriptAreAccessible() throws Exception {
		mockMvc.perform(get("/css/app.css"))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.valueOf("text/css")));

		mockMvc.perform(get("/js/app.js"))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.valueOf("text/javascript")));
	}
}
