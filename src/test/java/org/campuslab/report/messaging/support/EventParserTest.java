package org.campuslab.report.messaging.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneOffset;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.campuslab.report.dto.AuditTimelinePayload;
import org.campuslab.report.dto.BookingEventPayload;
import org.campuslab.report.dto.EventEnvelope;
import org.campuslab.report.exception.InvalidReportEventException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

/** Interpreta y valida los mensajes de Kafka tal como los publican bookings (bookings.events) y audit (audit.timeline). */
class EventParserTest {

    /** Mensaje REAL: salida del JsonSerializer de ms-campuslab-bookings (timestamp como segundos decimales). */
    private static final String BOOKINGS_WIRE_FORMAT = """
            {"type":"BOOKING_APROBADA","eventId":"4d08738a-65c7-403b-a30a-caafffce2d71","timestamp":1792384344.653502000,
             "traceId":"trace-1","correlationId":"trace-1",
             "payload":{"bookingId":7,"resourceId":3,"studentEmail":"alumno@duocuc.cl","status":"APROBADA",
             "startTime":"2026-10-20T10:00","endTime":"2026-10-20T12:00","actorEmail":"tec@duocuc.cl",
             "actorName":"Rodrigo Muñoz","actorRole":"TECNICO","clientIp":"200.1.2.3"}}""";

    /** Mensaje REAL: salida de ms-campuslab-audit (instantes como texto ISO-8601). */
    private static final String TIMELINE_WIRE_FORMAT = """
            {"type":"AUDIT_TIMELINE_UPDATED","eventId":"e-77","timestamp":"2026-10-19T12:15:01.123456Z",
             "traceId":"trace-1","correlationId":"trace-1",
             "payload":{"bookingId":7,"resourceId":3,"lastEventType":"BOOKING_RETURNED","lastStatus":"DEVUELTA",
             "firstEventAt":"2026-10-19T10:00:00Z","lastEventAt":"2026-10-19T12:15:00Z","eventCount":4,
             "lastActorEmail":"tec@duocuc.cl","lastActorRole":"TECNICO"}}""";

    // El mismo ObjectMapper que arma Spring Boot y el validador real de Bean Validation
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
    private final EventParser parser = new EventParser(Jackson2ObjectMapperBuilder.json().build(), validator);

    private static ConsumerRecord<String, String> record(String topic, String value) {
        return new ConsumerRecord<>(topic, 1, 5L, "7", value);
    }

    // ---------- bookings.events ----------

    @Test
    void interpretaElMensajeRealDeBookings() {
        EventEnvelope<BookingEventPayload> envelope = parser.bookingEvent(record("bookings.events", BOOKINGS_WIRE_FORMAT));

        assertThat(envelope.eventId()).isEqualTo("4d08738a-65c7-403b-a30a-caafffce2d71");
        assertThat(envelope.type()).isEqualTo("BOOKING_APROBADA");
        assertThat(envelope.traceId()).isEqualTo("trace-1");
        assertThat(envelope.timestamp().toInstant()).isEqualTo(Instant.ofEpochSecond(1792384344L, 653_502_000));
        assertThat(envelope.payload().bookingId()).isEqualTo(7L);
        assertThat(envelope.payload().resourceId()).isEqualTo(3L);
        assertThat(envelope.payload().status()).isEqualTo("APROBADA");
    }

    @Test
    void bookingsNoEnviaLabIdNiResourcesAsiQueSeUsaElRecursoReservado() {
        BookingEventPayload payload = parser.bookingEvent(record("bookings.events", BOOKINGS_WIRE_FORMAT)).payload();

        assertThat(payload.labId()).isNull();
        assertThat(payload.effectiveLabId()).isEqualTo(3L);
        assertThat(payload.effectiveResources()).singleElement().satisfies(resource -> {
            assertThat(resource.resourceId()).isEqualTo(3L);
            assertThat(resource.effectiveQuantity()).isEqualTo(1);
        });
    }

    @Test
    void siElEventoTraeLabIdYRecursosExplicitosSeRespetan() {
        BookingEventPayload payload = parser.bookingEvent(record("bookings.events", """
                {"eventId":"e1","timestamp":"2026-10-19T03:15:00Z","payload":{"bookingId":1,"labId":9,"status":"SOLICITADA",
                 "resources":[{"resourceId":4,"quantity":2},{"resourceId":5}]}}""")).payload();

        assertThat(payload.effectiveLabId()).isEqualTo(9L);
        assertThat(payload.effectiveResources()).hasSize(2);
        assertThat(payload.effectiveResources().get(0).effectiveQuantity()).isEqualTo(2);
        assertThat(payload.effectiveResources().get(1).effectiveQuantity()).isEqualTo(1);
    }

