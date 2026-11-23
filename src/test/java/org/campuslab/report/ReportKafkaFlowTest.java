package org.campuslab.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.campuslab.report.config.KafkaConsumerConfig;
import org.campuslab.report.config.KafkaTopicConfig;
import org.campuslab.report.dto.AuditTimelinePayload;
import org.campuslab.report.dto.BookingEventPayload;
import org.campuslab.report.messaging.consumer.AuditTimelineConsumer;
import org.campuslab.report.messaging.consumer.BookingEventConsumer;
import org.campuslab.report.messaging.support.EventParser;
import org.campuslab.report.service.KpiReportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * El flujo de mensajería de report contra un broker Kafka REAL (embebido en la JVM del test, sin Docker) y con el
 * application.yml REAL: dos consumer groups sobre dos tópicos, y qué pasa cuando algo falla (validación, reintentos con
 * backoff y DLT). La base de datos va simulada: aquí se prueba la mensajería.
 *
 * Cada test usa tópicos y grupos propios (sufijo único), así no se cruzan entre sí.
 */
@SpringJUnitConfig
@EmbeddedKafka(partitions = 3, count = 1)
class ReportKafkaFlowTest {

    @Configuration
    static class Empty {
    }

    @Autowired
    private EmbeddedKafkaBroker broker;

    private KpiReportService service;
    private String suffix;
    private String bookingsTopic;
    private String timelineTopic;

    @BeforeEach
    void setUp() {
        service = mock(KpiReportService.class);
        suffix = UUID.randomUUID().toString().substring(0, 8);
        bookingsTopic = "bookings.events.it-" + suffix;
        timelineTopic = "audit.timeline.it-" + suffix;
    }

