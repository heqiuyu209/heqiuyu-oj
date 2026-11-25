"""Import one browser-exported contest bundle into the validated existing submission pipeline."""
import argparse
import json
from pathlib import Path
from urllib.parse import urlsplit

from import_submissions import import_data
from rating_model import digest, write_json


def unpack(args):
    payload=json.loads(args.bundle.read_text(encoding='utf-8-sig'))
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
    target=args.data_root/f'contest-{cid}'/'bundle'
    target.mkdir(parents=True,exist_ok=True)
    write_json(target/'rank.json',{'status':200,'data':{'records':rows,'total':total,'size':total,'current':1,'pages':1}})
    write_json(target/'contest-info.json',payload['contest_info'])
    write_json(target/'official-cutoff.json',payload['official_cutoff'])
    paths=[]
    for index,page in enumerate(payload['submission_pages'],1):
        path=target/f'submissions-page-{index}.json'
        write_json(path,page);paths.append(path)
    report=import_data(argparse.Namespace(pages=paths,rank=target/'rank.json',contest_info=target/'contest-info.json',
        official_cutoff=target/'official-cutoff.json',cid=cid,assumed_rating=args.assumed_rating,
        data_out=args.data_root/f'contest-{cid}'/'official',out=args.out_root/f'contest-{cid}'/'official'))
    write_json(target/'bundle-metadata.json',{'bundle_sha256':digest(args.bundle),'source_origin':payload['source_origin'],
        'captured_at':payload['captured_at'],'contest_id':cid,'scope':scope})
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
