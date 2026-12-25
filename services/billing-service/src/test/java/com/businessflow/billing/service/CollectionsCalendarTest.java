package com.businessflow.billing.service;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CollectionsCalendarTest {
    @Test
    void chileanMonthDoesNotRollOverAtUtcMidnight() {
        var before = CollectionsCalendar.month(Instant.parse("2026-01-01T02:59:59Z"));
        var after = CollectionsCalendar.month(Instant.parse("2026-01-01T03:00:00Z"));
        assertEquals(Instant.parse("2025-12-01T03:00:00Z"), before.from());
        assertEquals(Instant.parse("2026-01-01T03:00:00Z"), before.until());
        assertEquals(before.until(), after.from());
        assertEquals(Instant.parse("2026-02-01T03:00:00Z"), after.until());
    }

    @Test
    void treatsDueTodayAsPendingAndRejectsBadHistoricalDates() {
        LocalDate today = LocalDate.of(2026, 2, 28);
        assertEquals("Pendiente", CollectionsCalendar.status("Pendiente", "28/02/2026", today));
        assertEquals("Vencida", CollectionsCalendar.status("Pendiente", "27/02/2026", today));
        assertEquals("Sin vencimiento válido", CollectionsCalendar.status("Pendiente", "29/02/2026", today));
        assertEquals("Sin vencimiento válido", CollectionsCalendar.status(null, null, today));
        assertEquals("Pagada", CollectionsCalendar.status("Pagada", "27/02/2026", today));
    }
}
