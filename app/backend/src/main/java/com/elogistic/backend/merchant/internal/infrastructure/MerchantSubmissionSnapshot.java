package com.elogistic.backend.merchant.internal.infrastructure;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;

/** Stable submission bytes, with bounded verification of the original Map.of key orders. */
final class MerchantSubmissionSnapshot {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final List<List<String>> CONTACT_ORDERS=orders();
    private MerchantSubmissionSnapshot(){}

    static byte[] digest(Map<String,Object> fields)throws NoSuchAlgorithmException {
        return hash(ordered(fields,List.of("applicationId","id","revision","verifiedAt"),List.of("hash","id")));
    }

    static boolean matches(Map<String,Object> fields,byte[] expected)throws NoSuchAlgorithmException {
        if(expected==null||expected.length!=32)return false;
        if(equal(expected,digest(fields)))return true;
        // Original snapshots sorted the outer map only. Both inner Map.of layouts were
        // JVM-dependent. Verify the same immutable facts in each possible old order;
        // never rewrite a historical hash or omit a field from its verification.
        boolean matched=false;
        for(var contact:CONTACT_ORDERS)for(var evidence:List.of(List.of("id","hash"),List.of("hash","id")))
            matched|=equal(expected,hash(ordered(fields,contact,evidence)));
        return matched;
    }

    private static boolean equal(byte[] expected,byte[] actual){
        try{return MessageDigest.isEqual(expected,actual);}finally{Arrays.fill(actual,(byte)0);}
    }

    private static byte[] hash(Map<String,Object> fields)throws NoSuchAlgorithmException {
        return MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsString(fields).getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String,Object> ordered(Map<String,Object> fields,List<String> contactOrder,List<String> evidenceOrder){
        if(!fields.keySet().equals(Set.of("input","displayName","policy","policyVersion","contactFact","evidence"))
            ||!(fields.get("contactFact") instanceof Map<?,?> contact)||!(fields.get("evidence") instanceof List<?> evidence))
            throw invalid();
        var result=new TreeMap<String,Object>(fields);
        result.put("contactFact",orderedMap(contact,contactOrder));
        var items=new ArrayList<Map<String,Object>>();
        for(var value:evidence){if(!(value instanceof Map<?,?> item))throw invalid();items.add(orderedMap(item,evidenceOrder));}
        result.put("evidence",items);
        return result;
    }

    private static Map<String,Object> orderedMap(Map<?,?> fields,List<String> order){
        if(!fields.keySet().equals(new HashSet<>(order)))throw invalid();
        var result=new LinkedHashMap<String,Object>();for(var key:order)result.put(key,fields.get(key));return result;
    }

    private static List<List<String>> orders(){
        var result=new ArrayList<List<String>>();permute(new ArrayList<>(List.of("id","applicationId","revision","verifiedAt")),0,result);return List.copyOf(result);
    }

    private static void permute(List<String> keys,int index,List<List<String>> result){
        if(index==keys.size()){result.add(List.copyOf(keys));return;}
        for(int i=index;i<keys.size();i++){Collections.swap(keys,index,i);permute(keys,index+1,result);Collections.swap(keys,index,i);}
    }

    private static IllegalArgumentException invalid(){return new IllegalArgumentException("SUBMISSION_SNAPSHOT_SHAPE_INVALID");}
}
