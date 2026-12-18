package com.raymond.payment_tracker.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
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

import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.raymond.payment_tracker.config.IntegrationTest;
import com.raymond.payment_tracker.model.User;
import com.raymond.payment_tracker.repository.UserRepository;

@IntegrationTest
@TestPropertySource(properties = {
		"app.security.authentication-rate-limit.per-ip-attempts=100",
		"app.security.authentication-rate-limit.global-attempts=1000"
})
class ApplicationSecurityTests {

	private static final String TEST_PASSWORD = "synthetic-security-password-42";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private UserDetailsService userDetailsService;

	private String username;
	private String disabledUsername;

	@BeforeEach
	void provisionDatabaseUser() {
		username = uniqueUsername();
		userRepository.create(username, passwordEncoder.encode(TEST_PASSWORD));
	}

	@AfterEach
	void removeDatabaseUsers() {
		if (username != null) {
			jdbcTemplate.update("DELETE FROM users WHERE username = ?", username);
		}
		if (disabledUsername != null) {
			jdbcTemplate.update("DELETE FROM users WHERE username = ?", disabledUsername);
		}
	}

	@Test
	void anonymousDashboardRequestRedirectsToLoginAndIsNotStored() throws Exception {
		mockMvc.perform(get("/dashboard").accept(MediaType.TEXT_HTML))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/login"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, org.hamcrest.Matchers.containsString("no-store")));
	}

	@Test
	void authenticatedRootRequestRedirectsToDashboard() throws Exception {
		mockMvc.perform(get("/").with(databaseUser()))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/dashboard"));
	}

