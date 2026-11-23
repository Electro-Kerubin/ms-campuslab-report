package org.campuslab.report.messaging.consumer;

import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.campuslab.report.dto.BookingEventPayload;
import org.campuslab.report.dto.EventEnvelope;
import org.campuslab.report.messaging.support.EventParser;
import org.campuslab.report.service.KpiReportService;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consume los eventos de reserva (bookings.events) y alimenta los KPIs: reservas por hora y uso de recursos.
 *
 * Es solo la capa de mensajería: interpreta y valida el mensaje ({@link EventParser}) y delega en
 * {@link KpiReportService}, donde vive la lógica.
 *
 * Consumer group "report-group" (spring.kafka.consumer.group-id): las instancias de este servicio comparten el grupo y
 * se reparten las particiones del tópico; audit-group lee el mismo tópico de forma independiente.
 *
 * Errores (ver KafkaConsumerConfig): un mensaje inválido va directo a bookings.events.DLT; una falla transitoria
 * (p. ej. la base de datos) se reintenta con backoff y, si se agota, también va a la DLT.
 */
@Component
@RequiredArgsConstructor
public class BookingEventConsumer {

    private final EventParser parser;
    private final KpiReportService kpiReportService;

    @KafkaListener(topics = "${campuslab.report.bookings-topic}", groupId = "${spring.kafka.consumer.group-id}")
    public void consume(ConsumerRecord<String, String> record) {
        EventEnvelope<BookingEventPayload> envelope = parser.bookingEvent(record);
        kpiReportService.processBookingEvent(envelope.eventId(), envelope.timestamp(), envelope.payload());
    }
}
