package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CancelRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CompleteRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.PatchRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.ProgressRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.VersionRequest;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.LocalTime;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.RoundRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SplitRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Placement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.TreeMap;
import java.util.List;
import java.util.Collections;
import java.util.Comparator;
import java.util.Set;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

/** Strict, shared HTTP/sync boundary: no coercion, server fields or client presence flags. */
@Component
public class WorkTaskRequestDecoder {
    public RoundRequest round(JsonNode body) {
        fields(body,"feedingScheduleIds","expectedPlanVersions","effectiveFrom","assignedMembershipId");
        var sources=body.get("feedingScheduleIds");
        valid(sources!=null && sources.isArray() && sources.size()>=2 && sources.size()<=20,"feedingScheduleIds must contain 2..20 sources");
        var ids=new ArrayList<UUID>();
        for(var value:sources) {valid(value.isString(),"Source IDs must be UUID text");ids.add(uuidText(value.asString(),"feedingScheduleIds"));}
        valid(new HashSet<>(ids).size()==ids.size(),"Duplicate feeding source");
        var input=body.get("expectedPlanVersions");
        valid(input!=null && input.isObject() && input.size()==ids.size(),"Every source needs its plan version");
        var versions=new TreeMap<UUID,Long>();
        input.properties().forEach(entry->{var value=entry.getValue();valid(value.isIntegralNumber()&&value.canConvertToLong()&&value.longValue()>=0,"Plan versions must be nonnegative integers");
            valid(versions.put(uuidText(entry.getKey(),"expectedPlanVersions"),value.longValue())==null,"Duplicate source version");});
        valid(versions.keySet().equals(new HashSet<>(ids)),"Source/version IDs must match");
        ids.sort(UUID::compareTo);
        return new RoundRequest(List.copyOf(ids),Collections.unmodifiableMap(versions),localDate(body,"effectiveFrom"),uuid(body,true));
    }

    public SplitRequest split(JsonNode body) {
        fields(body,"expectedVersion","effectiveFrom","placements");
        long version=version(body);
        var input=body.get("placements");
        valid(input!=null && input.isArray() && input.size()>=2 && input.size()<=20,"placements must contain 2..20 sources");
        var placements=new ArrayList<Placement>();var ids=new HashSet<UUID>();
        for(var item:input) {
            fields(item,"feedingScheduleId","expectedPlanVersion","assignedMembershipId","scheduledTime","durationMinutes");
            UUID id=uuidText(scalar(item,"feedingScheduleId",true),"feedingScheduleId");valid(ids.add(id),"Duplicate split source");
            long minutes=integer(item,"durationMinutes");valid(minutes>=1&&minutes<=1440,"durationMinutes must be 1..1440");
            LocalTime time;
            try {time=LocalTime.parse(scalar(item,"scheduledTime",true));}catch(IllegalArgumentException e){valid(false,"scheduledTime must be a local time");return null;}
            valid(time.getNano()%1000==0,"scheduledTime must have PostgreSQL microsecond precision");
            placements.add(new Placement(id,integer(item,"expectedPlanVersion"),uuid(item,true),time,(int)minutes));
        }
        placements.sort(Comparator.comparing(Placement::feedingScheduleId));
        return new SplitRequest(version,localDate(body,"effectiveFrom"),List.copyOf(placements));
    }

    private LocalDate localDate(JsonNode body,String field) {
        try {return LocalDate.parse(scalar(body,field,true));}catch(IllegalArgumentException e){valid(false,field+" must be a local date");return null;}
    }

