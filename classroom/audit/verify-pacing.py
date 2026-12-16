"""Recompute the pacing experiment, including unsuccessful outcomes. No network access."""
import csv, gzip, math, statistics, sys
from collections import Counter
from pathlib import Path

root = Path(__file__).resolve().parents[2]
folder = Path(sys.argv[1]) if len(sys.argv)>1 else root/'build'/'run'/'classroom'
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
    retry = label=='RETRY80'
    initial=extra=0
    for r in raw:
        first=r.get('first_decision',r['decision'])
        count=int(r.get('confirm_calls','1'))
        initial+=int(first=='WAIT_NETWORK')
        extra+=max(0,count-1)
        assert 0<=count<=3
        if count>1:
            assert retry and first=='WAIT_NETWORK'
        if r['decision']=='SUPPORTED':
            assert count>=1
        if r['decision']=='WAIT_NETWORK':
            assert first=='WAIT_NETWORK'
    if 'extra_confirm' in row:
        assert int(row['extra_confirm'])==extra and int(row['initial_wait'])==initial
    d=Counter(r['decision'] for r in raw)
    assert d['SUPPORTED']==int(row['supported_reopened'])==int(row['both_confirmed'])
    assert set(d)<={'SUPPORTED','HTTP_403','WAIT_NETWORK'}
    receipt=p95([int(r['result_us']) for r in raw])
    assert receipt==int(row['p95_us'])
    return [name,size,int(row['https_peak']),int(row['confirmed']),d['SUPPORTED'],d['HTTP_403'],d['WAIT_NETWORK'],
            receipt,p95([int(r['decision_us']) for r in raw]),max(int(r['decision_us']) for r in raw),
            sum(int(row[k]) for k in ['duplicates','wrong_class','wrong_time','wrong_success']),initial,extra]

fields='trial,size,https_peak,receipts,supported,http403,wait_network,p95_receipt_us,p95_decision_all_us,last_decision_us,integrity_errors,initial_wait,extra_confirm'.split(',')
groups=[(100,1),(10000,4),(10000,8)]

def profiles(nodes):
    return (['WAIT80'] if nodes!=8 else [])+['PACED80','RETRY80']

def describe(rows):
    index={r[0]:r for r in rows}
    assert len(index)==len(rows)==24
    for size,nodes in groups:
        for label in profiles(nodes):
            trials=[index[f'{label}-{size}-{nodes}-{i}'] for i in (1,2,3)]
            for r in trials:
                assert r[1]==size and 1<=r[2]<=64 and r[3]==size==sum(r[4:7]) and r[10]==0
                assert 0<r[7]<=r[8]<=r[9]
                assert r[6]<=r[11]<=size and 0<=r[12]<=2*r[11]
                if label!='RETRY80':
                    assert r[11]==r[6] and r[12]==0
            print(size,nodes,label,'receipts / supported / 403 / waiting / initially waiting / extra confirmations',
                  *(sum(r[c] for r in trials) for c in [3,4,5,6,11,12]),'median p95 (s)',
                  *(statistics.median(r[c] for r in trials)/1e6 for c in [7,8]))
    print('Trials:',len(rows),'events:',sum(r[1] for r in rows))

def main():
    if len(sys.argv)==1:
        for filename in ['zone-load.csv','zone-repeat.csv']:
            path=root/'classroom'/'evidence'/filename
            print(filename)
            with path.open(encoding='utf-8-sig',newline='') as stream:
                header,*data=csv.reader(stream)
                assert header==fields
                describe([[r[0],*map(int,r[1:])] for r in data])
        print('Public summary only. Provide the local raw folder for per-student checks.')
        return
    output=[trial(label,size,nodes,i) for size,nodes in groups for label in profiles(nodes) for i in (1,2,3)]
    describe(output)
    out=root/'build'/'run'/'audit'/'zone-load.csv'
    out.parent.mkdir(parents=True,exist_ok=True)
    with out.open('w',encoding='utf8',newline='') as f:
        w=csv.writer(f,lineterminator='\n')
        w.writerow(fields)
        w.writerows(output)
    print('Validated individual samples and wrote',out)

if __name__=='__main__':
    main()
