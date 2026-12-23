package com.raymond.payment_tracker.web;

import java.util.List;
import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import com.raymond.payment_tracker.service.DashboardService;

@Controller
@PreAuthorize("hasRole('USER')")
public class DashboardController {

	private final DashboardService dashboardService;

	public DashboardController(DashboardService dashboardService) {
		this.dashboardService = dashboardService;
	}

	@GetMapping("/")
	public String home() {
		return "redirect:/dashboard";
	}

	@GetMapping("/dashboard")
	public String dashboard(Model model) {
		model.addAttribute("pageTitle", "Dashboard");
		model.addAttribute("activeNavigation", "dashboard");
		model.addAttribute("breadcrumbs", List.of(
				Map.of("label", "Dashboard", "href", "/dashboard", "current", true)));
		model.addAttribute("dashboard", dashboardService.loadDashboard());
		return "pages/dashboard/index";
	}
}
