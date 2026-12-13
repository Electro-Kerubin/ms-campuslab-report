-- Uso de recursos: un uso por reserva, contado cuando pasa a EN_USO, agrupado por día de Chile.
--
-- Hasta ahora cada cambio de estado (SOLICITADA, APROBADA, EN_PREPARACION, EN_USO, DEVUELTA...) volvía a sumar las
-- unidades del recurso, así que una reserva que recorría todo el flujo contaba 5 veces; y los días se cortaban en UTC.
-- Se recalcula todo desde booking_event_facts, que guarda cada evento recibido de Kafka.

DELETE FROM resource_usage_metrics;

INSERT INTO resource_usage_metrics (resource_id, period_start, period_end, usage_count, total_duration_minutes)
SELECT resource_id,
       day_start,
       day_start + INTERVAL '1 day',
       SUM(quantity),
       0
FROM (
    -- Una fila por reserva y recurso (por si llegara más de un EN_USO de la misma reserva): el primero
    SELECT DISTINCT ON (f.booking_id, r.resource_id)
           r.resource_id,
           r.quantity,
           (date_trunc('day', f.occurred_at AT TIME ZONE 'America/Santiago') AT TIME ZONE 'America/Santiago') AS day_start
    FROM booking_event_facts f
    JOIN booking_event_resources r ON r.booking_event_fact_id = f.id
    WHERE f.status = 'EN_USO'
    ORDER BY f.booking_id, r.resource_id, f.occurred_at
) usos
GROUP BY resource_id, day_start;
