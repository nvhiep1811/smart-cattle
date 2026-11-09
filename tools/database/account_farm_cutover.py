"""Explicit, manifest-bound Free eligibility cutover. Never reads .env or installs database tools."""

import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from uuid import UUID


def _canonical(value):
    return json.dumps(value, sort_keys=True, separators=(',', ':'), ensure_ascii=True)


def build_manifest(farms, cutoff, maximum_farms=100_000):
    if not isinstance(farms, list) or len(farms) > maximum_farms:
        raise ValueError('Invalid or excessive farm inventory')
    if not isinstance(cutoff, str):
        raise ValueError('A UTC cutover timestamp is required')
    try:
        instant = datetime.fromisoformat(cutoff.replace('Z', '+00:00'))
        if instant.tzinfo is None or instant.utcoffset().total_seconds() != 0:
            raise ValueError('Cutover timestamp must be UTC')
    except (ValueError, AttributeError) as error:
        raise ValueError('Cutover timestamp must be an explicit UTC date and time') from error
    rows = []
    seen = set()
    for row in farms:
        if not isinstance(row, dict) or set(row) != {'farmId', 'ownerUserId'}:
            raise ValueError('Every farm must have exactly one recorded owner')
        try:
            farm = str(UUID(row['farmId']))
            owner = str(UUID(row['ownerUserId']))
        except (ValueError, TypeError, AttributeError) as error:
            raise ValueError('Inventory identities must be UUIDs') from error
        if farm in seen:
            raise ValueError('Duplicate farm in cutover inventory')
        seen.add(farm)
        rows.append({'farmId': farm, 'ownerUserId': owner})
    body = {'schemaVersion': 1, 'cutoff': instant.astimezone(timezone.utc).isoformat().replace('+00:00', 'Z'),
            'farmCount': len(rows), 'farms': sorted(rows, key=lambda row: row['farmId'])}
    return dict(body, sha256=hashlib.sha256(_canonical(body).encode('utf-8')).hexdigest())


def validate_manifest(manifest):
    if not isinstance(manifest, dict) or set(manifest) != {'schemaVersion', 'cutoff', 'farmCount', 'farms', 'sha256'}:
        raise ValueError('Unsupported manifest fields')
    if type(manifest['schemaVersion']) is not int or manifest['schemaVersion'] != 1:
        raise ValueError('Unsupported manifest version')
    if type(manifest['farmCount']) is not int:
        raise ValueError('Invalid inventory count')
    expected = build_manifest(manifest['farms'], manifest['cutoff'])
    if manifest != expected:
        raise ValueError('Manifest count, canonical inventory or SHA256 does not match')
    return expected


def render_apply_sql(manifest, schema):
    manifest = validate_manifest(manifest)
    if not isinstance(schema, str) or not re.fullmatch(r'[a-z][a-z0-9_]{0,62}', schema) or schema.startswith('pg_'):
        raise ValueError('Invalid database schema')
    # All fields are canonical UUIDs, an ISO timestamp, integers or a SHA256 digest; no arbitrary text enters SQL.
    payload = _canonical(manifest).replace("'", "''")
    return f"""BEGIN;
SET LOCAL lock_timeout='5s';
SET LOCAL statement_timeout='30s';
SET LOCAL search_path={schema},pg_catalog;
DO $cutover$
DECLARE
    expected JSONB := '{payload}'::jsonb;
    current_phase TEXT;
    recorded_hash TEXT;
    actual JSONB;
BEGIN
    SELECT phase,manifest_sha256 INTO STRICT current_phase,recorded_hash
        FROM onboarding_policy_cutovers WHERE singleton FOR UPDATE;
    IF current_phase='ACTIVE' THEN
        IF recorded_hash<>expected->>'sha256' THEN
            RAISE EXCEPTION 'A different cutover manifest is already active';
        END IF;
        RETURN;
    END IF;
    IF EXISTS(SELECT 1 FROM farms f WHERE NOT EXISTS(SELECT 1 FROM farm_memberships m
            WHERE m.farm_id=f.id AND m.farm_role='FARM_OWNER')) THEN
        RAISE EXCEPTION 'Unowned farms require review before cutover';
    END IF;
    SELECT COALESCE(jsonb_agg(jsonb_build_object('farmId',f.id::text,'ownerUserId',m.user_id::text)
            ORDER BY f.id::text),'[]'::jsonb) INTO actual
        FROM farms f JOIN farm_memberships m ON m.farm_id=f.id AND m.farm_role='FARM_OWNER';
    IF actual<>expected->'farms' OR EXISTS(SELECT 1 FROM farm_free_legacy_inventory) THEN
        RAISE EXCEPTION 'Farm inventory changed or has already been partially captured; plan again';
    END IF;
    INSERT INTO farm_free_legacy_inventory(farm_id,owner_user_id,captured_at,manifest_sha256)
        SELECT (row->>'farmId')::uuid,(row->>'ownerUserId')::uuid,
            (expected->>'cutoff')::timestamptz,expected->>'sha256'
        FROM jsonb_array_elements(expected->'farms') row;
    UPDATE onboarding_policy_cutovers SET phase='ACTIVE',cutoff_at=(expected->>'cutoff')::timestamptz,
        manifest_sha256=expected->>'sha256',captured_farm_count=(expected->>'farmCount')::bigint,
        activated_at=CURRENT_TIMESTAMP WHERE singleton;
END;
$cutover$;
SELECT json_build_object('phase',phase,'farmCount',captured_farm_count,'sha256',manifest_sha256)
    FROM onboarding_policy_cutovers WHERE singleton;
COMMIT;
"""


