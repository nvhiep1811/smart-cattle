package com.smartcattle.core_service.domain.operations.shared;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.paging.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.time.LocalDate;
import java.util.*;
import com.fasterxml.jackson.core.JsonProcessingException;

/** Internal allowlisted tables/columns; no client-supplied SQL identifiers. */
@Repository @RequiredArgsConstructor
public class OperationsRepository {
    public enum Table {
        FEED_TYPE("feed_types"), FEED_SCHEDULE("feeding_schedules"), FEED_LOG("daily_feed_logs"),
        CARE_SCHEDULE("care_schedules"), CARE_RECORD("care_records"), WORK_TASK("work_tasks"),
        MEDICATION("medications"), HEALTH_RECORD("health_records"), TREATMENT_RECORD("treatment_records"),
        VACCINATION_SCHEDULE("vaccination_schedules"), VACCINATION_TARGET("vaccination_targets"), VACCINATION_RECORD("vaccination_records");
        public final String sql;
        Table(String sql) {this.sql=sql;}
    }
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public LocalDate cattleEntryDate(UUID farm,UUID cattle) {
        return jdbc.query("select entry_date from cattle_intake_records where farm_id=? and cattle_id=?",
                (r,n)->r.getObject(1,LocalDate.class),farm,cattle)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }
    public <T> T get(Table table,UUID farm,UUID id,Class<T> type) {
        var rows=jdbc.query("select "+rowExpression(table)+" from "+table.sql+" t where farm_id=? and id=?",(r,n)->decode(r.getString(1),type),farm,id);
        return rows.stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }
    public <T> PageResponse<T> list(Table table,UUID farm,int page,int size,UUID assignee,Class<T> type) {
        PageResponse.validate(page,size);
        String where=" where farm_id=?"+(assignee==null?"":" and assigned_membership_id=?");
        var args=new ArrayList<Object>();args.add(farm);if(assignee!=null)args.add(assignee);
        long total=jdbc.queryForObject("select count(*) from "+table.sql+where,Long.class,args.toArray());
        args.add(size);args.add((long)page*size);
        return PageResponse.of(jdbc.query("select "+rowExpression(table)+" from "+table.sql+" t"+where+" order by created_at,id limit ? offset ?",
                (r,n)->decode(r.getString(1),type),args.toArray()),page,size,total);
    }
    private String rowExpression(Table table) {
        String sourceColumn = switch (table) {
            case FEED_SCHEDULE -> "feeding_schedule_id";
            case CARE_SCHEDULE -> "care_schedule_id";
            case VACCINATION_SCHEDULE -> "vaccination_schedule_id";
            default -> null;
        };
        if (sourceColumn == null) return "row_to_json(t)::text";
        String clock = table == Table.VACCINATION_SCHEDULE ? ",'scheduled_time',p.start_time" : "";
        return "(to_jsonb(t)||coalesce((select jsonb_build_object('duration_minutes',p.duration_minutes,'time_plan_version',p.version,'execution_round_id',p.execution_round_id"
                +clock+") from work_time_plans p where p.farm_id=t.farm_id and p."+sourceColumn+"=t.id),'{}'::jsonb))::text";
    }
    private <T> T decode(String raw,Class<T> type) {
        try {
            var node=json.readTree(raw);var camel=json.createObjectNode();
            node.properties().forEach(e->{String[] words=e.getKey().split("_");StringBuilder key=new StringBuilder(words[0]);
                for(int i=1;i<words.length;i++)key.append(Character.toUpperCase(words[i].charAt(0))).append(words[i].substring(1));
                camel.set(key.toString(),e.getValue());});
            return json.treeToValue(camel,type);
        } catch(JsonProcessingException e) {throw new IllegalStateException("Invalid persisted operations row",e);}
    }
    public void insert(Table table,Map<String,Object> values) {
        jdbc.update("insert into "+table.sql+" ("+String.join(",",values.keySet())+") values ("+String.join(",",Collections.nCopies(values.size(),"?"))+")",values.values().toArray());
    }
    public void update(Table table,UUID farm,UUID id,Map<String,Object> values) {
        var args=new ArrayList<>(values.values());args.add(farm);args.add(id);
        jdbc.update("update "+table.sql+" set "+String.join(",",values.keySet().stream().map(k->k+"=?").toList())+" where farm_id=? and id=?",args.toArray());
    }
    public static Map<String,Object> values(Object... pairs) {
        var result=new LinkedHashMap<String,Object>();for(int i=0;i<pairs.length;i+=2)result.put((String)pairs[i],pairs[i+1]);return result;
    }
    public void audit(UUID farm,UUID actor,String action,Table table,UUID id,String detail) {
        jdbc.update("insert into operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail) values (?,?,?,?,?,?,?)",
                UUID.randomUUID(),farm,actor,action,table.name(),id,detail);
    }
}
