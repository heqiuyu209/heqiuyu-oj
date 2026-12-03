"""Mixed Div.2 / Div.3 chronological CF task-rating calibration and frozen replication.

Requires numpy. Reuses Codeforces attempt/cohort features from codeforces_precision
and split definitions from codeforces_mixed without modifying frozen v1 artifacts.
"""
import argparse
import hashlib
import json
import math
from collections import Counter, defaultdict
from datetime import datetime, timezone
from pathlib import Path

import numpy as np

from codeforces_data import write_csv
from codeforces_mixed import load_mixed, select_period, split_ids
from codeforces_precision import cluster_interval, ridge_fit, task_features, task_metrics, task_predict
from rating_model import digest, load_observations, timestamp, write_json


def load_mixed_task_inputs(inputs, start=None, end=None):
    """Load and validate mixed Div.2/Div.3 contests, problems, attempts, and rated people."""
    inputs = tuple(inputs)
    people, contests, sources = load_mixed(inputs)
    people, contests = select_period(people, contests, start, end)
    items = []
    catalog = {}
    seen_observations = set()
    for source, fingerprint in zip(inputs, sources):
        events_path = source / 'events.csv'
        events_bytes = events_path.read_bytes()
        problem_bytes = (source / 'problems.json').read_bytes()
        raw_items, _ = load_observations(events_path, 'contest', source_bytes=events_bytes)
        source_problems = json.loads(problem_bytes)
        fingerprint.update(events_sha256=hashlib.sha256(events_bytes).hexdigest(),
                           problems_sha256=hashlib.sha256(problem_bytes).hexdigest())
        for pid, problem in source_problems.items():
            cid = str(problem['contest_id'])
            if cid not in contests:
                continue
            if pid in catalog:
                raise ValueError(f'duplicate problem across input directories: {pid}')
            catalog[pid] = problem
        for item in raw_items:
            cid = item.session_id.split(':', 1)[1] if ':' in item.session_id else ''
            if cid not in contests:
                continue
            key = (item.uid, item.pid, item.session_id)
            if key in seen_observations:
                raise ValueError(f'duplicate observation across input directories: {key}')
            seen_observations.add(key)
            items.append(item)
    return items, catalog, people, contests, sources


def extract_mixed_task_features(items, catalog, people, contests):
    """Compute completed-contest task features plus explicit division indicators."""
    rows = task_features(items, catalog, people)
    for row in rows:
        division = contests[row['cid']]['division']
        row['division'] = division
        row['features']['is_div3'] = 1.0 if division == 'div3' else 0.0
        row['features']['div3_index'] = row['features']['index'] if division == 'div3' else 0.0
    return rows


def evaluate_by_division(rows, predictions):
    """Compute overall, per-division, and balanced task calibration metrics."""
    overall = task_metrics(rows, predictions)
    by_division = {}
    for division in ('div2', 'div3'):
        indices = [i for i, row in enumerate(rows) if row['division'] == division]
        if not indices:
            raise ValueError(f'missing {division} tasks in evaluation split')
        by_division[division] = task_metrics([rows[i] for i in indices], [predictions[i] for i in indices])
    return {
        **overall,
        'balanced_mae': float(np.mean([by_division['div2']['mae'], by_division['div3']['mae']])),
        'balanced_rmse': float(np.mean([by_division['div2']['rmse'], by_division['div3']['rmse']])),
        'by_division': by_division,
    }


def fit_division_index_baseline(train_rows):
    """Fit training-only median reference ratings grouped by (division, index letter)."""
    by_div_index = defaultdict(list)
    by_div = defaultdict(list)
    all_refs = []
    for row in train_rows:
        ref = row['reference_rating']
        div = row['division']
        letter = row['index'][0]
        by_div_index[f'{div}:{letter}'].append(ref)
        by_div[div].append(ref)
        all_refs.append(ref)
    by_index = defaultdict(list)
    for row in train_rows:
        by_index[row['index'][0]].append(row['reference_rating'])
    return {
        'by_division_index': {k: float(np.median(v)) for k, v in sorted(by_div_index.items())},
        'by_division': {k: float(np.median(v)) for k, v in sorted(by_div.items())},
        'by_index': {k: float(np.median(v)) for k, v in sorted(by_index.items())},
        'fallback': float(np.median(all_refs)),
    }


