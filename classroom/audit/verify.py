"""Recalculate the figures in the talk from the archived raw CSVs. Python standard library only."""
from pathlib import Path
import csv,sys,math,subprocess,json,statistics,collections,hashlib

here = Path(__file__).resolve().parent
root = here.parents[1]
evidence = root / "classroom" / "evidence"
out = root / "build" / "run" / "audit"
out.mkdir(parents=True,exist_ok=True)
if not __debug__:
    raise SystemExit("Run without optimization: checks use assert.")

def rows(file):
    with file.open(encoding='utf-8-sig',newline='') as f:
        return list(csv.DictReader(f))

def check_chart():
    for index in (1,2,3):
        base=root / f'experiment/data/run-{index}'
        raw=rows(base/'readings.csv')
        assert len(raw)==1400
        for summary in rows(base/'summary.csv'):
            size=summary['clients']
            mode=summary['path']
            group=[r for r in raw if r['clients']==size and r['path']==mode and int(r['round'])>0]
            assert len(group)==int(summary['n'])==4*int(size)
            assert all(x['reused_tls']==('1' if mode=='HTTPS' else '-1') and x['ack_epoch_ms']==x['lookup_epoch_ms'] for x in group)
            for measure in ('ticket','delivery','total'):
                ts=sorted(int(x[measure+'_us']) for x in group)
                assert int(summary[measure+'_p95_us'])==ts[math.ceil(len(group)*0.95)-1]
            if size=='100':print("Slide 9",index,mode,summary['delivery_p95_us'],'us after ticket,',summary['total_p95_us'],'us total')

def check_counts():
    figures=json.loads((out/"figures.json").read_text('utf-8'))
    assert [round(figures['load'][k]['med'][1]/1e6,2) for k in ['100-1','10000-1','10000-4']]==[0.52,16.32,7.94]
    assert [round(figures['load'][k]['med'][0]/1e6,2) for k in ['100-1','10000-1','10000-4']]==[0.27,4.90,3.03]
    re=figures['replay']
    assert [re[k] for k in ['wrong_receipt_only','wrong_per_use_only','wrong_wifi_only','wrong_both']]==[8,4,4,0]
    assert re['teacher_rows']==8 and re['legitimate_held']==0 and re['supported']==786
    assert any(x['sid']=='CTRL22' and x['wrong_both']=='1' for x in rows(evidence/'replay.csv'))
    assert any(x['sid']=='CTRL23' and x['wrong_both']=='1' for x in rows(evidence/'replay.csv'))
    for table in ('delays.csv','stage-timing.csv'):
        assert rows(out/table)==rows(evidence/table),table
    slow=collections.defaultdict(list)
    for row in rows(out/'delays.csv'):slow[row['run'].rsplit('-',1)[0]].append(row)
    assert len(slow)==5
    for k,p95,wait in (('WAIT80-100-1',2.42,0),('PAIR80-100-1',2.37,0),
                        ('WAIT80-10000-4',20.58,22427),('PAIR80-10000-4',57.16,0),('PAIR80-10000-8',34.40,0)):
        assert len(slow[k])==3
        assert sum(int(x['waiting']) for x in slow[k])==wait
        assert round(statistics.median(int(x['p95_all_us']) for x in slow[k])/1e6,2)==p95
    tests={'ledger':4,'proof':50,'boundary':18,'teaching':33,'observations':20,'stagger':22,'cohort':41,'network':20,'roundtrip':99,'term':24}
    for name,n in tests.items():
        lines=(evidence/(name+'.txt')).read_text(encoding='utf-8-sig').splitlines()
        assert lines[-1].startswith('PASS ') and str(n) in lines[-1]
        assert len([s for s in lines if s.startswith('OK ')])==n,(name,n)
    print('Complete CLASS checks in archived logs',sum(tests.values()))
    print('Verified chart on slide 9, proxy cases on slides 23–24 and load data on slides 25–27.')

if __name__=='__main__':
    check_chart()
    for name in ('audit-java.py','audit-loop.py','timing.py','audit-delay.py'):
        subprocess.run([sys.executable,'-X','utf8',str(here/name),str(root),'--all'],check=True)
    check_counts()
