package org.campuslab.report.service;

import lombok.RequiredArgsConstructor;
import org.campuslab.report.dto.AuditTimelinePayload;
import org.campuslab.report.dto.BookingEventPayload;
import org.campuslab.report.dto.CycleTimeResponse;
import org.campuslab.report.dto.BookingResourcePayload;
import org.campuslab.report.dto.BookingHourlyMetricResponse;
import org.campuslab.report.dto.ResourceUsageMetricResponse;
import org.campuslab.report.domain.model.BookingCycleMetric;
import org.campuslab.report.domain.model.BookingEventFact;
import org.campuslab.report.domain.model.BookingEventResource;
import org.campuslab.report.domain.model.BookingHourlyMetric;
import org.campuslab.report.domain.model.ResourceUsageMetric;
import org.campuslab.report.domain.repository.BookingCycleMetricRepository;
import org.campuslab.report.domain.repository.BookingEventFactRepository;
import org.campuslab.report.domain.repository.BookingHourlyMetricRepository;
import org.campuslab.report.domain.repository.ResourceUsageMetricRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
@RequiredArgsConstructor
public class KpiReportService {
    /** Zona en la que se agrupan los días de las métricas (la de los usuarios de CampusLab). */
    public static final ZoneId REPORT_ZONE = ZoneId.of("America/Santiago");
    static final String STATUS_IN_USE = "EN_USO";

    private final BookingEventFactRepository factRepository;
    private final BookingHourlyMetricRepository hourlyMetricRepository;
    private final ResourceUsageMetricRepository resourceMetricRepository;
    private final BookingCycleMetricRepository cycleMetricRepository;

    @Transactional
    public void processBookingEvent(String eventId, ZonedDateTime occurredAt, BookingEventPayload payload) {
        if (factRepository.existsByEventId(eventId)) {
            return;
        }

        BookingEventFact fact = new BookingEventFact();
        fact.setEventId(eventId);
        fact.setBookingId(payload.bookingId());
        fact.setLabId(payload.effectiveLabId());
        fact.setStatus(payload.status());
        fact.setOccurredAt(occurredAt);
        fact.setReceivedAt(ZonedDateTime.now());

        List<BookingResourcePayload> resources = payload.effectiveResources();
        resources.forEach(resourcePayload -> {
            BookingEventResource resource = new BookingEventResource();
            resource.setResourceId(resourcePayload.resourceId());
            resource.setQuantity(resourcePayload.effectiveQuantity());
            fact.addResource(resource);
        });
        factRepository.save(fact);

        if ("SOLICITADA".equals(payload.status())) {
            updateHourlyMetric(payload.effectiveLabId(), occurredAt);
        }
        // Un uso por reserva: se cuenta cuando el recurso efectivamente pasa a usarse (EN_USO). Antes se sumaba en
        // cada cambio de estado, así que una reserva que recorría todo el flujo contaba 5 veces.
        if (STATUS_IN_USE.equals(payload.status())) {
            resources.forEach(resource -> updateResourceMetric(resource, occurredAt));
        }
    }

    private void updateHourlyMetric(Long labId, ZonedDateTime occurredAt) {
        ZonedDateTime bucketHour = occurredAt.truncatedTo(ChronoUnit.HOURS);
        BookingHourlyMetric metric = hourlyMetricRepository.findByLabIdAndBucketHour(labId, bucketHour)
                .orElseGet(() -> {
                    BookingHourlyMetric created = new BookingHourlyMetric();
                    created.setLabId(labId);
                    created.setBucketHour(bucketHour);
                    return created;
                });
        metric.setBookingsCount(metric.getBookingsCount() + 1);
        hourlyMetricRepository.save(metric);
    }

    private void updateResourceMetric(BookingResourcePayload resource, ZonedDateTime occurredAt) {
        // El día es el de Chile (no UTC): así coincide con los rangos from/to que pide Reportería
        ZonedDateTime periodStart = occurredAt.withZoneSameInstant(REPORT_ZONE).toLocalDate().atStartOfDay(REPORT_ZONE);
        ZonedDateTime periodEnd = periodStart.plusDays(1);
        ResourceUsageMetric metric = resourceMetricRepository
                .findByResourceIdAndPeriodStartAndPeriodEnd(resource.resourceId(), periodStart, periodEnd)
                .orElseGet(() -> {
                    ResourceUsageMetric created = new ResourceUsageMetric();
                    created.setResourceId(resource.resourceId());
                    created.setPeriodStart(periodStart);
                    created.setPeriodEnd(periodEnd);
                    return created;
                });
        metric.setUsageCount(metric.getUsageCount() + resource.effectiveQuantity());
        if (metric.getTotalDurationMinutes() == null) {
            metric.setTotalDurationMinutes(BigDecimal.ZERO);
        }
        resourceMetricRepository.save(metric);
    }