	@Test
	void authenticatedUserCanRenderDashboard() throws Exception {
		mockMvc.perform(get("/dashboard").with(databaseUser()))
				.andExpect(status().isOk())
				.andExpect(content().string(org.hamcrest.Matchers.containsString("Financial summary")))
				.andExpect(result -> {
					String html = result.getResponse().getContentAsString();
					assertTrue(html.contains("action=\"/logout\""));
					assertEquals(1, html.split("name=\"_csrf\"", -1).length - 1);
				})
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
	void databaseCredentialsCanAuthenticateThroughTheLoginForm() throws Exception {
		mockMvc.perform(post("/login")
						.with(csrf())
						.param("username", username)
						.param("password", TEST_PASSWORD))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/dashboard"))
				.andExpect(authenticated().withUsername(username));
	}

	@Test
	void databaseUserDetailsHaveTheUserRole() {
		assertTrue(userDetailsService.loadUserByUsername(username).getAuthorities().stream()
				.anyMatch(authority -> authority.getAuthority().equals("ROLE_USER")));
	}

	@Test
	void invalidCredentialsAreRejectedWithGenericFailureRedirect() throws Exception {
		mockMvc.perform(post("/login")
						.with(csrf())
						.param("username", username)
						.param("password", "incorrect-test-password"))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/login?error"))
				.andExpect(unauthenticated());
	}

	@Test
	void unknownUsernameIsRejectedWithGenericFailureRedirect() throws Exception {
		mockMvc.perform(post("/login")
						.with(csrf())
						.param("username", uniqueUsername())
						.param("password", TEST_PASSWORD))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/login?error"))
				.andExpect(unauthenticated());
	}

	@Test
	void disabledDatabaseAccountIsRejected() throws Exception {
		disabledUsername = uniqueUsername();
		User disabledUser = userRepository.create(disabledUsername, passwordEncoder.encode(TEST_PASSWORD));
		jdbcTemplate.update("UPDATE users SET enabled = FALSE WHERE id = ?", disabledUser.id());

		mockMvc.perform(post("/login")
						.with(csrf())
						.param("username", disabledUsername)
						.param("password", TEST_PASSWORD))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/login?error"))
				.andExpect(unauthenticated());
	}

	@Test
	void argon2idEncoderUsesConfiguredParametersAndVerifiesPasswords() {
		String rawPassword = "synthetic-argon2-test-password";
		String encodedPassword = passwordEncoder.encode(rawPassword);

		assertNotEquals(rawPassword, encodedPassword);
		assertTrue(encodedPassword.startsWith("$argon2id$v=19$m=32768,t=3,p=1$"));
		assertTrue(passwordEncoder.matches(rawPassword, encodedPassword));
		assertFalse(passwordEncoder.matches("incorrect-test-password", encodedPassword));
	}

	@Test
	void loginPostWithoutCsrfIsRejected() throws Exception {
		mockMvc.perform(post("/login")
						.param("username", username)
						.param("password", TEST_PASSWORD))
				.andExpect(status().isForbidden())
				.andExpect(unauthenticated());
	}

	@Test
	void logoutPostWithCsrfSucceeds() throws Exception {
		MockHttpSession session = authenticatedSession();
		MvcResult logoutResult = mockMvc.perform(post("/logout")
						.session(session)
						.with(csrf())
						.accept(MediaType.TEXT_HTML))
				.andExpect(status().is3xxRedirection())
				.andExpect(redirectedUrl("/login?logout"))
				.andReturn();

		assertTrue(session.isInvalid());
		Cookie clearedSessionCookie = logoutResult.getResponse().getCookie("JSESSIONID");
		assertNotNull(clearedSessionCookie);
		assertEquals(0, clearedSessionCookie.getMaxAge());
	}

	@Test
	void logoutPostWithoutCsrfIsRejected() throws Exception {
		mockMvc.perform(post("/logout").with(databaseUser()))
				.andExpect(status().isForbidden());
	}

	@Test
	void sessionIdChangesAfterLogin() throws Exception {
		MockHttpSession anonymousSession = new MockHttpSession();
		String originalSessionId = anonymousSession.getId();

		MvcResult loginResult = mockMvc.perform(post("/login")
						.session(anonymousSession)
						.with(request -> {
							request.setRequestedSessionId(originalSessionId);
							request.setRequestedSessionIdValid(true);
							request.setRequestedSessionIdFromCookie(true);
							return request;
						})
						.with(csrf())
						.param("username", username)
						.param("password", TEST_PASSWORD))
				.andExpect(status().is3xxRedirection())
				.andExpect(
					org.springframework.security.test.web.servlet.response
						.SecurityMockMvcResultMatchers.authenticated()
						.withUsername(username)
				)
				.andReturn();

		MockHttpSession authenticatedSession =
				(MockHttpSession) loginResult.getRequest().getSession(false);

		assertNotNull(authenticatedSession);
		assertNotEquals(originalSessionId, authenticatedSession.getId());
	}

	@Test
	void allowsIndependentAuthenticatedSessions() throws Exception {
		MockHttpSession firstSession = authenticatedSession();
		MockHttpSession secondSession = authenticatedSession();

		assertNotEquals(firstSession.getId(), secondSession.getId());
		mockMvc.perform(get("/dashboard").session(firstSession))
				.andExpect(status().isOk());
		mockMvc.perform(get("/dashboard").session(secondSession))
				.andExpect(status().isOk());
	}

	@Test
	void actuatorHealthRequiresAuthenticationAndSupportsHttpBasic() throws Exception {
		mockMvc.perform(get("/actuator/health").accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isUnauthorized())
				.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, org.hamcrest.Matchers.containsString("Basic")));

		mockMvc.perform(get("/actuator/health")
						.with(httpBasic(username, TEST_PASSWORD))
						.accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("UP"));
	}

	private RequestPostProcessor databaseUser() {
		return user(userDetailsService.loadUserByUsername(username));
	}

	private MockHttpSession authenticatedSession() throws Exception {
		MvcResult loginResult = mockMvc.perform(post("/login")
						.with(csrf())
						.param("username", username)
						.param("password", TEST_PASSWORD))
				.andExpect(status().is3xxRedirection())
				.andExpect(authenticated().withUsername(username))
				.andReturn();
		MockHttpSession session = (MockHttpSession) loginResult.getRequest().getSession(false);
		assertNotNull(session);
		return session;
	}

	private String uniqueUsername() {
		return "security-test-" + UUID.randomUUID();
	}
}
