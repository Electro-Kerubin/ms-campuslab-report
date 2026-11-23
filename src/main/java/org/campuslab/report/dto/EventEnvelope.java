package org.campuslab.report.dto;

import java.time.ZonedDateTime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Envelope común de los mensajes del proyecto (CONTEXT.md): type, eventId, timestamp, traceId, correlationId + payload.
 * Lo usan los dos tópicos que consume este servicio: bookings.events (payload {@link BookingEventPayload}) y
 * audit.timeline (payload {@link AuditTimelinePayload}).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EventEnvelope<T>(
        String type,
        String eventId,
        ZonedDateTime timestamp,
        String traceId,
        String correlationId,
        T payload) {
}
