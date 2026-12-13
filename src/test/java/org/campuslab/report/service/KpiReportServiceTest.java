package org.campuslab.report.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import org.campuslab.report.domain.model.BookingCycleMetric;
import org.campuslab.report.domain.model.BookingEventFact;
import org.campuslab.report.domain.model.BookingHourlyMetric;
import org.campuslab.report.domain.model.ResourceUsageMetric;
import org.campuslab.report.domain.repository.BookingCycleMetricRepository;
import org.campuslab.report.domain.repository.BookingEventFactRepository;
import org.campuslab.report.domain.repository.BookingHourlyMetricRepository;
import org.campuslab.report.domain.repository.ResourceUsageMetricRepository;
import org.campuslab.report.dto.AuditTimelinePayload;
import org.campuslab.report.dto.BookingEventPayload;
import org.campuslab.report.dto.CycleTimeResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** La lógica de dominio de los KPIs, separada de la mensajería: eventos de reserva y resúmenes de timeline. */
class KpiReportServiceTest {

    private static final ZonedDateTime NOON = ZonedDateTime.parse("2026-10-19T12:00:00Z");

    private final BookingEventFactRepository facts = mock(BookingEventFactRepository.class);
    private final BookingHourlyMetricRepository hourly = mock(BookingHourlyMetricRepository.class);
    private final ResourceUsageMetricRepository resources = mock(ResourceUsageMetricRepository.class);
    private final BookingCycleMetricRepository cycles = mock(BookingCycleMetricRepository.class);
    private KpiReportService service;

    @BeforeEach
    void setUp() {
        service = new KpiReportService(facts, hourly, resources, cycles);
        when(hourly.findByLabIdAndBucketHour(anyLong(), any())).thenReturn(Optional.empty());
        when(resources.findByResourceIdAndPeriodStartAndPeriodEnd(anyLong(), any(), any())).thenReturn(Optional.empty());
    }

    // ---------- Eventos de reserva (bookings.events) ----------

    @Test
    void unEventoRealDeBookingsSinLabIdNiResourcesAtribuyeLaMetricaAlRecursoReservado() {
        // exactamente lo que publica bookings: resourceId, sin labId ni resources
        service.processBookingEvent("e1", NOON, new BookingEventPayload(7L, 3L, null, "SOLICITADA", null));

        ArgumentCaptor<BookingEventFact> fact = ArgumentCaptor.forClass(BookingEventFact.class);
        verify(facts).save(fact.capture());
        assertThat(fact.getValue().getLabId()).isEqualTo(3L);
        assertThat(fact.getValue().getResources()).singleElement().satisfies(r -> assertThat(r.getResourceId()).isEqualTo(3L));

        ArgumentCaptor<BookingHourlyMetric> hour = ArgumentCaptor.forClass(BookingHourlyMetric.class);
        verify(hourly).save(hour.capture());
        assertThat(hour.getValue().getLabId()).isEqualTo(3L);
        assertThat(hour.getValue().getBookingsCount()).isEqualTo(1);

        // La solicitud todavía no es un uso del recurso
        verify(resources, never()).save(any());
    }

    @Test
    void elUsoDelRecursoSeCuentaUnaVezAlPasarAEnUsoYEnElDiaDeChile() {
        // 02:30 UTC del 20-oct = 23:30 del 19-oct en Chile (UTC-3)
        ZonedDateTime lateNight = ZonedDateTime.parse("2026-10-20T02:30:00Z");
        for (String status : new String[] {"SOLICITADA", "APROBADA", "EN_PREPARACION", "EN_USO", "DEVUELTA"}) {
            service.processBookingEvent("ev-" + status, lateNight, new BookingEventPayload(7L, 3L, null, status, null));
        }

        ArgumentCaptor<ResourceUsageMetric> usage = ArgumentCaptor.forClass(ResourceUsageMetric.class);
        verify(resources).save(usage.capture());   // una sola vez, en EN_USO
        assertThat(usage.getValue().getResourceId()).isEqualTo(3L);
        assertThat(usage.getValue().getUsageCount()).isEqualTo(1);
        assertThat(usage.getValue().getPeriodStart())
                .isEqualTo(ZonedDateTime.parse("2026-10-19T00:00:00-03:00[America/Santiago]"));
        assertThat(usage.getValue().getPeriodEnd())
                .isEqualTo(ZonedDateTime.parse("2026-10-20T00:00:00-03:00[America/Santiago]"));
    }

    @Test
    void soloLasSolicitudesCuentanComoReservaPorHora() {
        service.processBookingEvent("e2", NOON, new BookingEventPayload(7L, 3L, null, "APROBADA", null));

        verify(facts).save(any());
        verify(hourly, never()).save(any());
    }

