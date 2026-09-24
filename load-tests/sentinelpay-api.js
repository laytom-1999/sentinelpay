import http from 'k6/http';
import { check } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const MERCHANT_TOKEN =
  __ENV.MERCHANT_TOKEN || 'sentinelpay-local-merchant-token-v1';
const DURATION = __ENV.DURATION || '60s';
const CREATE_RATE = Number.parseInt(__ENV.CREATE_RATE || '10', 10);
const STATUS_RATE = Number.parseInt(__ENV.STATUS_RATE || '30', 10);
const TIMELINE_RATE = Number.parseInt(__ENV.TIMELINE_RATE || '30', 10);

const paymentBody = JSON.stringify({
  chainId: 31337,
  tokenAddress: __ENV.TOKEN_ADDRESS || '0x1111111111111111111111111111111111111111',
  tokenDecimals: 6,
  amountAtomic: '12500000',
  recipient: __ENV.RECIPIENT || '0x2222222222222222222222222222222222222222',
});

export const options = {
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max', 'count'],
  scenarios: {
    create_payments: arrivalScenario('createPayment', CREATE_RATE),
    read_payment_status: arrivalScenario('readPaymentStatus', STATUS_RATE),
    read_payment_timeline: arrivalScenario('readPaymentTimeline', TIMELINE_RATE),
  },
  thresholds: {
    checks: ['rate>0.99'],
    'http_req_failed{endpoint:create}': ['rate<0.01'],
    'http_req_failed{endpoint:status}': ['rate<0.01'],
    'http_req_failed{endpoint:timeline}': ['rate<0.01'],
    'http_req_duration{endpoint:create}': ['p(95)<500'],
    'http_req_duration{endpoint:status}': ['p(95)<250'],
    'http_req_duration{endpoint:timeline}': ['p(95)<250'],
  },
};

function arrivalScenario(exec, rate) {
  return {
    executor: 'constant-arrival-rate',
    exec,
    rate,
    timeUnit: '1s',
    duration: DURATION,
    preAllocatedVUs: Math.max(10, rate),
    maxVUs: Math.max(50, rate * 4),
  };
}

function headers(idempotencyKey) {
  const values = {
    Authorization: `Bearer ${MERCHANT_TOKEN}`,
    'Content-Type': 'application/json',
  };
  if (idempotencyKey) {
    values['Idempotency-Key'] = idempotencyKey;
  }
  return values;
}

function createSeedPayment() {
  const key = `perf-seed-${Date.now()}-${Math.random()}`;
  const response = http.post(`${BASE_URL}/api/v1/payments`, paymentBody, {
    headers: headers(key),
    tags: { endpoint: 'setup' },
  });
  if (response.status !== 201) {
    throw new Error(`Seed payment creation failed: HTTP ${response.status} ${response.body}`);
  }
  return response.json('id');
}

export function setup() {
  return { paymentId: createSeedPayment() };
}

export function createPayment() {
  const key = `perf-create-${__VU}-${__ITER}-${Date.now()}`;
  const response = http.post(`${BASE_URL}/api/v1/payments`, paymentBody, {
    headers: headers(key),
    tags: { endpoint: 'create' },
  });
  check(response, {
    'create returns 201': (result) => result.status === 201,
    'create returns a payment id': (result) => Boolean(result.json('id')),
  });
}

export function readPaymentStatus(data) {
  const response = http.get(`${BASE_URL}/api/v1/payments/${data.paymentId}`, {
    headers: headers(),
    tags: { endpoint: 'status' },
  });
  check(response, {
    'status returns 200': (result) => result.status === 200,
    'status remains CREATED': (result) => result.json('status') === 'CREATED',
  });
}

export function readPaymentTimeline(data) {
  const response = http.get(
    `${BASE_URL}/api/v1/payments/${data.paymentId}/timeline`,
    {
      headers: headers(),
      tags: { endpoint: 'timeline' },
    },
  );
  check(response, {
    'timeline returns 200': (result) => result.status === 200,
    'timeline contains creation evidence': (result) =>
      Array.isArray(result.json()) && result.json().length >= 1,
  });
}
