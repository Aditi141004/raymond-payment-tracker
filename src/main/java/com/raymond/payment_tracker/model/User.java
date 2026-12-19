package com.raymond.payment_tracker.model;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonIgnore;

public record User(
		Long id,
		String username,
		String passwordHash,
		boolean enabled,
		Instant createdAt,
		Instant updatedAt) {

	@JsonIgnore
	@Override
	public String passwordHash() {
		return passwordHash;
	}

	@Override
	public String toString() {
		return "User[id=" + id
				+ ", username=" + username
				+ ", enabled=" + enabled
				+ ", createdAt=" + createdAt
				+ ", updatedAt=" + updatedAt
				+ "]";
	}
}
