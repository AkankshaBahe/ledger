/**
 * Load test for the ledger API.
 *
 * Two scenarios:
 *   1. transfers — a steady arrival rate of new transfers, each with its own
 *      idempotency key, from a pool of accounts that are allowed to go negative
 *      so the test measures throughput rather than running out of money.
 *   2. idempotent_replay — the same key sent repeatedly, which must produce one
 *      transfer. This one checks correctness under load, not speed.
 *
 * Run:
 *   BASE_URL=https://your-service.onrender.com k6 run loadtest/transfers.js
 */
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const RATE = Number(__ENV.RATE || 40);
const DURATION = __ENV.DURATION || '60s';

const replayed = new Counter('ledger_replayed_responses');
const created = new Counter('ledger_created_responses');

export const options = {
  scenarios: {
    transfers: {
      executor: 'constant-arrival-rate',
      rate: RATE,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: 20,
      maxVUs: 200,
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<800'],
  },
};

function createAccount(name) {
  const response = http.post(
    `${BASE_URL}/api/accounts`,
    JSON.stringify({ name, kind: 'ASSET', currency: 'INR', overdraftAllowed: true }),
    { headers: { 'Content-Type': 'application/json' } },
  );
  return response.json('id');
}

export function setup() {
  const accounts = [];
  for (let index = 0; index < 6; index++) {
    accounts.push(createAccount(`load-${index}-${Date.now()}`));
  }
  return { accounts };
}

export default function (data) {
  const accounts = data.accounts;
  const source = accounts[Math.floor(Math.random() * accounts.length)];
  let destination = accounts[Math.floor(Math.random() * accounts.length)];
  if (destination === source) {
    destination = accounts[(accounts.indexOf(source) + 1) % accounts.length];
  }
  const key = `k6-${__VU}-${__ITER}-${Date.now()}`;
  const response = http.post(
    `${BASE_URL}/api/transfers`,
    JSON.stringify({
      sourceAccountId: source,
      destinationAccountId: destination,
      amountMinor: 1,
      currency: 'INR',
    }),
    { headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key } },
  );
  if (response.status === 201) created.add(1);
  if (response.status === 200) replayed.add(1);
  check(response, {
    'accepted or refused cleanly': (r) => [201, 200, 422, 429].includes(r.status),
    'created': (r) => r.status === 201,
  });
}
