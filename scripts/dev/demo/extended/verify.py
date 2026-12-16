"""Offline fixture verifier only. No network, database, account or runtime mutation."""
import json, collections, math
from pathlib import Path
def require(ok,label):
    if not ok: raise ValueError(label)
def read(name):
    return json.loads((Path(__file__).parent / (name+'.json')).read_text(encoding='utf8'))
def up(a,b):
    return (a+b-1)//b
def sample_price(pack,rule,zone_fee,discount):
    grams=sum(max(p['weight_g'],up(math.prod(p['dimensions_cm'])*1000,rule['divisor_cm3_kg'])) for p in pack)
    require(0<grams<=rule['max_chargeable_shipment_g'],'chargeable weight outside service')
    steps=up(max(0,grams-rule['included_g']),rule['step_g'])
    return dict(chargeable_g=grams,steps=steps,base_vnd=rule['base_vnd'],extra_vnd=steps*rule['step_vnd'],zone_vnd=zone_fee,discount_vnd=discount,freight_vnd=rule['base_vnd']+steps*rule['step_vnd']+zone_fee-discount)
def unique(rows,k):
    out={x[k]:x for x in rows}
    require(len(out)==len(rows),'duplicate '+k)
    return out
def check():
    keys=['network','pricing','organizations','requests','expected','task-cases','workflows','batches']
    src=[read(k) for k in keys]
    require(all(x['mode']=='PLAN_ONLY' and x['namespace']=='argopost-network-v2' and x['format_version']==2 for x in src),'mode')
    graph,price,orgs,orders,golden,testing,extras,sample=src
    old=read('../actors')
    people=unique(old['people']+orgs['additional_people'],'alias')
    unique(list(people.values()),'email_hint')
    for p in people.values():require(p['email_hint'].endswith('.example.test'),'email')
    members={k:{(v['role'],v['scope']) for v in p.get('requested_contexts',[])} for k,p in people.items()}
    sites=unique(graph['sites'],'id')
    fac=unique(orgs['facilities'],'id')
    org=unique(orgs['merchants'],'id')
    for p in orgs['additional_people']:
        require(p['scope_hint'] in set(org)|set(fac)|set(sites),'staff scope')
        members[p['alias']].add((p['role_reference'],p['scope_hint']))
    for m,o in org.items():require(('R04',m) in members[o['owner_alias']],m)
    for k,v in fac.items():
        require(v['merchant'] in org and sites[v['station']]['kind']=='STATION' and ('R06',k) in members[v['operator_alias']],k)
    links=unique(graph['links'],'id')
    routes=unique(graph['routes'],'id')
    versions=price['versions']
    require(set(versions)=={'V1','V2'} and price['effective_utc']['V1']<price['effective_utc']['V2'],'versions')
    used=set()
    for k,r in routes.items():
        n=r['stops']
        require(len(n)==len(set(n))==len(r['link_ids'])+1 and len(n)>=2,k)
        require(sites[n[0]]['area']==r['area_from'] and sites[n[-1]]['area']==r['area_to'],k)
        require(all(sites[h]['kind']=='HUB' for h in n[1:-1]),k)
        if len(n)>2:require(sites[n[0]]['hub']==n[1] and sites[n[-1]]['hub']==n[-2],k)
        for i,lid in enumerate(r['link_ids']):
            link=links[lid];used.add(lid)
            require((link['origin'],link['destination'])==(n[i],n[i+1]),lid)
            for svc in r['services']:
                mode=versions['V1'][svc]['mode'] if i and i<len(n)-2 else 'ROAD'
                require(mode==link['mode'],k+' mode')
    require(used==set(links),'unused links')
    prices=unique(golden['prices'],'reference')
    rows=unique(orders['requests'],'reference')
    require(rows.keys()==prices.keys(),'expected prices')
    seen=collections.Counter()
    for key,o in rows.items():
        r=routes[o['route_plan']]
        service=o['service'];ctx=o['context'];v=o['example_tariff'];amt=o['cod_vnd_requested']
        seen[(r['id'],service,v)]+=1
        require(o['origin_area']==r['area_from'] and o['destination_area']==r['area_to'] and service in r['services'],key+' coverage')
        pickup = o['goal'] in ('PICKUP_WAIT', 'PICKUP_RECEIVE')
        require(o['mode'] == ('PICKUP' if pickup else 'DROP_OFF'), key + ' pickup method')
        if ctx=='PERSONAL':require(('R02','PERSONAL') in members[o['actor']],key)
        else:require(fac[ctx]['station']==r['stops'][0] and fac[ctx]['operator_alias']==o['actor'],key+' facility')
        require(type(amt)==int and 0 <= amt <= 10_000_000 and (amt>0)==o['goal'].startswith('COD_'),key)
        if amt:require(o['mode']=='DROP_OFF' and ctx!='PERSONAL' and service=='STD',key+' COD')
        require(1<=len(o['parcels'])<=3,key)
        for p in o['parcels']:
            require(len(p['dimensions_cm'])==3 and all(type(x)==int and x>0 for x in p['dimensions_cm']+[p['weight_g']]),key)
        con=price['contract_example']
        applies=ctx in fac and fac[ctx]['merchant']==con['merchant'] and service==con['service']
        require(o['contract_hint']==(con['id'] if applies else None),key+' contract')
        expected=sample_price(o['parcels'],versions[v][service],price['zone_add_vnd'][r['zone']],con['base_reduction_vnd'] if applies else 0)
        require(prices[key]==dict(reference=key,**expected),key+' price')
    require(seen==collections.Counter((k,s,v) for k,r in routes.items() for s in r['services'] for v in versions),'service coverage')
    flows=unique(extras['additional_flows'],'id')
    for flow in flows.values():
        require(flow['actor_hint'] in set(people)|{'shop-a-client','existing-authorized-operator'},'actor')
        if 'use_on_separate_copy' in flow:require(flow['use_on_separate_copy'] in rows,'source')
    for item in extras['partner_walk_in']:
        require(sites[item['point']]['station']==item['station']==routes[item['candidate_route']]['stops'][0],'partner')
        require(('R33',item['point']) in members[item['actor']],'partner scope')
    for ref in extras['batch_import']:require(rows[ref]['context']=='A1' and not rows[ref]['cod_vnd_requested'],'bulk')
    tests=unique(testing['cases'],'task')
    require(len(tests)==48 and all(t['example_input'] in set(rows)|set(flows) for t in tests.values()),'case reference')
    for batch in sample['batches'].values():require(set(batch)<=set(rows) and len(batch)==len(set(batch)),'batch')
    comp=[rows[x] for x in sample['batches']['compare']]
    require(len({(x['origin_area'],x['destination_area'],x['actor'],str(x['parcels']),x['mode'],x['example_tariff'])for x in comp})==1,'unmatched sample')
    require({len(routes[rows[x]['route_plan']]['stops'])-2 for x in sample['batches']['topology']}=={0,1,2,3},'hub count')
    # Hand-calculated examples independent from the generated price table.
    require([prices[x['reference']]['freight_vnd'] for x in comp]==[38000,43000,54000,76500,91000,57000],'reference quotes')
    def single(g,dim=[10,10,10]):return [dict(weight_g=g,dimensions_cm=dim)]
    std=versions['V1']['STD']
    for g,f in [(999,21000),(1000,21000),(1001,23800),(1500,23800),(1501,26600)]:
        require(sample_price(single(g),std,0,0)['freight_vnd']==f,'step')
    require(sample_price(single(300,[40,30,25]),std,0,0)['freight_vnd']==49000,'volumetric')
    require(sample_price(single(500)+single(500),versions['V2']['STD'],22000,3000)['freight_vnd']==42000,'contract')
    try: sample_price(single(20001),std,0,0)
    except ValueError: pass
    else: raise ValueError('weight ceiling')
    print('Offline OK:',len(sites),'sites,',len(routes),'routes,',len(links),'links,',len(rows),'requests,',sum(len(r['parcels'])for r in rows.values()),'parcels,',len(tests),'task references.')
if __name__=='__main__':check()
