"""Validate demo input offline. No network, database, credentials or write operations."""
from pathlib import Path
import json, argparse, collections, re

def require(ok, why):
    if not ok:
        raise ValueError(why)

def read(name):
    return json.loads(Path(__file__).with_name(name+'.json').read_text(encoding='utf-8'))

def validate_matrix(actors, rolemap):
    matrix = Path(__file__).resolve().parents[3] / 'docs/portal/role-scenarios.md'
    rows = re.findall(r'^\| (R\d\d) \| R\d\d \| [^|\n]+ \| ([^|\n]+) \|',
                      matrix.read_text(encoding='utf-8'), re.MULTILINE)
    require(len(rows) == len({code for code, _ in rows}) == 33, 'Role matrix')
    expected = [(code, name.strip()) for code, names in rows for name in names.split(',')]
    actual = {(role, alias) for alias, contexts in rolemap.items() for role, _ in contexts}
    contexts = actors['non_human_or_context']
    special = {(row['role'], row['alias']) for row in contexts}
    require(len(special) == len(contexts) and len(expected) == len(set(expected))
            and actual | special == set(expected), 'Role aliases')
    for row in contexts:
        role = row['role']
        if role == 'R10':
            require(row.get('human_login') is False and row.get('organization') == 'A', 'API client')
        else:
            require(role in ('R01', 'R03') and row.get('account_required') is False, 'Guest/recipient')
            if role == 'R03':
                require(row.get('relationship_only') is True, 'Recipient relationship')


def validate_scopes(rolemap):
    # Base PLAN_ONLY labels only. The matrix binds roles, never real permissions.
    scopes = {
        'bao': {'PERSONAL'}, 'linh': {'PERSONAL', 'A', 'B1'}, 'owner-b': {'B'},
        'manager-a': {'A1'}, 'operator-a': {'A1'}, 'operator-a2': {'A2'}, 'operator-b': {'B1'},
        'warehouse-a': {'A1'}, 'finance-a': {'A'}, 'support-a': {'A'},
        'pickup': {'O'}, 'delivery': {'F'}, 'other-courier': {'F'},
        'driver': {'O', 'H'}, 'driver-h': {'H', 'F'}, 'leader': {'TEAM1'},
        'dispatch-o': {'O'}, 'dispatch-f': {'F'},
        'clerk-o': {'O'}, 'clerk-f': {'F'}, 'clerk-h': {'H'},
        'sort-o': {'O'}, 'sort-h': {'H'}, 'hub': {'H'}, 'station': {'O'},
        'network': {'REG'}, 'care': {'CASES'}, 'claims': {'CLAIMS'},
        'cashier': {'F'}, 'recon': {'PERIOD'}, 'pricing': {'RATE'}, 'sales': {'A'},
        'risk': {'RISK'}, 'business': {'REVIEW'}, 'platform': {'PLATFORM'}, 'identity': {'REALM'},
        'it': {'HEALTH'}, 'auditor': {'AUDIT'}, 'partner': {'P1'}, 'partner2': {'P2'},
    }
    require(rolemap.keys() == scopes.keys(), 'Base directory')
    for alias, expected in scopes.items():
        require({scope for _, scope in rolemap[alias]} == expected, alias)
    # This person has more than one role. Matching only the scope set would allow swaps.
    require(rolemap['linh'] == {('R02', 'PERSONAL'), ('R04', 'A'), ('R05', 'B1')}, 'Multi-context')


