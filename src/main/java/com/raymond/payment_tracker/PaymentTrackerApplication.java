package com.raymond.payment_tracker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Profiles;

@SpringBootApplication
public class PaymentTrackerApplication {

	public static void main(String[] args) {
		SpringApplication application = new SpringApplication(PaymentTrackerApplication.class);
		ConfigurableApplicationContext context = application.run(args);
		if (context.getEnvironment().acceptsProfiles(Profiles.of("provision"))) {
			System.exit(SpringApplication.exit(context));
		}
	}

}
