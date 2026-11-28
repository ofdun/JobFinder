#!/usr/bin/env python3
"""Functional deployment checks, not a load generator. Run k6 for load tests."""
import argparse
import base64
import collections
import http.client
import json
import re
import subprocess
import time
from pathlib import Path
from urllib.parse import urlsplit, urlencode

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--base-url', default='http://localhost:8088')
parser.add_argument('--database', action='store_true', help='Also verify DB grants and physical replication through Docker Compose')
parser.add_argument('--monitoring', action='store_true', help='Verify six metrics targets and instance logs through authenticated Grafana')
args = parser.parse_args()
root = Path(__file__).resolve().parent.parent
base = urlsplit(args.base_url)
assert base.scheme == 'http' and base.hostname in ('localhost', '127.0.0.1'), 'Local deployment only'

def request(path, method='GET', headers=None):
    c = http.client.HTTPConnection(base.hostname, base.port or 80, timeout=20)
    c.request(method, path, headers=headers or {})
    r = c.getresponse()
    status, headers, body = r.status, dict((k.lower(), v) for k, v in r.getheaders()), r.read()
    c.close()
    assert headers.get('server') == 'JobFinder', (path, headers)
    return status, headers, body

for prefix, deployment in [('', 'main'), ('/mirror', 'mirror')]:
    counts = collections.Counter()
    for _ in range(80):
        status, headers, _ = request(prefix + '/api/v2/categories')
        assert status == 200 and 'no-store' in headers.get('cache-control', ''), (status, headers)
        counts[headers.get('x-jobfinder-instance')] += 1
    expected = {deployment+'-primary': 40, deployment+'-read-1': 20, deployment+'-read-2': 20}
    assert set(counts) == set(expected) and all(abs(counts[k]-v) <= 2 for k,v in expected.items()), counts
    print('PASS read distribution', deployment, dict(counts))
    for method in ['POST', 'PUT', 'PATCH', 'DELETE']:
        status, headers, _ = request(prefix+'/api/v2/__routing_probe__', method)
        assert status in (400, 401, 403, 404, 405) and headers.get('x-jobfinder-instance') == deployment+'-primary', (method, status, headers)
    print('PASS writes routed only to writer', deployment)
    for path in ['/', '/legacy/', '/health', '/ready', '/reserved/']:
        status, headers, _ = request(prefix+path)
        assert status == 200 and 'no-store' in headers.get('cache-control', ''), (prefix+path,status,headers)
    for path in ['/static/img/ru.webp']:
        status, headers, _ = request(prefix+path)
        assert status == 200 and 'public' in headers.get('cache-control',''), (path,status,headers)
    status, _, body = request(prefix+'/legacy/')
    asset = re.search(rb'src="([^"]+\.js)"', body).group(1).decode()
    status, headers, _ = request(asset, headers={'Accept-Encoding':'gzip'})
    assert status == 200 and headers.get('content-encoding') == 'gzip' and 'immutable' in headers.get('cache-control',''), headers
    status, headers, body = request(prefix+'/api/v2/openapi.yml')
    assert status == 200 and ('url: '+(prefix or '/')+'\n').encode() in body
    assert request(prefix+'/actuator/prometheus')[0] == 404
    print('PASS static caching, gzip, probes and contract', deployment)
for path in ['/admin/', '/monitoring/']:
    status, headers, _ = request(path)
    assert status == 401 and 'no-store' in headers.get('cache-control', ''), (path, status, headers)
for path in ['/management', '/documentation/', '/status', '/mirror/management', '/mirror/documentation/', '/mirror/status']:
    status, headers, _ = request(path)
    assert status == 200 and 'no-store' in headers.get('cache-control', ''), (path, status, headers)
status, headers, body = request('/mirror/management')
assert 'text/html' in headers.get('content-type','') and b'href="/mirror/api/v2/docs"' in body and b'/mirror/mirror/' not in body
print('PASS management access, mirror links and cache exclusions')

if args.database:
    def compose(*cmd, check=True):
        return subprocess.run(['docker','compose',*cmd], capture_output=True, text=True, timeout=60, check=check, cwd=root)
    def sql(service, query):
        return compose('exec','-T',service,'psql','-U','user','-d','jobfinder','-At','-v','ON_ERROR_STOP=1','-c',query).stdout.strip()
    for service, port in [('backend-read-1',8081),('backend-read-2',8082),('mirror-read-1',8091),('mirror-read-2',8092)]:
        result=compose('exec','-T',service,'curl','-s','-o','/dev/null','-w','%{http_code}','-X','POST',f'http://localhost:{port}/api/v2/applicants')
        assert result.stdout=='503', (service,result.stdout)
    # No rows can change, even if permissions accidentally become too broad.
    denied=compose('run','--rm','--no-deps','--entrypoint','sh','database-access','-c',
        'export PGPASSWORD=$(cat /run/secrets/reader_password); psql -h postgres -U jobfinder_reader -d jobfinder -v ON_ERROR_STOP=1 -c "BEGIN; SET TRANSACTION READ WRITE; UPDATE jobfinder.applicants SET id=id WHERE false; ROLLBACK;"',check=False)
    assert denied.returncode != 0 and 'permission denied' in denied.stderr, denied.stderr
    assert sql('postgres-replica','SELECT pg_is_in_recovery()')=='t'
    assert sql('postgres',"SELECT count(*) FROM pg_stat_replication WHERE state='streaming'")!='0'
    lsn=sql('postgres',"SELECT pg_logical_emit_message(false, 'jobfinder-check', 'replication')")
    for _ in range(100):
        if sql('postgres-replica',f"SELECT pg_last_wal_replay_lsn() >= '{lsn}'::pg_lsn")=='t':break
        time.sleep(.1)
    else:raise AssertionError('Standby did not replay the probe WAL within 10 seconds')
    rejected=compose('exec','-T','postgres-replica','psql','-U','user','-d','jobfinder','-v','ON_ERROR_STOP=1','-c','UPDATE jobfinder.applicants SET id=id WHERE false',check=False)
    assert rejected.returncode != 0 and 'read-only' in rejected.stderr, rejected.stderr
    print('PASS reader HTTP guard, DB grants, WAL replay and standby write rejection')
if args.monitoring:
    password = (root/'.local/gateway/admin.password').read_text().strip()
    authorization = 'Basic '+base64.b64encode(('admin:'+password).encode()).decode()
    def grafana(path):
        status, _, body = request('/monitoring/'+path, headers={'Authorization':authorization})
        assert status == 200, (path,status)
        return json.loads(body)
    expected = {d+'-'+i for d in ['main','mirror'] for i in ['primary','read-1','read-2']}
    targets = grafana('api/datasources/proxy/uid/prometheus/api/v1/query?'+urlencode({'query':'up{job="jobfinder"}'}))['data']['result']
    assert {x['metric']['instance'] for x in targets if x['value'][1]=='1'} == expected, targets
    assert grafana('api/dashboards/uid/jobfinder-instances')['dashboard']['title']=='JobFinder instances'
    # Query each instance separately so a busy writer cannot crowd other logs out of the limit.
    for instance in expected:
        query = '{service_name="JobFinder"} | json | instance="'+instance+'"'
        logs = grafana('api/datasources/proxy/uid/loki/loki/api/v1/query_range?'+urlencode({'query':query,'limit':1}))
        assert logs['data']['result'], 'No recent Loki logs for '+instance
    print('PASS six healthy Prometheus targets, Grafana dashboard and six Loki log sources')
print('All deployment checks passed')
