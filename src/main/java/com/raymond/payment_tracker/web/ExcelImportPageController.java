package com.raymond.payment_tracker.web;

import java.util.List;
import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import com.raymond.payment_tracker.config.ExcelImportProperties;

@Controller
@PreAuthorize("hasRole('USER')")
public class ExcelImportPageController {

	private final ExcelImportProperties properties;

	public ExcelImportPageController(ExcelImportProperties properties) {
		this.properties = properties;
	}

	@GetMapping("/imports")
	public String imports(Model model) {
		model.addAttribute("pageTitle", "Excel imports");
		model.addAttribute("maxPreviewPageSize", properties.getMaxPreviewPageSize());
		model.addAttribute("activeNavigation", "imports");
		model.addAttribute("breadcrumbs", List.of(
				Map.of("label", "Dashboard", "href", "/dashboard", "current", false),
				Map.of("label", "Imports", "href", "/imports", "current", true)));
		return "pages/imports/index";
	}
}
