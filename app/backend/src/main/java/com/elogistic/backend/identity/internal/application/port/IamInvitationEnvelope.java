package com.elogistic.backend.identity.internal.application.port;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** A locator plus a secret, never authority. Ordinary IAM only; no legacy proof scan. */
public final class IamInvitationEnvelope implements AutoCloseable {
    private final UUID proofId;
    private final byte[] verifier;
    private IamInvitationEnvelope(UUID proofId,byte[] verifier){this.proofId=proofId;this.verifier=verifier;}
    public UUID proofId(){return proofId;}
    public byte[] verifier(){return verifier.clone();}
    public static IamInvitationEnvelope parse(String value){
        if(value==null||!value.matches("v1\\.[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\\.[A-Za-z0-9_-]{43}"))throw invalid();
        UUID id=UUID.fromString(value.substring(3,39));if(id.equals(new UUID(0,0)))throw invalid();
        byte[] token=value.substring(40).getBytes(StandardCharsets.US_ASCII);
        try{validate(token);return new IamInvitationEnvelope(id,token);}catch(RuntimeException failure){Arrays.fill(token,(byte)0);throw failure;}
    }
    public static String format(UUID id,byte[] verifier){
        if(id==null||id.equals(new UUID(0,0)))throw invalid();validate(verifier);
        return "v1."+id+"."+new String(verifier,StandardCharsets.US_ASCII);
    }
    private static void validate(byte[] token){
        if(token==null||token.length!=43)throw invalid();byte[] decoded=null;
        try{decoded=Base64.getUrlDecoder().decode(token);if(decoded.length!=32||!Arrays.equals(token,Base64.getUrlEncoder().withoutPadding().encode(decoded)))throw invalid();}
        catch(IllegalArgumentException failure){throw invalid();}finally{if(decoded!=null)Arrays.fill(decoded,(byte)0);}
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("IAM_INVITATION_INVALID");}
    @Override public void close(){Arrays.fill(verifier,(byte)0);}
    @Override public String toString(){return "IamInvitationEnvelope[redacted]";}
}
