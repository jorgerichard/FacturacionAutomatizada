package com.businessflow.dtelab;

import java.sql.SQLException;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
final class FixtureDteAdapter {
    private static final Pattern REFERENCE = Pattern.compile("BF-FIXTURE-[A-Z0-9]{1,32}");
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");
    private final FixtureDteStore store;

    FixtureDteAdapter(@Value("${businessflow.dte.provider:disabled}") String provider,
                      @Value("${server.address}") String address,
                      @Value("${businessflow.dte.store:}") String databasePath) {
        if (!"fixture".equals(provider)) {
            throw new IllegalStateException("DTE_FIXTURE_ONLY: select the fixture provider explicitly");
        }
        if (!LOOPBACK.contains(address)) {
            throw new IllegalStateException("DTE_FIXTURE_LOOPBACK_ONLY: the lab must listen on a loopback address");
        }
        store = new FixtureDteStore(databasePath);
    }

    void verifyAvailable() {
        try {
            store.verifyAvailable();
        } catch (SQLException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    Simulation submit(String reference, boolean fixtureOnly) {
        if (!fixtureOnly) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        requireSyntheticReference(reference);
        try {
            if (!store.submit(reference)) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            return simulation(reference);
        } catch (SQLException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    Simulation inspect(String reference) {
        requireSyntheticReference(reference);
        try {
            if (!store.exists(reference)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            return simulation(reference);
        } catch (SQLException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    private static Simulation simulation(String reference) {
        return new Simulation(reference, "SIMULADO-" + reference, "SIMULADO", "fixture", false);
    }

    private static void requireSyntheticReference(String reference) {
        if (reference == null || !REFERENCE.matcher(reference).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    record Simulation(String invoiceReference, String simulationId, String status,
                      String mode, boolean officialDocument) { }
}
