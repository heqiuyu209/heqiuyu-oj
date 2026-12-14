"""Offline HOJ volume backup, restore into empty Compose volumes, and compare."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess

REQUIRED = {'hoj-local-' + name for name in (
    'mysql-data-v2', 'redis-data', 'files', 'testcases', 'ai-secrets', 'remote-secrets')}
RAG = {'hoj-local-rag-identity', 'hoj-local-rag-data'}
OPTIONAL = RAG | {'hoj-local-knowledge-media'}
IMAGE = 'mysql:8.0'


def docker(*args, **kwargs):
    return subprocess.run(['docker', *args], check=True, **kwargs)


def lines(*args):
    return docker(*args, stdout=subprocess.PIPE, text=True).stdout.splitlines()


def volumes(project):
    label = 'label=com.docker.compose.project=' + project
    if lines('ps', '-q', '--filter', label):
        raise SystemExit('Stop the entire site and its judge before copying volumes')
    result = {}
    for name in lines('volume', 'ls', '-q', '--filter', label):
        logical = lines('volume', 'inspect', '--format', '{{index .Labels "com.docker.compose.volume"}}', name)[0]
        if logical not in REQUIRED | OPTIONAL:
            continue
        if logical in result or lines('ps', '-q', '--filter', 'volume=' + name):
            raise SystemExit('Duplicate or active volume: ' + logical)
        result[logical] = name
    if not REQUIRED <= result.keys() or (result.keys() & RAG and not RAG <= result.keys()):
        raise SystemExit('Incomplete HOJ volume set. Check the project name and Compose overlays')
    return result


def helper(name, *command, writable=False, **kwargs):
    mount = 'type=volume,source=' + name + ',target=/data,volume-nocopy'
    docker('run', '--rm', '--pull', 'never', '--network', 'none', '-i',
           '--tmpfs', '/var/lib/mysql', '--mount', mount if writable else mount + ',readonly',
           '--entrypoint', command[0], IMAGE, *command[1:], **kwargs)


def checksum(path):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest()


def save(folder, mapping):
    folder.mkdir(mode=0o700, exist_ok=False)
    records = {}
    for logical, name in sorted(mapping.items()):
        path = folder / (logical + '.tar')
        with path.open('xb') as stream:
            helper(name, 'tar', '--numeric-owner', '-C', '/data', '-cf', '-', '.', stdout=stream)
        records[logical] = checksum(path)
    compare(folder, mapping)
    (folder / 'manifest.json').write_text(json.dumps(records, indent=2), encoding='utf8')


def compare(folder, mapping):
    for logical, name in sorted(mapping.items()):
        with (folder / (logical + '.tar')).open('rb') as stream:
            helper(name, 'tar', '--numeric-owner', '-C', '/data', '-df', '-', stdin=stream)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['backup', 'restore', 'verify'])
    parser.add_argument('project', help='Explicit Compose project name')
    parser.add_argument('directory', type=Path)
    args = parser.parse_args()
    if not re.fullmatch('[a-z0-9][a-z0-9_-]*', args.project):
        parser.error('Invalid Compose project name')
    folder = args.directory.resolve()
    if folder.is_relative_to(Path(__file__).resolve().parents[2]):
        parser.error('Keep backups outside the project checkout')
    os.umask(0o077)
    mapping = volumes(args.project)
    if args.action == 'backup':
        save(folder, mapping)
    else:
        records = json.loads((folder / 'manifest.json').read_text(encoding='utf8'))
        if records.keys() != mapping.keys():
            raise SystemExit('Backup and target volume sets differ')
        for logical, name in mapping.items():
            if checksum(folder / (logical + '.tar')) != records[logical]:
                raise SystemExit('Checksum mismatch: ' + logical)
            if args.action == 'restore':
                helper(
                    name,
                    'sh',
                    '-ec',
                    'for entry in /data/* /data/.[!.]* /data/..?*; do [ -e "$entry" ] || [ -L "$entry" ] || continue; [ "${entry##*/}" = "lost+found" ] && [ -d "$entry" ] && [ ! -L "$entry" ] && continue; exit 1; done',
                )
        if args.action == 'restore':
            for logical, name in sorted(mapping.items()):
                with (folder / (logical + '.tar')).open('rb') as stream:
                    helper(name, 'tar', '--numeric-owner', '-C', '/data', '-xpf', '-', writable=True, stdin=stream)
        compare(folder, mapping)
    print(args.action, 'verified', len(mapping), 'volumes')


if __name__ == '__main__':
    main()
