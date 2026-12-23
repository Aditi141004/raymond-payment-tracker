package com.raymond.payment_tracker.config;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class BillManagementConfiguration {

	@Bean
	Clock billManagementClock() {
		return Clock.systemUTC();
	}
}
