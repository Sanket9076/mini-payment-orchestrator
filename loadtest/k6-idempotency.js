import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

// Concurrent idempotency load test:
// Fires 20 VUs repeatedly using only 5 distinct Idempotency-Keys.
// Verifies that all responses for a given key return 200/201 (or 429 if rate-limited)
// and tracks that each key maps to a single payment ID (zero duplicate payments).

export const options = {
  scenarios: {
    concurrent_idempotency: {
      executor: 'constant-vus',
      vus: 20,
      duration: '20s',
    },
  },
  thresholds: {
    http_req_duration: ['p(95)<500'],
    duplicate_payment_errors: ['count==0'],
  },
};

const duplicateErrors = new Counter('duplicate_payment_errors');
const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const API_KEY = __ENV.API_KEY || 'orch_test_merchant_1';
const RUN_ID = __ENV.RUN_ID || String(Date.now());

// Shared across iterations within each VU to detect if a key ever returns two different IDs
const seenByKey = {};

export default function () {
  const bucket = __ITER % 5;
  const idempKey = `k6-${RUN_ID}-bucket-${bucket}`;

  const payload = JSON.stringify({
    amount: 1999 + bucket,
    currency: 'USD',
    merchantReference: `k6-order-${bucket}`,
    paymentMethodToken: 'tok_visa_4242',
  });

  const params = {
    headers: {
      'Content-Type': 'application/json',
      'X-API-Key': API_KEY,
      'Idempotency-Key': idempKey,
    },
  };

  const res = http.post(`${BASE_URL}/v1/payments`, payload, params);

  const okStatus = check(res, {
    'status is 200, 201, or 429': (r) => r.status === 200 || r.status === 201 || r.status === 429,
  });

  if (okStatus && (res.status === 200 || res.status === 201)) {
    const body = res.json();
    if (seenByKey[idempKey] && seenByKey[idempKey] !== body.id) {
      duplicateErrors.add(1);
    } else {
      seenByKey[idempKey] = body.id;
    }
  }
}
