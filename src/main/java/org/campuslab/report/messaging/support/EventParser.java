package org.campuslab.report.messaging.support;

import java.util.Set;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.campuslab.report.dto.AuditTimelinePayload;
import org.campuslab.report.dto.BookingEventPayload;
import org.campuslab.report.dto.EventEnvelope;
import org.campuslab.report.exception.InvalidReportEventException;
import org.springframework.stereotype.Component;

/**
 * Convierte el texto de un mensaje de Kafka en un DTO tipado y válido, ANTES de ejecutar cualquier lógica de negocio.
 * Es la primera línea de defensa contra datos basura: un mensaje ilegible, sin envelope o sin los campos obligatorios
 * se rechaza aquí con {@link InvalidReportEventException} (que no se reintenta y va directo a la DLT) en vez de
 * producir un NullPointerException o una violación de restricción más adentro.
 */
@Component
@RequiredArgsConstructor
public class EventParser {

    private final ObjectMapper objectMapper;
    private final Validator validator;

    /** Mensaje de bookings.events. */
    public EventEnvelope<BookingEventPayload> bookingEvent(ConsumerRecord<String, String> record) {
        return parse(record, BookingEventPayload.class);
    }

    /** Mensaje de audit.timeline. */
    public EventEnvelope<AuditTimelinePayload> timeline(ConsumerRecord<String, String> record) {
        return parse(record, AuditTimelinePayload.class);
    }

    private <T> EventEnvelope<T> parse(ConsumerRecord<String, String> record, Class<T> payloadType) {
        String origin = record.topic() + "-" + record.partition() + "@" + record.offset();
        if (record.value() == null || record.value().isBlank()) {
            throw new InvalidReportEventException("Mensaje vacío en " + origin);
        }

        EventEnvelope<T> envelope;
        try {
            JavaType type = objectMapper.getTypeFactory().constructParametricType(EventEnvelope.class, payloadType);
            envelope = objectMapper.readValue(record.value(), type);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw new InvalidReportEventException("JSON ilegible en " + origin, exception);
        }

        if (envelope == null || isBlank(envelope.eventId()) || envelope.timestamp() == null || envelope.payload() == null) {
            throw new InvalidReportEventException("Falta eventId, timestamp o payload en " + origin);
        }

        Set<ConstraintViolation<T>> violations = validator.validate(envelope.payload());
        if (!violations.isEmpty()) {
            String detail = violations.stream()
                    .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                    .sorted()
                    .collect(Collectors.joining("; "));
            throw new InvalidReportEventException("Payload inválido en " + origin + " (" + detail + ")");
        }
        return envelope;
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }
}
