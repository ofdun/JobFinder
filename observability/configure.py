import os
from pathlib import Path
import secrets


ROOT = Path(__file__).resolve().parent


def configure():
    path = ROOT / '.env'
    try:
        descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    except FileExistsError:
        return
    with os.fdopen(descriptor, 'w') as output:
        for name in ('METRICS_DB_PASSWORD', 'GRAFANA_DB_PASSWORD'):
            output.write(f'{name}={secrets.token_hex(32)}\n')


if __name__ == '__main__':
    configure()
