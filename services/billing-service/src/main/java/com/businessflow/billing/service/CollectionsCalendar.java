package com.businessflow.billing.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;

final class CollectionsCalendar {
    private static final ZoneId CHILE = ZoneId.of("America/Santiago");
    static final DateTimeFormatter DUE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/uuuu")
            .withResolverStyle(ResolverStyle.STRICT);

    static LocalDate day(Instant reference) {
        return reference.atZone(CHILE).toLocalDate();
    }

    static MonthBounds month(Instant reference) {
        LocalDate start = day(reference).withDayOfMonth(1);
        return new MonthBounds(start.atStartOfDay(CHILE).toInstant(),
                start.plusMonths(1).atStartOfDay(CHILE).toInstant());
    }

    static String status(String paymentStatus, String dueDate, LocalDate today) {
        if ("Pagada".equals(paymentStatus)) return "Pagada";
        if (dueDate != null) {
            try {
                return LocalDate.parse(dueDate, DUE_FORMAT).isBefore(today) ? "Vencida" : "Pendiente";
            } catch (DateTimeParseException ignored) {
                // An invalid or missing historical date cannot justify an overdue label.
            }
        }
        return "Sin vencimiento válido";
    }

    record MonthBounds(Instant from, Instant until) {}
    private CollectionsCalendar() {}
}
