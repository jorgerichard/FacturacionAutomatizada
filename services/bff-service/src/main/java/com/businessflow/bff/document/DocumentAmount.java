package com.businessflow.bff.document;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;

import java.io.IOException;
import java.math.BigDecimal;

/** Shared Gateway boundary for invoice/receipt amounts; never convert via double. */
final class DocumentAmount {
    private static final ObjectReader EXACT_JSON = new ObjectMapper().reader()
            .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private DocumentAmount() {}

    static JsonNode read(String payload) throws IOException {
        return EXACT_JSON.readTree(payload);
    }

    static boolean hasRecordedAmount(JsonNode data, String field) {
        return present(data.path(field)) || present(data.path(field + "Exact"));
    }

    private static boolean present(JsonNode node) {
        return !node.isMissingNode() && !node.isNull();
    }

    // The exact textual projection must agree with the lexical JSON number, when supplied.
    static BigDecimal consistentAmount(JsonNode data, String field) {
        JsonNode number = data.path(field);
        if (!number.isNumber()) return null;
        BigDecimal amount = number.decimalValue();
        JsonNode exact = data.path(field + "Exact");
        if (exact.isMissingNode()) return amount;
        if (!exact.isTextual() || exact.asText().length() > 400
                || !exact.asText().matches("-?[0-9]+(\\.[0-9]+)?")) return null;
        return amount.compareTo(new BigDecimal(exact.asText())) == 0 ? amount : null;
    }
}