def predict_division_index_baseline(rows, baseline):
    div_preds = []
    naive_preds = []
    for row in rows:
        key = f"{row['division']}:{row['index'][0]}"
        if key in baseline['by_division_index']:
            div_preds.append(baseline['by_division_index'][key])
        elif row['division'] in baseline['by_division']:
            div_preds.append(baseline['by_division'][row['division']])
        else:
            div_preds.append(baseline['fallback'])
        naive_preds.append(baseline['by_index'].get(row['index'][0], baseline['fallback']))
    return div_preds, naive_preds


def mixed_task_calibration(rows, split, penalties, base_task_model=None):
    """Fit candidate models on training only, select on validation balanced MAE, evaluate on test."""
    labeled = [row for row in rows if isinstance(row['reference_rating'], (int, float))]
    train_ids, valid_ids, test_ids = set(split['training']), set(split['validation']), set(split['test'])
    train = [row for row in labeled if row['cid'] in train_ids]
    valid = [row for row in labeled if row['cid'] in valid_ids]
    held = [row for row in labeled if row['cid'] in test_ids]
    if min(len(train), len(valid), len(held)) < 10:
        raise ValueError('insufficient official task labels for mixed calibration')
    for name, subset in (('training', train), ('validation', valid), ('test', held)):
        counts = Counter(row['division'] for row in subset)
        if min(counts['div2'], counts['div3']) < 5:
            raise ValueError(f'insufficient {name} labels per division: {dict(counts)}')

    tag_counts = Counter(tag for row in train for tag in set(row['tags']))
    tags = sorted('tag:' + tag for tag, count in tag_counts.items() if count >= 4)
    basic = ['difficulty']
    rich = ['difficulty', 'index', 'log_attempts', 'ability_mean', 'ability_sd', 'log_uncertainty', 'duration_hours']
    rich_div = rich + ['is_div3', 'div3_index']
    feature_sets = [
        ('basic', basic),
        ('rich', rich),
        ('rich_div', rich_div),
        ('rich_tags', rich + tags),
        ('rich_div_tags', rich_div + tags),
    ]
    if all('cohort_difficulty' in row['features'] for row in train):
        cohort = rich + ['cohort_difficulty', 'cohort_solve_fraction', 'attempt_fraction']
        cohort_div = cohort + ['is_div3']
        cohort_div_index = cohort + ['is_div3', 'div3_index']
        feature_sets.extend([
            ('cohort_only', ['cohort_difficulty']),
            ('cohort', cohort),
            ('cohort_div', cohort_div),
            ('cohort_div_index', cohort_div_index),
            ('cohort_tags', cohort + tags),
            ('cohort_div_tags', cohort_div + tags),
            ('cohort_div_index_tags', cohort_div_index + tags),
        ])

    candidates = []
    for set_name, features in feature_sets:
        for penalty in penalties:
            model = ridge_fit(train, features, penalty)
            valid_preds = [task_predict(row, model) for row in valid]
            score = evaluate_by_division(valid, valid_preds)
            candidates.append({'name': set_name, 'model': model, 'validation': score})

    winner = min(
        candidates,
        key=lambda row: (
            row['validation']['balanced_mae'],
            row['validation']['mae'],
            len(row['model']['features']),
            -row['model']['penalty'],
        ),
    )
    model = winner['model']
    predictions = [task_predict(row, model) for row in held]
    test_metrics = evaluate_by_division(held, predictions)

    baseline_model = fit_division_index_baseline(train)
    div_index_preds, naive_index_preds = predict_division_index_baseline(held, baseline_model)
    div_index_test = evaluate_by_division(held, div_index_preds)
    naive_index_test = evaluate_by_division(held, naive_index_preds)

    affine = min(
        [row for row in candidates if row['model']['features'] == basic],
        key=lambda row: row['validation']['balanced_mae'],
    )['model']
    affine_test = evaluate_by_division(held, [task_predict(row, affine) for row in held])

    v1_comparison = None
    if base_task_model is not None:
        v1_preds = [task_predict(row, base_task_model) for row in held]
        v1_comparison = evaluate_by_division(held, v1_preds)

    groups = defaultdict(list)
    for row, pred in zip(held, predictions):
        groups[row['cid']].append(abs(row['reference_rating'] - pred))
    interval = cluster_interval([float(np.mean(groups[cid])) for cid in split['test'] if cid in groups])

    return {
        'model_type': 'ridge-mixed-div23-task-rating-calibration',
        'selection_metric': 'validation balanced division MAE (0.5*Div2 + 0.5*Div3)',
        'train_tasks': len(train),
        'validation_tasks': len(valid),
        'test_tasks': len(held),
        'counts_by_division': {
            'training': dict(Counter(row['division'] for row in train)),
            'validation': dict(Counter(row['division'] for row in valid)),
            'test': dict(Counter(row['division'] for row in held)),
        },
        'selected_candidate': winner['name'],
        'selected_validation': winner['validation'],
        'test': test_metrics,
        'division_index_median_test': div_index_test,
        'naive_index_median_test': naive_index_test,
        'difficulty_affine_test': affine_test,
        'frozen_v1_div2_only_test': v1_comparison,
        'division_index_baseline_model': baseline_model,
        'contest_mean_mae_95': interval,
        'model': model,
        'candidates': [
            {
                'name': row['name'],
                'feature_count': len(row['model']['features']),
                'penalty': row['model']['penalty'],
                'validation': row['validation'],
            }
            for row in candidates
        ],
        'selection_used_test': False,
        'official_test_labels_used_for_features': False,
        'predictions': [
            {
                'pid': row['pid'],
                'cid': row['cid'],
                'division': row['division'],
                'index': row['index'],
                'estimate': pred,
                'reference_rating': row['reference_rating'],
                'absolute_error': abs(pred - row['reference_rating']),
            }
            for row, pred in zip(held, predictions)
        ],
    }