def validate(a, b, size):
    require(a['mode']==b['mode']=='PLAN_ONLY','Unrecognized mode')
    require(a['format_version']==b['format_version']==1,'Format')
    people={p['alias']:p for p in a['people']}
    require(len(people)==len(a['people'])==40,'Aliases')
    require(len({p['email_hint'].lower() for p in people.values()})==40,'Duplicate identity')
    scopes=set(a['scope_labels'])
    require(a['facility_parent'] == {'A1': 'A', 'A2': 'A', 'B1': 'B'}, 'Facility ownership')
    rolemap={}
    for alias,p in people.items():
        require(p['email_hint'].endswith('@argopost.example.test'),'External email')
        rolemap[alias]={(v['role'],v['scope']) for v in p['requested_contexts']}
        require(len(rolemap[alias]) == len(p['requested_contexts']) > 0, alias)
        require(all(scope in scopes for _, scope in rolemap[alias]), alias)
        require(not {'R01','R03','R10'} & {r for r,k in rolemap[alias]},alias)
    validate_matrix(a, rolemap)
    roles={r for s in rolemap.values() for r,k in s}|{d['role'] for d in a['non_human_or_context']}
    require(roles=={'R%02d'%i for i in range(1,34)},'Role coverage')
    validate_scopes(rolemap)
    rows=b['orders']
    require(len(rows)==len({r['reference'] for r in rows})==48,'Requests')
    require(b['profiles']==dict(small=8,standard=16,showcase=48),'Profiles')
    # Each block of 16 APD references repeats the same scenario, scope and parcel count.
    profile = (
        ('PERSONAL_LABEL', 'PERSONAL', 1), ('A_DROP', 'A1', 2),
        ('B_PICKUP', 'B1', 2), ('A_COD', 'A1', 2),
        ('A2_SCOPE', 'A2', 1), ('PERSONAL_DELIVERY', 'PERSONAL', 1),
        ('A_SUPPORT', 'A1', 1), ('B_TRANSIT', 'B1', 2),
        ('A_PREP', 'A1', 2), ('A_CASHIER', 'A1', 1),
        ('A_RECON', 'A1', 1), ('A_STATEMENT', 'A1', 3),
        ('PICKUP_STATION', 'PERSONAL', 1), ('A_REATTEMPT', 'A1', 2),
        ('B_RETURN', 'B1', 1), ('A_BULK', 'A1', 1),
    )
    require(rows[0]['actor'] == 'bao' and rows[0]['recipient_relation'] == 'linh', 'APD-001')
    for index, o in enumerate(rows):
        k = o['reference']
        scenario, context, count = profile[index % len(profile)]
        require(k == f'APD-{index+1:03}' and o['scenario'] == scenario and o['actor'] in people, k)
        require(o['context'] == context and len(o['parcels']) == count, k)
        require(o['recipient_relation'] in ['linh','external-recipient'],k)
        require(('R02' if o['context']=='PERSONAL' else 'R06',o['context']) in rolemap[o['actor']],k)
        pickup = o['scenario'] in ('B_PICKUP', 'A_PREP', 'PICKUP_STATION')
        require(o['mode'] == ('PICKUP' if pickup else 'DROP_OFF') and o['path']==['O','H','F'], k)
        amount=o['cod_vnd_requested']
        require(type(amount)==int and 0 <= amount <= 10_000_000,k)
        require((amount>0)==(o['scenario'] in ('A_COD','A_CASHIER','A_RECON','A_STATEMENT')),k)
        require(not amount or (o['context']=='A1' and o['mode']=='DROP_OFF'),k)
        require(o['parcels'] and all(p['weight_g']>0 and len(p['dimensions_cm'])==3 and min(p['dimensions_cm'])>0 for p in o['parcels']),k)
    require(sum(len(o['parcels']) for o in rows)==72,'Parcels')
    subset=rows[:b['profiles'][size]]
    return dict(mode='PLAN_ONLY',profile=size,role_references=len(roles),people_catalog=len(people),orders=len(subset),parcels=sum(len(o['parcels']) for o in subset),cod_requests=sum(o['cod_vnd_requested']>0 for o in subset),scenario_counts=dict(collections.Counter(o['scenario'] for o in subset)))

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--profile',choices=['small','standard','showcase'],default='small')
    args=parser.parse_args()
    print(json.dumps(validate(read('actors'),read('orders'),args.profile),indent=2))
