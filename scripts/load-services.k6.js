import http from 'k6/http';
import crypto from 'k6/crypto';
import encoding from 'k6/encoding';
import exec from 'k6/execution';
import { check, sleep } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';

const base = (__ENV.BASE_URL || 'http://localhost:8088').replace(/\/$/, '');
if (!/^http:\/\/(localhost|127\.0\.0\.1|host\.docker\.internal):\d+$/.test(base)) {
  throw new Error('BASE_URL must point to the local gateway');
}
function integer(name, fallback, max) {
  const value = Number(__ENV[name] || fallback);
  if (!Number.isInteger(value) || value < 1 || value > max) throw new Error(`Invalid ${name}`);
  return value;
}
const vus = integer('READ_VUS', 5, 100);
const journeys = integer('JOURNEYS', 4, 100);
if (journeys < 2) throw new Error('JOURNEYS must be at least 2 to exercise main and mirror');
const duration = __ENV.READ_DURATION || '2m';
const convergenceMs = 90000;
const graphqlMain = __ENV.GRAPHQL_MAIN_URL || 'http://backend:8080/api/v2';
const graphqlMirror = __ENV.GRAPHQL_MIRROR_URL || 'http://mirror-backend:8090/api/v2';
const failures = new Rate('business_errors');
const completed = new Counter('journeys_completed');
const cleanupErrors = new Counter('cleanup_errors');
const convergence = new Trend('index_convergence_ms', true);
const removal = new Trend('index_removal_ms', true);
const primary = new Rate('reads_primary');
const reader1 = new Rate('reads_read_1');
const reader2 = new Rate('reads_read_2');
const thresholds = {
  http_req_failed: ['rate<0.01'],
  checks: ['rate==1'],
  business_errors: ['rate==0'],
  cleanup_errors: ['count==0'],
  journeys_completed: [`count==${journeys}`],
  index_convergence_ms: ['max<90000'],
  index_removal_ms: ['max<90000'],
};
for (const deployment of ['main', 'mirror']) {
  thresholds[`reads_primary{deployment:${deployment}}`] = ['rate>=0.45', 'rate<=0.55'];
  thresholds[`reads_read_1{deployment:${deployment}}`] = ['rate>=0.20', 'rate<=0.30'];
  thresholds[`reads_read_2{deployment:${deployment}}`] = ['rate>=0.20', 'rate<=0.30'];
  thresholds[`journeys_completed{deployment:${deployment}}`] = [`count>=${Math.floor(journeys / 2)}`];
}
export const options = {
  scenarios: {
    reads: { executor: 'constant-vus', exec: 'browse', vus, duration, gracefulStop: '15s' },
    lifecycle: { executor: 'shared-iterations', exec: 'resumeLifecycle', vus: 1,
      iterations: journeys, maxDuration: `${journeys * 4}m`, gracefulStop: '30s' },
  },
  setupTimeout: '2m', teardownTimeout: '3m', maxRedirects: 0,
  systemTags: ['status', 'method', 'name', 'scenario', 'expected_response'],
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
  thresholds,
};
function url(deployment) { return base + (deployment === 'mirror' ? '/mirror' : ''); }
function body(response) { try { return response.json(); } catch (_) { return null; } }
function gql(f, operation, query, variables, token, kind = 'write', phase = 'load') {
  const response = http.post(f.deployment === 'mirror' ? graphqlMirror : graphqlMain, JSON.stringify({
    operationName: 'Load', query, variables,
  }), { timeout: kind === 'matching' ? '30s' : '10s', headers: {
    'Content-Type': 'application/json', Accept: 'application/graphql-response+json',
    ...(token ? { Authorization: `Bearer ${token}` } : {}),
  }, tags: { name: operation, kind, phase, deployment: f.deployment } });
  const result = body(response);
  const ok = response.status === 200 && !!result?.data && !result.errors?.length;
  failures.add(!ok, { deployment: f.deployment, phase });
  check(response, { 'GraphQL succeeds without business errors': () => ok,
    'GraphQL uses writer': r => r.headers['X-Jobfinder-Instance'] === `${f.deployment}-primary` });
  if (!ok) throw new Error(`${operation}: HTTP ${response.status}, ${result?.errors?.map(e => e.extensions?.code).join(',') || 'invalid response'}`);
  return result.data;
}
function login(f, role, phase) {
  return gql(f, 'login', 'mutation Load($i:LoginInput!){login(input:$i){accessToken}}', {
    i: { accountType: role.toUpperCase(), email: f[`${role}Email`], password: f.password },
  }, null, 'auth', phase).login.accessToken;
}
export function setup() {
  cleanupErrors.add(0);
  const run = `${Date.now()}-${Math.random().toString(16).slice(2)}`;
  const fixtures = [];
  console.log(`Fixture run: ${run}`);
  try {
    for (const deployment of ['main', 'mirror']) {
      const f = { deployment, password: encoding.b64encode(crypto.randomBytes(24)), applicantEmail: `k6-a-${deployment}-${run}@example.test`,
        employerEmail: `k6-e-${deployment}-${run}@example.test` };
      fixtures.push(f);
      for (const role of ['applicant', 'employer']) {
        const type = role === 'applicant' ? 'Applicant' : 'Employer';
        f[role] = gql(f, `register${type}`, `mutation Load($i:${type}CreateInput!){register${type}(input:$i){id}}`,
          { i: { name: 'K6 service test', email: f[`${role}Email`], password: f.password,
            locationId: __ENV.LOCATION_ID || '1' } }, null, 'fixture', 'setup')[`register${type}`].id;
        f[`${role}Token`] = login(f, role, 'setup');
      }
      f.vacancy = gql(f, 'createVacancy', 'mutation Load($i:VacancyInput!){createVacancy(input:$i){id}}', {
        i: { employerId: f.employer, locationId: __ENV.LOCATION_ID || '1', salary: '100000',
          paymentFrequency: 'MONTHLY', experience: 'Java developer', jobFormat: 'REMOTE',
          employmentType: 'FULL_TIME', description: 'Java Spring PostgreSQL backend engineer', address: 'Remote' },
      }, f.employerToken, 'fixture', 'setup').createVacancy.id;
    }
    return fixtures;
  } catch (error) {
    cleanup(fixtures);
    throw error;
  }
}
export function browse(fixtures) {
  const f = fixtures[exec.scenario.iterationInTest % fixtures.length];
  http.cookieJar().clear(base);
  for (const [name, path, token, valid] of [
    ['vacancy_search', '/api/v1/vacancies/search?limit=20&offset=0', null, x => Array.isArray(x?.items)],
    ['own_profile', `/api/v2/applicants/${f.applicant}`, f.applicantToken, x => String(x?.id) === f.applicant],
  ]) {
    const r = http.get(url(f.deployment) + path, { timeout: '10s', headers: token ? { Authorization: `Bearer ${token}` } : {},
      tags: { name, kind: 'read', phase: 'load', deployment: f.deployment } });
    const instance = r.headers['X-Jobfinder-Instance'];
    const tags = { deployment: f.deployment };
    primary.add(instance === `${f.deployment}-primary`, tags);
    reader1.add(instance === `${f.deployment}-read-1`, tags);
    reader2.add(instance === `${f.deployment}-read-2`, tags);
    const ok = r.status === 200 && valid(body(r));
    failures.add(!ok, tags);
    check(r, { 'read returns expected data': () => ok,
      'read uses known instance': () => ['primary', 'read-1', 'read-2'].some(s => instance === `${f.deployment}-${s}`) });
  }
  sleep(0.2);
}
function waitForIndex(f, resume, present, started) {
  while (Date.now() - started < convergenceMs) {
    const matches = gql(f, 'matchingCandidates', 'query Load($id:ID!){matchingCandidates(vacancyId:$id,limit:100){id score}}',
      { id: f.vacancy }, f.employerToken, 'matching').matchingCandidates;
    if (matches.some(x => x.id === resume) === present) {
      const elapsed = Date.now() - started;
      (present ? convergence : removal).add(elapsed, { deployment: f.deployment });
      if (!check(elapsed, { 'index converges within 90s': ms => ms < convergenceMs })) throw new Error('Index convergence too slow');
      return;
    }
    sleep(2);
  }
  check(false, { 'index converges within 90s': x => x });
  failures.add(true, { deployment: f.deployment });
  throw new Error(`Index did not ${present ? 'include' : 'remove'} test resume within 90s`);
}
function deleteResume(f, id, phase = 'load') {
  gql(f, 'deleteResume', 'mutation Load($id:ID!){deleteResume(id:$id){id}}', { id }, f.applicantToken, 'write', phase);
}
export function resumeLifecycle(fixtures) {
  const f = fixtures[exec.scenario.iterationInTest % fixtures.length];
  let resume;
  try {
    const started = Date.now();
    resume = gql(f, 'createResume', 'mutation Load($i:ResumeCreateInput!){createResume(input:$i){id}}', {
      i: { applicantId: f.applicant, categoryId: __ENV.CATEGORY_ID || '1', description: 'Java Spring PostgreSQL backend engineer' },
    }, f.applicantToken).createResume.id;
    waitForIndex(f, resume, true, started);
    const deleted = Date.now();
    deleteResume(f, resume);
    const id = resume; resume = null;
    waitForIndex(f, id, false, deleted);
    completed.add(1, { deployment: f.deployment });
  } finally {
    if (resume) deleteResume(f, resume);
  }
}
function cleanup(fixtures) {
  for (const f of fixtures) {
    const attempt = fn => { try { fn(); } catch (e) { cleanupErrors.add(1); console.error(`Cleanup ${f.deployment}: ${e.message}`); } };
    for (const role of ['applicant', 'employer']) {
      if (f[role] && !f[`${role}Token`]) attempt(() => { f[`${role}Token`] = login(f, role, 'cleanup'); });
    }
    if (f.applicantToken) attempt(() => {
      const rows = gql(f, 'cleanupResumes', 'query Load{resumes(page:{limit:100}){items{id}}}', {}, f.applicantToken, 'fixture', 'cleanup').resumes.items;
      for (const r of rows) deleteResume(f, r.id, 'cleanup');
    });
    if (f.vacancy) attempt(() => gql(f, 'deleteVacancy', 'mutation Load($id:ID!){deleteVacancy(id:$id){id}}', { id: f.vacancy }, f.employerToken, 'fixture', 'cleanup'));
    for (const role of ['applicant', 'employer']) {
      const type = role === 'applicant' ? 'Applicant' : 'Employer';
      if (f[role]) attempt(() => gql(f, `delete${type}`, `mutation Load($id:ID!){delete${type}(id:$id){id}}`,
        { id: f[role] }, f[`${role}Token`], 'fixture', 'cleanup'));
    }
  }
}
export function teardown(fixtures) { cleanup(fixtures); }
