package org.campuslab.report.domain.model;

import java.math.BigDecimal;
import java.time.ZonedDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Estado del ciclo de UNA reserva, alimentado por el tópico audit.timeline (una fila por reserva).
 * Es una "tabla de estado" (el último resumen de cada reserva), igual que el tópico compactado del que sale.
 */
@Entity
@Table(name = "booking_cycle_metrics")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BookingCycleMetric {

    /** Estado final con devolución: el único que tiene tiempo de ciclo. */
    public static final String STATUS_RETURNED = "DEVUELTA";
    public static final String STATUS_CANCELLED = "CANCELADA";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "booking_id", nullable = false, unique = true)
    private Long bookingId;

    @Column(name = "resource_id")
    private Long resourceId;

    @Column(name = "last_status", nullable = false, length = 20)
    private String lastStatus;

    @Column(name = "first_event_at", nullable = false)
    private ZonedDateTime firstEventAt;

    @Column(name = "last_event_at", nullable = false)
    private ZonedDateTime lastEventAt;

    @Column(name = "event_count", nullable = false)
    private Integer eventCount;

    /** Minutos entre la solicitud y la devolución; solo se calcula cuando la reserva termina en DEVUELTA. */
    @Column(name = "cycle_minutes", precision = 12, scale = 2)
    private BigDecimal cycleMinutes;

    @Column(name = "updated_at", nullable = false)
    private ZonedDateTime updatedAt;
}
