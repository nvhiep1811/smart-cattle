"""Run a command (./mvnw ...) with the repo's .env loaded, pointed at the test Postgres on :55432, AI and real email off.

Usage, from services/core-service:
  python3 ../../.agents/skills/smartcattle-engineering/scripts/withenv.py ./mvnw -o -q test -Dtest='SomeTest'
Values from .env are passed to the child process only; nothing is printed.
"""
import os
import sys
from pathlib import Path

root = Path(__file__).resolve().parents[4]
env = dict(os.environ)
for line in (root / '.env').read_text(encoding='utf-8').splitlines():
    line = line.strip()
    if not line or line.startswith('#') or '=' not in line:
        continue
    k, v = line.split('=', 1)
    v = v.strip()
    if len(v) >= 2 and v[0] == v[-1] and v[0] in '"\'':
        v = v[1:-1]
    env.setdefault(k.strip(), v)
url = 'jdbc:postgresql://localhost:55432/smartcattle_test'
user, password = env.get('POSTGRES_USER', ''), env.get('POSTGRES_PASSWORD', '')
env.update({
    'SPRING_DATASOURCE_URL': url, 'OVERRIDE_SPRING_DATASOURCE_URL': url,
    'SPRING_DATASOURCE_USERNAME': user, 'SPRING_DATASOURCE_PASSWORD': password,
    'OVERRIDE_SPRING_DATASOURCE_USERNAME': user, 'OVERRIDE_SPRING_DATASOURCE_PASSWORD': password,
    'APP_AI_ENABLED': 'false', 'EMAIL_OUTBOX_DELIVERY_ENABLED': 'false',
})
os.execvpe(sys.argv[1], sys.argv[1:], env)
