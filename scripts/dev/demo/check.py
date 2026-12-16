"""Validate demo input offline. No network, database, credentials or write operations."""
from pathlib import Path
import json, argparse, collections

def require(ok, why):
    if not ok:
        raise ValueError(why)

def read(name):
    return json.loads(Path(__file__).with_name(name+'.json').read_text(encoding='utf-8'))

def validate(a, b, size):
    require(a['mode']==b['mode']=='PLAN_ONLY','Unrecognized mode')
    require(a['format_version']==b['format_version']==1,'Format')
    people={p['alias']:p for p in a['people']}
    require(len(people)==len(a['people'])==40,'Aliases')
    require(len({p['email_hint'].lower() for p in people.values()})==40,'Duplicate identity')
    scopes=set(a['scope_labels'])
    rolemap={}
    for alias,p in people.items():
        require(p['email_hint'].endswith('@argopost.example.test'),'External email')
        rolemap[alias]={(v['role'],v['scope']) for v in p['requested_contexts']}
        require(all(k in scopes for r,k in rolemap[alias]),alias)
        require(not {'R01','R03','R10'} & {r for r,k in rolemap[alias]},alias)
    roles={r for s in rolemap.values() for r,k in s}|{d['role'] for d in a['non_human_or_context']}
    require(roles=={'R%02d'%i for i in range(1,34)},'Role coverage')
    require(rolemap['linh']=={('R02','PERSONAL'),('R04','A'),('R05','B1')},'Multi-context')
    rows=b['orders']
    require(len(rows)==len({r['reference'] for r in rows})==48,'Requests')
    require(b['profiles']==dict(small=8,standard=16,showcase=48),'Profiles')
    kinds='PERSONAL_LABEL A_DROP B_PICKUP A_COD A2_SCOPE PERSONAL_DELIVERY A_SUPPORT B_TRANSIT A_PREP A_CASHIER A_RECON A_STATEMENT PICKUP_STATION A_REATTEMPT B_RETURN A_BULK'.split()
    for o in rows:
        k=o['reference']
        require(o['scenario'] in kinds and o['actor'] in people,k)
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