    private UUID uuidText(String raw,String field) {
        try {var id=UUID.fromString(raw);valid(id.toString().equalsIgnoreCase(raw),"Invalid "+field);return id;}
        catch(IllegalArgumentException e){valid(false,"Invalid "+field);return null;}
    }
    public TimingRequest timing(JsonNode body) {
        fields(body,"expectedVersion","durationMinutes","busyUntil","scheduledTime","effectiveFrom");
        Integer duration=null;
        if(body.has("durationMinutes")) {long value=integer(body,"durationMinutes");valid(value>=1&&value<=1440,"durationMinutes must be 1..1440");duration=(int)value;}
        String rawTime=scalar(body,"scheduledTime",false),rawDate=scalar(body,"effectiveFrom",false);
        try {
            return new TimingRequest(version(body),duration,date(body,"busyUntil",false),rawTime==null?null:LocalTime.parse(rawTime),rawDate==null?null:LocalDate.parse(rawDate));
        } catch(IllegalArgumentException e) {valid(false,"Timing requires local date/time values");return null;}
    }
    public CreateRequest create(JsonNode body) {
        fields(body,"title","description","scheduledAt","dueAt","priority","assignedMembershipId","busyUntil");
        var request=new CreateRequest(text(body,"title",200,true),text(body,"description",2000,false),
                date(body,"scheduledAt",true),date(body,"dueAt",true),priority(body,true),uuid(body,true),date(body,"busyUntil",true));
        new WorkTimeDtos.Window(request.scheduledAt(),request.busyUntil());
        valid(!request.dueAt().isBefore(request.scheduledAt()),"dueAt must not precede scheduledAt");
        return request;
    }
    public PatchRequest patch(JsonNode body) {
        fields(body,"expectedVersion","title","description","scheduledAt","dueAt","priority","assignedMembershipId","busyUntil");
        return new PatchRequest(version(body),body.has("title")?text(body,"title",200,true):null,
                text(body,"description",2000,false),body.has("description"),date(body,"scheduledAt",false),
                date(body,"dueAt",false),priority(body,false),uuid(body,false),date(body,"busyUntil",false));
    }
    public VersionRequest start(JsonNode body) { fields(body,"expectedVersion");return new VersionRequest(version(body)); }
    public ProgressRequest progress(JsonNode body) {
        fields(body,"expectedVersion","progressPercent","progressNote");
        long percent=integer(body,"progressPercent");valid(percent<=99,"progressPercent must be 0..99");
        return new ProgressRequest(version(body),(int)percent,text(body,"progressNote",2000,true));
    }
    public CompleteRequest complete(JsonNode body) {
        fields(body,"expectedVersion","result");return new CompleteRequest(version(body),text(body,"result",2000,true));
    }
    public CancelRequest cancel(JsonNode body) {
        fields(body,"expectedVersion","reason");return new CancelRequest(version(body),text(body,"reason",1000,true));
    }
    private void fields(JsonNode body,String... fields) {
        if(body==null)throw new AppException(ErrorCode.INVALID_INPUT,"Object payload required");
        valid(body.isObject(),"Object payload required");var allowed=Set.of(fields);
        body.properties().forEach(e->valid(allowed.contains(e.getKey()),"Unknown work task field: "+e.getKey()));
    }
    private long version(JsonNode body) { return integer(body,"expectedVersion"); }
    private long integer(JsonNode body,String field) {
        var value=body.get(field);
        if(value==null)throw new AppException(ErrorCode.INVALID_INPUT,field+" must be a nonnegative integer");
        valid(value.isIntegralNumber()&&value.canConvertToLong()&&value.longValue()>=0,field+" must be a nonnegative integer");
        return value.longValue();
    }
    private String text(JsonNode body,String field,int max,boolean required) {
        var value=body.get(field);
        if(value==null||value.isNull()) { valid(!required,field+" is required");return null; }
        valid(value.isString(),field+" must be text");String result=value.asString().trim();
        valid(result.length()<=max&&(!required||!result.isBlank()),field+" has invalid length");return result;
    }
    private String scalar(JsonNode body,String field,boolean required) {
        if(!body.has(field)&&!required)return null;
        return text(body,field,100,true);
    }
    private LocalDateTime date(JsonNode body,String field,boolean required) {
        String raw=scalar(body,field,required);if(raw==null)return null;
        try { return LocalDateTime.parse(raw); } catch(RuntimeException ex) { valid(false,field+" must be a local date-time");return null; }
    }
    private UUID uuid(JsonNode body,boolean required) {
        String raw=scalar(body,"assignedMembershipId",required);if(raw==null)return null;
        try { var result=UUID.fromString(raw);valid(result.toString().equalsIgnoreCase(raw),"Invalid assignedMembershipId");return result; }
        catch(IllegalArgumentException ex) { valid(false,"Invalid assignedMembershipId");return null; }
    }
    private Priority priority(JsonNode body,boolean required) {
        String raw=scalar(body,"priority",required);if(raw==null)return null;
        try { return Priority.valueOf(raw); } catch(IllegalArgumentException ex) { valid(false,"Invalid priority");return null; }
    }
}