def load_config(path, allow_non_test):
    config = json.loads(Path(path).read_text(encoding='utf-8'))
    required = {'host', 'port', 'database', 'username', 'schema', 'passwordEnv', 'psqlPath', 'sslMode'}
    if not isinstance(config, dict) or set(config) != required:
        raise ValueError('Database config must contain only the documented connection fields')
    for name in ('database', 'username', 'schema'):
        if not isinstance(config[name], str) or not re.fullmatch(r'[a-zA-Z_][a-zA-Z0-9_]{0,62}', config[name]):
            raise ValueError('Invalid database identity or schema')
    if not isinstance(config['host'], str) or not re.fullmatch(r'[a-zA-Z0-9.:-]{1,253}', config['host']):
        raise ValueError('Invalid database host')
    if type(config['port']) is not int or not 1 <= config['port'] <= 65535:
        raise ValueError('Invalid database port')
    if not isinstance(config['passwordEnv'], str) or not re.fullmatch(r'[A-Z_][A-Z0-9_]{0,100}', config['passwordEnv']):
        raise ValueError('An explicit password environment variable name is required')
    if not isinstance(config['psqlPath'], str) or not Path(config['psqlPath']).is_file():
        raise ValueError('Configure an existing psql executable; this tool does not download one')
    isolated = config['host'] in ('127.0.0.1', 'localhost', '::1') and config['port'] in (55432, 15432) \
        and config['database'] == 'smartcattle_test' and config['schema'] != 'public'
    if not isolated and not allow_non_test:
        raise ValueError('Non-test database access requires explicit --allow-non-test operator authorization')
    if config['sslMode'] not in (('disable', 'verify-full') if isolated else ('verify-full',)):
        raise ValueError('Non-test database connections require verify-full TLS')
    return config


def database_json(config, sql):
    password = os.environ.get(config['passwordEnv'])
    if not password:
        raise ValueError('Configured database password environment variable is absent')
    environment = {key: value for key, value in os.environ.items()
                   if not key.upper().startswith(('PG', 'PSQL'))}
    environment.update(PGPASSWORD=password, PGSSLMODE=config['sslMode'], PGCONNECT_TIMEOUT='5')
    command = [config['psqlPath'], '-X', '--no-password', '--quiet', '--tuples-only', '--no-align',
               '--set=ON_ERROR_STOP=1', '--host', config['host'], '--port', str(config['port']),
               '--dbname', config['database'], '--username', config['username']]
    result = subprocess.run(command, input=sql, text=True, encoding='utf-8', capture_output=True,
                            env=environment, timeout=45, check=False)
    if result.returncode:
        raise RuntimeError('Cutover database command failed; no success or partial inventory is accepted')
    return json.loads(result.stdout.strip())


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=('plan', 'apply'))
    parser.add_argument('--config', required=True, help='Explicit operator JSON; never a dotenv file')
    parser.add_argument('--manifest', help='Reviewed manifest for apply')
    parser.add_argument('--confirm-sha256', help='Must match the reviewed manifest exactly')
    parser.add_argument('--allow-non-test', action='store_true', help='Separate operator gate, not deployment approval')
    args = parser.parse_args(argv)
    try:
        config = load_config(args.config, args.allow_non_test)
        schema = config['schema']
        # Validate the schema using the same SQL boundary before interpolating it in a read-only query.
        render_apply_sql(build_manifest([], '2000-01-01T00:00:00Z'), schema)
        if args.action == 'plan':
            snapshot = database_json(config, f"""BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL search_path={schema},pg_catalog;
SELECT json_build_object('cutoff',to_char(CURRENT_TIMESTAMP AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
    'unowned', (SELECT count(*) FROM farms f WHERE NOT EXISTS(SELECT 1 FROM farm_memberships m
        WHERE m.farm_id=f.id AND m.farm_role='FARM_OWNER')),
    'farms',COALESCE((SELECT json_agg(json_build_object('farmId',f.id,'ownerUserId',m.user_id) ORDER BY f.id)
        FROM farms f JOIN farm_memberships m ON m.farm_id=f.id AND m.farm_role='FARM_OWNER'),'[]'::json));
COMMIT;""")
            if snapshot['unowned']:
                raise ValueError('Unowned farms require review before planning cutover')
            output = build_manifest(snapshot['farms'], snapshot['cutoff'])
        else:
            if not args.manifest:
                raise ValueError('Apply requires a reviewed manifest file')
            manifest_path = Path(args.manifest)
            if manifest_path.stat().st_size > 20_000_000:
                raise ValueError('Manifest is too large')
            manifest = validate_manifest(json.loads(manifest_path.read_text(encoding='utf-8')))
            if args.confirm_sha256 != manifest['sha256']:
                raise ValueError('Explicit SHA256 confirmation is required')
            output = database_json(config, render_apply_sql(manifest, schema))
        print(json.dumps(output, ensure_ascii=True, indent=2))
        return 0
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError):
        # Do not echo driver errors, config paths/contents, SQL or secrets to chat/CI logs.
        print('Cutover refused or failed. Check the explicit configuration, manifest and isolated connection.', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
