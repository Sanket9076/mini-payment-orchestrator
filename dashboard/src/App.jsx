import { useCallback, useEffect, useState } from 'react';

function statusBadgeClass(status) {
  if (status === 'SUCCESS' || status === 'APPROVED' || status === 'CLOSED') return 'green';
  if (status === 'FAILED' || status === 'OPEN' || status === 'HARD_DECLINE' || status === 'TIMEOUT' || status === 'ERROR_5XX') return 'red';
  if (status === 'PARTIALLY_REFUNDED' || status === 'HALF_OPEN' || status === 'SOFT_DECLINE') return 'yellow';
  return 'blue';
}

function formatMoney(amountMinor, currency) {
  return `${(amountMinor / 100).toFixed(2)} ${currency}`;
}

export default function App() {
  const [merchantKey, setMerchantKey] = useState('orch_test_merchant_1');
  const [adminKey, setAdminKey] = useState('admin_dev_key_change_in_prod');
  const [processors, setProcessors] = useState([]);
  const [payments, setPayments] = useState([]);
  const [selectedPayment, setSelectedPayment] = useState(null);
  const [attempts, setAttempts] = useState([]);
  const [events, setEvents] = useState([]);
  const [error, setError] = useState(null);
  const [loading, setLoading] = useState(false);

  const loadDashboard = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [procRes, payRes] = await Promise.all([
        fetch('/admin/processors', { headers: { 'X-API-Key': adminKey } }),
        fetch('/v1/payments?size=15', { headers: { 'X-API-Key': merchantKey } }),
      ]);

      if (!procRes.ok) throw new Error(`Admin API error: ${procRes.status}`);
      if (!payRes.ok) throw new Error(`Payments API error: ${payRes.status}`);

      const procData = await procRes.json();
      const payData = await payRes.json();
      setProcessors(procData);
      setPayments(payData.content || []);
    } catch (err) {
      setError(err.message);
    } finally {
      setLoading(false);
    }
  }, [adminKey, merchantKey]);

  const loadPaymentDetail = async (payment) => {
    setSelectedPayment(payment);
    setError(null);
    try {
      const [attRes, evtRes] = await Promise.all([
        fetch(`/v1/payments/${payment.id}/attempts`, { headers: { 'X-API-Key': merchantKey } }),
        fetch(`/v1/payments/${payment.id}/events`, { headers: { 'X-API-Key': merchantKey } }),
      ]);
      if (attRes.ok) setAttempts(await attRes.json());
      if (evtRes.ok) setEvents(await evtRes.json());
    } catch (err) {
      setError(err.message);
    }
  };

  const simulatePayment = async () => {
    setError(null);
    try {
      const idempKey = `ui-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
      const res = await fetch('/v1/payments', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-API-Key': merchantKey,
          'Idempotency-Key': idempKey,
        },
        body: JSON.stringify({
          amount: Math.floor(Math.random() * 9000) + 500,
          currency: 'USD',
          merchantReference: `ui-ord-${Date.now().toString().slice(-6)}`,
          paymentMethodToken: 'tok_visa_4242',
        }),
      });
      if (!res.ok) throw new Error(`Create payment failed: ${res.status}`);
      const created = await res.json();
      await loadDashboard();
      await loadPaymentDetail(created);
    } catch (err) {
      setError(err.message);
    }
  };

  useEffect(() => {
    loadDashboard();
  }, [loadDashboard]);

  return (
    <div className="container">
      <div className="header">
        <div>
          <h1>Mini Payment Orchestrator</h1>
          <div className="muted">Processor health, circuit breakers, and payment audit timelines</div>
        </div>
        <div className="controls">
          <input
            value={merchantKey}
            onChange={(e) => setMerchantKey(e.target.value)}
            placeholder="Merchant X-API-Key"
            title="Merchant X-API-Key"
          />
          <input
            value={adminKey}
            onChange={(e) => setAdminKey(e.target.value)}
            placeholder="Admin X-API-Key"
            title="Admin X-API-Key"
          />
          <button className="secondary" onClick={loadDashboard} disabled={loading}>
            {loading ? 'Refreshing...' : 'Refresh'}
          </button>
          <button onClick={simulatePayment}>+ Simulate Payment</button>
        </div>
      </div>

      {error && <div className="error-banner">{error}</div>}

      <div className="grid-3">
        {processors.map((p) => (
          <div className="card" key={p.name}>
            <div className="card-title">
              <span>{p.name}</span>
              <span className={`badge ${statusBadgeClass(p.circuitBreakerState)}`}>
                CB: {p.circuitBreakerState}
              </span>
            </div>
            <div className="metric">{(p.slidingWindowSuccessRate * 100).toFixed(1)}%</div>
            <div className="muted">
              Target success: {(p.config.successRate * 100).toFixed(0)}% · Latency:{' '}
              {p.config.minLatencyMs}-{p.config.maxLatencyMs}ms · Timeout:{' '}
              {(p.config.timeoutProbability * 100).toFixed(0)}%
            </div>
          </div>
        ))}
      </div>

      <div className="card">
        <div className="card-title">
          <span>Recent Transactions</span>
          <span className="muted">Click a row to inspect attempts &amp; event timeline</span>
        </div>
        <table>
          <thead>
            <tr>
              <th>Payment ID</th>
              <th>Reference</th>
              <th>Amount</th>
              <th>Status</th>
              <th>Processor</th>
              <th>Refunded</th>
              <th>Created</th>
            </tr>
          </thead>
          <tbody>
            {payments.length === 0 ? (
              <tr>
                <td colSpan={7} className="muted">No payments yet. Click &quot;+ Simulate Payment&quot; to create one.</td>
              </tr>
            ) : (
              payments.map((pay) => (
                <tr key={pay.id} className="clickable" onClick={() => loadPaymentDetail(pay)}>
                  <td><code>{pay.id.slice(0, 8)}...</code></td>
                  <td>{pay.merchantReference}</td>
                  <td>{formatMoney(pay.amount, pay.currency)}</td>
                  <td><span className={`badge ${statusBadgeClass(pay.status)}`}>{pay.status}</span></td>
                  <td>{pay.processorName || '-'}</td>
                  <td>{formatMoney(pay.refundedAmount, pay.currency)}</td>
                  <td className="muted">{new Date(pay.createdAt).toLocaleTimeString()}</td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      {selectedPayment && (
        <div className="split">
          <div className="card">
            <div className="card-title">
              <span>Processor Attempts ({selectedPayment.id.slice(0, 8)}...)</span>
              <span className={`badge ${statusBadgeClass(selectedPayment.status)}`}>{selectedPayment.status}</span>
            </div>
            {attempts.length === 0 ? (
              <div className="muted">No processor attempts recorded.</div>
            ) : (
              <table>
                <thead>
                  <tr>
                    <th>#</th>
                    <th>Processor</th>
                    <th>Status</th>
                    <th>Latency</th>
                    <th>Error</th>
                  </tr>
                </thead>
                <tbody>
                  {attempts.map((a) => (
                    <tr key={a.id}>
                      <td>{a.attemptNumber}</td>
                      <td>{a.processorName}</td>
                      <td><span className={`badge ${statusBadgeClass(a.status)}`}>{a.status}</span></td>
                      <td>{a.latencyMs}ms</td>
                      <td className="muted">{a.errorCode || '-'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>

          <div className="card">
            <div className="card-title">
              <span>State Transition Timeline</span>
            </div>
            {events.length === 0 ? (
              <div className="muted">No events recorded.</div>
            ) : (
              events.map((ev) => (
                <div className="timeline-item" key={ev.id}>
                  <div>
                    <strong>{ev.fromStatus || 'INIT'} → {ev.toStatus}</strong>
                  </div>
                  <div className="muted">{ev.reason || '-'}</div>
                  <div className="muted">{new Date(ev.createdAt).toLocaleString()}</div>
                </div>
              ))
            )}
          </div>
        </div>
      )}
    </div>
  );
}
