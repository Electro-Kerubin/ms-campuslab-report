package org.campuslab.report.domain.repository;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import org.campuslab.report.domain.model.BookingCycleMetric;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface BookingCycleMetricRepository extends JpaRepository<BookingCycleMetric, Long> {

    /** Una fila por reserva: el consumidor de audit.timeline actualiza la existente en vez de duplicarla. */
    Optional<BookingCycleMetric> findByBookingId(Long bookingId);

    List<BookingCycleMetric> findByLastEventAtAfter(ZonedDateTime since);

    /** Reservas cuyo último hecho cae en [from, to). */
    List<BookingCycleMetric> findByLastEventAtGreaterThanEqualAndLastEventAtLessThan(ZonedDateTime from, ZonedDateTime to);
}
