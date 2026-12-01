package com.elogistic.backend.identity.internal.application.port;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Native locator plus secret. The fixed Courier adapter verifies purpose/current state in DB. */
public final class CourierProofEnvelope implements AutoCloseable {
    private final UUID proof;
    private final byte[] token;
    private CourierProofEnvelope(UUID proof,byte[] token){this.proof=proof;this.token=token;}
    public UUID proofId(){return proof;}
    public byte[] verifier(){return token.clone();}
    public static CourierProofEnvelope parse(String value){
        if(value==null||!value.matches("v1\\.[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\\.[A-Za-z0-9_-]{43}"))throw invalid();
        UUID proof=UUID.fromString(value.substring(3,39));if(proof.equals(new UUID(0,0)))throw invalid();
        byte[] token=value.substring(40).getBytes(StandardCharsets.US_ASCII);
        try{canonical(token);return new CourierProofEnvelope(proof,token);}catch(RuntimeException failure){Arrays.fill(token,(byte)0);throw failure;}
    }
    public static String format(UUID proof,byte[] token){if(proof==null||proof.equals(new UUID(0,0)))throw invalid();canonical(token);return "v1."+proof+"."+new String(token,StandardCharsets.US_ASCII);}
    private static void canonical(byte[] token){
        if(token==null||token.length!=43)throw invalid();byte[] decoded=null;
        try{decoded=Base64.getUrlDecoder().decode(token);if(decoded.length!=32||!Arrays.equals(token,Base64.getUrlEncoder().withoutPadding().encode(decoded)))throw invalid();}
        catch(IllegalArgumentException malformed){throw invalid();}finally{if(decoded!=null)Arrays.fill(decoded,(byte)0);}
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("COURIER_PROOF_INVALID");}
    public void close(){Arrays.fill(token,(byte)0);}
    public String toString(){return "CourierProofEnvelope[redacted]";}
}
