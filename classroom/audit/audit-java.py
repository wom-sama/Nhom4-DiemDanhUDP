from pathlib import Path
import sys,gzip,csv,statistics as st,math,hashlib,json
root=Path(sys.argv[1])
e=root/'classroom/evidence'
def read(f):
    fn=gzip.open if str(f).endswith('.gz') else open
    with fn(f,'rt',encoding='utf-8-sig',newline='') as fp:return list(csv.DictReader(fp))
old=read(root/'campus/evidence/cohorts.csv')
bad={x['sid'] for x in old if int(x['wrong_positive'])}
orig={(x['sid'],x['student']):x for x in read(root/'campus/evidence/ground-truth.csv.gz') if x['sid'] in bad}
new=read(e/'replay.csv')
rows=[x for x in new if x['sid'] in bad]
assert len(rows)==8==len(bad)
details=read(e/'signals.csv.gz')
n=0
for g in new:
    sub=[x for x in details if x['sid']==g['sid']]
    assert len(sub)==int(g['n'])==len(set(x['student'] for x in sub))
    assert int(g['wrong_both'])==sum(x['decision_before_manual']=='SUPPORTED' and x['truth_present']=='false' for x in sub)
    assert int(g['legitimate_held'])==sum(x['exception']=='true' and x['truth_present']=='true' for x in sub)
    assert int(g['pending_before_manual'])==sum(x['exception']=='true' for x in sub)
    assert int(g['time_changes'])==0 and int(g['duplicates'])==0
    if g['sid'] in bad:
        for x in sub:
            n+=1;r=orig[(g['sid'],x['student'])]
            assert x['truth_present']==r['present'] and x['receipt']==r['udp_delivered']
            assert x['receipt_time']==r['recorded_local'] and (x['truth_present']=='false')==(x['exception']=='true')
assert n==794==len(orig)
tot={k:sum(int(x[k]) for x in rows) for k in rows[0].keys() if k not in ('sid','scenario','finalized')}
print('Replayed',tot)
assert sum(int(x['final_wrong']) for x in new)==2
assert len([x for x in new if x['finalized']=='false'])==1
print('Controls',len(new)-8,len(details)-794,'lines')
out={}
def p95(x):return sorted(x)[math.ceil(len(x)*.95)-1]
for size,nodes in [(100,1),(10000,1),(10000,4)]:
    tests=[]
    for trial in (1,2,3,4,5,6):
        path=(e if trial<=3 else e/'repeat')/f'CLASS-{size}-{nodes}-{trial}.csv'
        stats=read(path)[0]
        cases=read(str(path)+'.gz')
        assert len(cases)==len({(x['session'],x['student']) for x in cases})==size
        assert all(x['shown_ms']==x['stored_ms']!='0' and x['supported_stored']=='1' and x['result']=='ACK'
                   and x['decision']=='SUPPORTED' and x['sends']=='1' for x in cases)
        a=p95([int(x['result_us']) for x in cases])
        b=p95([int(x['decision_us']) for x in cases])
        assert a==int(stats['p95_us']) and b==int(stats['both95_us'])
        assert int(stats['https_total'])==3*size and int(stats['ack_first'])==size and int(stats['q_drop'])==0
        assert not any(int(stats[x]) for x in ('wrong_class','wrong_time','wrong_success','duplicates','missing'))
        tests.append((a,b,int(stats['last_start_us'])-int(stats['first_start_us']),int(stats['q_peak'])))
    out[f'{size}-{nodes}']={'sample':tests,'med':[st.median(q) for q in zip(*tests)]}
print('N x ledgers',out)
trace=read(e/'trace.csv')
assert len(trace)==30 and trace[6]['sha256_12']==trace[8]['sha256_12'] and trace[7]['recorded_local']==trace[9]['recorded_local']=='08:00:05.000'
assert trace[13]['sha256_12']==trace[14]['sha256_12'] and trace[15]['recorded_local']=='08:00:09.000'
assert trace[19]['result']=='SV02' and trace[20]['result']=='409_PENDING' and trace[22]['result']=='FINAL'
print('Trace OK, first replayed frame',trace[6]['sha256_12'],'second',trace[14]['sha256_12'])
(Path(sys.argv[1])/'build/run/audit').joinpath("figures.json").write_text(json.dumps(dict(load=out,replay=tot),indent=2),encoding='utf8')
