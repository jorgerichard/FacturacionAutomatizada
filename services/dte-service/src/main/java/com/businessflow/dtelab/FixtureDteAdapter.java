package com.businessflow.dtelab;

import java.util.LinkedHashMap;
import java.util.Map;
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
    private static final int MAX_FIXTURES = 500;
    private final Map<String, Simulation> simulations = new LinkedHashMap<>();

    FixtureDteAdapter(@Value("${businessflow.dte.provider:disabled}") String provider,
                      @Value("${server.address}") String address) {
        if (!"fixture".equals(provider)) {
            throw new IllegalStateException("DTE_FIXTURE_ONLY: select the fixture provider explicitly");
        }
        if (!LOOPBACK.contains(address)) {
            throw new IllegalStateException("DTE_FIXTURE_LOOPBACK_ONLY: the lab must listen on a loopback address");
        }
    }

    synchronized Simulation submit(String reference, boolean fixtureOnly) {
        if (!fixtureOnly) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        requireSyntheticReference(reference);
        var existing = simulations.get(reference);
        if (existing != null) return existing;
        if (simulations.size() >= MAX_FIXTURES) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        var created = new Simulation(reference, "SIMULADO-" + reference, "SIMULADO",
                "fixture", false);
        simulations.put(reference, created);
        return created;
    }

    synchronized Simulation inspect(String reference) {
        requireSyntheticReference(reference);
        var existing = simulations.get(reference);
        if (existing == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return existing;
    }

    private static void requireSyntheticReference(String reference) {
        if (reference == null || !REFERENCE.matcher(reference).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    record Simulation(String invoiceReference, String simulationId, String status,
                      String mode, boolean officialDocument) { }
}
