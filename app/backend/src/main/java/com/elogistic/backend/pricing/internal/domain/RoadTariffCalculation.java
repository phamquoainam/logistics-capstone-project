package com.elogistic.backend.pricing.internal.domain;
import com.elogistic.backend.pricing.api.PilotQuotes.*;
import java.util.*;
public final class RoadTariffCalculation {
    private RoadTariffCalculation(){}
    public static List<Line> calculate(Rules rules,String classification,List<Parcel> parcels){
        if(rules==null||!Set.of("INTRA","INTER","LOCAL").contains(classification)||parcels==null||parcels.isEmpty()||parcels.size()>rules.maxParcels())throw new IllegalArgumentException();List<Line> lines=new ArrayList<>();int number=0;
        boolean local="LOCAL".equals(classification),inter="INTER".equals(classification);
        if(local && rules.local()==null)throw new IllegalArgumentException("LOCAL_PRICE_UNAVAILABLE");
        long first=local?rules.local().firstVnd():inter?rules.interFirstVnd():rules.intraFirstVnd();
        long step=local?rules.local().stepVnd():inter?rules.interStepVnd():rules.intraStepVnd();
        for(var p:parcels){if(p==null||p.weightGrams()<1||p.weightGrams()>rules.maxActualGrams()||p.lengthMm()<1||p.widthMm()<1||p.heightMm()<1||p.lengthMm()>rules.maxDimensionMm()||p.widthMm()>rules.maxDimensionMm()||p.heightMm()>rules.maxDimensionMm()||p.lengthMm()+2*(p.widthMm()+p.heightMm())>rules.maxGirthMm())throw new IllegalArgumentException();
            long steps=p.steps(rules.stepGrams(),rules.volumetricDivisor());long fee=Math.addExact(first,Math.multiplyExact(steps-1,step));lines.add(new Line(++number,p.weightGrams(),Math.multiplyExact(steps,rules.stepGrams()),fee));
        }return List.copyOf(lines);
    }
}
