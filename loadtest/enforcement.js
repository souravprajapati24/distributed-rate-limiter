
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const statusCounts = new Counter('response_status');

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const TARGET_VUS = Number(__ENV.VUS || 100);

if (!Number.isInteger(TARGET_VUS) || TARGET_VUS < 1 || TARGET_VUS > 300) {
    throw new Error('VUS must be an integer between 1 and 300');
}

const tenants = [
    { name: 'FREE', key: __ENV.FREE_KEY },
    { name: 'STARTER', key: __ENV.STARTER_KEY },
    { name: 'GROWTH', key: __ENV.GROWTH_KEY },
    { name: 'LEAKY', key: __ENV.LEAKY_KEY },
];

for (const tenant of tenants) {
    if (!tenant.key) {
        throw new Error(`Missing API key for ${tenant.name}`);
    }
}

export const options = {
    stages: [
        { duration: '20s', target: TARGET_VUS },
        { duration: '2m', target: TARGET_VUS },
        { duration: '20s', target: 0 },
    ],

    thresholds: {
        checks: ['rate>0.99'],
        http_req_failed: ['rate<0.01'],
    },

    summaryTrendStats: [
        'min',
        'avg',
        'med',
        'max',
        'p(90)',
        'p(95)',
        'p(99)',
    ],
};

export default function () {
    const tenant = tenants[Math.floor(Math.random() * tenants.length)];

    const res = http.get(`${BASE_URL}/api/v1/test`, {
        headers: {
            'X-Api-Key': tenant.key,
        },
        tags: {
            tenant: tenant.name,
        },
        responseCallback: http.expectedStatuses(200, 429),
    });

    statusCounts.add(1, {
        status: String(res.status),
        tenant: tenant.name,
    });

    check(res, {
        'status is 200 or 429': r =>
            r.status === 200 || r.status === 429,

        'algorithm header exists': r =>
            r.headers['X-Ratelimit-Algorithm'] !== undefined,
    });

    if (res.status !== 200 && res.status !== 429) {
        console.error(
            `Unexpected response: tenant=${tenant.name}, status=${res.status}`
        );
    }
}