    @Test
    void unEventoRepetidoNoSeProcesaDosVeces() {
        when(facts.existsByEventId("e3")).thenReturn(true);

        service.processBookingEvent("e3", NOON, new BookingEventPayload(7L, 3L, null, "SOLICITADA", null));

        verify(facts, never()).save(any());
        verify(hourly, never()).save(any());
        verify(resources, never()).save(any());
    }

    // ---------- Timeline (audit.timeline) ----------

    @Test
    void unaReservaDevueltaGuardaSuTiempoDeCicloEnMinutos() {
        when(cycles.findByBookingId(7L)).thenReturn(Optional.empty());

        service.processTimelineEntry(entry(7L, "DEVUELTA", "2026-10-19T10:00:00Z", "2026-10-19T12:15:30Z", 5));

        BookingCycleMetric saved = saved();
        assertThat(saved.getBookingId()).isEqualTo(7L);
        assertThat(saved.getLastStatus()).isEqualTo("DEVUELTA");
        assertThat(saved.getEventCount()).isEqualTo(5);
        assertThat(saved.getCycleMinutes()).isEqualByComparingTo("135.50");     // 2 h 15 min 30 s
        assertThat(saved.getUpdatedAt()).isNotNull();
    }

    @Test
    void unaReservaAbiertaOCanceladaNoTieneTiempoDeCiclo() {
        when(cycles.findByBookingId(anyLong())).thenReturn(Optional.empty());

        service.processTimelineEntry(entry(1L, "APROBADA", "2026-10-19T10:00:00Z", "2026-10-19T10:30:00Z", 2));
        service.processTimelineEntry(entry(2L, "CANCELADA", "2026-10-19T10:00:00Z", "2026-10-19T10:10:00Z", 2));

        ArgumentCaptor<BookingCycleMetric> saved = ArgumentCaptor.forClass(BookingCycleMetric.class);
        verify(cycles, org.mockito.Mockito.times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).allSatisfy(metric -> assertThat(metric.getCycleMinutes()).isNull());
    }

    @Test
    void unNuevoResumenActualizaLaFilaDeLaReservaEnVezDeDuplicarla() {
        BookingCycleMetric existing = metric(7L, "APROBADA", "2026-10-19T10:00:00Z", "2026-10-19T10:30:00Z", 2, null);
        when(cycles.findByBookingId(7L)).thenReturn(Optional.of(existing));

        service.processTimelineEntry(entry(7L, "EN_USO", "2026-10-19T10:00:00Z", "2026-10-19T11:00:00Z", 4));

        assertThat(saved()).isSameAs(existing);
        assertThat(existing.getLastStatus()).isEqualTo("EN_USO");
        assertThat(existing.getEventCount()).isEqualTo(4);
        assertThat(existing.getLastEventAt()).isEqualTo(ZonedDateTime.parse("2026-10-19T11:00:00Z"));
    }

    @Test
    void unResumenMasViejoQueElGuardadoSeIgnora() {
        BookingCycleMetric existing = metric(7L, "DEVUELTA", "2026-10-19T10:00:00Z", "2026-10-19T12:00:00Z", 5, new BigDecimal("120.00"));
        when(cycles.findByBookingId(7L)).thenReturn(Optional.of(existing));

        // un mensaje antiguo que se reprocesa: menos hechos y último hecho anterior
        service.processTimelineEntry(entry(7L, "APROBADA", "2026-10-19T10:00:00Z", "2026-10-19T10:30:00Z", 2));

        verify(cycles, never()).save(any());
        assertThat(existing.getLastStatus()).isEqualTo("DEVUELTA");
        assertThat(existing.getCycleMinutes()).isEqualByComparingTo("120.00");
    }

    @Test
    void elMismoResumenDosVecesEsInocuo() {
        BookingCycleMetric existing = metric(7L, "DEVUELTA", "2026-10-19T10:00:00Z", "2026-10-19T12:00:00Z", 5, new BigDecimal("120.00"));
        when(cycles.findByBookingId(7L)).thenReturn(Optional.of(existing));

        service.processTimelineEntry(entry(7L, "DEVUELTA", "2026-10-19T10:00:00Z", "2026-10-19T12:00:00Z", 5));

        assertThat(existing.getCycleMinutes()).isEqualByComparingTo("120.00");
        assertThat(existing.getEventCount()).isEqualTo(5);
    }

