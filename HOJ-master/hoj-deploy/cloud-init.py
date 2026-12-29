"""Generate credentials for a NEW single-host or two-host installation. Requires Python 3.9+ and bcrypt."""
import argparse
import base64
import hashlib
import ipaddress
import os
from pathlib import Path
import re
import secrets

import bcrypt


def private_ip(value):
    address = ipaddress.IPv4Address(value)
    if not any(address in ipaddress.ip_network(cidr) for cidr in ('10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16')):
        raise argparse.ArgumentTypeError('Use a private IPv4 address')
    return str(address)


def password():
    return 'h' + secrets.token_hex(24)


def database_user(username, schema, secret):
    # MySQL 8.0 in compose.yaml uses mysql_native_password.
    digest = hashlib.sha1(hashlib.sha1(secret.encode()).digest()).hexdigest().upper()
    return (f"CREATE USER '{username}'@'%' IDENTIFIED WITH mysql_native_password AS '*{digest}';\n"
            f"GRANT ALL ON {schema}.* TO '{username}'@'%';\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('directory', type=Path)
    parser.add_argument('--single-host', action='store_true', help='Generate credentials for one host running app and judge together')
    parser.add_argument('--app-ip', type=private_ip, help='Private IPv4 of the application host (required for two-host mode)')
    parser.add_argument('--judge-ip', type=private_ip, help='Private IPv4 of the standalone judge host (required for two-host mode)')
    parser.add_argument('--cases', required=True, help='Shared test case mount path on Linux host(s)')
    args = parser.parse_args()
    folder = args.directory.resolve()
    if args.single_host:
        if args.judge_ip:
            parser.error('Do not pass --judge-ip with --single-host')
        app_ip = args.app_ip or '127.0.0.1'
        db_public_host = 'hoj-mysql'
        nacos_bind_ip = '127.0.0.1'
    else:
        if not args.app_ip or not args.judge_ip:
            parser.error('Two-host mode requires both --app-ip and --judge-ip (or pass --single-host)')
        if args.app_ip == args.judge_ip:
            parser.error('The judge needs its own host in two-host mode (or pass --single-host)')
        app_ip = args.app_ip
        db_public_host = args.app_ip
        nacos_bind_ip = args.app_ip
    if not re.fullmatch(r'/[A-Za-z0-9_./-]+', args.cases) or '..' in args.cases.split('/') or not Path(args.cases).name:
        parser.error('Use an absolute Linux mount path')
    if folder.is_relative_to(Path(__file__).resolve().parents[2]) or any(c in str(folder) for c in "\r\n'$#"):
        parser.error('Choose a directory outside the checkout without special characters')
    os.umask(0o077)
    folder.mkdir(mode=0o700, parents=True, exist_ok=False)

    shared = dict(HOJ_APP_IP=app_ip, HOJ_CASES_DIR=args.cases,
                  HOJ_REDIS_PASSWORD=password(), HOJ_NACOS_PASSWORD=password())
    app = dict(shared, HOJ_DB_ROOT=password(), HOJ_APP_PASSWORD=password(),
               HOJ_REGISTRY_PASSWORD=password(), HOJ_JWT_SECRET=password(), HOJ_JUDGE_TOKEN=password(),
               HOJ_NACOS_BIND_IP=nacos_bind_ip, HOJ_NACOS_IDENTITY=password(),
               HOJ_NACOS_TOKEN=base64.b64encode(secrets.token_bytes(48)).decode(),
               HOJ_BOOTSTRAP_SQL=(folder / 'bootstrap.sql').as_posix())
    admin = secrets.token_hex(10)
    nacos_hash = bcrypt.hashpw(shared['HOJ_NACOS_PASSWORD'].encode(), bcrypt.gensalt(prefix=b'2a')).decode()
    sql = database_user('hoj_app', 'hoj', app['HOJ_APP_PASSWORD'])
    sql += database_user('hoj_registry', 'nacos', app['HOJ_REGISTRY_PASSWORD'])
    # The datasource and Jedis pool consume Nacos before StartupRunner can publish its configuration.
    config = f"""hoj:
  jwt:
    secret: {app['HOJ_JWT_SECRET']}
    expire: 86400
    checkRefreshExpire: 43200
    header: token
  judge:
    token: {app['HOJ_JUDGE_TOKEN']}
  db:
    host: hoj-mysql
    port: 3306
    public-host: {db_public_host}
    public-port: 3306
    name: hoj
    username: hoj_app
    password: {app['HOJ_APP_PASSWORD']}
  redis:
    host: hoj-redis
    port: 6379
    password: {app['HOJ_REDIS_PASSWORD']}"""
    sql += f"UPDATE nacos.config_info SET content='{config}',md5=MD5(content) WHERE data_id='hoj-prod.yml';\n"
    sql += "DELETE FROM nacos.config_info WHERE data_id='hoj-dev.yml';\n"
    sql += f"""INSERT INTO nacos.users(username,password,enabled) VALUES ('hoj_service','{nacos_hash}',1);
INSERT INTO nacos.roles(username,role) VALUES ('hoj_service','ROLE_ADMIN');
UPDATE hoj.user_info SET password='{hashlib.md5(admin.encode()).hexdigest()}', credential_version=credential_version+1 WHERE username='root';
"""
    # Only this file is mounted for the mysql UID. The parent directory stays owner-only.
    bootstrap = folder / 'bootstrap.sql'
    bootstrap.write_text(sql, encoding='utf8')
    bootstrap.chmod(0o644)
    (folder / 'initial-admin').write_text(admin + '\n', encoding='utf8')
    files = [('app.env', app)]
    if not args.single_host:
        files.append(('judge.env', dict(shared, HOJ_JUDGE_IP=args.judge_ip)))
    for name, settings in files:
        (folder / name).write_text(''.join(f"{key}='{value}'\n" for key, value in settings.items()), encoding='utf8')


if __name__ == '__main__':
    main()
