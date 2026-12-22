#!/usr/bin/env python3
"""Compares how each structure sits on vanilla and on Geoforge ground (run/structure-survey.csv, see StructureSurvey.java).
usage: structure_survey.py [csv] [--all]"""
import csv, sys, collections, statistics as st
path = next((a for a in sys.argv[1:] if not a.startswith('-')), 'mod/run/structure-survey.csv')
D = collections.defaultdict(lambda: {'vanilla': [], 'geoforge': []}); info = {}; skip = set()
for r in sorted(csv.DictReader(open(path)), key=lambda r: r['world']):
    info[r['id']] = (r['type'], r['step'], r['adapt'])
    if r['world'] == 'geoforge' and r['sites'] == 'any': D.pop(r['id'], 0); skip.add(r['id'])   # none of its biomes exist here
    elif r['wet'] != 'none': D[r['id']][r['world']].append(r)
    else: D[r['id']]
def med(rs, k): return st.median(float(r[k]) for r in rs)
def place(r):   # where the first piece is: sky, float, ground, under
    sea = 0 if r['wet'] != 'true' or float(r['first_max']) < 3 else float(r['ground']) - float(r['floor'])   # ships: against the water
    lo, hi = float(r['first_min']) - sea, float(r['first_max']) - sea
    return 'sky' if lo > 30 else 'float' if lo > 3 else 'under' if hi < -2 else 'ground'
def mode(rs): return collections.Counter(map(place, rs)).most_common(1)[0]
groups = collections.defaultdict(list); fine = 0
for id, w in sorted(D.items()):
    v, g = w['vanilla'], w['geoforge']; t = info[id]
    if not v or not g:
        groups['no start: ' + ('both' if not v and not g else 'vanilla only' if v else 'geoforge only')].append((id, t, len(v), len(g))); continue
    mv, mg = mode(v), mode(g); d = med(g, 'first_min') - med(v, 'first_min')
    bad = [r for r in g if place(r) not in {place(q) for q in v}]
    if len(bad) / len(g) < .15: fine += 1; continue
    groups[f'{mv[0]} -> {mg[0] if mg[0] != mv[0] else collections.Counter(map(place, bad)).most_common(1)[0][0] + " (some)"}'].append((id, t, med(v, 'first_min'), med(g, 'first_min'), f'{len(bad)}/{len(g)}'))
print(len(D), 'structures,', fine, 'sit as in vanilla')
for k, l in sorted(groups.items()):
    print(f'\n## {k}: {len(l)}   types {dict(collections.Counter(x[1][0] for x in l))}')
    for x in l[:None if "--all" in sys.argv else 14]: print('  ', *x)
H = [r for w in D.values() for r in w['geoforge'] if r.get('hang_before')]
for k in ('hang_before', 'hang_after'):
    v = [float(r[k]) for r in H]; print(f'{k}: {sum(x > 10 for x in v)}/{len(v)} surface starts have over 10% of their base in the air')
print(len(skip), 'structures never spawn here (none of their biomes)')
print('\nrelief under the first piece, starts on the ground (blocks): share over 3 / over 8, by terrain adaptation')
for a in sorted({i[2] for i in info.values()}):
    for w in ('vanilla', 'geoforge'):
        R = [float(r['relief']) for id in D if info[id][2] == a for r in D[id][w] if place(r) == 'ground' and r['wet'] == 'false']
        if R: print(f'  {a:14} {w:9} n={len(R):5}  >3: {100*sum(x>3 for x in R)/len(R):3.0f}%  >8: {100*sum(x>8 for x in R)/len(R):3.0f}%')
