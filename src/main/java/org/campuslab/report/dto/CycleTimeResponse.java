package org.campuslab.report.dto;

import java.math.BigDecimal;

/**
 * KPI "tiempo de ciclo": cuánto tarda una reserva desde que se solicita hasta que se devuelve el recurso.
 * Se calcula con los resúmenes que publica ms-campuslab-audit en audit.timeline.
 *
 * @param days             ventana en días contada hacia atrás desde ahora (según el último hecho de cada reserva)
 * @param returned         reservas terminadas con devolución (las únicas que tienen tiempo de ciclo)
 * @param cancelled        reservas canceladas
 * @param inProgress       reservas aún abiertas (solicitada, aprobada, en preparación o en uso)
 * @param avgCycleMinutes  promedio de minutos entre la solicitud y la devolución (null si no hay devoluciones)
 * @param maxCycleMinutes  el ciclo más largo
 */
public record CycleTimeResponse(
        int days,
        long returned,
        long cancelled,
        long inProgress,
        BigDecimal avgCycleMinutes,
        BigDecimal maxCycleMinutes) {
}
