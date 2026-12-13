package org.campuslab.report.controller;

import lombok.RequiredArgsConstructor;
import org.campuslab.report.dto.BookingHourlyMetricResponse;
import org.campuslab.report.dto.CycleTimeResponse;
import org.campuslab.report.dto.ResourceUsageMetricResponse;
import org.campuslab.report.service.KpiReportService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Endpoints de reportería.
 *
 * Todos aceptan un rango de fechas opcional {@code from} / {@code to} (YYYY-MM-DD, ambos días incluidos, hora de Chile).
 * Si se envía, tiene prioridad sobre {@code range}; sin él se mantiene el comportamiento anterior por {@code range}.
 */
@RestController
@RequestMapping("/api/report")
@RequiredArgsConstructor
public class ReportController {
    static final ZoneId ZONE = KpiReportService.REPORT_ZONE;
    static final long MAX_RANGE_DAYS = 366;

    private final KpiReportService kpiReportService;

    /** Rango [inicio de from, inicio del día siguiente a to) en hora de Chile. */
    record Window(ZonedDateTime from, ZonedDateTime to) {}

    /**
     * Valida el rango: ambos o ninguno, from <= to y como máximo {@link #MAX_RANGE_DAYS} días.
     * Devuelve null si no se envió rango; lanza IllegalArgumentException si es inválido.
     */
    static Window window(LocalDate from, LocalDate to) {
        if (from == null && to == null) {
            return null;
        }
        if (from == null || to == null || to.isBefore(from)
                || ChronoUnit.DAYS.between(from, to) + 1 > MAX_RANGE_DAYS) {
            throw new IllegalArgumentException("Rango de fechas inválido");
        }
        return new Window(from.atStartOfDay(ZONE), to.plusDays(1).atStartOfDay(ZONE));
    }

    @GetMapping("/kpis")
    public ResponseEntity<List<BookingHourlyMetricResponse>> getKpis(
            @RequestParam(defaultValue = "last24h") String range,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        try {
            Window w = window(from, to);
            if (w != null) {
                return ResponseEntity.ok(kpiReportService.getHourlyMetrics(w.from(), w.to()));
            }
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
        if (!"last24h".equals(range)) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(kpiReportService.getHourlyMetrics(24));
    }

    @GetMapping("/top-resources")
    public ResponseEntity<List<ResourceUsageMetricResponse>> getTopResources(
            @RequestParam(defaultValue = "last7d") String range,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        try {
            Window w = window(from, to);
            if (w != null) {
                return ResponseEntity.ok(kpiReportService.getTopResources(w.from(), w.to()));
            }
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
        if (!"last7d".equals(range)) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(kpiReportService.getTopResources(7));
    }

    /**
     * Tiempo de ciclo de las reservas (solicitud -> devolución), calculado con los resúmenes de audit.timeline.
     * range: last24h, last7d (por defecto) o last30d; o un rango from/to.
     */
    @GetMapping("/cycle-time")
    public ResponseEntity<CycleTimeResponse> getCycleTime(
            @RequestParam(defaultValue = "last7d") String range,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        try {
            Window w = window(from, to);
            if (w != null) {
                return ResponseEntity.ok(kpiReportService.getCycleTime(w.from(), w.to()));
            }
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
        return switch (range) {
            case "last24h" -> ResponseEntity.ok(kpiReportService.getCycleTime(1));
            case "last7d" -> ResponseEntity.ok(kpiReportService.getCycleTime(7));
            case "last30d" -> ResponseEntity.ok(kpiReportService.getCycleTime(30));
            default -> ResponseEntity.badRequest().build();
        };
    }
}
