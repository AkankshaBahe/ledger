const pills = document.getElementById('pills');
const accountsBody = document.querySelector('#accounts tbody');
const transfersBody = document.querySelector('#transfers tbody');
const sourceSelect = document.getElementById('source');
const destinationSelect = document.getElementById('destination');
const reconAccount = document.getElementById('recon-account');
const keyInput = document.getElementById('key');
const resultBox = document.getElementById('transfer-result');
const engine = document.getElementById('engine');

const money = (minor) => '₹' + (minor / 100).toLocaleString('en-IN', { minimumFractionDigits: 2 });

function newKey() {
  keyInput.value = 'ui-' + Math.random().toString(36).slice(2, 10);
}

async function refreshHealth() {
  const health = await (await fetch('/api/health')).json();
  pills.innerHTML = '';
  const add = (text, cls = '') => {
    const pill = document.createElement('span');
    pill.className = 'pill ' + cls;
    pill.textContent = text;
    pills.appendChild(pill);
  };
  add('db: ' + health.database, health.database === 'up' ? 'good' : 'bad');
  add('unbalanced: ' + health.unbalancedTransfers, health.unbalancedTransfers === 0 ? 'good' : 'bad');
  add('queued: ' + health.queuedSettlements);
  add('idempotency: ' + health.idempotencyCache);
  add('rate limit: ' + health.rateLimiter);
  engine.textContent = 'settlement worker running · balances are the sum of postings';
}

async function refreshAccounts() {
  const accounts = await (await fetch('/api/accounts')).json();
  accountsBody.innerHTML = '';
  const keepSource = sourceSelect.value;
  const keepDestination = destinationSelect.value;
  const keepRecon = reconAccount.value;
  sourceSelect.innerHTML = '';
  destinationSelect.innerHTML = '';
  reconAccount.innerHTML = '';
  for (const account of accounts) {
    const row = document.createElement('tr');
    row.innerHTML = `<td>${account.name}</td><td>${account.kind}</td><td class="right">${money(account.balanceMinor)}</td>`;
    accountsBody.appendChild(row);
    for (const select of [sourceSelect, destinationSelect, reconAccount]) {
      const option = document.createElement('option');
      option.value = account.id;
      option.textContent = account.name;
      select.appendChild(option);
    }
  }
  if (keepSource) sourceSelect.value = keepSource;
  if (keepDestination) destinationSelect.value = keepDestination;
  if (keepRecon) reconAccount.value = keepRecon;
}

async function refreshTransfers() {
  const transfers = await (await fetch('/api/transfers?limit=12')).json();
  const accounts = await (await fetch('/api/accounts')).json();
  const name = (id) => (accounts.find((account) => account.id === id) || {}).name || id.slice(0, 8);
  transfersBody.innerHTML = '';
  for (const transfer of transfers) {
    const row = document.createElement('tr');
    row.innerHTML = `
      <td>${new Date(transfer.createdAt).toLocaleTimeString()}</td>
      <td>${name(transfer.sourceAccountId)} → ${name(transfer.destinationAccountId)}</td>
      <td class="right">${money(transfer.amountMinor)}</td>
      <td><span class="status ${transfer.status}">${transfer.status}</span></td>`;
    transfersBody.appendChild(row);
  }
}

document.getElementById('transfer-form').addEventListener('submit', async (event) => {
  event.preventDefault();
  const body = {
    sourceAccountId: sourceSelect.value,
    destinationAccountId: destinationSelect.value,
    amountMinor: Math.round(Number(document.getElementById('amount').value) * 100),
    currency: 'INR',
  };
  await sendTransfer(body);
});

document.getElementById('resend').addEventListener('click', async () => {
  const body = {
    sourceAccountId: sourceSelect.value,
    destinationAccountId: destinationSelect.value,
    amountMinor: Math.round(Number(document.getElementById('amount').value) * 100),
    currency: 'INR',
  };
  await sendTransfer(body);
});

async function sendTransfer(body) {
  const response = await fetch('/api/transfers', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'Idempotency-Key': keyInput.value },
    body: JSON.stringify(body),
  });
  const text = await response.json();
  resultBox.hidden = false;
  resultBox.textContent = `HTTP ${response.status}\n` + JSON.stringify(text, null, 2);
  await refreshTransfers();
  await refreshAccounts();
  await refreshHealth();
}

document.getElementById('newkey').addEventListener('click', newKey);

document.getElementById('recon-form').addEventListener('submit', async (event) => {
  event.preventDefault();
  const file = document.getElementById('recon-file').files[0];
  if (!file) return;
  const data = new FormData();
  data.append('accountId', reconAccount.value);
  data.append('file', file);
  const response = await fetch('/api/reconciliations', { method: 'POST', body: data });
  const report = await response.json();
  const box = document.getElementById('recon-result');
  box.hidden = false;
  const items = report.items.map((item) =>
    `<tr><td>${item.side}</td><td>${item.reference || ''}</td><td class="right">${money(item.amountMinor)}</td><td>${item.detail}</td></tr>`
  ).join('');
  box.innerHTML = `
    <div class="recon-summary">
      <div><b>${report.matched}</b>matched</div>
      <div><b>${report.missingInLedger}</b>on statement only</div>
      <div><b>${report.missingInStatement}</b>in ledger only</div>
      <div><b>${money(report.ledgerTotalMinor)}</b>ledger total</div>
      <div><b>${money(report.statementTotalMinor)}</b>statement total</div>
    </div>
    <table><thead><tr><th>Side</th><th>Reference</th><th class="right">Amount</th><th>Why</th></tr></thead>
    <tbody>${items || '<tr><td colspan="4">Everything matched.</td></tr>'}</tbody></table>`;
});

(async function start() {
  newKey();
  await refreshAccounts();
  await refreshTransfers();
  await refreshHealth();
  setInterval(refreshTransfers, 4000);
  setInterval(refreshHealth, 6000);
})();