    // El contexto usa el application.yml de verdad (ConfigDataApplicationContextInitializer); solo se cambia lo que
    // identifica al entorno de prueba: broker, tópicos, grupos y los tiempos de reintento
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class, JacksonAutoConfiguration.class,
                        ValidationAutoConfiguration.class))
                .withUserConfiguration(KafkaConsumerConfig.class, KafkaTopicConfig.class, EventParser.class,
                        BookingEventConsumer.class, AuditTimelineConsumer.class)
                .withBean(KpiReportService.class, () -> service)
                .withPropertyValues(
                        "spring.kafka.bootstrap-servers=" + broker.getBrokersAsString(),
                        "spring.kafka.consumer.group-id=report-it-" + suffix,
                        "campuslab.report.timeline-group=report-timeline-it-" + suffix,
                        "campuslab.report.bookings-topic=" + bookingsTopic,
                        "campuslab.report.timeline-topic=" + timelineTopic,
                        "campuslab.kafka.topics.replicas=1",                        // el broker de prueba tiene 1 nodo
                        "campuslab.report.retry.max-attempts=3",
                        "campuslab.report.retry.initial-interval-ms=100");
    }

    // ---------- Configuración ----------

    @Test
    void laConfiguracionDelClienteDelApplicationYmlEstaActivaConDosConsumerGroups() {
        runner().run(context -> {
            @SuppressWarnings("unchecked")
            ConsumerFactory<String, String> consumers = context.getBean(ConsumerFactory.class);
            Map<String, Object> config = consumers.getConfigurationProperties();
            assertThat(config.get("auto.offset.reset")).isEqualTo("earliest");
            assertThat(String.valueOf(config.get("enable.auto.commit"))).isEqualTo("false");
            assertThat(String.valueOf(config.get("max.poll.records"))).isEqualTo("100");
            assertThat(config.get("partition.assignment.strategy").toString()).contains("CooperativeStickyAssignor");
            assertThat(String.valueOf(config.get("session.timeout.ms"))).isEqualTo("30000");

            var producers = context.getBean(org.springframework.kafka.core.ProducerFactory.class).getConfigurationProperties();
            assertThat(producers.get("acks")).isEqualTo("all");
            assertThat(String.valueOf(producers.get("enable.idempotence"))).isEqualTo("true");

            // un grupo por caso de uso, cada uno con 3 hilos (una partición por hilo)
            var containers = context.getBean(KafkaListenerEndpointRegistry.class).getListenerContainers();
            assertThat(containers).extracting(MessageListenerContainer::getGroupId)
                    .containsExactlyInAnyOrder("report-it-" + suffix, "report-timeline-it-" + suffix);
            assertThat(containers).allSatisfy(container ->
                    assertThat(((ConcurrentMessageListenerContainer<?, ?>) container).getConcurrency()).isEqualTo(3));
        });
    }

    @Test
    void lasDltSeDeclaranConSuRetencionYPoliticaDeLimpieza() {
        runner().run(context -> {
            try (AdminClient admin = AdminClient.create(Map.<String, Object>of("bootstrap.servers", broker.getBrokersAsString()))) {
                await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                        assertThat(admin.describeTopics(List.of("bookings.events.DLT", "audit.timeline.DLT")).allTopicNames().get())
                                .hasSize(2));

                var bookingsDlt = new ConfigResource(ConfigResource.Type.TOPIC, "bookings.events.DLT");
                var timelineDlt = new ConfigResource(ConfigResource.Type.TOPIC, "audit.timeline.DLT");
                var configs = admin.describeConfigs(List.of(bookingsDlt, timelineDlt)).all().get();
                for (ConfigResource dlt : Set.of(bookingsDlt, timelineDlt)) {
                    assertThat(configs.get(dlt).get("cleanup.policy").value()).isEqualTo("delete");
                    assertThat(configs.get(dlt).get("retention.ms").value()).isEqualTo("1209600000");     // 14 días
                    assertThat(configs.get(dlt).get("min.insync.replicas").value()).isEqualTo("1");       // ajustado a 1 réplica
                }
                assertThat(admin.describeTopics(List.of("audit.timeline.DLT")).allTopicNames().get().get("audit.timeline.DLT")
                        .partitions()).hasSize(3);
            }
        });
    }

    // ---------- Flujo feliz: dos tópicos, dos grupos ----------

    @Test
    void cadaTopicoLoProcesaSuConsumidorConElDtoTipado() {
        runner().run(context -> {
            send(bookingsTopic, "7", bookingEvent("ev-b1", 7L, "SOLICITADA"));
            send(timelineTopic, "7", timelineEvent("ev-t1", 7L, "DEVUELTA", 4));

            ArgumentCaptor<BookingEventPayload> booking = ArgumentCaptor.forClass(BookingEventPayload.class);
            verify(service, timeout(40_000)).processBookingEvent(eq("ev-b1"), any(), booking.capture());
            assertThat(booking.getValue().bookingId()).isEqualTo(7L);
            assertThat(booking.getValue().status()).isEqualTo("SOLICITADA");
            assertThat(booking.getValue().effectiveLabId()).isEqualTo(3L);

            ArgumentCaptor<AuditTimelinePayload> timeline = ArgumentCaptor.forClass(AuditTimelinePayload.class);
            verify(service, timeout(40_000)).processTimelineEntry(timeline.capture());
            assertThat(timeline.getValue().bookingId()).isEqualTo(7L);
            assertThat(timeline.getValue().lastStatus()).isEqualTo("DEVUELTA");
            assertThat(timeline.getValue().eventCount()).isEqualTo(4);
        });
    }

    @Test
    void siFallaUnConsumerGroupElOtroSigueProcesandoSusMensajes() {
        doThrow(new IllegalStateException("tabla de ciclos bloqueada")).when(service).processTimelineEntry(any());
        runner().run(context -> {
            send(timelineTopic, "8", timelineEvent("ev-t2", 8L, "APROBADA", 2));
            send(bookingsTopic, "8", bookingEvent("ev-b2", 8L, "APROBADA"));

            // bookings.events se procesa aunque audit.timeline esté fallando y reintentando
            verify(service, timeout(40_000)).processBookingEvent(eq("ev-b2"), any(), any());
            // el timeline agota sus reintentos y va a su propia DLT
            assertThat(firstRecord(timelineTopic + ".DLT").value()).contains("ev-t2");
            verify(service, times(3)).processTimelineEntry(any());
        });
    }

    // ---------- Errores ----------

    @Test
    void unMensajeInvalidoVaDirectoALaDltSinReintentosYElConsumidorSigueConElSiguiente() {
        runner().run(context -> {
            send(bookingsTopic, "9", "{esto no es json");
            send(bookingsTopic, "9", "{\"eventId\":\"ev-sin-booking\",\"timestamp\":1.0,\"payload\":{\"status\":\"APROBADA\",\"resourceId\":3}}");
            send(bookingsTopic, "9", bookingEvent("ev-ok", 9L, "APROBADA"));

            // el evento válido de DESPUÉS se procesa: los malos no bloquean la partición
            verify(service, timeout(40_000)).processBookingEvent(eq("ev-ok"), any(), any());

            List<ConsumerRecord<String, String>> dead = recordsIn(bookingsTopic + ".DLT", Duration.ofSeconds(40), 2);
            assertThat(dead).extracting(ConsumerRecord::value)
                    .anyMatch(value -> value.equals("{esto no es json"))
                    .anyMatch(value -> value.contains("ev-sin-booking"));
            ConsumerRecord<String, String> illegible = dead.stream().filter(r -> r.value().startsWith("{esto")).findFirst().orElseThrow();
            assertThat(header(illegible, "kafka_dlt-original-topic")).isEqualTo(bookingsTopic);
            assertThat(header(illegible, "kafka_dlt-exception-message")).contains("JSON ilegible");
            ConsumerRecord<String, String> incomplete = dead.stream().filter(r -> r.value().contains("ev-sin-booking")).findFirst().orElseThrow();
            assertThat(header(incomplete, "kafka_dlt-exception-message")).contains("bookingId");
            verify(service, times(1)).processBookingEvent(any(), any(), any());          // solo el válido llegó al servicio
        });
    }

    @Test
    void unaFallaTransitoriaSeReintentaConBackoffYAlFinalSeProcesa() {
        doThrow(new IllegalStateException("base de datos caída"))
                .doThrow(new IllegalStateException("base de datos caída"))
                .doNothing()
                .when(service).processBookingEvent(eq("ev-retry"), any(), any());
        runner().run(context -> {
            send(bookingsTopic, "10", bookingEvent("ev-retry", 10L, "APROBADA"));

            verify(service, timeout(40_000).times(3)).processBookingEvent(eq("ev-retry"), any(), any());   // 2 fallos + 1 éxito
            assertThat(recordsIn(bookingsTopic + ".DLT", Duration.ofSeconds(2), 1)).isEmpty();           // nunca llegó a la DLT
        });
    }

    @Test
    void unaFallaPermanenteAgotaLosReintentosYVaALaDltConLaCausaEnLosHeaders() {
        doThrow(new IllegalStateException("base de datos caída")).when(service).processBookingEvent(eq("ev-dead"), any(), any());
        runner().run(context -> {
            String message = bookingEvent("ev-dead", 11L, "APROBADA");
            send(bookingsTopic, "11", message);

            ConsumerRecord<String, String> dead = firstRecord(bookingsTopic + ".DLT");

            assertThat(dead.value()).isEqualTo(message);                                  // el mensaje original, intacto
            assertThat(header(dead, "kafka_dlt-exception-message")).contains("base de datos caída");
            assertThat(header(dead, "kafka_dlt-original-topic")).isEqualTo(bookingsTopic);
            verify(service, times(3)).processBookingEvent(eq("ev-dead"), any(), any());   // max-attempts = 3
        });
    }

    @Test
    void unTimelineInvalidoVaASuDltYNoTocaElServicio() {
        runner().run(context -> {
            send(timelineTopic, "12", "{\"eventId\":\"e\",\"timestamp\":1.0,\"payload\":{\"bookingId\":12}}");   // sin lastStatus ni fechas

            ConsumerRecord<String, String> dead = firstRecord(timelineTopic + ".DLT");

            assertThat(header(dead, "kafka_dlt-exception-message")).contains("lastStatus");
            verify(service, never()).processTimelineEntry(any());
        });
    }

    // ---------- helpers ----------

    /** Mensaje con el mismo formato que serializa ms-campuslab-bookings (timestamp como segundos decimales). */
    private static String bookingEvent(String eventId, long bookingId, String status) {
        return "{\"type\":\"BOOKING_" + status + "\",\"eventId\":\"" + eventId + "\",\"timestamp\":1792384344.653502000,"
                + "\"traceId\":\"" + eventId + "\",\"correlationId\":\"" + eventId + "\",\"payload\":{"
                + "\"bookingId\":" + bookingId + ",\"resourceId\":3,\"studentEmail\":\"alumno@duocuc.cl\",\"status\":\"" + status + "\","
                + "\"startTime\":\"2026-10-20T10:00\",\"endTime\":\"2026-10-20T12:00\",\"actorEmail\":\"tec@duocuc.cl\","
                + "\"actorName\":\"Rodrigo Muñoz\",\"actorRole\":\"TECNICO\",\"clientIp\":\"200.1.2.3\"}}";
    }

    /** Mensaje con el mismo formato que serializa ms-campuslab-audit (instantes en texto ISO-8601). */
    private static String timelineEvent(String eventId, long bookingId, String status, int count) {
        return "{\"type\":\"AUDIT_TIMELINE_UPDATED\",\"eventId\":\"" + eventId + "\",\"timestamp\":\"2026-10-19T12:15:01Z\","
                + "\"traceId\":\"" + eventId + "\",\"correlationId\":\"" + eventId + "\",\"payload\":{"
                + "\"bookingId\":" + bookingId + ",\"resourceId\":3,\"lastEventType\":\"BOOKING_X\",\"lastStatus\":\"" + status + "\","
                + "\"firstEventAt\":\"2026-10-19T10:00:00Z\",\"lastEventAt\":\"2026-10-19T12:15:00Z\",\"eventCount\":" + count + ","
                + "\"lastActorEmail\":\"tec@duocuc.cl\",\"lastActorRole\":\"TECNICO\"}}";
    }

    private void send(String topic, String key, String value) throws Exception {
        Properties props = new Properties();
        props.put("bootstrap.servers", broker.getBrokersAsString());
        props.put("key.serializer", "org.apache.kafka.common.serialization.StringSerializer");
        props.put("value.serializer", "org.apache.kafka.common.serialization.StringSerializer");
        try (var producer = new org.apache.kafka.clients.producer.KafkaProducer<String, String>(props)) {
            producer.send(new org.apache.kafka.clients.producer.ProducerRecord<>(topic, key, value)).get();
        }
    }

    private ConsumerRecord<String, String> firstRecord(String topic) {
        List<ConsumerRecord<String, String>> found = recordsIn(topic, Duration.ofSeconds(40), 1);
        assertThat(found).as("mensajes en %s", topic).isNotEmpty();
        return found.get(0);
    }

    private List<ConsumerRecord<String, String>> recordsIn(String topic, Duration wait, int stopAt) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "reader-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<ConsumerRecord<String, String>> found = new ArrayList<>();
        long deadline = System.nanoTime() + wait.toNanos();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            while (System.nanoTime() < deadline && found.size() < stopAt) {
                consumer.poll(Duration.ofMillis(300)).forEach(found::add);
            }
        }
        return found;
    }

    private static String header(ConsumerRecord<?, ?> record, String name) {
        var header = record.headers().lastHeader(name);
        assertThat(header).as("header %s", name).isNotNull();
        return new String(header.value(), StandardCharsets.UTF_8);
    }
}
