#!/usr/bin/env python3
"""Import saved k6 summaries into the existing Grafana measurements database. No load is generated."""
import argparse
import json
from pathlib import Path
import subprocess

root = Path(__file__).resolve().parent.parent
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--results-dir', type=Path, default=root / 'observability/k6-results')
args = parser.parse_args()
metadata = {x['name']: x for x in json.loads((args.results_dir / 'tuned-runs.json').read_text())}
baseline = json.loads((args.results_dir / 'baseline-config.json').read_text())
specs = [
    ('main', 'Основной / пул 5', 'measurement'),
    ('mirror', 'Зеркало / пул 5', 'measurement'),
    ('main-tuned', 'Основной / пул 20', 'measurement'),
    ('mirror-tuned', 'Зеркало / пул 20', 'measurement'),
    ('main-warm', 'Основной / прогрев', 'warmup'),
    ('mirror-warm', 'Зеркало / прогрев', 'warmup'),
]
def literal(value):
    return "'" + str(value).replace("'", "''") + "'"

sql = ['BEGIN;', '''CREATE TABLE IF NOT EXISTS k6_results (
    run_key TEXT PRIMARY KEY,
    sort_order INTEGER NOT NULL,
    label TEXT NOT NULL,
    kind TEXT NOT NULL,
    metadata JSONB NOT NULL,
    summary JSONB NOT NULL
);''', 'GRANT SELECT ON k6_results TO grafana;']
for index, (name, label, kind) in enumerate(specs):
    summary = json.loads((args.results_dir / (name + '.json')).read_text())
    metrics = summary['metrics']
    assert metrics['http_reqs']['count'] > 0 and metrics['http_reqs']['rate'] > 0
    meta = dict(metadata.get(name, baseline))
    meta['actual_duration_seconds'] = metrics['http_reqs']['count'] / metrics['http_reqs']['rate']
    meta['deployment'] = 'mirror' if name.startswith('mirror') else 'main'
    # Legacy k6 summary-export encodes a violated threshold as true.
    failed = [key for key, metric in metrics.items() if any(metric.get('thresholds', {}).values())]
    meta['status'] = ('Прерван, короткий повтор' if meta.get('exit_code') == 105 else
                      'Порог не пройден' if failed else 'Пороги пройдены')
    meta['failed_metrics'] = failed
    values = ','.join([literal(name), str(index), literal(label), literal(kind),
                       literal(json.dumps(meta, ensure_ascii=False))+'::jsonb',
                       literal(json.dumps(summary, ensure_ascii=False))+'::jsonb'])
    sql.append('INSERT INTO k6_results VALUES (' + values + ') ON CONFLICT (run_key) DO UPDATE SET '
               'sort_order=EXCLUDED.sort_order,label=EXCLUDED.label,kind=EXCLUDED.kind,'
               'metadata=EXCLUDED.metadata,summary=EXCLUDED.summary;')
sql.append('COMMIT;')
subprocess.run(['docker', 'compose', 'exec', '-T', 'metrics-db', 'psql', '-U', 'metrics',
                '-d', 'metrics', '-v', 'ON_ERROR_STOP=1'], input='\n'.join(sql), text=True,
               check=True, timeout=30, cwd=root)
print('Imported 6 saved summaries (4 measurements, 2 warmups). No benchmark was started.')
