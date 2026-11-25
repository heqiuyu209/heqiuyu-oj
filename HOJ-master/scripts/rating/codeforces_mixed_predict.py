"""Apply the offline mixed Div.2/Div.3 update configuration to a contest."""
import argparse
import json
import math
from pathlib import Path

from codeforces_precision import fast_contest_delta


def update(model_path,players_path,division):
    payload=json.loads(model_path.read_text(encoding='utf-8'))
    parameters=payload['parameters']
    weights=payload['division_weights']
    if division not in weights:raise ValueError('division is not supported by this model')
    players=json.loads(players_path.read_text(encoding='utf-8'))
    if len(players)<2:raise ValueError('need at least two rated contestants')
    if any(type(row.get('rating')) is not int or not row.get('uid') for row in players):
        raise ValueError('each contestant needs uid, integer rating and canonical place')
    ordered=sorted(float(row['place']) for row in players)
    for value in set(ordered):
        positions=[i+1 for i,place in enumerate(ordered) if place==value]
        if not math.isfinite(value) or value!=(positions[0]+positions[-1])/2:
            raise ValueError('tied place must be average occupied positions')
    weight=weights[division]
    rate=parameters['learning_rate']*weight
    if not math.isfinite(rate) or not 0<=rate<=1:raise ValueError('effective learning rate outside range')
    changes=fast_contest_delta(players,parameters['scale'],rate) if rate else {row['uid']:0 for row in players}
    return {'division':division,'weight':weight,'effective_learning_rate':rate,
        'players':[{'uid':row['uid'],'old_rating':row['rating'],'delta':changes[row['uid']],
            'new_rating':row['rating']+changes[row['uid']]} for row in players]}


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--model',type=Path,required=True)
    parser.add_argument('--players',type=Path,required=True)
    parser.add_argument('--division',choices=['div2','div3'],required=True)
    args=parser.parse_args()
    try:print(json.dumps(update(args.model,args.players,args.division),ensure_ascii=False,indent=2))
    except (ValueError,KeyError,OSError) as error:parser.exit(2,f'Mixed rating prediction: {error}\n')