def evaluate_frozen_replication(rows, contests, test_start, model, baseline_model, base_task_model=None):
    """Evaluate frozen mixed model and frozen baseline on untouched earlier replication period."""
    test_ids = [
        cid
        for cid, c in sorted(contests.items(), key=lambda item: timestamp(item[1]['start']))
        if timestamp(c['start']) >= test_start
    ]
    test_set = set(test_ids)
    held = [
        row
        for row in rows
        if row['cid'] in test_set and isinstance(row['reference_rating'], (int, float))
    ]
    predictions = [task_predict(row, model) for row in held]
    test_metrics = evaluate_by_division(held, predictions)
    div_index_preds, naive_index_preds = predict_division_index_baseline(held, baseline_model)
    div_index_test = evaluate_by_division(held, div_index_preds)
    naive_index_test = evaluate_by_division(held, naive_index_preds)
    v1_comparison = (
        evaluate_by_division(held, [task_predict(row, base_task_model) for row in held])
        if base_task_model is not None
        else None
    )
    groups = defaultdict(list)
    for row, pred in zip(held, predictions):
        groups[row['cid']].append(abs(row['reference_rating'] - pred))
    interval = cluster_interval([float(np.mean(groups[cid])) for cid in test_ids if cid in groups])
    return {
        'model_frozen': True,
        'test_contests': test_ids,
        'test_tasks': len(held),
        'counts_by_division': dict(Counter(row['division'] for row in held)),
        'test': test_metrics,
        'division_index_median_test': div_index_test,
        'naive_index_median_test': naive_index_test,
        'frozen_v1_div2_only_test': v1_comparison,
        'contest_mean_mae_95': interval,
        'predictions': [
            {
                'pid': row['pid'],
                'cid': row['cid'],
                'division': row['division'],
                'index': row['index'],
                'estimate': pred,
                'reference_rating': row['reference_rating'],
                'absolute_error': abs(pred - row['reference_rating']),
            }
            for row, pred in zip(held, predictions)
        ],
    }


