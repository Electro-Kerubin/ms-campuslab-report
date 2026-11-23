package org.campuslab.report.messaging.consumer;

import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.campuslab.report.dto.AuditTimelinePayload;
import org.campuslab.report.dto.EventEnvelope;
import org.campuslab.report.messaging.support.EventParser;
import org.campuslab.report.service.KpiReportService;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consume el resumen del timeline de cada reserva (audit.timeline, que publica ms-campuslab-audit) y alimenta el KPI de
 * tiempo de ciclo.
 *
 * Es un grupo aparte ("report-timeline-group"): lee un tópico distinto al de {@link BookingEventConsumer} y avanza a su
 * propio ritmo; si falla uno, el otro sigue. El tópico es "compact,delete": un grupo nuevo (o un reinicio de offsets) recibe
 * el último resumen de cada reserva, así este servicio puede reconstruir el KPI sin consultar a audit.
 *
 * Solo la capa de mensajería: interpreta y valida, y delega en {@link KpiReportService}.
 */
@Component
@RequiredArgsConstructor
public class AuditTimelineConsumer {

    private final EventParser parser;
    private final KpiReportService kpiReportService;

    @KafkaListener(topics = "${campuslab.report.timeline-topic}", groupId = "${campuslab.report.timeline-group}")
    public void consume(ConsumerRecord<String, String> record) {
        EventEnvelope<AuditTimelinePayload> envelope = parser.timeline(record);
        kpiReportService.processTimelineEntry(envelope.payload());
    }
}
