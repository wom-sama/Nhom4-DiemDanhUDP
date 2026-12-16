package ltm;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.io.UnsupportedEncodingException;
import java.util.*;

/** One encoding on both JVM and Android. No implicit arrays or repeated keys. */
final class Form {
    static final String MIME="application/x-www-form-urlencoded";
    static String encode(Map<String,String> values) {
        StringJoiner j=new StringJoiner("&");
        try{
            for(Map.Entry<String,String> e:values.entrySet())j.add(e.getKey()+"="+URLEncoder.encode(e.getValue(),"UTF-8"));
            return j.toString();
        }catch(UnsupportedEncodingException e){throw new AssertionError(e);}
    }
    static Map<String,String> parse(String input) {
        Map<String,String> m=new LinkedHashMap<>();
        if(input.isEmpty())return m;
        try{
            for(String f:input.split("&",-1)){
                int i=f.indexOf('=');
                if(i<1||i>24||m.size()>=16)throw new Reject(400);
                String key=f.substring(0,i);
                String value=URLDecoder.decode(f.substring(i+1),"UTF-8");
                if(!key.matches("[a-zA-Z][a-zA-Z0-9]*")||value.indexOf('\ufffd')!=-1||m.put(key,value)!=null)
                    throw new Reject(400);
            }
        }catch(IllegalArgumentException e){throw new Reject(400);}
        catch(UnsupportedEncodingException e){throw new AssertionError(e);}
        return m;
    }
}
