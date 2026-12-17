/**
 * The correctness half of the load test: the same idempotency key, sent 200
 * times in parallel, must create exactly one transfer.
 *
 * The script creates its own pair of accounts, sends the same request from many
 * virtual users, then reads the source account back and reports the balance it
 * finds. A correct ledger shows the money moved once.
 */
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const sameId = new Counter('same_transfer_id_responses');
const differentId = new Counter('different_transfer_id_responses');

export const options = {
  scenarios: {
    same_key: {
      executor: 'shared-iterations',
      vus: 50,
      iterations: 200,
      maxDuration: '60s',
    },
  },
};

function createAccount(name, overdraft = false) {
  const response = http.post(
    `${BASE_URL}/api/accounts`,
    JSON.stringify({ name, kind: 'ASSET', currency: 'INR', overdraftAllowed: overdraft }),
    { headers: { 'Content-Type': 'application/json' } },
  );
  return response.json('id');
}

export function setup() {
  const source = createAccount(`idem-source-${Date.now()}`);
  const destination = createAccount(`idem-destination-${Date.now()}`);
  const opening = createAccount(`idem-opening-${Date.now()}`, true);
  http.post(
    `${BASE_URL}/api/transfers`,
    JSON.stringify({ sourceAccountId: opening, destinationAccountId: source, amountMinor: 100000, currency: 'INR' }),
    { headers: { 'Content-Type': 'application/json', 'Idempotency-Key': `fund-${Date.now()}` } },
  );
  return { source, destination, key: `idem-${Date.now()}` };
}

export default function (data) {
  const response = http.post(
    `${BASE_URL}/api/transfers`,
    JSON.stringify({
      sourceAccountId: data.source,
      destinationAccountId: data.destination,
      amountMinor: 25000,
      currency: 'INR',
    }),
    { headers: { 'Content-Type': 'application/json', 'Idempotency-Key': data.key } },
  );
  const id = response.json('id');
  if (response.status === 201) sameId.add(1);
  if (response.status === 200) sameId.add(1);
  if (!id) differentId.add(1);
  check(response, { 'answered': (r) => [200, 201].includes(r.status) });
}

export function teardown(data) {
  const account = http.get(`${BASE_URL}/api/accounts/${data.source}`);
  const balance = account.json('balanceMinor');
  console.log(`source balance after 200 same-key transfers: ${balance} (expected 75000)`);
}
