package com.smartcattle.core_service.domain.operations.work;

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
import java.util.Set;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

/** Strict, shared HTTP/sync boundary: no coercion, server fields or client presence flags. */
@Component
public class WorkTaskRequestDecoder {
    public CreateRequest create(JsonNode body) {
        fields(body,"title","description","scheduledAt","dueAt","priority","assignedMembershipId");
        var request=new CreateRequest(text(body,"title",200,true),text(body,"description",2000,false),
                date(body,"scheduledAt",true),date(body,"dueAt",true),priority(body,true),uuid(body,true));
        valid(!request.dueAt().isBefore(request.scheduledAt()),"dueAt must not precede scheduledAt");
        return request;
    }
    public PatchRequest patch(JsonNode body) {
        fields(body,"expectedVersion","title","description","scheduledAt","dueAt","priority","assignedMembershipId");
        return new PatchRequest(version(body),body.has("title")?text(body,"title",200,true):null,
                text(body,"description",2000,false),body.has("description"),date(body,"scheduledAt",false),
                date(body,"dueAt",false),priority(body,false),uuid(body,false));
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
        valid(body!=null&&body.isObject(),"Object payload required");var allowed=Set.of(fields);
        body.properties().forEach(e->valid(allowed.contains(e.getKey()),"Unknown work task field: "+e.getKey()));
    }
    private long version(JsonNode body) { return integer(body,"expectedVersion"); }
    private long integer(JsonNode body,String field) {
        var value=body.get(field);
        valid(value!=null&&value.isIntegralNumber()&&value.canConvertToLong()&&value.longValue()>=0,field+" must be a nonnegative integer");
        return value.longValue();
    }
    private String text(JsonNode body,String field,int max,boolean required) {
        var value=body.get(field);
        if(value==null||value.isNull()) { valid(!required,field+" is required");return null; }
        valid(value.isTextual(),field+" must be text");String result=value.asText().trim();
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
