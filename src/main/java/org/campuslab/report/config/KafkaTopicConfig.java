package org.campuslab.report.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.campuslab.report.config.KafkaTopicsProperties.TopicSpec;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Declara los tópicos de los que este servicio es dueño (las DLT de lo que consume), con sus particiones, réplicas y
 * configuración. Spring Boot (KafkaAdmin) los crea al arrancar si no existen; si ya existen no los toca (no pisa lo que
 * haya ajustado el administrador de Kafka) y, si hay menos particiones que las declaradas, agrega las que faltan.
 *
 * Los parámetros de administración, y por qué:
 *  - cleanup.policy=delete, retention 14 días: los mensajes fallidos se conservan dos semanas para analizar la causa
 *    (los headers kafka_dlt-* la traen) y reprocesarlos una vez corregido el problema.
 *  - 3 particiones (paralelismo), 3 réplicas y min.insync.replicas=2: con acks=all, una escritura confirmada no se
 *    pierde aunque caiga un broker; un mensaje fallido es justo el que no se puede perder.
 *
 * El clúster de campuslab-infra desactiva la creación automática de tópicos: sin esta declaración (o sin el administrador
 * de Kafka / los scripts de infra) las DLT no existirían y un mensaje fallido no tendría adónde ir.
 */
@Configuration
@EnableConfigurationProperties(KafkaTopicsProperties.class)
public class KafkaTopicConfig {

    @Bean
    public NewTopic bookingsEventsDltTopic(KafkaTopicsProperties topics) {
        return build(topics.bookingsEventsDlt(), topics);
    }

    @Bean
    public NewTopic auditTimelineDltTopic(KafkaTopicsProperties topics) {
        return build(topics.auditTimelineDlt(), topics);
    }

    private static NewTopic build(TopicSpec spec, KafkaTopicsProperties topics) {
        TopicBuilder builder = TopicBuilder.name(spec.name())
                .partitions(spec.partitions())
                .replicas(topics.replicas())
                .config("cleanup.policy", spec.cleanupPolicy())
                .config("retention.ms", String.valueOf(spec.retentionMs()))
                .config("min.insync.replicas", String.valueOf(topics.effectiveMinInsyncReplicas()));
        spec.extra().forEach(builder::config);
        return builder.build();
    }
}
