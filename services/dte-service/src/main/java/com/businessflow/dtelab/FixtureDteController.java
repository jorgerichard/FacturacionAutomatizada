package com.businessflow.dtelab;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class FixtureDteController {
    private final FixtureDteAdapter adapter;

    FixtureDteController(FixtureDteAdapter adapter) {
        this.adapter = adapter;
    }

    @GetMapping("/api/health")
    public Map<String, String> health() {
        adapter.verifyAvailable();
        return Map.of("status", "UP", "mode", "fixture", "externalConnectivity", "DISABLED");
    }

    @PostMapping("/internal/dte/mock/submissions")
    public FixtureDteAdapter.Simulation submit(@RequestBody SimulationRequest request) {
        var fixture = request.fixtureOnly();
        return adapter.submit(request.invoiceReference(), fixture != null && fixture.isBoolean() && fixture.booleanValue());
    }

    @GetMapping("/internal/dte/mock/submissions/{invoiceReference}")
    public FixtureDteAdapter.Simulation inspect(@PathVariable String invoiceReference) {
        return adapter.inspect(invoiceReference);
    }

    public record SimulationRequest(String invoiceReference, JsonNode fixtureOnly) { }
}
