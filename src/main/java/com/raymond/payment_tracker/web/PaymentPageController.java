package com.raymond.payment_tracker.web;

import java.util.List;
import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
@PreAuthorize("hasRole('USER')")
public class PaymentPageController {

	@GetMapping("/payments")
	public String payments(Model model) {
		model.addAttribute("pageTitle", "Payments");
		model.addAttribute("activeNavigation", "payments");
		model.addAttribute("breadcrumbs", List.of(
				Map.of("label", "Dashboard", "href", "/dashboard", "current", false),
				Map.of("label", "Payments", "href", "/payments", "current", true)));
		return "pages/payments/index";
	}
}
