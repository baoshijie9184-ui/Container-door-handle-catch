package com.ruanzhu.doorhandle.module.system.service;

import com.fasterxml.jackson.databind.*;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.contracts.collaboration.BusinessMutationParticipant.Snapshot;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi.PersonalProfile;
import com.ruanzhu.doorhandle.framework.persistence.workflow.*;
import com.ruanzhu.doorhandle.framework.security.TenantPrincipal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/** Own-profile proposals never write personnel facts until a different supervisor approves. */
@Service
public class PersonalProfileService {
    public record Changes(String name,String contact,String gender) { }
    public record Apply(String requestId,Integer expectedEmployeeVersion,Changes changes,String reason) { }
    public record Decide(String requestId,Long expectedVersion,String decision,String reason) { }
    public record Withdraw(String requestId,Long expectedVersion) { }
    public record PayloadV1(long employeeId,String employeeNumber,String employeeType,String ownerUsername,
                            int employeeVersion,Changes before,Changes changes,String reason) { }
    public record DecisionV1(String action,long actorUserId,String actorUsername,String requestId,
                             String requestHash,String reason,long expectedVersion) { }
    public record Application(String id,String ownerUserId,String employeeId,String employeeNumber,String employeeType,
                              String applicantName,Changes before,Changes changes,String reason,String status,long version,
                              String reviewer,String decisionReason,Instant createdAt,Instant finishedAt) { }
    public record Page(List<Application> records,long total,int page,int size) { }
    private record Stored(String id,long owner,String requestId,String requestHash,String status,long version,
                          PayloadV1 payload,DecisionV1 decision,Instant createdAt,Instant finishedAt) { }
    private static final String KIND="EMPLOYEE_PROFILE_CHANGE";
    private static final Set<String> STAFF=Set.of("DETECTION","COLLECTION","MAINTENANCE");
    private static final Set<String> STATES=Set.of("PENDING","APPROVED","REJECTED","WITHDRAWN");
    private static final String COLUMNS="workflow_id,owner_user_id,request_id,request_sha256,status,revision,payload_version,payload_json,result_version,result_json,result_sha256,created_at,finished_at";
    private final JdbcTemplate jdbc;
    private final LoginEligibilityService eligibility;
    private final EmployeeDirectoryApi employees;
    private final OperationsAuditApi audit;
    private final ObjectMapper json;
    private final WorkflowProtocol<PayloadV1> protocol=new WorkflowProtocol<>(WorkflowKind.EMPLOYEE_PROFILE_CHANGE,1,PayloadV1.class,
            Set.of("PENDING"),Set.of("APPROVED","REJECTED","WITHDRAWN"),
            Map.of("PENDING",Set.of("APPROVED","REJECTED","WITHDRAWN")),value->{
                if(value.employeeId()<1||value.employeeVersion()<0||!STAFF.contains(value.employeeType())||value.before()==null||value.changes()==null)
                    throw new IllegalArgumentException("Invalid personal profile application");
            });
    public PersonalProfileService(JdbcTemplate jdbc,LoginEligibilityService eligibility,EmployeeDirectoryApi employees,
                                  OperationsAuditApi audit,ObjectMapper json) {
        this.jdbc=jdbc;this.eligibility=eligibility;this.employees=employees;this.audit=audit;
        this.json=json.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
    }
    public <T> T body(JsonNode value,Class<T> type) {
        try { if(value==null||!value.isObject())throw bad("申请内容格式不正确");return json.treeToValue(value,type); }
        catch(com.fasterxml.jackson.core.JsonProcessingException invalid){throw bad("只允许提交姓名、联系方式、性别及申请说明，请重新核对内容");}
    }
    public PersonalProfile mine() {
        var actor=current();staff(actor);return employees.personalProfile(actor.employeeId());
    }
    @Transactional(readOnly=true)
    public Page list(String scope,String status,int page,int size) {
        var actor=current();boolean team="team".equals(scope);
        if(!Set.of("mine","team").contains(Objects.toString(scope,""))||page<1||page>10000||size<1||size>100||status!=null&&!STATES.contains(status))throw bad("申请查询参数不正确");
        if(team&&!supervisor(actor))throw forbidden();
        String where=" WHERE kind=?";var args=new ArrayList<Object>();args.add(KIND);
        if(!team){where+=" AND owner_user_id=?";args.add(actor.user().getId());}
        if(status!=null){where+=" AND status=?";args.add(status);}
        long total=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_instance"+where,Long.class,args.toArray()));
        long offset=(long)(page-1)*size;
        if(total<=0||offset>=total)return new Page(List.of(),total,page,size);
        args.add(size);args.add(offset);
        var rows=jdbc.query("SELECT "+COLUMNS+" FROM workflow_instance"+where+" ORDER BY id DESC LIMIT ? OFFSET ?",this::stored,args.toArray());
        return new Page(rows.stream().map(this::view).toList(),total,page,size);
    }
    public Application get(String id) {var actor=current();var row=read(id,false);readable(actor,row);return view(row);}

