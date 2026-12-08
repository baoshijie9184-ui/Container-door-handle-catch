package com.ruanzhu.doorhandle.module.system.service;

import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.*;
import com.ruanzhu.doorhandle.contracts.collaboration.*;

@Service
@ConditionalOnProperty(prefix="operations.audit",name="enabled",havingValue="true")
public class OperationsAuditService implements OperationsAuditApi, SystemChangeAuditApi {
    private final JdbcTemplate jdbc;
    private final BusinessUserDirectory users;
    private final OperationsAuditPersistence records;
    private List<BusinessResourceAccess> resourceAccess=List.of();
    private org.springframework.context.ApplicationEventPublisher publisher;
    private com.ruanzhu.doorhandle.module.system.mapper.AccountEmployeeBindingMapper bindings;
    private com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi employees;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AuditActorResolver auditActors;
    @org.springframework.beans.factory.annotation.Value("${collaboration.change-history.enabled:false}") private boolean changeHistoryEnabled;
    @org.springframework.beans.factory.annotation.Value("${collaboration.mutations.enabled:false}") private boolean mutationsEnabled;
    public OperationsAuditService(JdbcTemplate jdbc,BusinessUserDirectory users) {
        this.jdbc=jdbc;this.users=users;records=new OperationsAuditPersistence(jdbc);
    }
    @jakarta.annotation.PostConstruct public void systemHistorySchema(){
        if(!changeHistoryEnabled&&!mutationsEnabled)return;
        jdbc.queryForList("SELECT operation_actor_key,operation_resource_type,payload_version FROM audit_event WHERE 1=0");
        var key=jdbc.queryForList("SELECT column_name FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='audit_event' AND index_name='uk_audit_operation_receipt' ORDER BY seq_in_index",String.class);
        if(!key.equals(List.of("operation_actor_key","operation_domain","operation_resource_type","action","resource_id","request_id","operation_result")))
            throw new IllegalStateException("System history requires the reviewed actor/source idempotency index");
        String extra=jdbc.queryForObject("SELECT extra FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='audit_event' AND column_name='operation_actor_key'",String.class);
        if(extra==null||!extra.toUpperCase(java.util.Locale.ROOT).contains("GENERATED"))throw new IllegalStateException("System history actor key must be generated");
    }
    @org.springframework.beans.factory.annotation.Autowired
    public void collaboration(List<BusinessResourceAccess> access,org.springframework.context.ApplicationEventPublisher events,
            com.ruanzhu.doorhandle.module.system.mapper.AccountEmployeeBindingMapper bindings,
            com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi employees) {
        this.resourceAccess=List.copyOf(access);this.publisher=events;this.bindings=bindings;this.employees=employees;
    }
    private AgentActor current(AgentActor actor) {
        var user=users.current(actor.userId(),actor.username());
        return new AgentActor(user.userId(),user.username(),user.supervisor()?AgentActor.Role.SUPERVISOR:AgentActor.Role.INSPECTOR);
    }
    @Override @Transactional public void append(OperationsAuditApi.Event event) {
        var actor=current(event.actor());
        records.append(actor.userId(),event.scope(),event.domain(),event.action(),event.resourceId(),event.requestId(),event.result(),event.resourceVersion());
    }
    @Override @Transactional public void appendChange(ChangeEvent change) {
        appendChangeWithReceipt(change);
    }
    @Override @Transactional public ChangeReceipt appendChangeWithReceipt(ChangeEvent change) {
        // This internal port receives the actor authorized and locked before the mutation.
        // Re-deriving a role after a self-demotion would rewrite the operation-time fact.
        var event=change.metadata();var actor=event.actor();
        if(actor==null||actor.userId()<=0)throw new SecurityException("修改记录缺少已授权操作账号");
        String display=change.displayName()==null?actorDisplayName(actor):change.displayName().isEmpty()?null:change.displayName();
        var receipt=records.appendChange(actor,event.scope(),event.domain(),event.action(),event.resourceId(),event.requestId(),
                event.result(),event.resourceVersion(),change.resourceType(),display,change.beforeVersion(),change.changes());
        if(receipt.created()&&publisher!=null)publisher.publishEvent(new BusinessResourceChanged(receipt.eventId(),receipt.auditId(),
                event.scope(),event.domain(),change.resourceType(),event.resourceId(),string(event.resourceVersion()),
                event.action(),event.requestId(),actor.userId(),receipt.occurredAt()));
        return new ChangeReceipt(receipt.auditId(),receipt.eventId(),string(event.resourceVersion()));
    }
    @Override @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void appendSystemChange(SystemChangeAuditApi.Event event) {
        // Internal worker facts have no human executor. In particular, never
        // revalidate a deleted/demoted historical initiator or use thread auth.
        var receipt=records.appendSystemChange(event);
        if(receipt.created()&&publisher!=null)publisher.publishEvent(new BusinessResourceChanged(receipt.eventId(),receipt.auditId(),
                "ENTERPRISE",event.domain(),event.resourceType(),event.resourceId(),string(event.afterVersion()),
                event.action(),event.requestId(),null,receipt.occurredAt()));
    }
    @Override @Transactional
    public ChangeReceipt findChangeReceipt(AgentActor requested,String domain,String type,String resource,String request){
        var actor=current(requested);
        OperationsAuditPersistence.token(domain,48);OperationsAuditPersistence.token(type,64);
        OperationsAuditPersistence.token(resource,160);OperationsAuditPersistence.token(request,128);
        // Exact actor-bound metadata cannot serve as a business lock or digest check.
        var rows=jdbc.queryForList("SELECT id,event_id,payload_json FROM audit_event WHERE kind='OPERATIONS' AND payload_version=2 "
                +"AND actor_user_id=? AND operation_domain=? AND operation_resource_type=? AND resource_id=? AND request_id=? "
                +"AND operation_result='APPLIED' ORDER BY id DESC LIMIT 2 FOR SHARE",actor.userId(),domain,type,resource,request);
        if(rows.isEmpty())return null;
        if(rows.size()!=1)throw new IllegalStateException("同一业务命令存在多个修改回执，请保留编号核对");
        var row=rows.get(0);var payload=records.decode(2,String.valueOf(row.get("payload_json")));
        return new ChangeReceipt(String.valueOf(row.get("id")),String.valueOf(row.get("event_id")),string(payload.resourceVersion()));
    }
    /** Server-only identity snapshot, called by the mutation aspect before the domain write. */
    public String actorDisplayName(AgentActor actor){
        String display=null;
        if(bindings!=null&&employees!=null){var binding=bindings.selectById(actor.userId());
            if(binding!=null&&binding.getEmployeeId()!=null){var staff=employees.findAll(List.of(binding.getEmployeeId()));
                if(staff.size()==1)display=staff.get(0).name();}}
        return display;
    }
    private Map<String,Object> mapAuditRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        var payload=records.decode(rs.getInt("payload_version"),rs.getString("payload_json"));
        Map<String,Object> row=new LinkedHashMap<>();
        row.put("id",rs.getLong("id"));row.put("actor_user_id",rs.getObject("actor_user_id"));row.put("scope",payload.scope());
        row.put("domain",payload.domain());row.put("action",rs.getString("action"));row.put("resource_id",rs.getString("resource_id"));
        row.put("request_id",rs.getString("request_id"));row.put("result",payload.result());row.put("resource_version",payload.resourceVersion());
        if(payload.detail()!=null) {
            if(payload.detail().actorUsername()!=null && !payload.detail().actorUsername().isBlank())row.put("actor_username",payload.detail().actorUsername());
            if(payload.detail().actorDisplayName()!=null && !payload.detail().actorDisplayName().isBlank())row.put("actor_display_name",payload.detail().actorDisplayName());
        }
        row.put("created_at",OperationsAuditPersistence.displayTime(rs.getObject("occurred_at",LocalDateTime.class)));return row;
    }
    private void enrichAuditRows(List<Map<String,Object>> rows) {
        if(auditActors!=null && rows!=null && !rows.isEmpty())auditActors.enrichAuditRows(rows);
    }
    private Map<Long,AuditActorResolver.ActorSummary> resolveActorMap(List<Map<String,Object>> rows) {
        if(auditActors==null || rows==null || rows.isEmpty())return Map.of();
        Set<Long> ids=new LinkedHashSet<>();
        for(var row:rows) {Long uid=AuditActorResolver.asLong(row.get("actor_user_id"));if(uid!=null && uid>0)ids.add(uid);}
        return auditActors.resolve(ids);
    }
    public List<Map<String,Object>> list(AgentActor actor,long before,int size,String domain) {
        var fresh=current(actor);
        if(before<1 || size<1 || size>100)throw new IllegalArgumentException("分页参数无效");
        var args=new ArrayList<Object>();args.add(before);
        String sql="SELECT id,actor_user_id,operation_scope,operation_domain,action,resource_id,request_id,operation_result,payload_version,payload_json,occurred_at "
                + "FROM audit_event WHERE kind='OPERATIONS' AND id<?";
        sql+=fresh.supervisor()?" AND (operation_scope='ENTERPRISE' OR actor_user_id=?)":" AND actor_user_id=?";args.add(fresh.userId());
        if(domain!=null && !domain.isBlank()) {sql+=" AND operation_domain=?";args.add(OperationsAuditPersistence.token(domain,48));}
        args.add(size);
        var rows=jdbc.query(sql+" ORDER BY id DESC LIMIT ?",(rs,index)->mapAuditRow(rs),args.toArray());
        enrichAuditRows(rows);
        return rows;
    }
    public Map<String,Object> listPage(AgentActor actor,int page,int size,String domain) {
        var fresh=current(actor);
        if(page<1 || page>1_000_000 || size<1 || size>100)throw new IllegalArgumentException("分页参数无效");
        var whereArgs=new ArrayList<Object>();
        String where="FROM audit_event WHERE kind='OPERATIONS'";
        where+=fresh.supervisor()?" AND (operation_scope='ENTERPRISE' OR actor_user_id=?)":" AND actor_user_id=?";
        whereArgs.add(fresh.userId());
        if(domain!=null && !domain.isBlank()) {where+=" AND operation_domain=?";whereArgs.add(OperationsAuditPersistence.token(domain,48));}
        Long count=jdbc.queryForObject("SELECT COUNT(*) "+where,Long.class,whereArgs.toArray());
        long total=count==null?0L:count;
        long offset=(long)(page-1)*size;
        List<Map<String,Object>> rows;
        if(total==0L || offset>=total) {
            rows=List.of();
        } else {
            var rowArgs=new ArrayList<Object>(whereArgs);rowArgs.add(size);rowArgs.add(offset);
            rows=jdbc.query("SELECT id,actor_user_id,operation_scope,operation_domain,action,resource_id,request_id,operation_result,payload_version,payload_json,occurred_at "
                    +where+" ORDER BY id DESC LIMIT ? OFFSET ?",(rs,index)->mapAuditRow(rs),rowArgs.toArray());
            enrichAuditRows(rows);
        }
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("records",rows);result.put("total",total);result.put("page",page);result.put("size",size);
        return result;
    }
    public record Filter(String domain,String resourceType,String resourceId,String actorUserId,String actorKeyword,String actorRole,
                         String action,java.time.Instant occurredFrom,java.time.Instant occurredTo) {
        public Filter(String domain,String resourceType,String resourceId,String actorUserId,String actorRole,
                      String action,java.time.Instant occurredFrom,java.time.Instant occurredTo) {
            this(domain,resourceType,resourceId,actorUserId,null,actorRole,action,occurredFrom,occurredTo);
        }
    }
    public List<ChangeHistory.Latest> latest(AgentActor requested,List<ChangeHistory.ResourceKey> resources){
        if(!changeHistoryEnabled)throw new com.ruanzhu.doorhandle.common.BusinessException(404,"修改记录尚未启用");
        var actor=current(requested);
        if(resources==null||resources.size()>100)throw new IllegalArgumentException("每次最多核对100项资源");
        var permitted=new LinkedHashSet<ChangeHistory.ResourceKey>();
        for(var key:resources){
            if(key==null)throw new IllegalArgumentException("资源编号无效");
            OperationsAuditPersistence.token(key.domain(),48);OperationsAuditPersistence.token(key.resourceType(),64);OperationsAuditPersistence.token(key.resourceId(),160);
            if(resourceAccess.stream().anyMatch(access->access.mayRead(actor,"ENTERPRISE",key.domain(),key.resourceType(),key.resourceId())
                    ||access.mayRead(actor,"PRIVATE",key.domain(),key.resourceType(),key.resourceId())))permitted.add(key);
        }
        if(permitted.isEmpty())return List.of();
        // One bounded audit query for a page; row_number avoids fetching every historical edit.
        var terms=new ArrayList<String>();var args=new ArrayList<Object>();args.add(actor.userId());
        for(var key:permitted){terms.add("(operation_domain=? AND operation_resource_type=? AND resource_id=?)");args.add(key.domain());args.add(key.resourceType());args.add(key.resourceId());}
        String sql="SELECT * FROM (SELECT e.*,ROW_NUMBER() OVER (PARTITION BY operation_domain,operation_resource_type,resource_id ORDER BY id DESC) AS latest_rank "
                +"FROM audit_event e WHERE kind='OPERATIONS' AND payload_version IN (2,3) AND (operation_scope='ENTERPRISE' OR actor_user_id=?) AND ("
                +String.join(" OR ",terms)+")) ranked WHERE latest_rank=1";
        var rawRows=jdbc.queryForList(sql,args.toArray());
        var actorMap=resolveActorMap(rawRows);
        var found=new HashMap<ChangeHistory.ResourceKey,ChangeHistory.Item>();
        for(var row:rawRows){
            var payload=decode(row);
            if(!allowed(actor,row,payload))continue;
            found.put(new ChangeHistory.ResourceKey(payload.domain(),payload.detail().resourceType(),String.valueOf(row.get("resource_id"))),item(row,payload,true,actorMap));
        }
        return permitted.stream().map(key->new ChangeHistory.Latest(key,found.get(key))).toList();
    }
    public ChangeHistory.Page changes(AgentActor requested,long before,int size,Filter filter) {
        if(!changeHistoryEnabled)throw new com.ruanzhu.doorhandle.common.BusinessException(404,"修改记录尚未启用");
        var actor=current(requested);if(before<1||size<1||size>100)throw new IllegalArgumentException("分页参数无效");
        if((filter.resourceType()==null)!=(filter.resourceId()==null))throw new IllegalArgumentException("资源类型和编号必须同时提供");
        if(filter.occurredFrom()!=null&&filter.occurredTo()!=null&&!filter.occurredFrom().isBefore(filter.occurredTo()))throw new IllegalArgumentException("时间范围无效");
        var args=new ArrayList<Object>();args.add(before);
        String sql="SELECT * FROM audit_event WHERE kind='OPERATIONS' AND id<?";
        // The general inspector history is personal. A shared resource history
        // must be explicitly selected and still pass its current resource policy.
        sql+=!actor.supervisor()&&filter.resourceType()==null?" AND actor_user_id=?":" AND (operation_scope='ENTERPRISE' OR actor_user_id=?)";args.add(actor.userId());
        if(filter.domain()!=null){sql+=" AND operation_domain=?";args.add(OperationsAuditPersistence.token(filter.domain(),48));}
        if(filter.resourceType()!=null){sql+=" AND payload_version IN (2,3) AND operation_resource_type=? AND resource_id=?";args.add(OperationsAuditPersistence.token(filter.resourceType(),64));args.add(OperationsAuditPersistence.token(filter.resourceId(),160));}
        if(filter.actorUserId()!=null){if(!filter.actorUserId().matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("账号无效");sql+=" AND actor_user_id=?";args.add(Long.parseLong(filter.actorUserId()));}
        if(filter.actorKeyword()!=null && !filter.actorKeyword().isBlank()){
            String kw=filter.actorKeyword().trim();
            if(kw.length()>64)throw new IllegalArgumentException("操作人关键词过长");
            Set<Long> matchedIds=auditActors!=null?auditActors.searchUserIds(kw):(kw.matches("[1-9][0-9]{0,18}")?Set.of(Long.parseLong(kw)):Set.of());
            StringBuilder clause=new StringBuilder(" AND (");
            if(!matchedIds.isEmpty()) {
                clause.append("actor_user_id IN (").append(String.join(",",Collections.nCopies(matchedIds.size(),"?"))).append(") OR ");
                args.addAll(matchedIds);
            }
            clause.append("(payload_version=2 AND (LOCATE(LOWER(?), LOWER(COALESCE(JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.actorUsername')),'')))>0 ")
                  .append("OR LOCATE(LOWER(?), LOWER(COALESCE(JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.actorDisplayName')),'')))>0)))");
            args.add(kw);args.add(kw);
            sql+=clause;
        }
        if(filter.actorRole()!=null){if(!Set.of("SUPERVISOR","INSPECTOR").contains(filter.actorRole()))throw new IllegalArgumentException("角色无效");sql+=" AND payload_version=2 AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.actorRole'))=?";args.add(filter.actorRole());}
        if(filter.action()!=null){sql+=" AND action=?";args.add(OperationsAuditPersistence.token(filter.action(),64));}
        if(filter.occurredFrom()!=null){sql+=" AND occurred_at>=?";args.add(LocalDateTime.ofInstant(filter.occurredFrom(),java.time.ZoneOffset.UTC));}
        if(filter.occurredTo()!=null){sql+=" AND occurred_at<?";args.add(LocalDateTime.ofInstant(filter.occurredTo(),java.time.ZoneOffset.UTC));}
        args.add(Math.min(1000,size*10));var rows=jdbc.queryForList(sql+" ORDER BY id DESC LIMIT ?",args.toArray());
        var actorMap=resolveActorMap(rows);
        var items=new ArrayList<ChangeHistory.Item>();String cursor=null;
        for(var row:rows){cursor=String.valueOf(row.get("id"));var payload=decode(row);boolean allowed=allowed(actor,row,payload);
            if(allowed||owns(actor,row)||legacySummary(actor,payload))items.add(item(row,payload,allowed,actorMap));
            if(items.size()==size)break;}
        return new ChangeHistory.Page(items,rows.isEmpty()?null:cursor);
    }
    public ChangeHistory.Detail change(AgentActor requested,String id) {
        if(!changeHistoryEnabled)throw new com.ruanzhu.doorhandle.common.BusinessException(404,"修改记录尚未启用");
        var actor=current(requested);if(id==null||!id.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("记录编号无效");
        var rows=jdbc.queryForList("SELECT * FROM audit_event WHERE kind='OPERATIONS' AND id=?",Long.parseLong(id));
        if(rows.size()!=1)throw new SecurityException("记录不存在或无权查看");
        var row=rows.get(0);var payload=decode(row);boolean allowed=allowed(actor,row,payload);
        boolean ownLegacy=payload.detail()==null&&owns(actor,row);
        if(!allowed&&!ownLegacy&&!legacySummary(actor,payload))throw new SecurityException("当前无权读取资源历史");
        var actorMap=resolveActorMap(rows);
        var item=item(row,payload,allowed,actorMap);return new ChangeHistory.Detail(item.id(),item.eventId(),item.actor(),item.domain(),item.resourceType(),
                item.resourceId(),item.action(),item.result(),item.beforeVersion(),item.afterVersion(),item.requestId(),item.occurredAt(),item.scope(),
                item.diffAvailable(),payload.detail()==null?List.of():payload.detail().changes(),item.source());
    }
    private boolean allowed(AgentActor actor,Map<String,Object> row,OperationsAuditPersistence.Decoded payload) {
        if("PRIVATE".equals(payload.scope())&&!owns(actor,row))return false;
        if(payload.detail()==null)return false;
        return resourceAccess.stream().anyMatch(access->access.mayRead(actor,payload.scope(),payload.domain(),payload.detail().resourceType(),String.valueOf(row.get("resource_id"))));
    }
    private static boolean legacySummary(AgentActor actor,OperationsAuditPersistence.Decoded payload){
        // V1 has no trustworthy resource type/field snapshot. Preserve the existing enterprise metadata view,
        // while returning no inferred resource identity, actor role, revisions or field differences.
        return payload.detail()==null&&actor.supervisor()&&"ENTERPRISE".equals(payload.scope());
    }
    private OperationsAuditPersistence.Decoded decode(Map<String,Object> row){return records.decode(((Number)row.get("payload_version")).intValue(),String.valueOf(row.get("payload_json")));}
    private static boolean owns(AgentActor actor,Map<String,Object> row){return row.get("actor_user_id") instanceof Number id&&id.longValue()==actor.userId();}
    private ChangeHistory.Item item(Map<String,Object> row,OperationsAuditPersistence.Decoded payload,boolean allowed,Map<Long,AuditActorResolver.ActorSummary> actorMap) {
        var detail=payload.detail();allowed=allowed&&detail!=null;
        Long actorId=AuditActorResolver.asLong(row.get("actor_user_id"));
        var resolved=actorId==null?null:actorMap.get(actorId);
        String actorUsername=detail!=null && detail.actorUsername()!=null && !detail.actorUsername().isBlank()
                ? detail.actorUsername() : (resolved!=null ? resolved.username() : null);
        String actorDisplayName=detail!=null && detail.actorDisplayName()!=null && !detail.actorDisplayName().isBlank()
                ? detail.actorDisplayName() : (resolved!=null ? resolved.displayName() : null);
        var identity=row.get("actor_user_id")==null?null:new ChangeHistory.Actor(String.valueOf(row.get("actor_user_id")),
                actorUsername,actorDisplayName,detail==null?null:detail.actorRole());
        Object time=row.get("occurred_at");java.time.Instant instant=time instanceof LocalDateTime date?date.toInstant(java.time.ZoneOffset.UTC):((java.sql.Timestamp)time).toInstant();
        return new ChangeHistory.Item(String.valueOf(row.get("id")),String.valueOf(row.get("event_id")),identity,payload.domain(),
                allowed?detail.resourceType():null,allowed?String.valueOf(row.get("resource_id")):null,String.valueOf(row.get("action")),payload.result(),
                allowed?string(detail.beforeVersion()):null,allowed?string(payload.resourceVersion()):null,String.valueOf(row.get("request_id")),instant,payload.scope(),allowed&&detail!=null,
                detail==null?ChangeHistory.Source.unknown():detail.source());
    }
    private static String string(Long value){return value==null?null:Long.toString(value);}
}
