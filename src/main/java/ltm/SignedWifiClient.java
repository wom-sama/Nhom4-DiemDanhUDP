package ltm;

import java.util.Set;

/**
 * Lab-only HTTPS adapter. The dedicated Client is restricted to the local test host.
 * Classroom.prove verifies the issuer's signature, certificate reference, nonce, area
 * and freshness. Its bounded lookup treats transport errors as missing evidence.
 */
final class SignedWifiClient implements Classroom.Wifi {
    private final Client service;
    SignedWifiClient(Client service){ this.service=service; }

    @Override public Classroom.Stamp read(String cert,String nonce) {
        var result=service.post("/wifi/observe","cert",cert,"nonce",nonce);
        boolean located=result.keySet().equals(Set.of("cert","ap","observed","signature","fix","fixSignature"));
        if(!located&&!result.keySet().equals(Set.of("cert","ap","observed","signature")))return null;
        if(located&&(result.get("fix").length()>128||!result.get("fixSignature").matches("[A-Za-z0-9_-]{86}")))return null;
        if(!cert.equals(result.get("cert")) || !result.get("ap").matches("[A-Z0-9]{1,20}")
            || !result.get("observed").matches("[0-9]{1,18}")
            || !result.get("signature").matches("[A-Za-z0-9_-]{86}"))return null;
        return new Classroom.Stamp(cert,result.get("ap"),Long.parseLong(result.get("observed")),
            Federation.dec(result.get("signature")),result.get("fix"),
            located?Federation.dec(result.get("fixSignature")):null);
    }
}
