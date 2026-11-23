package org.campuslab.report.controller;

import lombok.RequiredArgsConstructor;
import org.campuslab.report.dto.BookingHourlyMetricResponse;
import org.campuslab.report.dto.CycleTimeResponse;
import org.campuslab.report.dto.ResourceUsageMetricResponse;
import org.campuslab.report.service.KpiReportService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/report")
@RequiredArgsConstructor
public class ReportController {
    private final KpiReportService kpiReportService;

    @GetMapping("/kpis")
    public ResponseEntity<List<BookingHourlyMetricResponse>> getKpis(
            @RequestParam(defaultValue = "last24h") String range) {
        if (!"last24h".equals(range)) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(kpiReportService.getHourlyMetrics(24));
    }

    @GetMapping("/top-resources")
    public ResponseEntity<List<ResourceUsageMetricResponse>> getTopResources(
            @RequestParam(defaultValue = "last7d") String range) {
        if (!"last7d".equals(range)) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(kpiReportService.getTopResources(7));
    }

    /**
     * Tiempo de ciclo de las reservas (solicitud -> devolución), calculado con los resúmenes de audit.timeline.
     * range: last24h, last7d (por defecto) o last30d.
     */
    @GetMapping("/cycle-time")
    public ResponseEntity<CycleTimeResponse> getCycleTime(
            @RequestParam(defaultValue = "last7d") String range) {
        return switch (range) {
            case "last24h" -> ResponseEntity.ok(kpiReportService.getCycleTime(1));
            case "last7d" -> ResponseEntity.ok(kpiReportService.getCycleTime(7));
            case "last30d" -> ResponseEntity.ok(kpiReportService.getCycleTime(30));
            default -> ResponseEntity.badRequest().build();
        };
    }
}
