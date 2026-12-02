package com.elogistic.backend.pricing.api;

import java.time.Instant;

/** Published LOCAL/TEST Pricing facts only. No Quote/price calculation, grant or publication mutation. */
public interface NetworkTariffAvailability {
    record Request(String datasetVersion,String serviceCode,String fromAreaCode,String toAreaCode,Instant asOf){}
    enum State {AVAILABLE,NOT_PUBLISHED,UNAVAILABLE}
    record Result(State state,String tariffVersion){
        public Result{if(state==null||state==State.AVAILABLE&&(tariffVersion==null||tariffVersion.isBlank()||tariffVersion.length()>64)||state!=State.AVAILABLE&&tariffVersion!=null)throw new IllegalArgumentException("TARIFF_AVAILABILITY_RESULT_INVALID");}
    }
    /** Only an owner reader of a genuine published compatible version may return AVAILABLE. */
    Result current(Request request);
}
