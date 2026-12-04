"""Use frozen CF Div.2 calibration and update models without training."""
import argparse
import json
from pathlib import Path

from codeforces_precision import fast_contest_delta, task_predict


def predict_task(model_path,features_path,pid):
    model=json.loads(model_path.read_text(encoding='utf-8'))['model']
    rows=json.loads(features_path.read_text(encoding='utf-8'))['rows']
    row=next((row for row in rows if row['pid']==pid),None)
    if row is None:raise ValueError('task requires completed-contest features; no text-only cold-start model')
    # Official reference rating is intentionally never passed to inference.
    inputs={'features':row['features'],'tags':row.get('tags',[])}
    return {'pid':pid,'rating':task_predict(inputs,model),'model_scope':'CF Div.2 after-contest difficulty',
        'attempts':row['attempts'],'official_reference_used':False}


def update_contest(model_path,players_path):
    parameters=json.loads(model_path.read_text(encoding='utf-8'))['parameters']
    players=json.loads(players_path.read_text(encoding='utf-8'))
    changes=fast_contest_delta(players,parameters['scale'],parameters['learning_rate'])
    return {'parameters':parameters,'players':[{'uid':row['uid'],'old_rating':row['rating'],
        'delta':changes[row['uid']],'new_rating':row['rating']+changes[row['uid']]} for row in players]}


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    commands=parser.add_subparsers(dest='command',required=True)
    task=commands.add_parser('task')
    task.add_argument('--model',type=Path,required=True)
    task.add_argument('--features',type=Path,required=True)
    task.add_argument('--pid',required=True)
    contest=commands.add_parser('contest')
    contest.add_argument('--model',type=Path,required=True)
    contest.add_argument('--players',type=Path,required=True,help='JSON list of uid, integer rating, canonical fractional place')
    args=parser.parse_args()
    try:
        result=predict_task(args.model,args.features,args.pid) if args.command=='task' else update_contest(args.model,args.players)
        print(json.dumps(result,ensure_ascii=False,indent=2))
    except (ValueError,KeyError,OSError) as error:parser.exit(2,f'CF rating prediction: {error}\n')
