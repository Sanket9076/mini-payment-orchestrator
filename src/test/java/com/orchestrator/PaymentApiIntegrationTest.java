package com.orchestrator;

import static org.assertj.core.api.Assertions.assertThat;

import com.orchestrator.api.dto.CreatePaymentRequest;
import com.orchestrator.api.dto.ErrorResponse;
import com.orchestrator.api.dto.PaymentResponse;
import com.orchestrator.domain.enums.PaymentStatus;
import com.orchestrator.repository.PaymentRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

class PaymentApiIntegrationTest extends IntegrationTestBase {

    private static final String DEV_API_KEY = "orch_test_merchant_1";

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private PaymentRepository paymentRepository;

    @Test
    void unauthenticatedRequestReturns401WithErrorFormat() {
        CreatePaymentRequest req = new CreatePaymentRequest(1000L, "USD", "ref-unauth", "tok_123");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", UUID.randomUUID().toString());

        ResponseEntity<ErrorResponse> response = restTemplate.postForEntity(
                "/v1/payments", new HttpEntity<>(req, headers), ErrorResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("UNAUTHORIZED");
        assertThat(response.getBody().requestId()).isNotBlank();
    }

    @Test
    void missingIdempotencyKeyReturns400() {
        CreatePaymentRequest req = new CreatePaymentRequest(1000L, "USD", "ref-no-key", "tok_123");
        HttpHeaders headers = authHeaders(null);

        ResponseEntity<ErrorResponse> response = restTemplate.postForEntity(
                "/v1/payments", new HttpEntity<>(req, headers), ErrorResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("MISSING_HEADER");
    }

    @Test
    void idempotentReplayAndPayloadMismatchAndGetPayment() {
        String idempKey = "idemp-" + UUID.randomUUID();
        CreatePaymentRequest req = new CreatePaymentRequest(2599L, "USD", "order-100", "tok_visa_4242");

        // 1. First request -> 201 Created
        ResponseEntity<PaymentResponse> first = restTemplate.postForEntity(
                "/v1/payments", new HttpEntity<>(req, authHeaders(idempKey)), PaymentResponse.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(first.getHeaders().getFirst("X-Idempotent-Replayed")).isEqualTo("false");
        PaymentResponse created = first.getBody();
        assertThat(created).isNotNull();
        assertThat(created.amount()).isEqualTo(2599L);
        assertThat(created.currency()).isEqualTo("USD");
        assertThat(created.status()).isIn(PaymentStatus.SUCCESS, PaymentStatus.FAILED);

        // 2. Same key + same payload -> 200 OK, same ID
        ResponseEntity<PaymentResponse> replay = restTemplate.postForEntity(
                "/v1/payments", new HttpEntity<>(req, authHeaders(idempKey)), PaymentResponse.class);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replay.getHeaders().getFirst("X-Idempotent-Replayed")).isEqualTo("true");
        assertThat(replay.getBody()).isNotNull();
        assertThat(replay.getBody().id()).isEqualTo(created.id());

        // 3. Same key + different payload -> 422 Unprocessable Entity
        CreatePaymentRequest modified = new CreatePaymentRequest(3000L, "USD", "order-100", "tok_visa_4242");
        ResponseEntity<ErrorResponse> conflict = restTemplate.postForEntity(
                "/v1/payments", new HttpEntity<>(modified, authHeaders(idempKey)), ErrorResponse.class);
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(conflict.getBody()).isNotNull();
        assertThat(conflict.getBody().code()).isEqualTo("IDEMPOTENCY_CONFLICT");

        // 4. GET /v1/payments/{id}
        ResponseEntity<PaymentResponse> fetched = restTemplate.exchange(
                "/v1/payments/" + created.id(),
                HttpMethod.GET,
                new HttpEntity<>(authHeaders(null)),
                PaymentResponse.class);
        assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(fetched.getBody()).isNotNull();
        assertThat(fetched.getBody().id()).isEqualTo(created.id());
    }

    @Test
    void concurrentDuplicateRequestsCreateExactlyOnePayment() throws Exception {
        String idempKey = "concurrent-" + UUID.randomUUID();
        CreatePaymentRequest req = new CreatePaymentRequest(5000L, "INR", "order-conc-1", "tok_upi_999");

        int threads = 10;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);

        List<Callable<ResponseEntity<PaymentResponse>>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> {
                ready.countDown();
                start.await();
                return restTemplate.postForEntity(
                        "/v1/payments", new HttpEntity<>(req, authHeaders(idempKey)), PaymentResponse.class);
            });
        }

        List<Future<ResponseEntity<PaymentResponse>>> futures = new ArrayList<>();
        for (Callable<ResponseEntity<PaymentResponse>> task : tasks) {
            futures.add(pool.submit(task));
        }

        ready.await();
        start.countDown();

        Set<UUID> returnedIds = new java.util.HashSet<>();
        int createdCount = 0;
        for (Future<ResponseEntity<PaymentResponse>> future : futures) {
            ResponseEntity<PaymentResponse> resp = future.get();
            assertThat(resp.getStatusCode()).isIn(HttpStatus.CREATED, HttpStatus.OK);
            assertThat(resp.getBody()).isNotNull();
            returnedIds.add(resp.getBody().id());
            if (resp.getStatusCode() == HttpStatus.CREATED) {
                createdCount++;
            }
        }
        pool.shutdown();

        assertThat(returnedIds).hasSize(1);
        assertThat(createdCount).isEqualTo(1);
        long dbCount = paymentRepository.findAll().stream()
                .filter(p -> p.getIdempotencyKey().equals(idempKey))
                .count();
        assertThat(dbCount).isEqualTo(1);
    }

    private HttpHeaders authHeaders(String idempotencyKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-API-Key", DEV_API_KEY);
        if (idempotencyKey != null) {
            headers.set("Idempotency-Key", idempotencyKey);
        }
        return headers;
    }
}
