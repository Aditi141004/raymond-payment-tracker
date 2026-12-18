package com.raymond.payment_tracker.provisioning;

import java.io.Console;
import java.nio.CharBuffer;
import java.util.Arrays;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import com.raymond.payment_tracker.service.InitialUserProvisioningService;

@Component
@Profile("provision")
public class InitialUserProvisioningCommand implements ApplicationRunner {

	private final PasswordEncoder passwordEncoder;
	private final InitialUserProvisioningService provisioningService;

	public InitialUserProvisioningCommand(
			PasswordEncoder passwordEncoder,
			InitialUserProvisioningService provisioningService) {
		this.passwordEncoder = passwordEncoder;
		this.provisioningService = provisioningService;
	}

	@Override
	public void run(ApplicationArguments args) {
		Console console = System.console();
		if (console == null) {
			throw new IllegalStateException("An interactive console is required for account provisioning.");
		}

		String username = console.readLine("Username: ");
		validateUsername(username);

		char[] password = null;
		char[] confirmation = null;
		try {
			password = console.readPassword("Password: ");
			if (password == null) {
				throw new IllegalStateException("Password input ended.");
			}
			confirmation = console.readPassword("Confirm password: ");
			if (confirmation == null) {
				throw new IllegalStateException("Password confirmation input ended.");
			}

			validatePassword(password);
			if (!Arrays.equals(password, confirmation)) {
				throw new IllegalArgumentException("Password confirmation does not match.");
			}

			String passwordHash;
			try {
				passwordHash = passwordEncoder.encode(CharBuffer.wrap(password));
			}
			finally {
				clear(password);
				clear(confirmation);
			}

			provisioningService.provisionFirstUser(username, passwordHash);
			console.printf("Initial user provisioned.%n");
		}
		finally {
			clear(password);
			clear(confirmation);
		}
	}

	private void validateUsername(String username) {
		if (username == null || username.isBlank()) {
			throw new IllegalArgumentException("Username must not be blank.");
		}
		if (username.codePointCount(0, username.length()) > 100) {
			throw new IllegalArgumentException("Username must not exceed 100 characters.");
		}
	}

	private void validatePassword(char[] password) {
		int length = Character.codePointCount(password, 0, password.length);
		if (length < 15 || length > 128) {
			throw new IllegalArgumentException("Password must contain 15 to 128 characters.");
		}
	}

	private void clear(char[] value) {
		if (value != null) {
			Arrays.fill(value, '\0');
		}
	}
}
