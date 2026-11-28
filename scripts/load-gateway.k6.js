import http from 'k6/http';
import { check } from 'k6';
import { Rate } from 'k6/metrics';

const deployment = __ENV.DEPLOYMENT || 'main';
if (!['main', 'mirror'].includes(deployment)) {
  throw new Error('DEPLOYMENT must be main or mirror');
}
const base = (__ENV.BASE_URL || 'http://localhost:8088').replace(/\/$/, '');
const prefix = deployment === 'mirror' ? '/mirror' : '';
const primary = new Rate('reads_primary');
const read1 = new Rate('reads_read_1');
const read2 = new Rate('reads_read_2');

export const options = {
  vus: Number(__ENV.VUS || 20),
  duration: __ENV.DURATION || '300s',
  discardResponseBodies: true,
  maxRedirects: 0,
  summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(95)', 'p(99)'],
  thresholds: {
    http_req_duration: ['p(95)<=500'],
    http_req_failed: ['rate<0.01'],
    checks: ['rate==1'],
    reads_primary: ['rate>=0.47', 'rate<=0.53'],
    reads_read_1: ['rate>=0.22', 'rate<=0.28'],
    reads_read_2: ['rate>=0.22', 'rate<=0.28'],
  },
};

// k6 owns concurrency, timing, connection reuse, statistics, and reporting.
export default function () {
  const response = http.get(`${base}${prefix}/api/v2/vacancies?offset=0&limit=20`, {
    timeout: '10s',
    tags: { deployment },
  });
  const instance = response.headers['X-Jobfinder-Instance'];
  primary.add(instance === `${deployment}-primary`);
  read1.add(instance === `${deployment}-read-1`);
  read2.add(instance === `${deployment}-read-2`);
  check(response, {
    'HTTP 200': r => r.status === 200,
    'expected backend': () => [
      `${deployment}-primary`, `${deployment}-read-1`, `${deployment}-read-2`,
    ].includes(instance),
  });
}
