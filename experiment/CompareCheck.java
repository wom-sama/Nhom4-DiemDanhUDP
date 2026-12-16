package ltm;

import java.util.*;
import java.nio.file.*;
import static ltm.Demo.ensure;

/** Separate acceptance criteria for the optional comparison. No runtime code changes. */
public final class CompareCheck {
    public static void main(String[] args) throws Exception {
        List<Compare.Row> rows=Compare.measure();
        Map<String,List<Compare.Row>> runs=new LinkedHashMap<>();
        for(var r:rows){
            ensure(r.clients()==40||r.clients()==100,"wrong cohort");
            ensure(r.round()>=0 && r.round()<=4,"unexpected repeat");
            ensure(r.path().equals("UDP")||r.path().equals("HTTPS"),"unknown transport");
            ensure(r.stored()==r.clients(),"different row count");
            ensure(r.at()>0 && r.at()==r.lookup(),"GET /me must agree with ACK");
            ensure(r.ticketUs()>0 && r.deliveryUs()>0,"empty timing interval");
            ensure(r.totalUs()>=r.ticketUs()+r.deliveryUs(),"total excludes a step");
            ensure(r.path().equals("UDP") ? r.reused()==-1 : r.reused()==1,
                    "HTTPS reference requires a preheated connection");
            runs.computeIfAbsent(r.sid(),x->new ArrayList<>()).add(r);
        }
        ensure(rows.size()==1400 && runs.size()==20,"need 20 cohorts including warm-ups and 1,400 individual readings");
        for(int n:new int[]{40,100}){
            var group=runs.values().stream().filter(v->v.getFirst().clients()==n).toList();
            ensure(group.size()==10,"expected 5 pairs for "+n);
            for(int i=0;i<group.size();i++){
                boolean udpFirst=(i/2)%2==0;
                String expected=udpFirst==(i%2==0)?"UDP":"HTTPS";
                var set=new HashSet<String>();
                for(var r:group.get(i)){
                    ensure(r.path().equals(expected)&&r.round()==i/2,"unbalanced order");
                    ensure(set.add(r.student()),"duplicate student in run");
                }
                ensure(set.size()==n,"missing readings");
                for(int k=0;k<n;k++)ensure(set.contains(Load.sv(k)),"different roster");
            }
        }
        System.out.println("PASS comparison: 20 cohorts, 1400 ACK checks and matching receipts (1120 measured + 280 warm-up)");
        Files.createDirectories(Path.of("compare"));
        var all=new ArrayList<String>();
        all.add("clients,round,sid,path,student,ticket_us,delivery_us,total_us,reused_tls,db_rows,ack_epoch_ms,lookup_epoch_ms");
        for(var r:rows)all.add(String.join(",",r.clients()+"",r.round()+"",r.sid(),r.path(),r.student(),
            r.ticketUs()+"",r.deliveryUs()+"",r.totalUs()+"",r.reused()+"",r.stored()+"",r.at()+"",r.lookup()+""));
        var summary=new ArrayList<String>();
        summary.add("clients,path,n,ticket_p50_us,ticket_p95_us,delivery_p50_us,delivery_p95_us,total_p50_us,total_p95_us");
        for(int n:new int[]{40,100})for(String kind:new String[]{"UDP","HTTPS"}){
            var v=rows.stream().filter(r->r.clients()==n&&r.round()>0&&r.path().equals(kind)).toList();
            ensure(v.size()==4*n,"wrong denominator");
            var ticket=v.stream().map(Compare.Row::ticketUs).toList();
            var leg=v.stream().map(Compare.Row::deliveryUs).toList();
            var total=v.stream().map(Compare.Row::totalUs).toList();
            summary.add(String.join(",",n+"",kind,v.size()+"",Load.quantile(ticket,.50)+"",Load.quantile(ticket,.95)+"",
                    Load.quantile(leg,.50)+"",Load.quantile(leg,.95)+"",Load.quantile(total,.50)+"",Load.quantile(total,.95)+""));
        }
        Files.write(Path.of("compare/readings.csv"),all);
        Files.write(Path.of("compare/summary.csv"),summary);
        summary.forEach(System.out::println);
    }
}
