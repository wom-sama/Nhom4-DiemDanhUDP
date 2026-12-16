from pathlib import Path
import csv,sys,gzip,collections as C
r=Path(sys.argv[1])
evidence=r/'classroom/evidence'
with gzip.open(r/'campus/evidence/ground-truth.csv.gz','rt',encoding='utf8') as f:
    ref={(a['sid'],a['student']):a for a in csv.DictReader(f)}
assert len(ref)==16674
def data(name):
    with open(evidence/(name+'.csv'),'rt',encoding='utf-8-sig',newline='') as f: return list(csv.DictReader(f))
users=data('roundtrip-users')
runs=data('roundtrip')
assert len(users)==len({(x['session'],x['student']) for x in users})==1588 and len(runs)==16
for phase in ['BASE','LATE']:
    parts=[v for v in runs if v['series']==phase]
    assert len(parts)==8 and {v['source'] for v in parts}=={'LAB36','LAB39','LAB78','LAB81','LAB120','LAB123','LAB162','LAB165'}
    n=init=teacher=nwifi=wrong=held=0
    for s in parts:
        ss=s['source']
        sid=('D' if phase=='LATE' else '')+ss
        rows=[x for x in users if x['session']==sid]
        assert len(rows)==int(s['ack'])==len([a for a in ref.values() if a['sid']==ss])
        early=manual=obs=0
        for x in rows:
            raw=ref[ss,x['student']]
            assert x['source']==ss and raw['recorded_local']==x['original']==x['ack']==x['exported']
            ok=raw['present']=='true'
            assert (x['final']=='SUPPORTED')==ok and (x['final']=='ABSENT')==(not ok)
            if not ok:
                assert raw['verdict']=='SUPPORTED' and x['first']==('NO_SIGNATURE' if s['scenario']=='LOAN_VISITOR' else 'WAIT_NETWORK')
            early+=x['first']!='SUPPORTED'
            manual+=x['teacher_decision']=='true'
            auto=x['teacher_decision']=='false'
            wrong+=not ok and auto
            held+=ok and not auto
            obs+=(x['first']!='NO_SIGNATURE')+(x['recovered']=='true')
            assert (x['recovered']=='true')==(ok and x['first']=='WAIT_NETWORK')
        assert obs==int(s['lookups']) and early==int(s['initial_pending']) and manual==int(s['teacher_rows'])==1
        assert not any(int(s[k]) for k in ('legitimate_held','final_errors','time_changes','repeated_sends'))
        n+=len(rows);init+=early;teacher+=manual;nwifi+=obs
    assert (n,init,teacher,nwifi,wrong,held)==(794,8 if phase=='BASE' else 32,8,790 if phase=='BASE' else 814,0,0)
    print(phase,'checkins',n,'initial pending',init,'teacher',teacher,'HTTPS Wi-Fi',nwifi,'false-accept',wrong,'incorrectly held',held)
