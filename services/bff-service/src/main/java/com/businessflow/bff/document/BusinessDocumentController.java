package com.businessflow.bff.document;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeoutException;

@RestController
@RequestMapping("/api")
public class BusinessDocumentController {
    private final WebClient gateway;
    private final BusinessDocumentPdf pdf;

    public BusinessDocumentController(WebClient.Builder builder, BusinessDocumentPdf pdf,
                                      @Value("${businessflow.gateway-url:http://gateway-service:8080}") String gatewayUrl) {
        this.gateway = builder.baseUrl(gatewayUrl).build();
        this.pdf = pdf;
    }

    @GetMapping("/invoices/{id}/pdf")
    public Mono<ResponseEntity<byte[]>> invoice(@PathVariable long id, @RequestHeader(
            name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (id <= 0) {
            return Mono.just(empty(HttpStatus.BAD_REQUEST));
        }
        return download("invoices", Long.toString(id), authorization);
    }

    @GetMapping("/receipts/{id}/pdf")
    public Mono<ResponseEntity<byte[]>> receipt(@PathVariable String id, @RequestHeader(
            name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (!id.matches("[a-zA-Z0-9_-]{1,36}")) {
            return Mono.just(empty(HttpStatus.BAD_REQUEST));
        }
        return download("receipts", id, authorization);
    }

    private Mono<ResponseEntity<byte[]>> download(String resource, String id, String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ") || authorization.length() <= 7) {
            return Mono.just(empty(HttpStatus.UNAUTHORIZED));
        }

        return gateway.get()
                .uri("/api/{resource}/{id}", resource, id)
                .header(HttpHeaders.AUTHORIZATION, authorization)
                .accept(MediaType.APPLICATION_JSON)
                .exchangeToMono(response -> {
                    if (!response.statusCode().is2xxSuccessful()) {
                        return response.releaseBody().thenReturn(empty(response.statusCode()));
                    }
                    if (response.headers().contentType().filter(MediaType.APPLICATION_JSON::isCompatibleWith).isEmpty()) {
                        return response.releaseBody().thenReturn(empty(HttpStatus.BAD_GATEWAY));
                    }
                    return response.bodyToMono(String.class)
                            .map(BusinessDocumentController::decodeDocument)
                            .filter(body -> body.isObject() && id.equals(body.path("id").asText())
                                    && validAmount(resource, body))
                            .switchIfEmpty(Mono.error(new InvalidDocumentResponse()))
                            .flatMap(body -> Mono.fromCallable(() -> attachment(resource, id, body))
                                    .subscribeOn(Schedulers.boundedElastic()));
                })
                .timeout(Duration.ofSeconds(8))
                .onErrorReturn(TimeoutException.class, empty(HttpStatus.GATEWAY_TIMEOUT))
                .onErrorReturn(WebClientRequestException.class, empty(HttpStatus.BAD_GATEWAY))
                .onErrorReturn(org.springframework.core.codec.DecodingException.class, empty(HttpStatus.BAD_GATEWAY))
                .onErrorReturn(InvalidDocumentResponse.class, empty(HttpStatus.BAD_GATEWAY));
    }

    private static JsonNode decodeDocument(String payload) {
        try {
            JsonNode body = DocumentAmount.read(payload);
            if (body == null) throw new InvalidDocumentResponse();
            return body;
        } catch (IOException ex) {
            throw new InvalidDocumentResponse();
        }
    }

    private static boolean validAmount(String resource, JsonNode body) {
        String field = "invoices".equals(resource) ? "total" : "amount";
        // A historical document with no recorded amount keeps its "Sin registro" rendering.
        return !DocumentAmount.hasRecordedAmount(body, field)
                || DocumentAmount.consistentAmount(body, field) != null;
    }

    private ResponseEntity<byte[]> attachment(String resource, String id, JsonNode body) throws IOException {
        boolean invoice = "invoices".equals(resource);
        byte[] document = invoice ? pdf.invoice(body) : pdf.receipt(body);
        String filename = BusinessDocumentPdf.filename(invoice, id, body);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .body(document);
    }

    private static ResponseEntity<byte[]> empty(HttpStatusCode status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).build();
    }

    private static final class InvalidDocumentResponse extends RuntimeException {}
}
