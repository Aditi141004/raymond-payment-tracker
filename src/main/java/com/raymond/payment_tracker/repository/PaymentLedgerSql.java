package com.raymond.payment_tracker.repository;

final class PaymentLedgerSql {

	private PaymentLedgerSql() {
	}

	static String activeAmountSum(String alias) {
		if (alias == null || !alias.matches("[a-z][a-z0-9_]*")) {
			throw new IllegalArgumentException("Invalid internal SQL alias.");
		}
		return "SUM(" + alias + ".amount) FILTER (WHERE " + alias + ".voided_at IS NULL)";
	}
}
