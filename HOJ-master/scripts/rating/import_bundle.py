"""Import one browser-exported contest bundle into the validated existing submission pipeline."""
import argparse
import hashlib
import json
import re
import shutil
import sys
import tempfile
from contextlib import ExitStack
from pathlib import Path
from urllib.parse import urlsplit

from import_submissions import import_data
from rating_model import write_json


def replace_outputs(staged, backups):
    """Replace generated directories after validation, or restore the prior outputs."""
    installed, moved = [], []
    try:
        for target, source in staged.items():
            if target.exists():
                target.rename(backups[target])
                moved.append(target)
            source.rename(target)
            installed.append(target)
    except BaseException:
        recovery_errors = []
        for target in reversed(installed):
            try:
                target.rename(staged[target])
            except OSError as error:
                recovery_errors.append(str(error))
        for target in reversed(moved):
            try:
                backups[target].rename(target)
            except OSError as error:
                recovery_errors.append(f'{backups[target]} -> {target}: {error}')
        if recovery_errors:
            raise OSError('could not restore outputs; keep staging directories for recovery: ' + '; '.join(recovery_errors))
        raise


def unpack(args):
    bundle_bytes=args.bundle.read_bytes()
    payload=json.loads(bundle_bytes.decode('utf-8-sig'))
    if payload.get('schema_version')!=1 or payload.get('bundle_type')!='hoj-contest-rating-data':
        raise ValueError('unsupported contest bundle')
    cid=str(payload['contest_id'])
    if not cid.isdecimal():
        raise ValueError('invalid contest ID')
    origin=urlsplit(payload.get('source_origin',''))
    if origin.scheme!='https' or origin.hostname not in ('www.cdutetcoj.xyz','cdutetcoj.xyz'):
        raise ValueError('unexpected bundle source; do not merge data from another rating population')
    scope=payload.get('scope',{})
    if scope.get('only_mine') is not False or scope.get('remove_star') is not True or scope.get('contains_end') is not True or scope.get('keyword'):
        raise ValueError('bundle export must contain all unstarred users without keyword filters')
    rank_pages=payload['rank_pages']
    if not rank_pages:
        raise ValueError('empty rank pages')
    expected=rank_pages[0]['data']['total'],rank_pages[0]['data']['pages'],rank_pages[0]['data']['size']
    total,count,size=expected
    if total<1 or size<1 or count!=max(1,(total+size-1)//size) or len(rank_pages)!=count:
        raise ValueError('incomplete rank bundle')
    rows,seen=[],set()
    for index,page in enumerate(rank_pages,1):
        data=page['data']
        if page.get('status')!=200 or data.get('current')!=index or (data['total'],data['pages'],data['size'])!=expected:
            raise ValueError('inconsistent rank bundle pagination')
        if len(data['records'])!=min(size,total-(index-1)*size):
            raise ValueError('rank bundle has missing records')
        for row in data['records']:
            if row.get('uid') in seen:
                raise ValueError('duplicate ranking user')
            seen.add(row.get('uid'));rows.append(row)
    if len(rows)!=total:
        raise ValueError('incomplete ranking records')
    data_parent=(args.data_root/f'contest-{cid}').resolve()
    report_parent=(args.out_root/f'contest-{cid}').resolve()
    raw, data, output=data_parent/'bundle', data_parent/'official', report_parent/'official'
    targets={raw:{'rank.json','contest-info.json','official-cutoff.json','bundle-metadata.json'},
             data:{'events.csv','contests.csv','all-submissions.csv','export-metadata.json'}}
    targets.setdefault(output,set()).update({'cutoff-rating-preview.csv','problem-trials.csv','submission-review.json'})
    if any(left in right.parents for left in targets for right in targets if left != right):
        raise ValueError('bundle output directories must not contain one another')
    if any(target in args.bundle.resolve().parents for target in targets):
        raise ValueError('keep the source bundle outside the generated directories')
    with ExitStack() as locks:
        parents=sorted({target.parent for target in targets})
        for parent in parents:
            parent.mkdir(parents=True,exist_ok=True)
            lock=parent/'.bundle-import.lock'
            try:
                lock.mkdir()
            except FileExistsError as error:
                raise ValueError(f'an import is already in progress or left a lock at {lock}') from error
            locks.callback(lock.rmdir)
        for target in targets:
            if target.is_symlink() or (target.exists() and (not target.is_dir() or target.resolve()!=target)):
                raise ValueError(f'expected a regular output directory: {target}')
        roots={}; backups={}
        try:
            for parent in parents:
                roots[parent]=Path(tempfile.mkdtemp(prefix='.bundle-import-',dir=parent))
            staged={target:roots[target.parent]/target.name for target in targets}
            for directory in staged.values():
                directory.mkdir()
            source=staged[raw]
            write_json(source/'rank.json',{'status':200,'data':{'records':rows,'total':total,'size':total,'current':1,'pages':1}})
            write_json(source/'contest-info.json',payload['contest_info'])
            write_json(source/'official-cutoff.json',payload['official_cutoff'])
            paths=[]
            for index,page in enumerate(payload['submission_pages'],1):
                path=source/f'submissions-page-{index}.json'
                write_json(path,page);paths.append(path)
            report=import_data(argparse.Namespace(pages=paths,rank=source/'rank.json',contest_info=source/'contest-info.json',
                official_cutoff=source/'official-cutoff.json',cid=cid,assumed_rating=args.assumed_rating,
                data_out=staged[data],out=staged[output]))
            write_json(source/'bundle-metadata.json',{'bundle_sha256':hashlib.sha256(bundle_bytes).hexdigest(),
                'source_origin':payload['source_origin'],'captured_at':payload['captured_at'],'contest_id':cid,'scope':scope})
            for target,names in targets.items():
                if not target.is_dir():
                    continue
                for item in target.iterdir():
                    managed=item.name in names or (target==raw and re.fullmatch(r'submissions-page-[1-9][0-9]*\.json',item.name))
                    if managed:
                        if not item.is_file() or item.is_symlink():
                            raise ValueError(f'expected a regular generated file: {item}')
                        continue
                    destination=staged[target]/item.name
                    if item.is_dir() and not item.is_symlink():
                        shutil.copytree(item,destination,symlinks=True)
                    else:
                        shutil.copy2(item,destination,follow_symlinks=False)
            previous={target:source.with_name(f'previous-{source.name}') for target,source in staged.items()}
            try:
                replace_outputs(staged,previous)
            except BaseException:
                backups={target:path for target,path in previous.items() if path.exists()}
                raise
        finally:
            for directory in roots.values():
                if not any(path.parent==directory for path in backups.values()):
                    try:
                        shutil.rmtree(directory)
                    except OSError as error:
                        print(f'bundle import: could not clean temporary files at {directory}: {error}', file=sys.stderr)
    return {'contest_id':cid,'summary':report['official_summary'],'extended_rank_verified':report['extended_rank_verified'],
            'data_directory':str(args.data_root/f'contest-{cid}'/'official')}


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--bundle',type=Path,required=True)
    parser.add_argument('--data-root',type=Path,default=Path(__file__).parent/'data')
    parser.add_argument('--out-root',type=Path,default=Path(__file__).parent/'artifacts')
    parser.add_argument('--assumed-rating',type=int,default=1400)
    args=parser.parse_args()
    try:
        print(json.dumps(unpack(args),ensure_ascii=False,indent=2))
    except (ValueError,OSError,KeyError,TypeError) as error:
        parser.exit(2,f'bundle import: {error}\n')