    @Test
    void ignoraCamposNuevosQueAunNoConoce() {
        EventEnvelope<BookingEventPayload> envelope = parser.bookingEvent(record("bookings.events", """
                {"eventId":"e2","timestamp":1.0,"campoNuevo":true,"payload":{"bookingId":1,"resourceId":2,"status":"APROBADA","otro":"x"}}"""));

        assertThat(envelope.payload().status()).isEqualTo("APROBADA");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{esto no es json",                                                                        // ilegible
            "[1,2,3]",                                                                                 // no es un objeto
            "{\"timestamp\":1.0,\"payload\":{\"bookingId\":1,\"resourceId\":2,\"status\":\"X\"}}",       // sin eventId
            "{\"eventId\":\"e\",\"payload\":{\"bookingId\":1,\"resourceId\":2,\"status\":\"X\"}}",       // sin timestamp
            "{\"eventId\":\"e\",\"timestamp\":1.0}",                                                   // sin payload
            "{\"eventId\":\"e\",\"timestamp\":1.0,\"payload\":{\"resourceId\":2,\"status\":\"X\"}}",     // sin bookingId
            "{\"eventId\":\"e\",\"timestamp\":1.0,\"payload\":{\"bookingId\":-4,\"resourceId\":2,\"status\":\"X\"}}", // bookingId negativo
            "{\"eventId\":\"e\",\"timestamp\":1.0,\"payload\":{\"bookingId\":1,\"resourceId\":2}}",       // sin status
            "{\"eventId\":\"e\",\"timestamp\":1.0,\"payload\":{\"bookingId\":1,\"resourceId\":2,\"status\":\" \"}}", // status vacío
            "{\"eventId\":\"e\",\"timestamp\":1.0,\"payload\":{\"bookingId\":1,\"status\":\"X\"}}",       // sin lab ni recurso
            "{\"eventId\":\" \",\"timestamp\":1.0,\"payload\":{\"bookingId\":1,\"resourceId\":2,\"status\":\"X\"}}", // eventId en blanco
            "{\"eventId\":\"e\",\"timestamp\":\"ayer\",\"payload\":{\"bookingId\":1,\"resourceId\":2,\"status\":\"X\"}}" // fecha inválida
    })
    void losMensajesInvalidosSeRechazanConUnaExcepcionQueNoSeReintenta(String value) {
        assertThatThrownBy(() -> parser.bookingEvent(record("bookings.events", value)))
                .isInstanceOf(InvalidReportEventException.class)
                .hasMessageContaining("bookings.events-1@5");
    }

    @Test
    void unMensajeNuloOEnBlancoSeRechaza() {
        assertThatThrownBy(() -> parser.bookingEvent(record("bookings.events", null)))
                .isInstanceOf(InvalidReportEventException.class).hasMessageContaining("vacío");
        assertThatThrownBy(() -> parser.bookingEvent(record("bookings.events", "   ")))
                .isInstanceOf(InvalidReportEventException.class);
    }

    @Test
    void elMensajeDeErrorListaLosCamposInvalidos() {
        assertThatThrownBy(() -> parser.bookingEvent(record("bookings.events",
                "{\"eventId\":\"e\",\"timestamp\":1.0,\"payload\":{\"resourceId\":2}}")))
                .isInstanceOf(InvalidReportEventException.class)
                .hasMessageContaining("bookingId: bookingId es obligatorio")
                .hasMessageContaining("status: status es obligatorio");
    }

    // ---------- audit.timeline ----------

    @Test
    void interpretaElMensajeRealDeAudit() {
        EventEnvelope<AuditTimelinePayload> envelope = parser.timeline(record("audit.timeline", TIMELINE_WIRE_FORMAT));

        assertThat(envelope.type()).isEqualTo("AUDIT_TIMELINE_UPDATED");
        AuditTimelinePayload payload = envelope.payload();
        assertThat(payload.bookingId()).isEqualTo(7L);
        assertThat(payload.lastStatus()).isEqualTo("DEVUELTA");
        assertThat(payload.eventCount()).isEqualTo(4);
        assertThat(payload.firstEventAt().withZoneSameInstant(ZoneOffset.UTC).toString()).isEqualTo("2026-10-19T10:00Z");
        assertThat(payload.lastEventAt().toInstant()).isEqualTo(Instant.parse("2026-10-19T12:15:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{esto no es json",
            "{\"eventId\":\"e\",\"timestamp\":1.0,\"payload\":{\"lastStatus\":\"X\",\"firstEventAt\":\"2026-10-19T10:00:00Z\",\"lastEventAt\":\"2026-10-19T10:00:00Z\"}}",   // sin bookingId
            "{\"eventId\":\"e\",\"timestamp\":1.0,\"payload\":{\"bookingId\":1,\"firstEventAt\":\"2026-10-19T10:00:00Z\",\"lastEventAt\":\"2026-10-19T10:00:00Z\"}}",         // sin lastStatus
            "{\"eventId\":\"e\",\"timestamp\":1.0,\"payload\":{\"bookingId\":1,\"lastStatus\":\"X\",\"lastEventAt\":\"2026-10-19T10:00:00Z\"}}",                              // sin firstEventAt
            "{\"eventId\":\"e\",\"timestamp\":1.0,\"payload\":{\"bookingId\":1,\"lastStatus\":\"X\",\"firstEventAt\":\"2026-10-19T10:00:00Z\"}}"                              // sin lastEventAt
    })
    void unTimelineInvalidoSeRechaza(String value) {
        assertThatThrownBy(() -> parser.timeline(record("audit.timeline", value)))
                .isInstanceOf(InvalidReportEventException.class)
                .hasMessageContaining("audit.timeline-1@5");
    }
}