    /**
     * Actualiza el ciclo de la reserva con el último resumen que publicó audit (tópico audit.timeline).
     *
     * Idempotente: hay una fila por reserva y se sobrescribe con el resumen más reciente. Un resumen más viejo que el ya
     * guardado (menos hechos o último hecho anterior) se ignora, así reprocesar un mensaje antiguo no retrocede el estado.
     * Solo las reservas que terminan en DEVUELTA tienen tiempo de ciclo (minutos entre la solicitud y la devolución).
     */
    @Transactional
    public void processTimelineEntry(AuditTimelinePayload entry) {
        BookingCycleMetric metric = cycleMetricRepository.findByBookingId(entry.bookingId()).orElse(null);
        if (metric != null && isStale(entry, metric)) {
            return;
        }
        if (metric == null) {
            metric = new BookingCycleMetric();
            metric.setBookingId(entry.bookingId());
        }
        metric.setResourceId(entry.resourceId());
        metric.setLastStatus(entry.lastStatus());
        metric.setFirstEventAt(entry.firstEventAt());
        metric.setLastEventAt(entry.lastEventAt());
        metric.setEventCount(entry.eventCount());
        metric.setCycleMinutes(BookingCycleMetric.STATUS_RETURNED.equals(entry.lastStatus())
                ? minutesBetween(entry.firstEventAt(), entry.lastEventAt()) : null);
        metric.setUpdatedAt(ZonedDateTime.now());
        cycleMetricRepository.save(metric);
    }

    private static boolean isStale(AuditTimelinePayload entry, BookingCycleMetric stored) {
        return entry.eventCount() < stored.getEventCount() || entry.lastEventAt().isBefore(stored.getLastEventAt());
    }

    private static BigDecimal minutesBetween(ZonedDateTime from, ZonedDateTime to) {
        return BigDecimal.valueOf(Duration.between(from, to).toMillis())
                .divide(BigDecimal.valueOf(60_000), 2, RoundingMode.HALF_UP);
    }

    /** KPI de tiempo de ciclo de las reservas con actividad en los últimos {@code days} días. */
    @Transactional(readOnly = true)
    public CycleTimeResponse getCycleTime(int days) {
        return summarizeCycles(days, cycleMetricRepository.findByLastEventAtAfter(ZonedDateTime.now().minusDays(days)));
    }

    /** KPI de tiempo de ciclo de las reservas cuyo último hecho cae en [from, to). {@code days} = días del rango. */
    @Transactional(readOnly = true)
    public CycleTimeResponse getCycleTime(ZonedDateTime from, ZonedDateTime to) {
        // Redondea por horas: un cambio de horario (día de 23 o 25 h) no debe restar un día.
        int days = (int) Math.max(1, Math.round(Duration.between(from, to).toHours() / 24.0));
        return summarizeCycles(days, cycleMetricRepository.findByLastEventAtGreaterThanEqualAndLastEventAtLessThan(from, to));
    }

    private static CycleTimeResponse summarizeCycles(int days, List<BookingCycleMetric> recent) {

        List<BigDecimal> cycles = recent.stream().map(BookingCycleMetric::getCycleMinutes)
                .filter(java.util.Objects::nonNull).toList();
        long cancelled = recent.stream().filter(m -> BookingCycleMetric.STATUS_CANCELLED.equals(m.getLastStatus())).count();
        long returned = recent.stream().filter(m -> BookingCycleMetric.STATUS_RETURNED.equals(m.getLastStatus())).count();
        long inProgress = recent.size() - cancelled - returned;

        BigDecimal average = cycles.isEmpty() ? null : cycles.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(cycles.size()), 2, RoundingMode.HALF_UP);
        BigDecimal max = cycles.stream().max(BigDecimal::compareTo).orElse(null);
        return new CycleTimeResponse(days, returned, cancelled, inProgress, average, max);
    }

    @Transactional(readOnly = true)
    public List<BookingHourlyMetricResponse> getHourlyMetrics(int hours) {
        ZonedDateTime since = ZonedDateTime.now().minusHours(hours);
        return hourlyMetricRepository.findByBucketHourAfter(since).stream()
                .sorted(java.util.Comparator.comparing(BookingHourlyMetric::getBucketHour))
                .map(BookingHourlyMetricResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<ResourceUsageMetricResponse> getTopResources(int days) {
        ZonedDateTime since = ZonedDateTime.now().minusDays(days);
        return resourceMetricRepository.findByPeriodStartAfter(since).stream()
                .sorted(java.util.Comparator.comparing(ResourceUsageMetric::getUsageCount).reversed())
                .map(ResourceUsageMetricResponse::from).toList();
    }

    /** Reservas solicitadas por hora en [from, to). */
    @Transactional(readOnly = true)
    public List<BookingHourlyMetricResponse> getHourlyMetrics(ZonedDateTime from, ZonedDateTime to) {
        return hourlyMetricRepository.findByBucketHourGreaterThanEqualAndBucketHourLessThan(from, to).stream()
                .sorted(java.util.Comparator.comparing(BookingHourlyMetric::getBucketHour))
                .map(BookingHourlyMetricResponse::from).toList();
    }

    /** Uso de recursos por día para los días que empiezan en [from, to). */
    @Transactional(readOnly = true)
    public List<ResourceUsageMetricResponse> getTopResources(ZonedDateTime from, ZonedDateTime to) {
        return resourceMetricRepository.findByPeriodStartGreaterThanEqualAndPeriodStartLessThan(from, to).stream()
                .sorted(java.util.Comparator.comparing(ResourceUsageMetric::getUsageCount).reversed())
                .map(ResourceUsageMetricResponse::from).toList();
    }
}
