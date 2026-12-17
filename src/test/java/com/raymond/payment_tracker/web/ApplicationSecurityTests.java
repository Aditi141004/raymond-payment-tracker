package com.raymond.payment_tracker.web;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.raymond.payment_tracker.config.IntegrationTest;

@IntegrationTest
class ApplicationSecurityTests {

	@Autowired
	private MockMvc mockMvc;

	@Test
	void anonymousDashboardRequestRedirectsToLoginAndIsNotStored() throws Exception {
		mockMvc.perform(get("/dashboard").accept(MediaType.TEXT_HTML))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/login"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, org.hamcrest.Matchers.containsString("no-store")));
	}

	@Test
	void authenticatedRootRequestRedirectsToDashboard() throws Exception {
		mockMvc.perform(get("/").with(user("test-user")))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/dashboard"));
	}

	@Test
	void authenticatedUserCanRenderDashboard() throws Exception {
		mockMvc.perform(get("/dashboard").with(user("test-user")))
				.andExpect(status().isOk())
				.andExpect(content().string(org.hamcrest.Matchers.containsString("Financial summary")))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, org.hamcrest.Matchers.containsString("no-store")));
	}

	@Test
	void customLoginPageIsPublicAndContainsCsrfToken() throws Exception {
		mockMvc.perform(get("/login"))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("name=\"_csrf\"")))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("Authorized workspace")));
	}

	@Test
	void testCredentialsCanAuthenticateThroughTheLoginForm() throws Exception {
		mockMvc.perform(post("/login")
						.with(csrf())
						.param("username", "test-user")
						.param("password", "test-only-password"))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/dashboard"))
				.andExpect(authenticated().withUsername("test-user"));
	}

	@Test
	void invalidCredentialsAreRejectedWithGenericFailureRedirect() throws Exception {
		mockMvc.perform(post("/login")
						.with(csrf())
						.param("username", "test-user")
						.param("password", "incorrect-test-password"))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/login?error"))
				.andExpect(unauthenticated());
	}

	@Test
	void loginPostWithoutCsrfIsRejected() throws Exception {
		mockMvc.perform(post("/login")
						.param("username", "test-user")
						.param("password", "test-only-password"))
				.andExpect(status().isForbidden())
				.andExpect(unauthenticated());
	}

	@Test
	void logoutPostWithCsrfSucceeds() throws Exception {
		mockMvc.perform(post("/logout")
						.with(user("test-user"))
						.with(csrf())
						.accept(MediaType.TEXT_HTML))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/login?logout"));
	}

	@Test
	void logoutPostWithoutCsrfIsRejected() throws Exception {
		mockMvc.perform(post("/logout").with(user("test-user")))
				.andExpect(status().isForbidden());
	}

	@Test
	void actuatorHealthRequiresAuthenticationAndSupportsHttpBasic() throws Exception {
		mockMvc.perform(get("/actuator/health").accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isUnauthorized())
				.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, org.hamcrest.Matchers.containsString("Basic")));

		mockMvc.perform(get("/actuator/health")
						.with(user("test-user"))
						.accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("UP"));
	}
}