def mixed_task_readiness(report):
    """Apply preset offline task thresholds jointly across overall, Div.2, and Div.3."""
    test = report['test']
    div2 = test['by_division']['div2']
    div3 = test['by_division']['div3']
    baseline = report['division_index_median_test']
    checks = {
        'task_test_count_at_least_40': report['test_tasks'] >= 40,
        'div2_test_count_at_least_20': div2['count'] >= 20,
        'div3_test_count_at_least_20': div3['count'] >= 20,
        'overall_mae_at_most_200': test['mae'] <= 200,
        'div2_mae_at_most_200': div2['mae'] <= 200,
        'div3_mae_at_most_200': div3['mae'] <= 200,
        'overall_within_300_at_least_80_percent': test['within_300'] >= 0.8,
        'div2_within_300_at_least_80_percent': div2['within_300'] >= 0.8,
        'div3_within_300_at_least_80_percent': div3['within_300'] >= 0.8,
        'contest_mae_upper_95_at_most_250': report['contest_mean_mae_95'][1] <= 250,
        'beats_division_index_baseline_by_20_percent': test['mae'] <= 0.8 * baseline['mae'],
    }
    if report.get('frozen_v1_div2_only_test') is not None:
        v1_div3 = report['frozen_v1_div2_only_test']['by_division']['div3']
        checks['improves_div3_mae_over_v1_div2_only'] = div3['mae'] < v1_div3['mae']
    return {'checks': checks, 'offline_criteria_met': all(checks.values())}


def write_review(out, primary, replication, primary_ready, replication_ready):
    p_test = primary['test']
    r_test = replication['test']
    lines = [
        '# Div.2 / Div.3 混合题目难度校准实验',
        '',
        f"验证集按平衡 MAE（Div.2 与 Div.3 各占 50%）选出候选 `{primary['selected_candidate']}`"
        f"（惩罚系数 `penalty={primary['model']['penalty']:g}`，特征数 `{len(primary['model']['features'])}`）。",
        '',
        '特征完全来自已完赛的作答与群体分布（`codeforces_precision.task_features` + 赛制指示特征 `is_div3`/`div3_index`），官方参考分仅用于训练和验证，测试标签不参与任何特征构造或选参。',
        '',
        '## 主时段与独立复核汇总',
        '',
        '| 指标 | 主时段测试（混合模型） | 主时段基线（同赛制题序中位分） | 独立复核（冻结混合模型） | 独立复核基线 |',
        '| --- | --- | --- | --- | --- |',
        f"| 测试题数 | {primary['test_tasks']} ({primary['counts_by_division']['test']}) | {primary['test_tasks']} | {replication['test_tasks']} ({replication['counts_by_division']}) | {replication['test_tasks']} |",
        f"| 总体 MAE（分） | {p_test['mae']:.2f} | {primary['division_index_median_test']['mae']:.2f} | {r_test['mae']:.2f} | {replication['division_index_median_test']['mae']:.2f} |",
        f"| 平衡 MAE（分） | {p_test['balanced_mae']:.2f} | {primary['division_index_median_test']['balanced_mae']:.2f} | {r_test['balanced_mae']:.2f} | {replication['division_index_median_test']['balanced_mae']:.2f} |",
        f"| Div.2 MAE（分） | {p_test['by_division']['div2']['mae']:.2f} | {primary['division_index_median_test']['by_division']['div2']['mae']:.2f} | {r_test['by_division']['div2']['mae']:.2f} | {replication['division_index_median_test']['by_division']['div2']['mae']:.2f} |",
        f"| Div.3 MAE（分） | {p_test['by_division']['div3']['mae']:.2f} | {primary['division_index_median_test']['by_division']['div3']['mae']:.2f} | {r_test['by_division']['div3']['mae']:.2f} | {replication['division_index_median_test']['by_division']['div3']['mae']:.2f} |",
        f"| 总体 200 分内占比 | {p_test['within_200']:.1%} | {primary['division_index_median_test']['within_200']:.1%} | {r_test['within_200']:.1%} | {replication['division_index_median_test']['within_200']:.1%} |",
        f"| 总体 300 分内占比 | {p_test['within_300']:.1%} | {primary['division_index_median_test']['within_300']:.1%} | {r_test['within_300']:.1%} | {replication['division_index_median_test']['within_300']:.1%} |",
        f"| Div.2 300 分内占比 | {p_test['by_division']['div2']['within_300']:.1%} | — | {r_test['by_division']['div2']['within_300']:.1%} | — |",
        f"| Div.3 300 分内占比 | {p_test['by_division']['div3']['within_300']:.1%} | — | {r_test['by_division']['div3']['within_300']:.1%} | — |",
        f"| 场均 MAE 95% 区间 | {primary['contest_mean_mae_95'][0]:.2f}–{primary['contest_mean_mae_95'][1]:.2f} | — | {replication['contest_mean_mae_95'][0]:.2f}–{replication['contest_mean_mae_95'][1]:.2f} | — |",
        '',
    ]
    if primary.get('frozen_v1_div2_only_test') and replication.get('frozen_v1_div2_only_test'):
        pv1 = primary['frozen_v1_div2_only_test']
        rv1 = replication['frozen_v1_div2_only_test']
        lines.extend([
            '## 与原 v1（仅 Div.2）题目校准器直接对比',
            '',
            '| 模型 | 主时段 Div.2 MAE | 主时段 Div.3 MAE | 主时段总体 MAE | 复核 Div.2 MAE | 复核 Div.3 MAE | 复核总体 MAE |',
            '| --- | --- | --- | --- | --- | --- | --- |',
            f"| 原 v1（仅 Div.2 训练） | {pv1['by_division']['div2']['mae']:.2f} | {pv1['by_division']['div3']['mae']:.2f} | {pv1['mae']:.2f} | {rv1['by_division']['div2']['mae']:.2f} | {rv1['by_division']['div3']['mae']:.2f} | {rv1['mae']:.2f} |",
            f"| 新混合模型（Div.2+Div.3） | {p_test['by_division']['div2']['mae']:.2f} | {p_test['by_division']['div3']['mae']:.2f} | {p_test['mae']:.2f} | {r_test['by_division']['div2']['mae']:.2f} | {r_test['by_division']['div3']['mae']:.2f} | {r_test['mae']:.2f} |",
            '',
        ])
    lines.extend([
        '## 离线门槛核验',
        '',
        '| 检查项 | 主时段通过 | 独立复核通过 |',
        '| --- | --- | --- |',
    ])
    for key in primary_ready['checks']:
        p_ok = '是' if primary_ready['checks'][key] else '否'
        r_ok = '是' if replication_ready['checks'].get(key) else '否'
        lines.append(f'| {key} | {p_ok} | {r_ok} |')
    lines.extend([
        '',
        f"结论：主时段全部通过={'是' if primary_ready['offline_criteria_met'] else '否'}；独立复核全部通过={'是' if replication_ready['offline_criteria_met'] else '否'}。",
        '',
        '本实验仅评估 CF Div.2/Div.3 赛后题目难度校准（`publication_applied: false`），尚未包含学校尺度迁移或纯题面冷启动预测。',
        '',
    ])
    (out / 'review.md').write_text('\n'.join(lines), encoding='utf-8')


