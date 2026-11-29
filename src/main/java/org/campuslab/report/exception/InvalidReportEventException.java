package org.campuslab.report.exception;

/**
 * El mensaje de Kafka no se puede convertir en un evento válido (JSON ilegible, falta un campo obligatorio, estado
 * desconocido). Reintentarlo no lo arregla: va directo a la DLT.
 */
public class InvalidReportEventException extends RuntimeException {

    public InvalidReportEventException(String message) {
        super(message);
    }

    public InvalidReportEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
