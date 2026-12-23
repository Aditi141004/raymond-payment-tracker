package com.raymond.payment_tracker.web;

import java.util.List;
import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
@PreAuthorize("hasRole('USER')")
public class BillPageController {

	@GetMapping("/bills")
	public String bills(Model model) {
		model.addAttribute("pageTitle", "Bills");
		model.addAttribute("activeNavigation", "bills");
		model.addAttribute("breadcrumbs", List.of(
				Map.of("label", "Dashboard", "href", "/dashboard", "current", false),
				Map.of("label", "Bills", "href", "/bills", "current", true)));
		return "pages/bills/index";
	}
}
