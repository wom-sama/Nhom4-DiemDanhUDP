"""Recompute the pacing experiment, including unsuccessful outcomes. No network access."""
import csv, gzip, math, statistics, sys
from collections import Counter
from pathlib import Path

root = Path(__file__).resolve().parents[2]
folder = Path(sys.argv[1]) if len(sys.argv)>1 else root/'classroom'/'evidence'/'pacing'
if not __debug__:
    raise SystemExit("Do not use -O: checks use assert")

def p95(values):
    return sorted(values)[math.ceil(0.95*len(values))-1]

def trial(label,size,nodes,i):
    name = f"{label}-{size}-{nodes}-{i}"
    with (folder/(name+'.csv')).open(newline='', encoding='utf-8-sig') as stream:
        row, = csv.DictReader(stream)
    with gzip.open(folder/(name+'.csv.gz'),'rt',newline='',encoding='utf-8-sig') as stream:
        raw = list(csv.DictReader(stream))
    assert row['run']==name and len(raw)==size and int(row['https_peak'])<=64
    assert all(int(row[k])==0 for k in ['missing','duplicates','wrong_class','wrong_time','wrong_success'])
    assert len({(r['session'],r['student']) for r in raw})==size
    rooms=Counter(r['session'] for r in raw)
    assert len(rooms)==size//100 and set(rooms.values())=={100}
    for r in raw:
        assert int(r['stored_ms'])>0 and r['stored_ms']==r['shown_ms']
        assert 0<=int(r['start_us'])<=int(r['result_us'])<=int(r['decision_us'])
        assert int(r['supported_stored'])==int(r['decision']=='SUPPORTED')
    d=Counter(r['decision'] for r in raw)
    assert d['SUPPORTED']==int(row['supported_reopened'])==int(row['both_confirmed'])
    assert set(d)<={'SUPPORTED','HTTP_403','WAIT_NETWORK'}
    receipt=p95([int(r['result_us']) for r in raw])
    assert receipt==int(row['p95_us'])
    return [name,size,row['https_peak'],int(row['confirmed']),d['SUPPORTED'],d['HTTP_403'],d['WAIT_NETWORK'],
            receipt,p95([int(r['decision_us']) for r in raw]),max(int(r['decision_us']) for r in raw),
            sum(int(row[k]) for k in ['duplicates','wrong_class','wrong_time','wrong_success'])]

def main():
    output=[]
    for size,nodes in [(100,1),(10000,4),(10000,8)]:
        for label in ['WAIT80','PACED80'] if nodes!=8 else ['PACED80']:
            trials=[trial(label,size,nodes,i) for i in (1,2,3)]
            output.extend(trials)
            print(size, nodes, label,'receipts / supported / 403 / wait',*(sum(r[c] for r in trials) for c in range(3,7)),
                  'median of p95s (seconds)',*(statistics.median(r[c] for r in trials)/1e6 for c in [7,8]))
    out=root/'build'/'run'/'audit'/'pacing.csv'
    out.parent.mkdir(parents=True,exist_ok=True)
    with out.open('w',encoding='utf8',newline='') as f:
        w=csv.writer(f,lineterminator='\n')
        w.writerow('trial,size,https_peak,receipts,supported,http403,wait_network,p95_receipt_us,p95_decision_all_us,last_decision_us,integrity_errors'.split(','))
        w.writerows(output)
    print('Checked',len(output),'series and',sum(r[1] for r in output),'events.')
if __name__=='__main__':
    main()
