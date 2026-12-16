"""Offline adapter for the DEV-01 operator. No credentials, network or database."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import sys
import re
import tempfile

# Isolated Python omits the script directory. Trust this checkout, never the working directory.
if __name__ == '__main__' and str(Path(__file__).resolve().parent) not in sys.path:
    sys.path.insert(0, str(Path(__file__).resolve().parent))

from check import read, require, validate
from extended import verify

ROOT = Path(__file__).resolve().parents[3]
PROFILES = ('small', 'standard', 'showcase')
BATCHES = ('compare', 'topology', 'walkthrough', 'shop-a-cod')


def catalog():
    actors, orders = read('actors'), read('orders')
    validate(actors, orders, 'showcase')
    require(orders['orders'][0]['actor'] == 'bao' and orders['orders'][0]['recipient_relation'] == 'linh',
            'recipient is a relationship')
    require(actors['namespace'] == 'argopost-demo-01', 'base namespace')
    verify.check()
    people = actors['people'] + verify.read('organizations')['additional_people']
    require(len(people) == 95 and len({p['email_hint'].lower() for p in people}) == 95, 'directory')
    for person in people:
        require(re.fullmatch(r'[a-z0-9-]+', person['alias']) and
                person['email_hint'] == person['alias'] + ('@argopost.example.test'
                if 'requested_contexts' in person else '@network.example.test'), 'local mailbox')
    task_files = {p.stem: p for p in (ROOT / 'docs/tasks').glob('0*/*.md')}
    cases = verify.read('task-cases')['cases']
    directory = (ROOT / 'docs/tasks/README.md').read_text(encoding='utf8')
    for case in cases:
        task = case['task']
        require(task in task_files and f'**{task}**' in directory
                and case['prior_negative_case'] == task + '-N01'
                and case['prior_negative_case'] in task_files[task].read_text(encoding='utf8'), task)
        negative = next(line for line in task_files[task].read_text(encoding='utf8').splitlines()
                        if case['prior_negative_case'] in line)
        require(case['probe'] in negative and case['expected'] in negative, 'review ' + task)
    require(set(task_files) == {c['task'] for c in cases}, 'review current Task Directory')
    return people, orders, cases


def parcel(raw):
    require(set(raw) == {'weight_g', 'dimensions_cm', 'description'}, 'unexpected parcel input')
    length, width, height = raw['dimensions_cm']
    require(all(type(x) is int and x > 0 for x in (length, width, height, raw['weight_g'])), 'units')
    desc = raw['description']
    require(0 < len(desc) <= 160 and desc.isprintable() and desc.strip() == desc, 'description')
    return dict(description=desc, weightGrams=raw['weight_g'],
                lengthMm=length * 10, widthMm=width * 10, heightMm=height * 10)


def project(row, namespace, stops, merchant, bulk):
    ref = row['reference']
    require(re.fullmatch('APD-[0-9]{3}' if 'scenario' in row else 'NET-[0-9]{4}', ref), 'reference')
    amount = row['cod_vnd_requested']
    require(type(amount) is int and 0 <= amount <= 10_000_000, 'COD limit')
    if amount:
        require(merchant and row['mode'] == 'DROP_OFF' and not bulk, 'COD scope')
    if bulk:
        require(row['context'] == 'A1' and row['mode'] == 'DROP_OFF', 'MER-04 scope')
    # No authorization fields, party contacts, assigned IDs, quoted prices or lifecycle facts.
    return dict(namespace=namespace, reference=ref, actor=row['actor'], context=row['context'],
                merchant=merchant, mode=row['mode'], requestedCodVnd=amount,
                inputPath='MER-04' if bulk else 'CUS-03', routeHint=stops,
                serviceHint=row.get('service'), recipientRelation=row.get('recipient_relation'),
                parcels=[parcel(p) for p in row['parcels']],
                inputDigest=hashlib.sha256(encode(row)).hexdigest())


def select(orders, profile=None, batches=(), extended=False):
    data = verify.read('requests')
    rows = {r['reference']: r for r in data['requests']}
    groups = verify.read('batches')['batches']
    routes = {r['id']: r['stops'] for r in verify.read('network')['routes']}
    facilities = {f['id']: f['merchant'] for f in verify.read('organizations')['facilities']}
    imports = set(verify.read('workflows')['batch_import'])
    if profile:
        # The approved profiles are nested prefixes. Refuse a reordered or incomplete batch.
        count = orders['profiles'][profile]
        batch = orders['orders'][:count]
        require([row['reference'] for row in batch] == [f'APD-{i:03}' for i in range(1, count + 1)],
                'profile order')
        for row in batch:
            org = {'A1': 'A', 'A2': 'A', 'B1': 'B', 'PERSONAL': None}[row['context']]
            yield project(row, 'argopost-demo-01', row['path'], org, row['scenario'] == 'A_BULK'), row['scenario']
    refs = rows if extended else dict.fromkeys(ref for name in batches for ref in groups[name])
    for ref in refs:
        row = rows[ref]
        item = project(row, data['namespace'], routes[row['route_plan']],
                       facilities.get(row['context']), ref in imports)
        # A combined plan cannot raise a quote-only limit. Never silently book an import row.
        stop = row['goal']
        if 'compare' in batches and ref in groups['compare']:
            require(not item['requestedCodVnd'] and item['mode'] == 'DROP_OFF'
                    and item['context'] == 'PERSONAL' and not row['contract_hint'], 'compare')
            stop = 'QUOTE'
        if 'shop-a-cod' in batches and ref in groups['shop-a-cod']:
            require(item['merchant'] == 'A' and item['requestedCodVnd'] > 0, 'shop A COD')
        yield item, stop


def encode(value):
    return (json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(',', ':')) + '\n').encode()


def stage(item, action, root=ROOT):
    """Create only an immutable local input, never a business checkpoint or receipt."""
    require(item['namespace'] in ('argopost-demo-01', 'argopost-network-v2')
            and re.fullmatch(r'APD-[0-9]{3}|NET-[0-9]{4}', item['reference']), 'unsafe path')
    base = root / '.demo' / 'role-inputs' / item['namespace']
    for path in (root / '.demo', base.parent, base):
        require(path.resolve() == path and not path.is_symlink(), 'unsafe directory')
    target = base / (item['reference'] + '.json')
    require(target.resolve() == target and not target.is_symlink(), 'unsafe input')
    content = encode(dict(mode='PLAN_ONLY', input=item))
    if action == 'prepare' and not target.exists():
        base.mkdir(parents=True, exist_ok=True)
        # Exclusive publication keeps partial writes invisible even if two operators overlap.
        with tempfile.NamedTemporaryFile(dir=base, delete=False) as stream:
            temp = Path(stream.name)
            stream.write(content)
            stream.flush()
            os.fsync(stream.fileno())
        try:
            os.link(temp, target)
            return 'prepared'
        except FileExistsError:
            pass
        finally:
            temp.unlink()
    if not target.exists():
        return 'missing'
    require(target.is_file() and target.read_bytes() == content, 'changed input ' + item['reference'])
    return 'reused'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', nargs='?', default='plan', choices=('plan', 'prepare', 'verify', 'directory', 'case'))
    parser.add_argument('--profile', choices=PROFILES)
    parser.add_argument('--batch', choices=BATCHES, action='append', default=[])
    parser.add_argument('--extended', action='store_true', help='all network samples, offline only')
    parser.add_argument('--task')
    args = parser.parse_args()
    people, orders, cases = catalog()
    if args.action == 'case':
        case = next((c for c in cases if c['task'] == args.task), None)
        if not case:
            parser.error('use --task with an existing Task ID')
        if case['task'] in ('CUR-03', 'OPS-03'):
            case['negative_input'] = 'APD-002 (separate two-parcel cohort at the required step)'
        print(json.dumps(case, ensure_ascii=False, indent=2))
        return
    if args.action == 'directory':
        print('ALIAS | TEST MAILBOX | REQUESTED ONLY | NO LOGIN OR GRANT VERIFIED')
        for person in people:
            contexts = person.get('requested_contexts') or [
                dict(role=person['role_reference'], scope=person['scope_hint'])]
            print(person['alias'], person['email_hint'], ' '.join(c['role'] + '/' + c['scope'] for c in contexts))
        return
    if args.extended and args.batch:
        parser.error('choose specific batches or --extended')
    profile = args.profile or (None if args.batch or args.extended else 'small')
    items = list(select(orders, profile, args.batch, args.extended))
    if args.action == 'prepare':
        for item, _ in items:
            stage(item, 'verify')
    print('PLAN_ONLY | No account, grant, tariff, quote, booking or receipt issued')
    counts = {}
    for item, stop in items:
        state = 'planned' if args.action == 'plan' else stage(item, args.action)
        counts[state] = counts.get(state, 0) + 1
        print(item['reference'], item['actor'], item['context'], item['inputPath'], item['mode'],
              len(item['parcels']), '->'.join(item['routeHint']), item['serviceHint'] or '?', stop, state)
    print(counts)
    if counts.get('missing'):
        raise SystemExit(1)


if __name__ == '__main__':
    main()
