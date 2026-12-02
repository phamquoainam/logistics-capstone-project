package com.elogistic.backend.merchant.internal.infrastructure;

import com.elogistic.backend.merchant.api.customer.MerchantApplications;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class MerchantSubmissionSnapshotTests {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final UUID APP=UUID.fromString("40000000-0000-0000-0000-000000000001"),CONTACT=UUID.fromString("40000000-0000-0000-0000-000000000002"),POLICY=UUID.fromString("40000000-0000-0000-0000-000000000003"),E1=UUID.fromString("40000000-0000-0000-0000-000000000004"),E2=UUID.fromString("40000000-0000-0000-0000-000000000005");

    @Test void newSnapshotsAreIndependentOfNestedMapInsertionOrder()throws Exception {
        byte[] expected=MerchantSubmissionSnapshot.digest(fields());
        for(var contact:permutations(List.of("id","applicationId","revision","verifiedAt")))for(var evidence:List.of(List.of("id","hash"),List.of("hash","id")))
            assertArrayEquals(expected,MerchantSubmissionSnapshot.digest(legacy(contact,evidence)));
    }

    @Test void historicalDigestsRemainVerifiableAcrossEveryOldJvmMapOrder()throws Exception {
        var fields=fields();
        for(var contact:permutations(List.of("id","applicationId","revision","verifiedAt")))for(var evidence:List.of(List.of("id","hash"),List.of("hash","id"))){
            byte[] old=MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsString(legacy(contact,evidence)).getBytes(StandardCharsets.UTF_8));
            assertTrue(MerchantSubmissionSnapshot.matches(fields,old));
            var changed=new TreeMap<>(fields);changed.put("displayName","Another organization");assertFalse(MerchantSubmissionSnapshot.matches(changed,old));
        }
    }

    @Test void verificationPreservesEverySnapshotBindingAndEvidenceOrder()throws Exception {
        var fields=fields();byte[] digest=MerchantSubmissionSnapshot.digest(fields);
        for(var entry:Map.of("input",(Object)"different input","displayName","different name","policy",APP,"policyVersion",2L).entrySet()){
            var changed=new TreeMap<>(fields);changed.put(entry.getKey(),entry.getValue());assertFalse(MerchantSubmissionSnapshot.matches(changed,digest));
        }
        for(var entry:Map.of("id",(Object)APP.toString(),"applicationId",CONTACT.toString(),"revision",2L,"verifiedAt","2026-12-02T01:00:01Z").entrySet()){
            var changed=new TreeMap<>(fields);var fact=new TreeMap<>((Map<String,Object>)fields.get("contactFact"));fact.put(entry.getKey(),entry.getValue());changed.put("contactFact",fact);assertFalse(MerchantSubmissionSnapshot.matches(changed,digest));
        }
        var changed=new TreeMap<>(fields);changed.put("evidence",List.of(Map.of("id",E2,"hash","b".repeat(64)),Map.of("id",E1,"hash","a".repeat(64))));assertFalse(MerchantSubmissionSnapshot.matches(changed,digest));
        changed.put("evidence",List.of(Map.of("id",E1,"hash","b".repeat(64)),Map.of("id",E2,"hash","b".repeat(64))));assertFalse(MerchantSubmissionSnapshot.matches(changed,digest));
        assertFalse(MerchantSubmissionSnapshot.matches(fields,new byte[31]));assertFalse(MerchantSubmissionSnapshot.matches(fields,new byte[32]));assertFalse(MerchantSubmissionSnapshot.matches(fields,null));
    }

    private static Map<String,Object> fields(){
        var address=new MerchantApplications.Address("VN","Synthetic area","Synthetic locality","Synthetic address");
        var input=new MerchantApplications.Input("COMPANY","VN","Synthetic company","SYNTHETIC",address,address,"Synthetic representative","synthetic@example.invalid","OWNER",CONTACT,List.of(E1,E2),new MerchantApplications.Declaration(true,true,"1.0.0"));
        return new TreeMap<>(Map.of("input",input,"displayName","Synthetic company","policy",POLICY,"policyVersion",1L,"contactFact",Map.of("id",CONTACT.toString(),"applicationId",APP.toString(),"revision",1L,"verifiedAt","2026-12-02T01:00:00Z"),"evidence",List.of(Map.of("id",E1,"hash","a".repeat(64)),Map.of("id",E2,"hash","b".repeat(64)))));
    }

    private static Map<String,Object> legacy(List<String> contactOrder,List<String> evidenceOrder){
        var result=fields();var source=(Map<String,Object>)result.get("contactFact");var contact=new LinkedHashMap<String,Object>();for(var key:contactOrder)contact.put(key,source.get(key));result.put("contactFact",contact);
        var evidence=new ArrayList<Map<String,Object>>();for(var value:(List<Map<String,Object>>)result.get("evidence")){var item=new LinkedHashMap<String,Object>();for(var key:evidenceOrder)item.put(key,value.get(key));evidence.add(item);}result.put("evidence",evidence);return result;
    }

    private static List<List<String>> permutations(List<String> keys){
        if(keys.isEmpty())return List.of(List.of());var result=new ArrayList<List<String>>();for(var first:keys){var rest=new ArrayList<>(keys);rest.remove(first);for(var tail:permutations(rest)){var order=new ArrayList<String>();order.add(first);order.addAll(tail);result.add(order);}}return result;
    }
}
