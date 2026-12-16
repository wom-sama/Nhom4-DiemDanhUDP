from pathlib import Path
import sys,csv,statistics as st,gzip,math,collections as coll,json
base=Path(sys.argv[1])/'classroom/evidence'
def read(p):
    with (gzip.open if p.suffix=='.gz' else open)(p,'rt',encoding='utf-8-sig',newline='') as f:return list(csv.DictReader(f))
q=lambda arr:sorted(arr)[math.ceil(len(arr)*.95)-1]
def checkStagger():
    summary=read(base/'stagger.csv')
    entries=read(base/'stagger-users.csv')
    assert len(summary)==4 and len(entries)==400
    for s in summary:
        sid=s['session']
        group=[x for x in entries if x['session']==sid]
        assert len(set(x['student'] for x in group))==len(group)==100
        assert sum(x['initial']=='WAIT_NETWORK' for x in group)==int(s['initial_pending'])
        assert sum(x['after_retry']=='WAIT_NETWORK' for x in group)==int(s['final_pending'])
        assert sum(int(x['requests']) for x in group)==int(s['confirm_requests'])
        assert all(1<=int(x['requests'])<=3 for x in group)
        assert all(x['after_retry']=='WAIT_NETWORK' for x in group if x['in_zone']=='false')
        assert sum(x['after_retry']=='WAIT_NETWORK' and x['in_zone']=='true' for x in group)==int(s['eligible_waiting'])
        assert max(int(x['elapsed_ms']) for x in group)==int(s['elapsed_ms'])
        assert int(s['peak_parallel'])<=8 and int(s['provider_calls'])<=int(s['confirm_requests'])
    print("400 stagger inputs, 4 runs, all consistent")
checkStagger()
out=[]
for p in sorted((base/'delayed').glob('*.csv')):
    if not (p.name.startswith('WAIT80-') or p.name.startswith('PAIR80-')):continue
    r=read(p)[0]; t=read(p.with_suffix('.csv.gz'));n=int(r['size'])
    assert len(t)==len(set((x['session'],x['student']) for x in t))==n
    assert int(r['https_peak'])<=64 and int(r['https_total'])==n*3
    assert all(int(x['shown_ms'])==int(x['stored_ms'])!=0 and x['result']=='ACK' and x['sends']=='1' for x in t)
    assert all((x['decision']=='SUPPORTED')==(x['supported_stored']=='1') for x in t)
    assert all(0<int(x['result_us'])<=int(x['probe_us'])<=int(x['decision_us']) for x in t)
    assert int(r['p95_us'])==q([int(x['result_us']) for x in t])
    assert not any(int(r[k]) for k in ('missing','wrong_time','wrong_success','duplicates','wrong_class'))
    g=[x for x in t if x['decision']=='SUPPORTED']
    assert len(g)==int(r['supported_reopened'])==int(r['both_confirmed'])
    if g:assert int(r['both95_us'])==q([int(x['decision_us']) for x in g])
    x=[int(v['decision_us'])-int(v['probe_us']) for v in t if v['decision']=='HTTP_403']
    kinds=coll.Counter(v['decision'] for v in t)
    wait=[int(v['decision_us'])-int(v['probe_us']) for v in t]
    out.append(dict(run=p.stem,size=n,https_peak=r['https_peak'],ack_ok=r['ack_first'],ack_p95_us=r['p95_us'],supported=len(g),waiting=n-len(g),HTTP403=kinds['HTTP_403'],HTTP409=kinds['HTTP_409'],others=n-len(g)-kinds['HTTP_403']-kinds['HTTP_409'],after_15s_403=sum(z>=15000000 for z in x),p95_all_us=q([int(x['decision_us']) for x in t]),success_p95_us=r['both95_us'],max_waitAfterProbe_us=max(wait),max_all_us=max(int(x['decision_us']) for x in t)))
if out:
    with open((Path(sys.argv[1])/'build/run/audit').joinpath('delays.csv'),'w',encoding='utf8',newline='') as f:
        w=csv.DictWriter(f,fieldnames=list(out[0]));w.writeheader();w.writerows(out)
    for mode in ['WAIT80','PAIR80']:
        for size,books in [(100,1),(10000,4),(10000,8)]:
            g=[v for v in out if v['size']==size and int(v['run'].split('-')[2])==books and v['run'].startswith(mode)]
            if not g:continue
            print(mode,size,books,'count',len(g),'total held',sum(v['waiting'] for v in g),'per run held',[v['waiting'] for v in g],'403',sum(v['HTTP403'] for v in g),'409',sum(v['HTTP409'] for v in g),'other',sum(v['others'] for v in g),'late403',sum(v['after_15s_403'] for v in g),'p95 all',st.median(v['p95_all_us'] for v in g),'max afterProbe',max(v['max_waitAfterProbe_us'] for v in g))
if '--all' in sys.argv:assert len(out)==15 and sum(row['size'] for row in out)==90600
