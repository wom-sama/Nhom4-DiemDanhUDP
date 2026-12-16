package ltm;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static ltm.Reject.need;

/** Server setup only. No file path, role, or enrollment can be supplied by HTTP. */
final class LocalRoster {
    private LocalRoster(){}
    static List<String> read(Path path,Auth directory,String course)throws IOException{
        need(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&Files.size(path)<=4096,400);
        var lines=Files.readAllLines(path,StandardCharsets.UTF_8);
        need(lines.size()>=2&&lines.size()<=151,400);
        String header=lines.removeFirst();
        need(header.equals("student")||header.equals("\ufeffstudent"),400);
        var ids=new LinkedHashSet<String>();
        for(String id:lines){
            need(id.matches("[A-Za-z][A-Za-z0-9.]{1,23}")&&ids.add(id),400);
            need(directory.studentIn(id,course),403);
        }
        return List.copyOf(ids);
    }
}