    @Test
    void elKpiDeTiempoDeCicloCuentaDevueltasCanceladasYEnCurso() {
        when(cycles.findByLastEventAtAfter(any())).thenReturn(List.of(
                metric(1L, "DEVUELTA", "2026-10-19T10:00:00Z", "2026-10-19T11:00:00Z", 5, new BigDecimal("60.00")),
                metric(2L, "DEVUELTA", "2026-10-19T10:00:00Z", "2026-10-19T12:00:00Z", 5, new BigDecimal("120.00")),
                metric(3L, "DEVUELTA", "2026-10-19T10:00:00Z", "2026-10-19T10:30:00Z", 5, new BigDecimal("30.00")),
                metric(4L, "CANCELADA", "2026-10-19T10:00:00Z", "2026-10-19T10:05:00Z", 2, null),
                metric(5L, "EN_USO", "2026-10-19T10:00:00Z", "2026-10-19T10:45:00Z", 4, null),
                metric(6L, "SOLICITADA", "2026-10-19T10:00:00Z", "2026-10-19T10:00:00Z", 1, null)));

        CycleTimeResponse kpi = service.getCycleTime(7);

        assertThat(kpi.days()).isEqualTo(7);
        assertThat(kpi.returned()).isEqualTo(3);
        assertThat(kpi.cancelled()).isEqualTo(1);
        assertThat(kpi.inProgress()).isEqualTo(2);
        assertThat(kpi.avgCycleMinutes()).isEqualByComparingTo("70.00");
        assertThat(kpi.maxCycleMinutes()).isEqualByComparingTo("120.00");
    }

    @Test
    void sinDevolucionesElPromedioQuedaVacioYNoFallaPorDividirEnCero() {
        when(cycles.findByLastEventAtAfter(any())).thenReturn(List.of());

        CycleTimeResponse kpi = service.getCycleTime(1);

        assertThat(kpi.returned()).isZero();
        assertThat(kpi.avgCycleMinutes()).isNull();
        assertThat(kpi.maxCycleMinutes()).isNull();
    }

    @Test
    void elKpiDeTiempoDeCicloPorRangoUsaLosLimitesYCuentaLosDias() {
        ZonedDateTime from = ZonedDateTime.parse("2026-12-01T00:00-03:00[America/Santiago]");
        ZonedDateTime to = ZonedDateTime.parse("2026-12-08T00:00-03:00[America/Santiago]");
        when(cycles.findByLastEventAtGreaterThanEqualAndLastEventAtLessThan(from, to)).thenReturn(List.of(
                metric(1L, "DEVUELTA", "2026-12-02T10:00:00Z", "2026-12-02T11:30:00Z", 5, new BigDecimal("90.00")),
                metric(2L, "CANCELADA", "2026-12-03T10:00:00Z", "2026-12-03T10:05:00Z", 2, null)));

        CycleTimeResponse kpi = service.getCycleTime(from, to);

        assertThat(kpi.days()).isEqualTo(7);
        assertThat(kpi.returned()).isEqualTo(1);
        assertThat(kpi.cancelled()).isEqualTo(1);
        assertThat(kpi.inProgress()).isZero();
        assertThat(kpi.avgCycleMinutes()).isEqualByComparingTo("90.00");
    }

    @Test
    void unRangoDeUnDiaConCambioDeHorarioCuentaComoUnDia() {
        // En Chile el 6-sep-2026 dura 23 horas (cambio a horario de verano)
        java.time.ZoneId chile = java.time.ZoneId.of("America/Santiago");
        ZonedDateTime from = java.time.LocalDate.of(2026, 9, 6).atStartOfDay(chile);
        ZonedDateTime to = java.time.LocalDate.of(2026, 9, 7).atStartOfDay(chile);
        when(cycles.findByLastEventAtGreaterThanEqualAndLastEventAtLessThan(from, to)).thenReturn(List.of());

        assertThat(service.getCycleTime(from, to).days()).isEqualTo(1);
    }

    // ---------- helpers ----------

    private BookingCycleMetric saved() {
        ArgumentCaptor<BookingCycleMetric> captor = ArgumentCaptor.forClass(BookingCycleMetric.class);
        verify(cycles).save(captor.capture());
        return captor.getValue();
    }

    private static AuditTimelinePayload entry(Long bookingId, String status, String first, String last, int count) {
        return new AuditTimelinePayload(bookingId, 3L, "BOOKING_X", status, ZonedDateTime.parse(first), ZonedDateTime.parse(last), count);
    }

    private static BookingCycleMetric metric(Long bookingId, String status, String first, String last, int count, BigDecimal minutes) {
        return BookingCycleMetric.builder().id(bookingId).bookingId(bookingId).resourceId(3L).lastStatus(status)
                .firstEventAt(ZonedDateTime.parse(first)).lastEventAt(ZonedDateTime.parse(last))
                .eventCount(count).cycleMinutes(minutes).updatedAt(NOON).build();
    }
}