    @Transactional(rollbackFor=Exception.class)
    public Application apply(Apply request) {
        requestId(request.requestId());if(request.expectedEmployeeVersion()==null||request.expectedEmployeeVersion()<0)throw bad("请先读取正式资料版本");
        Changes changes=validateChanges(request.changes());String reason=reason(request.reason(),true);
        var actor=lockActor(current(),null);staff(actor);
        var profile=employees.personalProfile(actor.employeeId());
        if(!STAFF.contains(profile.employeeType()))throw forbidden();
        String hash=sha(write(new Apply(request.requestId(),request.expectedEmployeeVersion(),changes,reason)));
        var prior=jdbc.query("SELECT "+COLUMNS+" FROM workflow_instance WHERE kind=? AND idempotency_scope=? AND request_id=? FOR UPDATE",
                this::stored,KIND,"OWNER:"+actor.user().getId(),request.requestId());
        if(!prior.isEmpty()){
            var old=prior.get(0);
            if(!hash.equals(old.requestHash())||old.payload().employeeId()!=profile.id())throw conflict("请求编号已用于其他内容，请重新读取申请记录");
            return view(old);
        }
        if(!Objects.equals(profile.version(),request.expectedEmployeeVersion()))throw conflict("正式资料已更新，请刷新后重新填写");
        if(Objects.equals(changes,fields(profile)))throw bad("尚未修改个人信息");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_instance WHERE kind=? AND resource_id=? AND status='PENDING'",Long.class,KIND,profile.id().toString())>0)
            throw conflict("已有待审核申请，请等待主管处理，或先撤回原申请");
        var payload=new PayloadV1(profile.id(),profile.employeeNumber(),profile.employeeType(),actor.user().getUsername(),profile.version(),fields(profile),changes,reason);
        protocol.validatePayload(payload,1);String id=UUID.randomUUID().toString();
        try {
            jdbc.update("INSERT INTO workflow_instance(workflow_id,kind,idempotency_scope,request_id,request_sha256,owner_user_id,actor_user_id,resource_type,resource_id,resource_revision,status,payload_version,payload_json) VALUES(?,?,?,?,?,?,?,'EMPLOYEE',?,?,'PENDING',1,?)",
                    id,KIND,"OWNER:"+actor.user().getId(),request.requestId(),hash,actor.user().getId(),actor.user().getId(),profile.id().toString(),profile.version(),write(payload));
        }catch(org.springframework.dao.DuplicateKeyException duplicate){throw conflict("已有相同或待审核申请，请重新读取记录");}
        history(actor,id,"APPLY",request.requestId(),null,0L,null,"PENDING");
        return view(read(id,true));
    }
    @Transactional(rollbackFor=Exception.class)
    public Application decide(String id,Decide request) {
        requestId(request.requestId());version(request.expectedVersion());
        if(!Set.of("APPROVE","REJECT").contains(Objects.toString(request.decision(),"")))throw bad("审核结果不正确");
        var actor=current();if(!supervisor(actor))throw forbidden();var peek=read(id,false);
        if(peek.owner()==actor.user().getId())throw forbidden();
        actor=lockActor(actor,"APPROVE".equals(request.decision())?peek.owner():null);
        if(!supervisor(actor))throw forbidden();
        return finish(read(id,true),actor,request.decision(),reason(request.reason(),"REJECT".equals(request.decision())),request.expectedVersion(),request.requestId());
    }
    @Transactional(rollbackFor=Exception.class)
    public Application withdraw(String id,Withdraw request) {
        requestId(request.requestId());version(request.expectedVersion());var actor=lockActor(current(),null);
        var row=read(id,true);if(row.owner()!=actor.user().getId())throw forbidden();
        return finish(row,actor,"WITHDRAW","",request.expectedVersion(),request.requestId());
    }
    private Application finish(Stored row,LoginEligibilityService.Eligible actor,String action,String reason,long expected,String request) {
        String digest=sha(write(List.of(action,row.id(),expected,reason)));
        if(!"PENDING".equals(row.status())){
            var prior=row.decision();
            if(prior==null||prior.actorUserId()!=actor.user().getId()||!request.equals(prior.requestId())||!digest.equals(prior.requestHash()))throw conflict("申请已处理，请刷新记录");
            return view(row);
        }
        if(row.version()!=expected)throw conflict("申请已更新，请刷新记录");
        String next=switch(action){case "APPROVE"->"APPROVED";case "REJECT"->"REJECTED";case "WITHDRAW"->"WITHDRAWN";default->throw bad("审核结果不正确");};
        protocol.requireTransition(row.status(),next);
        if("APPROVE".equals(action)){
            var payload=row.payload();LoginEligibilityService.Eligible owner;
            try{owner=eligibility.lockCurrent(row.owner(),payload.ownerUsername());}
            catch(org.springframework.security.core.AuthenticationException changed){throw conflict("申请人账号或岗位已变化，请退回申请后重新核对");}
            if(!"INSPECTOR".equals(owner.role())||!Objects.equals(owner.employeeId(),payload.employeeId()))throw conflict("申请人已变更人员关联，请退回申请");
            var original=employees.personalProfile(payload.employeeId());
            if(!Objects.equals(original.version(),payload.employeeVersion())||!original.employeeNumber().equals(payload.employeeNumber())||!original.employeeType().equals(payload.employeeType()))
                throw conflict("正式资料已变化，不能覆盖，请退回申请后重新提交");
            var changes=validateChanges(payload.changes());
            var updated=employees.applyPersonalProfile(original.id(),original.version(),changes.name(),changes.contact(),changes.gender());
            var differences=BusinessFieldChanges.compare(snapshot(original),snapshot(updated));
            if(differences.isEmpty())throw conflict("正式资料未发生变更，请重新核对申请");
            audit.appendChange(new OperationsAuditApi.ChangeEvent(new OperationsAuditApi.Event(agent(actor),"ENTERPRISE","EMPLOYEE","PROFILE_APPROVE",original.id().toString(),request,"APPLIED",updated.version().longValue()),
                    "EMPLOYEE",null,original.version().longValue(),differences));
        }
        var result=new DecisionV1(action,actor.user().getId(),actor.user().getUsername(),request,digest,reason,expected);
        String jsonResult=write(result);
        if(jdbc.update("UPDATE workflow_instance SET status=?,revision=revision+1,decider_user_id=?,result_version=1,result_json=?,result_sha256=?,updated_at=UTC_TIMESTAMP(6),finished_at=UTC_TIMESTAMP(6) WHERE kind=? AND workflow_id=? AND status='PENDING' AND revision=?",
                next,actor.user().getId(),jsonResult,sha(jsonResult),KIND,row.id(),expected)!=1)throw conflict("申请已处理，请刷新记录");
        history(actor,row.id(),action,request,row.version(),row.version()+1,row.status(),next);
        return view(read(row.id(),true));
    }
    private Snapshot snapshot(PersonalProfile profile) {
        var fields=new LinkedHashMap<String,Object>();fields.put("name",profile.name());fields.put("contact",profile.contact());fields.put("gender",profile.gender());
        return new Snapshot("EMPLOYEE",profile.id().toString(),profile.version().longValue(),fields,Set.of("contact"),Set.of());
    }
    private void history(LoginEligibilityService.Eligible actor,String id,String action,String request,Long before,long after,String old,String next) {
        var change=new com.ruanzhu.doorhandle.contracts.collaboration.ChangeHistory.Change("status","申请状态",old==null?"ADD":"REPLACE",old,next,"SCALAR",false);
        audit.appendChange(new OperationsAuditApi.ChangeEvent(new OperationsAuditApi.Event(agent(actor),"ENTERPRISE","EMPLOYEE_PROFILE",action,id,request,"APPLIED",after),
                KIND,null,before,List.of(change)));
    }
    private LoginEligibilityService.Eligible current() {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof TenantPrincipal principal)||principal.userId()==null)throw forbidden();
        return eligibility.requireCurrent(principal.userId(),principal.username());
    }
    private LoginEligibilityService.Eligible lockActor(LoginEligibilityService.Eligible actor,Long owner) {
        var ids=new TreeSet<Long>();ids.add(actor.user().getId());if(owner!=null)ids.add(owner);
        for(long id:ids)if(jdbc.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE",Long.class,id).size()!=1)throw conflict("关联账号已变化");
        return eligibility.lockCurrent(actor.user().getId(),actor.user().getUsername());
    }
    private void readable(LoginEligibilityService.Eligible actor,Stored row){if(!supervisor(actor)&&row.owner()!=actor.user().getId())throw forbidden();}
    private static boolean supervisor(LoginEligibilityService.Eligible actor){return "SUPERVISOR".equals(actor.role());}
    private static void staff(LoginEligibilityService.Eligible actor){if(!"INSPECTOR".equals(actor.role())||actor.employeeId()==null)throw forbidden();}
    private static AgentActor agent(LoginEligibilityService.Eligible actor){return new AgentActor(actor.user().getId(),actor.user().getUsername(),supervisor(actor)?AgentActor.Role.SUPERVISOR:AgentActor.Role.INSPECTOR);}
    private Stored read(String id,boolean lock) {
        requestId(id);var rows=jdbc.query("SELECT "+COLUMNS+" FROM workflow_instance WHERE kind=? AND workflow_id=?"+(lock?" FOR UPDATE":""),this::stored,KIND,id);
        if(rows.size()!=1)throw new BusinessException(404,"资料修改申请不存在");return rows.get(0);
    }
    private Stored stored(ResultSet rs,int index)throws SQLException {
        try {
            var payload=json.readValue(rs.getString("payload_json"),PayloadV1.class);protocol.validatePayload(payload,rs.getInt("payload_version"));
            String result=rs.getString("result_json");DecisionV1 decision=null;
            if(result!=null){if(rs.getInt("result_version")!=1||!sha(result).equals(rs.getString("result_sha256")))throw new IllegalStateException("申请审核回执不完整");decision=json.readValue(result,DecisionV1.class);}
            if(!STATES.contains(rs.getString("status"))||("PENDING".equals(rs.getString("status")))!=(decision==null))throw new IllegalStateException("申请状态与回执不一致");
            return new Stored(rs.getString("workflow_id"),rs.getLong("owner_user_id"),rs.getString("request_id"),rs.getString("request_sha256"),rs.getString("status"),rs.getLong("revision"),payload,decision,
                    instant(rs.getTimestamp("created_at")),instant(rs.getTimestamp("finished_at")));
        }catch(com.fasterxml.jackson.core.JsonProcessingException invalid){throw new IllegalStateException("资料申请内容不可读取",invalid);}
    }
    private Application view(Stored row){var p=row.payload();var d=row.decision();return new Application(row.id(),Long.toString(row.owner()),Long.toString(p.employeeId()),p.employeeNumber(),p.employeeType(),p.before().name(),p.before(),p.changes(),p.reason(),row.status(),row.version(),d==null?null:d.actorUsername(),d==null?null:d.reason(),row.createdAt(),row.finishedAt());}
    static Changes validateChanges(Changes value){
        if(value==null)throw bad("请填写个人信息");String name=text(value.name(),50,"姓名"),contact=text(value.contact(),50,"联系方式");
        String gender=value.gender()==null?"":value.gender().strip();
        if(!Set.of("","男","女").contains(gender))throw bad("性别只能选择男、女或未填写");
        if(!contact.matches("^1[3-9][0-9]{9}$|^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))throw bad("请填写有效手机号或邮箱");
        return new Changes(name,contact,gender);
    }
    private static Changes fields(PersonalProfile p){return new Changes(p.name(),p.contact(),Objects.toString(p.gender(),""));}
    private static String text(String value,int max,String label){if(value==null||value.strip().isEmpty()||value.strip().length()>max||value.codePoints().anyMatch(Character::isISOControl))throw bad(label+"为空、过长或含不可用字符");return value.strip();}
    private static String reason(String value,boolean required){
        if(!required&&(value==null||value.isBlank()))return "";
        if(value==null||value.strip().isEmpty()||value.strip().length()>500
                ||value.codePoints().anyMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\r'&&c!='\t'))
            throw bad("说明为空、过长或含不可用字符");
        return value.strip();
    }
    private static void version(Long value){if(value==null||value<0)throw bad("请先读取申请版本");}
    private static void requestId(String value){if(value==null||!value.matches("[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}"))throw bad("请求编号不正确");}
    private String write(Object value){try{return json.writeValueAsString(value);}catch(com.fasterxml.jackson.core.JsonProcessingException invalid){throw new IllegalArgumentException("申请内容不可保存",invalid);}}
    private static String sha(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private static Instant instant(Timestamp value){return value==null?null:value.toLocalDateTime().toInstant(java.time.ZoneOffset.UTC);}
    private static BusinessException bad(String message){return new BusinessException(400,message);}
    private static BusinessException conflict(String message){return new BusinessException(409,message);}
    private static BusinessException forbidden(){return new BusinessException(403,"没有此项人员资料操作权限");}
}
