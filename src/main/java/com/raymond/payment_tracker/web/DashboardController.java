package com.raymond.payment_tracker.web;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import com.raymond.payment_tracker.enums.DashboardDateBasis;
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
    public String dashboard(
            @RequestParam(
                    name = "dateBasis",
                    defaultValue = "DOCUMENT_DATE")
            DashboardDateBasis dateBasis,

            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate from,

            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate to,

            Model model) {

        validateDateRange(from, to);

        model.addAttribute("pageTitle", "Dashboard");
        model.addAttribute("activeNavigation", "dashboard");
        model.addAttribute("breadcrumbs", List.of());

        model.addAttribute("dateBasis", dateBasis);
        model.addAttribute("from", from == null ? "" : from.toString());
        model.addAttribute("to", to == null ? "" : to.toString());

        model.addAttribute(
                "dashboard",
                dashboardService.loadDashboard(dateBasis, from, to));

        return "pages/dashboard/index";
    }

    @GetMapping(
            value = "/api/dashboard/results",
            produces = MediaType.TEXT_HTML_VALUE)
    public String dashboardResults(
            @RequestParam(
                    name = "dateBasis",
                    defaultValue = "DOCUMENT_DATE")
            DashboardDateBasis dateBasis,

            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate from,

            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate to,

            Model model) {

        validateDateRange(from, to);

        model.addAttribute(
                "dashboard",
                dashboardService.loadDashboard(dateBasis, from, to));

        return "pages/dashboard/results :: results";
    }

    private static void validateDateRange(
            LocalDate from,
            LocalDate to) {

        if ((from != null && (from.getYear() < 1 || from.getYear() > 9999))
                || (to != null && (to.getYear() < 1 || to.getYear() > 9999))
                || (from != null && to != null && from.isAfter(to))) {

            throw new InvalidDashboardFilterException();
        }
    }

    @ExceptionHandler({
            InvalidDashboardFilterException.class,
            MethodArgumentTypeMismatchException.class
    })
    @ResponseBody
    public ResponseEntity<Map<String, Object>> invalidFilter() {
        return ResponseEntity.badRequest()
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "code", "invalid_request",
                        "message", "Invalid dashboard date filter.",
                        "fieldErrors", Map.of()));
    }

    private static class InvalidDashboardFilterException
            extends RuntimeException {
    }
}