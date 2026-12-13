package com.orchestrator;

import static org.assertj.core.api.Assertions.assertThat;

import com.orchestrator.api.dto.CreatePaymentRequest;
import com.orchestrator.api.dto.CreateRefundRequest;
import com.orchestrator.api.dto.PaymentAttemptResponse;
import com.orchestrator.api.dto.PaymentResponse;
import com.orchestrator.api.dto.RefundResponse;
import com.orchestrator.domain.enums.PaymentStatus;
import com.orchestrator.processor.ProcessorConfig;
import com.orchestrator.processor.ProcessorRegistry;
import com.orchestrator.routing.CircuitBreaker;
import com.orchestrator.routing.CircuitBreakerRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

class OrchestrationIntegrationTest extends IntegrationTestBase {

    private static final String DEV_API_KEY = "orch_test_merchant_1";

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ProcessorRegistry processorRegistry;

    @Autowired
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @BeforeEach
    void resetProcessors() {
        processorRegistry.get("ProcessorA").updateConfig(new ProcessorConfig(1.0, 0, 0, 0.0));
        processorRegistry.get("ProcessorB").updateConfig(new ProcessorConfig(1.0, 0, 0, 0.0));
        processorRegistry.get("ProcessorC").updateConfig(new ProcessorConfig(1.0, 0, 0, 0.0));
    }

    @Test
    void concurrentOverRefundAttemptsNeverExceedCapturedAmount() throws Exception {
        CreatePaymentRequest payReq = new CreatePaymentRequest(1000L, "USD", "ord-refund-conc", "tok_1");
        ResponseEntity<PaymentResponse> payResp = restTemplate.postForEntity(
                "/v1/payments", new HttpEntity<>(payReq, merchantHeaders("pay-" + UUID.randomUUID())),
                PaymentResponse.class);
        assertThat(payResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID paymentId = payResp.getBody().id();
        assertThat(payResp.getBody().status()).isEqualTo(PaymentStatus.SUCCESS);

        int threads = 5;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);

        List<Callable<ResponseEntity<String>>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final String rk = "refund-conc-" + i + "-" + UUID.randomUUID();
            tasks.add(() -> {
                ready.countDown();
                start.await();
                return restTemplate.postForEntity(
                        "/v1/payments/" + paymentId + "/refunds",
                        new HttpEntity<>(new CreateRefundRequest(600L, "concurrent"), merchantHeaders(rk)),
                        String.class);
            });
        }

        List<Future<ResponseEntity<String>>> futures = new ArrayList<>();
        for (Callable<ResponseEntity<String>> task : tasks) {
            futures.add(pool.submit(task));
        }
        ready.await();
        start.countDown();

        int successCount = 0;
        for (Future<ResponseEntity<String>> f : futures) {
            if (f.get().getStatusCode() == HttpStatus.CREATED) {
                successCount++;
            }
        }
        pool.shutdown();

        assertThat(successCount).isEqualTo(1);
        ResponseEntity<PaymentResponse> finalPayment = restTemplate.exchange(
                "/v1/payments/" + paymentId,
                HttpMethod.GET,
                new HttpEntity<>(merchantHeaders(null)),
                PaymentResponse.class);
        assertThat(finalPayment.getBody().refundedAmount()).isEqualTo(600L);
        assertThat(finalPayment.getBody().status()).isEqualTo(PaymentStatus.PARTIALLY_REFUNDED);
    }

    @Test
    void processorFailureFallsBackAndRecordsAttempts() {
        processorRegistry.get("ProcessorA").updateConfig(new ProcessorConfig(0.0, 0, 0, 1.0));
        processorRegistry.get("ProcessorB").updateConfig(new ProcessorConfig(1.0, 0, 0, 0.0));

        CreatePaymentRequest req = new CreatePaymentRequest(2000L, "USD", "ord-fallback", "tok_fb");
        ResponseEntity<PaymentResponse> resp = restTemplate.postForEntity(
                "/v1/payments", new HttpEntity<>(req, merchantHeaders("fb-" + UUID.randomUUID())),
                PaymentResponse.class);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(resp.getBody().status()).isEqualTo(PaymentStatus.SUCCESS);

        ResponseEntity<List<PaymentAttemptResponse>> attempts = restTemplate.exchange(
                "/v1/payments/" + resp.getBody().id() + "/attempts",
                HttpMethod.GET,
                new HttpEntity<>(merchantHeaders(null)),
                new ParameterizedTypeReference<>() {});

        assertThat(attempts.getBody()).isNotEmpty();
        assertThat(attempts.getBody())
                .anySatisfy(a -> assertThat(a.processorName()).isEqualTo(resp.getBody().processorName()));
    }

    @Test
    void circuitBreakerOpensAfterConsecutiveTimeouts() {
        // Force all processors to time out so router attempts each one regardless of prior window scores
        processorRegistry.get("ProcessorA").updateConfig(new ProcessorConfig(0.0, 0, 0, 1.0));
        processorRegistry.get("ProcessorB").updateConfig(new ProcessorConfig(0.0, 0, 0, 1.0));
        processorRegistry.get("ProcessorC").updateConfig(new ProcessorConfig(0.0, 0, 0, 1.0));
        for (int i = 0; i < 4; i++) {
            CreatePaymentRequest req = new CreatePaymentRequest(500L, "USD", "ord-cb-" + i, "tok_cb");
            restTemplate.postForEntity(
                    "/v1/payments",
                    new HttpEntity<>(req, merchantHeaders("cb-" + i + "-" + UUID.randomUUID())),
                    PaymentResponse.class);
        }

        assertThat(circuitBreakerRegistry.get("ProcessorA").getState())
                .isEqualTo(CircuitBreaker.State.OPEN);
    }

    private HttpHeaders merchantHeaders(String idempotencyKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-API-Key", DEV_API_KEY);
        if (idempotencyKey != null) {
            headers.set("Idempotency-Key", idempotencyKey);
        }
        return headers;
    }
}
