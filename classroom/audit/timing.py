from pathlib import Path
import sys,csv,gzip,statistics as st
ev=Path(sys.argv[1])/"classroom/evidence"
summ=[]
for n,m in [(100,1),(10000,1),(10000,4)]:
  d=[]
  for i in range(1,7):
    p=(ev if i<=3 else ev/'repeat')/f'CLASS-{n}-{m}-{i}.csv.gz'
    with gzip.open(p,'rt',encoding='utf8') as g:
      rows=list(csv.DictReader(g))
    keys='start_us ticket_us first_send_us last_send_us result_us probe_us decision_us'.split()
    data=[tuple(int(row[k]) for k in keys) for row in rows]
    assert all(list(row)==sorted(row) for row in data) and all(x['sends']=='1' for x in rows)
    count=sum(x[-1]>15000000 for x in data)
    maxima=[max(x[a]-x[b] for x in data) for a,b in ((4,1),(6,5),(6,4),(6,0))]
    d.append((count,*maxima))
    summ.append([p.name.replace('.csv.gz',''),count,*maxima])
  print(n,m,sum(row[0] for row in d),[max(x) for x in zip(*d)])
with open((Path(sys.argv[1])/'build/run/audit').joinpath('stage-timing.csv'),'w',encoding='utf-8',newline='')as g:
  writer=csv.writer(g);writer.writerow(['run','decision_after_global_15s','max_after_packet_preparation_to_ACK_us','max_probe_response_to_decision_us','max_ACK_to_decision_us','max_click_to_decision_us']);writer.writerows(summ)
