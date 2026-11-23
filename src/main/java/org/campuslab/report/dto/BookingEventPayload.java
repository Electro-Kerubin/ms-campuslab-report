package org.campuslab.report.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * Datos de un evento de reserva del tópico bookings.events, tal como los publica ms-campuslab-bookings
 * (bookingId, resourceId, studentEmail, status, startTime, endTime y los datos del actor). Se leen solo los campos que
 * este servicio necesita; el resto se ignora, así bookings puede agregar campos sin romper a este consumidor.
 *
 * "labId" y "resources" no los envía bookings hoy: son opcionales y, si faltan, se usa el recurso reservado (resourceId).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BookingEventPayload(
        @NotNull(message = "bookingId es obligatorio") @Positive Long bookingId,
        Long resourceId,
        Long labId,
        @NotBlank(message = "status es obligatorio") String status,
        List<BookingResourcePayload> resources) {

    /** Sin laboratorio ni recurso no hay a qué atribuir la métrica: el mensaje es inválido (no se reintenta, va a la DLT). */
    @JsonIgnore
    @AssertTrue(message = "falta resourceId o labId")
    public boolean isLocated() {
        return effectiveLabId() != null;
    }

    /** Las métricas por hora se agrupan por laboratorio; si el evento no lo trae se usa el recurso reservado. */
    public Long effectiveLabId() {
        return labId != null ? labId : resourceId;
    }

    /** Recursos usados por la reserva: la lista explícita, o el único recurso reservado (cantidad 1). */
    public List<BookingResourcePayload> effectiveResources() {
        if (resources != null && !resources.isEmpty()) {
            return resources;
        }
        return resourceId == null ? List.of() : List.of(new BookingResourcePayload(resourceId, 1));
    }
}
