package com.smartcattle.core_service.domain.operations.vaccination.verification;

import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Objects;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.springframework.stereotype.Component;

@Component
public class VaccinationSamplingPolicy {
    public List<UUID> select(List<UUID> recordIds, int percent, RandomGenerator random) {
        if(percent<1||percent>100||recordIds==null||random==null||recordIds.stream().anyMatch(Objects::isNull)
                ||new HashSet<>(recordIds).size()!=recordIds.size())throw new IllegalArgumentException("Supply unique records, a random source and a percent in 1..100");
        int size=(int)(((long)recordIds.size()*percent+99)/100);
        var candidates=new ArrayList<>(recordIds);
        for(int i=0;i<size;i++){
            int selected=i+random.nextInt(candidates.size()-i);
            UUID picked=candidates.get(selected);candidates.set(selected,candidates.get(i));candidates.set(i,picked);
        }
        return List.copyOf(candidates.subList(0,size));
    }
}
