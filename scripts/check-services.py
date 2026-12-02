#!/usr/bin/env python3
"""Local service integration checks; --faults briefly stops dependencies and always restores them."""
import argparse, base64, json, os, subprocess, time, urllib.error, urllib.request, uuid
from pathlib import Path

root = Path(__file__).resolve().parents[1]
p = argparse.ArgumentParser(description=__doc__)
p.add_argument('--faults', action='store_true')
p.add_argument('--base', default='http://localhost:8088')
a = p.parse_args()
assert a.base in ('http://localhost:8088', 'http://127.0.0.1:8088'), 'Local stack only'
trace = None
checks = []
def passed(message):
    checks.append(message)
    print('PASS', message, flush=True)

def docker(*args):
    result = subprocess.run(['docker', 'compose', *args], cwd=root, capture_output=True, text=True, timeout=90)
    if result.returncode:
        raise RuntimeError(result.stderr[-1500:] or result.stdout[-1500:])
    return result.stdout

def sql(query, service='postgres'):
    return docker('exec', '-T', service, 'psql', '-U', 'user', '-d', 'jobfinder', '-Atc', query).strip()

def http(path, data=None, token=None):
    headers = {'Content-Type': 'application/json', 'Accept': 'application/graphql-response+json'}
    if token: headers['Authorization'] = 'Bearer ' + token
    request = urllib.request.Request(a.base + path, data=None if data is None else json.dumps(data).encode(), headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=35) as response:
            return response.status, json.load(response), dict(response.headers)
    except urllib.error.HTTPError as error:
        return error.code, json.load(error), dict(error.headers)

def gql(query, variables=None, token=None, mirror=False, allow_error=False):
    service, port = ('mirror-backend', 8090) if mirror else ('backend', 8080)
    global trace
    headers = ['-H', 'Content-Type: application/json']
    if token: headers += ['-H', 'Authorization: Bearer ' + token]
    result = docker('exec', '-T', service, 'curl', '-sS', '--max-time', '35',
        '-w', '\n%{http_code}\n%header{x-request-id}', *headers, '--data-binary',
        json.dumps({'operationName': 'Check', 'query': query, 'variables': variables or {}}),
        f'http://127.0.0.1:{port}/api/v2')
    payload, status, trace = result.rsplit('\n', 2)
    status, body = int(status), json.loads(payload)
    if not allow_error:
        assert status == 200 and not body.get('errors'), (status, body)
        return body['data']
    return status, body

def wait_for(fn, seconds=120):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if fn(): return
        time.sleep(2)
    raise AssertionError('Timed out waiting for service recovery/index convergence')

for service, owned, foreign in [('accounts','jobfinder.applicants','jobfinder.resumes'),
        ('recruitment','jobfinder.resumes','jobfinder.applicants'),('matching','matching.resume_index','jobfinder.applicants')]:
    result = sql(f"SELECT has_table_privilege('{service}_writer','{owned}','INSERT'), "
        f"has_table_privilege('{service}_reader','{owned}','INSERT,UPDATE,DELETE'), "
        f"has_table_privilege('{service}_writer','{foreign}','SELECT,INSERT,UPDATE,DELETE');")
    assert result == 't|f|f', (service,result)
    passed(service + ' owns its tables; readers and cross-service access are restricted')

probe = docker('exec','-T','main-accounts-primary','java','-cp','/app/lib/*',
    'com.ofdun.jobfinder.services.runtime.ServiceProbe')
assert probe.count('PASS') == 13, probe
passed('12 gRPC endpoints, reader write rejection, service authentication, and idempotency')

fixture = uuid.uuid4().hex
password = 'Service!' + uuid.uuid4().hex
accounts = []
resume = vacancy = application = None
stopped = []
applicant_token = employer_token = None

def login(role, email, mirror=False):
    return gql('mutation Check($i:LoginInput!){login(input:$i){accessToken refreshToken}}',
        {'i': {'accountType': role, 'email': email, 'password': password}}, mirror=mirror)['login']

