package org.campuslab.report.dto;

import java.time.ZonedDateTime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * Resumen del timeline de una reserva, tal como lo publica ms-campuslab-audit en el tópico audit.timeline (clave =
 * bookingId, política "compact,delete": Kafka conserva solo el último resumen de cada reserva).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AuditTimelinePayload(
        @NotNull(message = "bookingId es obligatorio") @Positive Long bookingId,
        Long resourceId,
        String lastEventType,
        @NotBlank(message = "lastStatus es obligatorio") String lastStatus,
        @NotNull(message = "firstEventAt es obligatorio") ZonedDateTime firstEventAt,
        @NotNull(message = "lastEventAt es obligatorio") ZonedDateTime lastEventAt,
        int eventCount) {
}