def run(args):
    items, catalog, people, contests, sources = load_mixed_task_inputs(
        args.inputs, timestamp(args.period_start), timestamp(args.period_end)
    )
    rep_items, rep_catalog, rep_people, rep_contests, rep_sources = load_mixed_task_inputs(
        args.replication_inputs, timestamp(args.replication_start), timestamp(args.replication_end)
    )
    if set(contests) & set(rep_contests):
        raise ValueError('primary and replication contests overlap')
    split = split_ids(contests, timestamp(args.validation_start), timestamp(args.test_start))
    base_model_bytes = args.base_task_model.read_bytes() if args.base_task_model is not None else None
    base_task_model = json.loads(base_model_bytes)['model'] if base_model_bytes is not None else None

    args.out.mkdir(parents=True, exist_ok=True)
    plan = {
        'created_at': datetime.now(timezone.utc).isoformat(),
        'split': split,
        'penalties': args.penalties,
        'task_feature_scale_fixed_before_test': 800,
        'task_rounding': 100,
        'source_inputs': sources,
        'replication_inputs': rep_sources,
        'replication_test_start': args.replication_test_start,
        'primary_period': [args.period_start, args.period_end],
        'replication_period': [args.replication_start, args.replication_end],
        'base_task_model_sha256': hashlib.sha256(base_model_bytes).hexdigest() if base_model_bytes is not None else None,
        'numpy_version': np.__version__,
        'code_hashes': {
            name: digest(Path(__file__).parent / name)
            for name in ('codeforces_mixed_tasks.py', 'codeforces_mixed.py', 'codeforces_precision.py', 'rating_model.py')
        },
    }
    write_json(args.out / 'experiment-plan.json', plan)

    print(f'Extracting primary mixed task features: {len(items)} attempts', flush=True)
    primary_features = extract_mixed_task_features(items, catalog, people, contests)
    write_json(args.out / 'task-features.json', {'rows': primary_features, 'official_rating_not_used_for_features': True})

    primary = mixed_task_calibration(primary_features, split, args.penalties, base_task_model)
    write_json(args.out / 'mixed-task-evaluation.json', primary)
    primary_ready = mixed_task_readiness(primary)
    write_json(args.out / 'readiness.json', primary_ready)

    print(f'Extracting replication mixed task features: {len(rep_items)} attempts', flush=True)
    rep_features = extract_mixed_task_features(rep_items, rep_catalog, rep_people, rep_contests)
    write_json(args.out / 'replication-task-features.json', {'rows': rep_features, 'official_rating_not_used_for_features': True})

    replication = evaluate_frozen_replication(
        rep_features,
        rep_contests,
        timestamp(args.replication_test_start),
        primary['model'],
        primary['division_index_baseline_model'],
        base_task_model,
    )
    write_json(args.out / 'frozen-replication.json', replication)
    replication_ready = mixed_task_readiness(replication)
    write_json(args.out / 'replication-readiness.json', replication_ready)

    calibrator_payload = {
        'model': primary['model'],
        'training_contests': split['training'],
        'divisions': ['div2', 'div3'],
        'feature_definition': 'codeforces_mixed_tasks.extract_mixed_task_features',
        'difficulty_scale': 800,
        'publication_applied': False,
    }
    write_json(args.out / 'mixed-task-rating-calibrator.json', calibrator_payload)
    write_csv(
        args.out / 'test-predictions.csv',
        ['pid', 'cid', 'division', 'index', 'estimate', 'reference_rating', 'absolute_error'],
        primary['predictions'],
    )
    write_csv(
        args.out / 'replication-predictions.csv',
        ['pid', 'cid', 'division', 'index', 'estimate', 'reference_rating', 'absolute_error'],
        replication['predictions'],
    )
    summary = {
        'selected_candidate': primary['selected_candidate'],
        'selected_penalty': primary['model']['penalty'],
        'feature_count': len(primary['model']['features']),
        'primary_test': primary['test'],
        'primary_baseline': primary['division_index_median_test'],
        'primary_v1_comparison': primary['frozen_v1_div2_only_test'],
        'primary_ready': primary_ready,
        'replication_test': replication['test'],
        'replication_baseline': replication['division_index_median_test'],
        'replication_v1_comparison': replication['frozen_v1_div2_only_test'],
        'replication_ready': replication_ready,
    }
    write_json(args.out / 'summary.json', summary)
    write_review(args.out, primary, replication, primary_ready, replication_ready)
    return summary


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--inputs', type=Path, nargs='+', required=True)
    parser.add_argument('--replication-inputs', type=Path, nargs='+', required=True)
    parser.add_argument('--out', type=Path, required=True)
    parser.add_argument('--period-start', required=True)
    parser.add_argument('--period-end', required=True)
    parser.add_argument('--validation-start', required=True)
    parser.add_argument('--test-start', required=True)
    parser.add_argument('--replication-start', required=True)
    parser.add_argument('--replication-end', required=True)
    parser.add_argument('--replication-test-start', required=True)
    parser.add_argument('--base-task-model', type=Path)
    parser.add_argument('--penalties', nargs='+', type=float, default=[0.1, 1, 10, 100])
    args = parser.parse_args()
    if any(not math.isfinite(p) or p <= 0 for p in args.penalties):
        parser.error('invalid penalties')
    try:
        print(json.dumps(run(args), ensure_ascii=False, indent=2))
    except (ValueError, OSError, KeyError, TypeError) as error:
        parser.exit(2, f'CF mixed task calibration: {error}\n')