try:
    for role, field, input_type, mirror in [('APPLICANT','registerApplicant','ApplicantCreateInput',False),
            ('EMPLOYER','registerEmployer','EmployerCreateInput',True)]:
        email = role.lower() + '-' + fixture + '@example.test'
        body = gql(f'mutation Check($i:{input_type}!){{{field}(input:$i){{id}}}}',
            {'i': {'name': 'Service verification', 'email': email, 'password': password, 'locationId': '1'}}, mirror=mirror)
        accounts.append((role, email, body[field]['id']))
    applicant = accounts[0][2]; employer = accounts[1][2]
    applicant_pair = login('APPLICANT', accounts[0][1])
    applicant_token = applicant_pair['accessToken']
    employer_token = login('EMPLOYER', accounts[1][1], True)['accessToken']
    passed('main/mirror registration and login use Accounts through gRPC')

    if a.faults:
        stopped.append('rabbitmq'); docker('stop','-t','5','rabbitmq')
    started = time.monotonic()
    resume = gql('mutation Check($i:ResumeCreateInput!){createResume(input:$i){id description}}',
        {'i': {'applicantId': applicant, 'categoryId':'1','description':'Java Spring PostgreSQL backend engineer'}}, applicant_token)['createResume']['id']
    elapsed = time.monotonic()-started
    assert gql('query Check($id:ID!){resume(id:$id){id}}', {'id':resume}, applicant_token, True)['resume']['id']==resume
    if a.faults:
        assert int(sql(f"SELECT count(*) FROM jobfinder.event_outbox WHERE aggregate_id={int(resume)} AND published_at IS NULL")) >= 1
        passed(f'broker outage: resume saved/read successfully in {elapsed:.3f}s; event remains in outbox')
        docker('start','rabbitmq'); stopped.remove('rabbitmq')
    wait_for(lambda: sql(f'SELECT NOT deleted FROM matching.resume_index WHERE resume_id={int(resume)}')=='t')
    passed('RabbitMQ delivered event and Matching indexed resume after recovery')

    original_event = sql(f"SELECT event_id FROM jobfinder.event_outbox WHERE aggregate_id={int(resume)} ORDER BY version LIMIT 1")
    gql('mutation Check($id:ID!,$i:ResumeReplaceInput!){replaceResume(id:$id,input:$i){id}}',
        {'id':resume,'i':{'applicantId':applicant,'categoryId':'1','description':'Java Spring PostgreSQL backend engineer with distributed systems experience',
            'skillIds':[],'educations':[],'jobExperiences':[],'languageIds':[]}},applicant_token)
    version = sql(f"SELECT max(version) FROM jobfinder.event_outbox WHERE aggregate_id={int(resume)}")
    wait_for(lambda: sql(f'SELECT version FROM matching.resume_index WHERE resume_id={int(resume)}')==version)
    docker('run','--rm','--no-deps','--entrypoint','java','backend',
        '-Dloader.main=com.ofdun.jobfinder.services.runtime.ServiceProbe','-cp','/app/jobfinder.jar',
        'org.springframework.boot.loader.launch.PropertiesLauncher','replay-event',original_event)
    def stale_ignored():
        logs=docker('logs','--since','2m','main-matching-primary','mirror-matching-primary')
        return sum('Duplicate or stale indexing event ignored' in line and original_event in line for line in logs.splitlines())>=2
    wait_for(stale_ignored,30)
    assert sql(f'SELECT version FROM matching.resume_index WHERE resume_id={int(resume)}')==version
    passed('duplicate and out-of-order events are consumed without reverting the newer index version')

    vacancy = gql('mutation Check($i:VacancyInput!){createVacancy(input:$i){id employer{id}}}',
        {'i':{'employerId':employer,'locationId':'1','salary':'100000','paymentFrequency':'MONTHLY',
              'experience':'Java developer','jobFormat':'REMOTE','employmentType':'FULL_TIME',
              'description':'Java Spring PostgreSQL backend engineer','address':'Remote'}},employer_token,True)['createVacancy']['id']
    results = gql('query Check($id:ID!){matchingCandidates(vacancyId:$id,limit:100){id score}}', {'id':vacancy},employer_token)['matchingCandidates']
    assert any(row['id']==resume for row in results), 'Created matching resume absent from recommendations'
    passed('real GraphQL -> Recruitment -> gRPC Matching -> Ollama/Qdrant recommendation')
    application = gql('mutation Check($i:ApplicationCreateInput!){createApplication(input:$i){id}}',
        {'i':{'vacancyId':vacancy,'resumeId':resume}},applicant_token)['createApplication']['id']
    passed('application links independently owned account IDs to recruitment data')

    if a.faults:
        services = ['main-accounts-primary','main-accounts-read-1','main-accounts-read-2']
        stopped.extend(services); docker('stop','-t','5',*services)
        started = time.monotonic()
        status, body = gql('query Check($id:ID!){applicant(id:$id){id}}', {'id':applicant},applicant_token,allow_error=True)
        assert status == 503 or any(e.get('extensions',{}).get('code')=='SERVICE_UNAVAILABLE' for e in body.get('errors',[])), body
        assert time.monotonic()-started < 10, 'Unbounded dependency wait'
        assert gql('query Check{categories{id}}')['categories']
        assert gql('query Check($id:ID!){applicant(id:$id){id}}',{'id':applicant},applicant_token,True)['applicant']['id']==applicant
        passed('Accounts outage is bounded; unrelated recruitment reads and mirror remain available')
        docker('up','-d','--no-deps','--no-build','--force-recreate',*services)
        for service in services:stopped.remove(service)
        def recovered():
            status,body=gql('mutation Check($i:LoginInput!){login(input:$i){accessToken}}',
                {'i':{'accountType':'APPLICANT','email':accounts[0][1],'password':password}},allow_error=True)
            return status == 200 and not body.get('errors')
        wait_for(recovered,90)
        passed('gRPC resolves recreated Accounts containers without restarting Recruitment')

    refreshed = gql('mutation Check($i:RefreshInput!){refreshTokens(input:$i){accessToken refreshToken}}',
        {'i':{'accountType':'APPLICANT','refreshToken':applicant_pair['refreshToken']}},mirror=True)['refreshTokens']
    applicant_token=refreshed['accessToken']
    passed('token refresh works across deployments')
