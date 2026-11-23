package org.campuslab.report.config;

import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Tópicos Kafka que este servicio posee y cómo se administran (prefijo campuslab.kafka.topics en application.yml).
 * Es la única fuente de estos nombres y parámetros.
 *
 * Este servicio solo CONSUME bookings.events (de bookings) y audit.timeline (de audit); es dueño de las DLT de ambos:
 * <pre>
 *  tópico               particiones  réplicas  cleanup  retención  por qué
 *  bookings.events.DLT  3            3         delete   14 días    eventos de reserva que este servicio no pudo procesar
 *  audit.timeline.DLT   3            3         delete   14 días    resúmenes de timeline que no pudo procesar
 * </pre>
 */
@Validated
@ConfigurationProperties(prefix = "campuslab.kafka.topics")
public record KafkaTopicsProperties(
        /** Copias de cada partición. 3 en el clúster del proyecto; 1 en el Kafka de desarrollo de un solo broker. */
        @Min(1) @DefaultValue("3") short replicas,
        /** Réplicas que deben confirmar una escritura con acks=all. Nunca supera a "replicas". */
        @Min(1) @DefaultValue("2") short minInsyncReplicas,
        @Valid @NotNull TopicSpec bookingsEventsDlt,
        @Valid @NotNull TopicSpec auditTimelineDlt
) {

    /** Un tópico: nombre, paralelismo máximo (particiones), cuánto se conserva y configuraciones adicionales. */
    public record TopicSpec(
            @NotBlank String name,
            @Min(1) int partitions,
            @NotBlank @Pattern(regexp = "delete|compact|compact,delete", message = "cleanupPolicy: delete, compact o compact,delete")
            String cleanupPolicy,
            @NotNull @Min(-1) Long retentionMs,
            @DefaultValue Map<String, String> extra
    ) {
    }

    /** min.insync.replicas efectivo: con 1 réplica no puede exigirse 2 (ningún productor con acks=all podría escribir). */
    public short effectiveMinInsyncReplicas() {
        return (short) Math.min(minInsyncReplicas, replicas);
    }
}
