-- Seeds a default merchant for local development and docker-compose quickstart.
-- Raw API key (dev only): orch_test_merchant_1
INSERT INTO merchants (id, name, api_key_hash, api_key_prefix, rate_limit_per_sec, active)
VALUES (
    '11111111-1111-1111-1111-111111111111',
    'Demo Merchant',
    '960c73eede83916b636b2d70ece8c6d9f3614c5afd908c01c3d595ba79e5a42d',
    'orch_test_',
    100,
    TRUE
)
ON CONFLICT (id) DO NOTHING;
