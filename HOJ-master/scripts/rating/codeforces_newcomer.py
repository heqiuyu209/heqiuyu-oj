"""Offline validation of newcomer initial rating and learning-rate multiplier on CF snapshots.

Requires numpy. Reads cached official contest.ratingChanges JSONs (including
oldRating == 0 first-time entrants excluded from established-only benchmarks)
to measure returning-newcomer convergence and overall mixed Div.2/Div.3 accuracy.
"""
import argparse
import hashlib
import json
import math
from collections import Counter, defaultdict
from datetime import datetime, timezone
from pathlib import Path

import numpy as np

from codeforces_data import api_list_result, contest_division, utc
from codeforces_mixed import compare_models, select_period, split_ids, summarize_scores
from codeforces_precision import canonical_places, seed_table
from rating_model import metrics, probability, timestamp, write_json


def fast_contest_delta_with_rates(rows, scale, rates):
    """Histogram-convolution multiplayer Elo supporting per-player effective learning rates."""
    if len(rows) < 2:
        return {}
    if len(rates) != len(rows):
        raise ValueError('rates length must match players')
    ratings = np.asarray([row['rating'] for row in rows], dtype=int)
    places = np.asarray([row['place'] for row in rows], dtype=float)
    rate_arr = np.asarray(rates, dtype=float)
    if (
        len({row['uid'] for row in rows}) != len(rows)
        or np.any(places < 1)
        or np.any(places > len(rows))
        or np.any(~np.isfinite(rate_arr))
        or np.any(rate_arr < 0)
        or np.any(rate_arr > 1)
    ):
        raise ValueError('invalid Elo population or learning rates')
    table, minimum = seed_table(ratings, scale)
    target = np.sqrt(places * (table[ratings - minimum] - 0.5))
    low = np.zeros(len(rows), dtype=int)
    high = np.full(len(rows), 8000, dtype=int)
    for _ in range(13):
        active = high - low > 1
        mid = (low + high) // 2
        self_probability = 1 / (1 + np.exp(np.clip(math.log(10) * (mid - ratings) / scale, -700, 700)))
        above = table[mid - minimum] - self_probability < target
        high = np.where(active & above, mid, high)
        low = np.where(active & ~above, mid, low)
    changes = np.trunc((low - ratings) * rate_arr).astype(int)
    changes += int(-int(changes.sum()) / len(rows)) - 1
    strongest = sorted(range(len(rows)), key=lambda i: (-int(ratings[i]), rows[i]['uid']))
    count = min(len(rows), math.floor(4 * math.sqrt(len(rows)) + 0.5))
    correction = min(0, max(-10, int(-int(changes[strongest[:count]].sum()) / count)))
    return {row['uid']: int(value) + correction for row, value in zip(rows, changes)}


def load_cached_with_newcomers(inputs):
    """Load official ratingChanges (both oldRating == 0 and oldRating > 0) from local cache."""
    people = []
    contests = {}
    sources = []
    for source in inputs:
        metadata_bytes = (source / 'export-metadata.json').read_bytes()
        metadata = json.loads(metadata_bytes)
        if metadata.get('data_origin') != 'codeforces-public-api' or metadata.get('rating_assumed') is not False:
            raise ValueError('verified Codeforces historical ratings required')
        cache_dir = source / 'cache'
        pinned = {}
        for entry in metadata.get('sources', []):
            cid = str(entry['contest_id'])
            if cid in pinned:
                raise ValueError(f'duplicate snapshot metadata for contest {cid}')
            pinned[cid] = entry
        snapshots = {}
        for contest in metadata['contests']:
            cid = str(contest['contest_id'])
            if cid in contests:
                raise ValueError(f'duplicate contest across inputs: {cid}')
            division = contest.get('division') or contest_division({'name': contest['name']})
            if division not in ('div2', 'div3'):
                raise ValueError(f'unsupported division {division} for contest {cid}')
            rc_path = cache_dir / f'contest.ratingChanges-contestId-{cid}.json'
            try:
                snapshot = rc_path.read_bytes()
            except FileNotFoundError as error:
                raise ValueError(f'missing cached ratingChanges for contest {cid}') from error
            sha256 = hashlib.sha256(snapshot).hexdigest()
            entry = pinned.get(cid, {})
            if 'rating_changes_sha256' in entry and sha256 != entry['rating_changes_sha256']:
                raise ValueError(f'cached ratingChanges hash does not match export metadata for contest {cid}')
            snapshots[cid] = sha256
            events = api_list_result(f'cached ratingChanges for contest {cid}', json.loads(snapshot))
            contests[cid] = {**contest, 'division': division}
            seen_handles = set()
            for event in events:
                if str(event['contestId']) != cid:
                    raise ValueError(f'cached ratingChanges event belongs to another contest: expected {cid}')
                handle = event['handle'].casefold()
                if handle in seen_handles:
                    raise ValueError(f'duplicate handle {handle} in contest {cid}')
                seen_handles.add(handle)
                people.append({
                    'cid': cid,
                    'uid': f'cf:{handle}',
                    'division': division,
                    'started_at': contest['start'],
                    'ended_at': contest['end'],
                    'official_rank': int(event['rank']),
                    'old_rating': int(event['oldRating']),
                })
        sources.append({'directory': str(source.resolve()), 'metadata_sha256': hashlib.sha256(metadata_bytes).hexdigest(),
                        'rating_changes_sha256_by_contest': dict(sorted(snapshots.items()))})
    ordered = sorted(contests, key=lambda cid: (timestamp(contests[cid]['start']), cid))
    for earlier, later in zip(ordered, ordered[1:]):
        if timestamp(contests[earlier]['end']) > timestamp(contests[later]['start']):
            raise ValueError('overlapping contests require event-based temporal design')
    return people, contests, sources