finally:
    if stopped: docker('start',*stopped)
    if application and applicant_token:gql('mutation Check($id:ID!){deleteApplication(id:$id){id}}',{'id':application},applicant_token)
    if resume and applicant_token:
        gql('mutation Check($id:ID!){deleteResume(id:$id){id}}',{'id':resume},applicant_token)
        wait_for(lambda: sql(f'SELECT deleted FROM matching.resume_index WHERE resume_id={int(resume)}')=='t')
    if vacancy and employer_token:gql('mutation Check($id:ID!){deleteVacancy(id:$id){id}}',{'id':vacancy},employer_token)
    for role,email,account_id in accounts:
        token=applicant_token if role=='APPLICANT' else employer_token
        if not token:token=login(role,email)['accessToken']
        field='deleteApplicant' if role=='APPLICANT' else 'deleteEmployer'
        gql(f'mutation Check($id:ID!){{{field}(id:$id){{id}}}}',{'id':account_id},token,mirror=True)
    passed('temporary business records removed; delete event applied; stopped services restored')

report={'checks':checks,'traceId':trace,'faults':a.faults,'completedAt':time.strftime('%Y-%m-%dT%H:%M:%SZ',time.gmtime())}
(root/'.local/services').mkdir(parents=True,exist_ok=True)
(root/'.local/services/verification.json').write_text(json.dumps(report,indent=2)+'\n')
print('Trace ID:',trace,flush=True)
print(f'{len(checks)} service scenarios passed',flush=True)