def format_returning_newcomer_loss(value):
    return f'{value:.6f}' if value is not None else '\u6837\u672c\u4e0d\u8db3\uff08\u65e0\u56de\u8bbf\u65b0\u4eba\uff09'


def sample_unique_indices(population, size, rng):
    """Floyd sampling uses O(size) memory even when population is billions."""
    selected=set()
    for upper in range(population-size,population):
        candidate=int(rng.integers(0,upper+1))
        selected.add(upper if candidate in selected else candidate)
    return sorted(selected)


def sample_subset_pair_scores(players, subset_mask, scale, max_pairs, seed_offset):
    """Deterministically sample a bounded, unique set of unordered pairs."""
    n = len(players)
    if n < 2 or max_pairs < 1:
        return None
    rng = np.random.default_rng((17 if subset_mask is None else 29) + seed_offset)
    pair_count = n * (n - 1) // 2
    if subset_mask is None:
        available = pair_count
        target = min(max_pairs, available)
        chosen = sample_unique_indices(available, target, rng)
        starts = np.fromiter((i * (2 * n - i - 1) // 2 for i in range(n - 1)), dtype=np.int64)
        rows = np.searchsorted(starts, chosen, side='right') - 1
        pairs_idx = zip(rows.tolist(), (rows + 1 + chosen - starts[rows]).tolist())
    else:
        selected = np.asarray([i for i, flag in enumerate(subset_mask) if flag], dtype=np.int64)
        if not len(selected):
            return None
        unselected = np.asarray([i for i, flag in enumerate(subset_mask) if not flag], dtype=np.int64)
        cross_count = len(selected) * len(unselected)
        within_count = len(selected) * (len(selected) - 1) // 2
        available = cross_count + within_count
        target = min(max_pairs, available)
        chosen = sample_unique_indices(available, target, rng)

        def subset_pairs():
            starts = np.fromiter((i * (2 * len(selected) - i - 1) // 2
                                  for i in range(len(selected) - 1)), dtype=np.int64)
            for raw_index in chosen:
                index = int(raw_index)
                if index < cross_count:
                    yield int(selected[index // len(unselected)]), int(unselected[index % len(unselected)])
                else:
                    local_index = index - cross_count
                    row = int(np.searchsorted(starts, local_index, side='right') - 1)
                    col = row + 1 + local_index - int(starts[row])
                    yield int(selected[row]), int(selected[col])
        pairs_idx = subset_pairs()
    pairs = []
    for i, j in pairs_idx:
        left, right = players[i], players[j]
        actual = 1.0 if left['place'] < right['place'] else 0.0 if left['place'] > right['place'] else 0.5
        pairs.append((actual, probability(left['rating'], right['rating'], scale)))
    return metrics(pairs) if pairs else None


def newcomer_replay(
    people,
    contests,
    scale,
    base_rate,
    initial_rating,
    newcomer_multiplier,
    newcomer_contests,
    evaluated_ids,
    max_pairs=5000,
):
    """Replay mixed contests including oldRating == 0 entrants with newcomer acceleration."""
    if base_rate * newcomer_multiplier > 1 + 1e-12:
        raise ValueError('effective newcomer learning rate exceeds 1')
    grouped = defaultdict(list)
    for row in people:
        grouped[row['cid']].append(row)
    ordered = sorted(grouped, key=lambda cid: (timestamp(contests[cid]['start']), cid))

    ratings = {}
    rated_counts = {}
    started_zero = set()
    overall_scores = []
    returning_scores = []

    for cid in ordered:
        rows = canonical_places(grouped[cid])
        division = contests[cid]['division']
        for row in rows:
            uid = row['uid']
            if uid not in ratings:
                if row['old_rating'] <= 0:
                    ratings[uid] = initial_rating
                    rated_counts[uid] = 0
                    started_zero.add(uid)
                else:
                    ratings[uid] = row['old_rating']
                    # Established entrant prior to window: not treated as a cold-start newcomer.
                    rated_counts[uid] = max(newcomer_contests, 5)
        players = [{**row, 'rating': ratings[row['uid']], 'rated_count': rated_counts[row['uid']]} for row in rows]
        if cid in evaluated_ids:
            seed_offset = int(cid) if cid.isdecimal() else abs(hash(cid)) % 100000
            overall = sample_subset_pair_scores(players, None, scale, max_pairs, seed_offset)
            if overall:
                overall_scores.append({**overall, 'cid': cid, 'division': division})
            returning_mask = [
                row['uid'] in started_zero and 1 <= row['rated_count'] <= max(newcomer_contests, 5)
                for row in players
            ]
            ret_score = sample_subset_pair_scores(players, returning_mask, scale, max_pairs, seed_offset)
            if ret_score:
                returning_scores.append({
                    **ret_score,
                    'cid': cid,
                    'division': division,
                    'returning_newcomers': sum(returning_mask),
                })
        rates = [
            base_rate * (newcomer_multiplier if row['rated_count'] < newcomer_contests else 1.0)
            for row in players
        ]
        changes = fast_contest_delta_with_rates(players, scale, rates)
        for row in players:
            uid = row['uid']
            ratings[uid] += changes[uid]
            rated_counts[uid] += 1

    overall_summary = summarize_scores(overall_scores)
    returning_summary = (
        {
            'contest_count': len(returning_scores),
            'pairs': sum(row['count'] for row in returning_scores),
            'mean_contest_log_loss': float(np.mean([row['log_loss'] for row in returning_scores])),
            'mean_contest_brier': float(np.mean([row['brier'] for row in returning_scores])),
            'per_contest': returning_scores,
        }
        if returning_scores
        else None
    )
    return {
        'initial_rating': initial_rating,
        'scale': scale,
        'base_learning_rate': base_rate,
        'newcomer_multiplier': newcomer_multiplier,
        'newcomer_contests': newcomer_contests,
        'overall': overall_summary,
        'returning_newcomers': returning_summary,
    }


def evaluate_newcomer_candidates(people, contests, split, scale, candidates, max_pairs=5000):
    """Select candidate newcomer config on validation balanced overall Log Loss, evaluate on test."""
    development = [row for row in people if row['cid'] in split['training'] + split['validation']]
    results = []
    for cfg in candidates:
        report = newcomer_replay(
            development,
            contests,
            scale,
            cfg['base_rate'],
            cfg['initial_rating'],
            cfg['newcomer_multiplier'],
            cfg['newcomer_contests'],
            set(split['validation']),
            max_pairs,
        )
        results.append({**cfg, 'validation': report})
        ret_loss = report['returning_newcomers']['mean_contest_log_loss'] if report['returning_newcomers'] else None
        print(
            f"Newcomer init={cfg['initial_rating']} rate={cfg['base_rate']} mult={cfg['newcomer_multiplier']} "
            f"k={cfg['newcomer_contests']}: valid balanced={report['overall']['balanced_division_log_loss']:.6f}, "
            f"returning_newcomers={format_returning_newcomer_loss(ret_loss)}",
            flush=True,
        )

    winner = min(
        results,
        key=lambda row: (
            row['validation']['overall']['balanced_division_log_loss'],
            row['validation']['returning_newcomers']['mean_contest_log_loss']
            if row['validation']['returning_newcomers']
            else float('inf'),
        ),
    )
    baseline_cfg = {'base_rate': 0.75, 'initial_rating': 1400, 'newcomer_multiplier': 1.0, 'newcomer_contests': 0}

    test_selected = newcomer_replay(
        people,
        contests,
        scale,
        winner['base_rate'],
        winner['initial_rating'],
        winner['newcomer_multiplier'],
        winner['newcomer_contests'],
        set(split['test']),
        max_pairs,
    )
    test_baseline = newcomer_replay(
        people,
        contests,
        scale,
        baseline_cfg['base_rate'],
        baseline_cfg['initial_rating'],
        baseline_cfg['newcomer_multiplier'],
        baseline_cfg['newcomer_contests'],
        set(split['test']),
        max_pairs,
    )
    return {
        'selected_config': {
            'base_rate': winner['base_rate'],
            'initial_rating': winner['initial_rating'],
            'newcomer_multiplier': winner['newcomer_multiplier'],
            'newcomer_contests': winner['newcomer_contests'],
        },
        'baseline_config': baseline_cfg,
        'candidates': results,
        'test_selected': test_selected,
        'test_baseline': test_baseline,
        'versus_baseline_overall': compare_models(test_selected['overall'], test_baseline['overall']),
        'selection_used_test': False,
    }


def run(args):
    people, contests, sources = load_cached_with_newcomers(args.inputs)
    rep_people, rep_contests, rep_sources = load_cached_with_newcomers(args.replication_inputs)
    people, contests = select_period(people, contests, timestamp(args.period_start), timestamp(args.period_end))
    rep_people, rep_contests = select_period(
        rep_people, rep_contests, timestamp(args.replication_start), timestamp(args.replication_end)
    )
    if set(contests) & set(rep_contests):
        raise ValueError('primary and replication contests overlap')
    split = split_ids(contests, timestamp(args.validation_start), timestamp(args.test_start))

    candidates = []
    for init in (1200, 1400):
        for mult, contests_k in ((1.0, 0), (1.25, 3), (1.3333333333333333, 3), (1.3333333333333333, 5)):
            candidates.append({'base_rate': 0.75, 'initial_rating': init, 'newcomer_multiplier': mult, 'newcomer_contests': contests_k})
        for mult, contests_k in ((1.5, 3), (2.0, 3), (2.0, 5)):
            candidates.append({'base_rate': 0.5, 'initial_rating': init, 'newcomer_multiplier': mult, 'newcomer_contests': contests_k})

    args.out.mkdir(parents=True, exist_ok=True)
    write_json(
        args.out / 'experiment-plan.json',
        {
            'created_at': datetime.now(timezone.utc).isoformat(),
            'scale_fixed': args.scale,
            'split': split,
            'candidates': candidates,
            'source_inputs': sources,
            'replication_inputs': rep_sources,
            'numpy_version': np.__version__,
        },
    )
    primary = evaluate_newcomer_candidates(people, contests, split, args.scale, candidates, args.max_pairs)
    write_json(args.out / 'newcomer-evaluation.json', primary)

    rep_eval = {
        cid
        for cid, c in rep_contests.items()
        if timestamp(c['start']) >= timestamp(args.replication_test_start)
    }
    sel = primary['selected_config']
    base = primary['baseline_config']
    rep_selected = newcomer_replay(
        rep_people,
        rep_contests,
        args.scale,
        sel['base_rate'],
        sel['initial_rating'],
        sel['newcomer_multiplier'],
        sel['newcomer_contests'],
        rep_eval,
        args.max_pairs,
    )
    rep_baseline = newcomer_replay(
        rep_people,
        rep_contests,
        args.scale,
        base['base_rate'],
        base['initial_rating'],
        base['newcomer_multiplier'],
        base['newcomer_contests'],
        rep_eval,
        args.max_pairs,
    )
    replication = {
        'model_frozen': True,
        'test_selected': rep_selected,
        'test_baseline': rep_baseline,
        'versus_baseline_overall': compare_models(rep_selected['overall'], rep_baseline['overall']),
    }
    write_json(args.out / 'frozen-replication.json', replication)

    def returning_loss(report):
        group = report.get('returning_newcomers')
        return group.get('mean_contest_log_loss') if group else None

    p_ret_sel = returning_loss(primary['test_selected'])
    p_ret_base = returning_loss(primary['test_baseline'])
    r_ret_sel = returning_loss(replication['test_selected'])
    r_ret_base = returning_loss(replication['test_baseline'])

    fmt = format_returning_newcomer_loss

    def gain(selected, baseline):
        return baseline - selected if selected is not None and baseline is not None else None

    summary = {
        'selected_config': sel,
        'baseline_config': base,
        'primary_overall_gain': primary['versus_baseline_overall'],
        'primary_returning_newcomer_loss': {'selected': p_ret_sel, 'baseline': p_ret_base, 'gain': gain(p_ret_sel, p_ret_base)},
        'replication_overall_gain': replication['versus_baseline_overall'],
        'replication_returning_newcomer_loss': {'selected': r_ret_sel, 'baseline': r_ret_base, 'gain': gain(r_ret_sel, r_ret_base)},
    }
    write_json(args.out / 'summary.json', summary)

    lines = [
        '# 未评级新人（oldRating=0）初始化与加速系数离线验证',
        '',
        f"固定 `scale={args.scale:g}`、Div.2/Div.3 等权。基线为既有配置（`initial_rating=1400, base_rate=0.75, newcomer_multiplier=1`）；"
        f"验证集选定配置：`initial_rating={sel['initial_rating']}, base_rate={sel['base_rate']}, "
        f"newcomer_multiplier={sel['newcomer_multiplier']:g}, newcomer_contests={sel['newcomer_contests']}`。",
        '',
        '## 验证集候选比较',
        '',
        '| 初始分 | 基础学习率 | 新人系数 | 新人场数 | 平衡验证 Log Loss | 回访新人 Log Loss |',
        '| --- | --- | --- | --- | --- | --- |',
    ]
    for row in primary['candidates']:
        ov = row['validation']['overall']['balanced_division_log_loss']
        rv_group = row['validation']['returning_newcomers']
        rv = rv_group['mean_contest_log_loss'] if rv_group else None
        lines.append(
            f"| {row['initial_rating']} | {row['base_rate']:g} | {row['newcomer_multiplier']:g} | {row['newcomer_contests']} | {ov:.6f} | {fmt(rv)} |"
        )
    lines.extend([
        '',
        '## 主测试与独立复核表现',
        '',
        '| 指标 | 主测试基线 | 主测试选定 | 复核基线 | 复核选定 |',
        '| --- | --- | --- | --- | --- |',
        f"| 平衡全员 Log Loss | {primary['test_baseline']['overall']['balanced_division_log_loss']:.6f} | {primary['test_selected']['overall']['balanced_division_log_loss']:.6f} | {replication['test_baseline']['overall']['balanced_division_log_loss']:.6f} | {replication['test_selected']['overall']['balanced_division_log_loss']:.6f} |",
        f"| 回访新人 Log Loss | {fmt(p_ret_base)} | {fmt(p_ret_sel)} | {fmt(r_ret_base)} | {fmt(r_ret_sel)} |",
        f"| 全员改善 95% 区间 | — | {primary['versus_baseline_overall']['balanced_improvement_95'][0]:.6f}–{primary['versus_baseline_overall']['balanced_improvement_95'][1]:.6f} | — | {replication['versus_baseline_overall']['balanced_improvement_95'][0]:.6f}–{replication['versus_baseline_overall']['balanced_improvement_95'][1]:.6f} |",
        '',
        '说明：本实验在历史切片中把首次出现且 `oldRating=0` 的账号纳入回放，作为“未知初分新人”队列跟踪后续参赛表现；Java 端 `SiteRatingCalculator` 已支持 `initialRating`、`learningRate`、`newcomerMultiplier`、`newcomerContests` 参数，且强制 `learningRate * newcomerMultiplier <= 1`。',
        '',
    ])
    (args.out / 'review.md').write_text('\n'.join(lines), encoding='utf-8')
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
    parser.add_argument('--scale', type=float, default=1000)
    parser.add_argument('--max-pairs', type=int, default=5000)
    args = parser.parse_args()
    try:
        print(json.dumps(run(args), ensure_ascii=False, indent=2))
    except (ValueError, OSError, KeyError, TypeError) as error:
        parser.exit(2, f'CF newcomer evaluation: {error}\n')
