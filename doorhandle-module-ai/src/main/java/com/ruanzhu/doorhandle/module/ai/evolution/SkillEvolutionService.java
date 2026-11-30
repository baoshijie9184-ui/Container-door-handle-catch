package com.ruanzhu.doorhandle.module.ai.evolution;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.contracts.agent.AgentContextDataApi.Source;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.ai.agent.RoleAgentCatalog;
import com.ruanzhu.doorhandle.module.ai.journal.AgentJournal;
import com.ruanzhu.doorhandle.framework.semantic.*;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.util.MarkdownSkillParser;
import jakarta.annotation.PostConstruct;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** 来源授权、规则评测和个人 SOP 启用在服务端事务中完成。 */
@Service
@ConditionalOnProperty(prefix="agentscope.evolution",name="enabled",havingValue="true")
public class SkillEvolutionService {
    public static final String PROPOSE="propose_learned_skill", LOAD="load_skill_through_path", POLICY="skill-evolution-v1", SUITE="skill-structural-policy-v1";
    public static final String CONTEXT_SOURCE="SKILL";
    private static final java.util.regex.Pattern NATIVE_SKILL_ID=java.util.regex.Pattern.compile(
            "learned-([a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12})-v[1-9][0-9]{0,9}(?:_approved-project)?");
    private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final ObjectMapper json;
    private final BusinessUserDirectory users; private final AgentJournal journal;
    private final SkillContentStore store;
    private SkillLinkStorage linkStorage;
    private SemanticVectorStore semanticVectors;
    private SemanticProperties semanticProperties;
    private JdbcSemanticIndexState semanticStates;
    private final java.util.concurrent.atomic.AtomicBoolean semanticIndexing=new java.util.concurrent.atomic.AtomicBoolean();
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void semanticIndex(SemanticVectorStore vectors,SemanticProperties properties,JdbcSemanticIndexState states){this.semanticVectors=vectors;this.semanticProperties=properties;this.semanticStates=states;}
    @org.springframework.beans.factory.annotation.Autowired(required=false) public void linkStorage(SkillLinkStorage storage){this.linkStorage=storage;}
    public SkillEvolutionService(JdbcTemplate jdbc,PlatformTransactionManager manager,ObjectMapper json,BusinessUserDirectory users,AgentJournal journal){
        this.jdbc=jdbc;this.tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);tx.setTimeout(15);
        this.json=json.copy().findAndRegisterModules().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);this.users=users;this.journal=journal;this.store=new SkillContentStore(jdbc,this.json);
    }
    @PostConstruct public void schema(){
        if(!journal.enabled())throw new IllegalStateException("技能演化需要开启持久运行日志");
        store.validateSchema();
    }
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void activateExistingPersonalSops(){
        long cursor=0;
        while(true){
            var rows=jdbc.queryForList("""
                    SELECT s.id,s.asset_id FROM content_asset s
                    JOIN content_revision r ON r.asset_kind='SKILL' AND r.asset_id=s.asset_id AND r.version=s.current_version
                    JOIN users u ON u.id=s.owner_user_id AND u.enabled=TRUE AND u.role=s.required_role
                    WHERE s.asset_kind='SKILL' AND s.id>? AND s.lifecycle IN ('ACTIVE','STALE')
                    AND r.source_type='RUN' AND r.source_import_id IS NULL AND r.approval_status IN ('DRAFT','EVALUATED','SUBMITTED')
                    AND NOT EXISTS (SELECT 1 FROM audit_event a WHERE a.kind='SKILL_AUDIT' AND a.resource_id=s.asset_id
                    AND a.action IN ('PERSONAL_ENABLE','PERSONAL_CHECK_FAILED','ROLLBACK','ARCHIVE','AUTO_ARCHIVE'))
                    ORDER BY s.id LIMIT 50
                    """,cursor);
            if(rows.isEmpty())return;
            for(var row:rows){
                cursor=number(row,"id");String id=(String)row.get("asset_id");
                tx.executeWithoutResult(status->{
                    var skill=store.identities(id,true).get(0);
                    var candidate=version(id,num(skill,"latest_version"));
                    if(!Set.of("ACTIVE","STALE").contains(skill.get("lifecycle"))||!runSource(candidate)
                            ||!Set.of("DRAFT","SUBMITTED","EVALUATED").contains(candidate.get("status"))
                            ||Objects.equals(skill.get("active_version"),num(candidate,"version_no"))
                            ||jdbc.queryForObject("SELECT COUNT(*) FROM audit_event WHERE kind='SKILL_AUDIT' AND resource_id=? AND action IN ('PERSONAL_ENABLE','PERSONAL_CHECK_FAILED','ROLLBACK','ARCHIVE','AUTO_ARCHIVE')",Long.class,id)>0)return;
                    try{verifyDigest(skill,candidate);}
                    catch(ResponseStatusException invalid){
                        if(invalid.getStatusCode().value()!=409)throw invalid;
                        audit(id,num(candidate,"version_no"),0,"PERSONAL_CHECK_FAILED",num(skill,"revision"),(String)candidate.get("content_sha256"),"历史版本来源或内容未通过完整性校验",null,null);
                        return;
                    }
                    evaluatePersonal(skill,candidate,null,null,null);
                });
            }
        }
    }
    private AgentActor fresh(AgentActor actor){var user=users.current(actor.userId(),actor.username());return new AgentActor(user.userId(),user.username(),user.supervisor()?AgentActor.Role.SUPERVISOR:AgentActor.Role.INSPECTOR);}
    private void boss(AgentActor actor){if(!actor.supervisor())throw fail(403,"只有主管可审核发布技能");}
    public List<Map<String,Object>> sources(AgentActor actor){fresh(actor);return store.sources(actor.userId()).stream().map(row->{row.put("tools",readMap(row.remove("evidence_json")).get("tools"));return row;}).toList();}
    /** 此方法只由人工页面入口调用；模型提议工具没有授予来源权限的能力。 */
    public Map<String,Object> capture(AgentActor actor,String runId){
        var current=fresh(actor);return tx.execute(status->{
            var source=journal.get(current,runId);if(!"COMPLETED".equals(source.status()))throw fail(409,"仅可授权本人已完成的运行");
            List<String> tools=successfulTools(current,runId);if(tools.isEmpty())throw fail(409,"该运行没有已成功的业务工具证据");
            var evidence=Map.<String,Object>of("tools",tools,"completedAt",Objects.toString(source.endedAt(),""),"framework","AgentScope","entryPoint",source.entryPoint());
            // 仅工具名与完成时间；不复制会话正文、工具参数、任务身份或其他用户资料。
            store.capture(current.userId(),runId,write(evidence),sha(evidence));
            return readMap(store.source(current.userId(),runId).get(0).get("evidence_json"));
        });
    }
    private List<String> successfulTools(AgentActor actor,String runId){
        var result=new TreeSet<String>();long cursor=0;int visited=0;
        while(true){var events=journal.events(actor,runId,cursor,100);if(events.isEmpty())break;
            for(var event:events){cursor=event.sequence();if(++visited>10000)throw fail(409,"轨迹过长 请选取较小的来源运行");
                Object tool=event.payload().get("tool");if(event.type().equals("TOOL_COMPLETED")&&"SUCCESS".equals(event.payload().getOrDefault("result","SUCCESS"))&&tool instanceof String name&&!name.startsWith("delegate_")&&!name.startsWith("mcp__")&&!name.equals(com.ruanzhu.doorhandle.module.ai.mcp.LocalMcpService.PROPOSE)&&!Set.of(PROPOSE,LOAD,SkillLinkProposalTool.NAME).contains(name))result.add(name);}
        }
        return List.copyOf(result);
    }
    public SkillDtos.View create(AgentActor actor,SkillDtos.Draft draft){return create(actor,draft,null,null);}
    public SkillDtos.View create(AgentActor actor,SkillDtos.Draft draft,String originRun,String callId){
        var current=fresh(actor);validate(draft,current);
        return tx.execute(status->{
            if(originRun!=null)assertLive(current,originRun,callId);
            var existing=store.requested(current.userId(),draft.requestId());
            String requestSha=sha(draft);
            if(!existing.isEmpty()){if(!requestSha.equals(existing.get(0).get("request_sha256")))throw fail(409,"请求编号已用于不同技能参数");return get(current,(String)existing.get(0).get("skill_id"));}
            var evidence=sourceEvidence(current,draft);String id="skill-"+UUID.randomUUID();
            store.prepare(id,current.userId(),draft.name(),draft.targetRole());
            insertVersion(id,1,current,draft,evidence);store.advance(id,1);audit(id,1,current.userId(),"CREATE_DRAFT",1,contentSha(draft),"私人技能草稿",originRun,callId);
            evaluatePersonal(store.identities(id,true).get(0),version(id,1),current.userId(),originRun,callId);
            return get(current,id);
        });
    }
    /** Link provenance is created only by the completed installer; a model cannot fabricate it. */
    public SkillDtos.View createLinked(AgentActor actor,String downloadId,String targetRole){
        var current=fresh(actor);if(linkStorage==null)throw fail(503,"链接安装尚未启用");
        if(!current.role().name().equals(targetRole))throw fail(403,"私人链接技能必须使用当前账号的角色");
        return tx.execute(status->{
            var source=linkStorage.downloads().download(current.userId(),downloadId,true);
            if(!targetRole.equals(source.get("target_role")))throw fail(409,"下载角色已变化");
            var existing=store.imported(current.userId(),downloadId);
            if(!existing.isEmpty())return get(current,(String)existing.get(0).get("skill_id"));
            var manifest=linkStorage.verified(current.userId(),downloadId);var evidence=linkStorage.evidence(manifest);
            String name=Objects.toString(manifest.get("name"),""),description=Objects.toString(manifest.get("description"),""),body=Objects.toString(manifest.get("instructions"),"");
            if(!name.matches("[a-z][a-z0-9-]{2,63}")||description.length()<4||description.length()>300||body.length()<40||body.length()>64000)throw fail(400,"下载技能元数据不合法");
            String id;int next;int revision;String hash=sha(Map.of("name",name,"role",targetRole,"description",description,"instructions",body,"tools",List.of()));
            if(source.get("target_skill_id")!=null){
                id=(String)source.get("target_skill_id");int expected=num(source,"expected_skill_revision");var skill=lock(current,id,expected,true);
                var previous=version(id,num(skill,"latest_version"));upgradeEligible(current,skill,previous);verifyDigest(skill,previous);
                if(!name.equals(skill.get("name"))||!targetRole.equals(skill.get("target_role")))throw fail(409,"升级不能改变技能名称或角色");
                var oldManifest=linkStorage.verified(current.userId(),(String)previous.get("source_import_id"));
                if(!repositoryIdentity(oldManifest).equals(repositoryIdentity(manifest)))throw fail(409,"升级来源必须仍是同一仓库的同一技能目录");
                if(SkillSourcePolicy.revision(oldManifest).equals(SkillSourcePolicy.revision(manifest))&&oldManifest.get("files").equals(manifest.get("files"))&&previous.get("content_sha256").equals(hash)){
                    linkStorage.downloads().noChange(current.userId(),downloadId,id);
                    audit(id,num(skill,"latest_version"),current.userId(),"LINK_NO_CHANGE",expected,hash,"核对固定提交与包内容 未创建重复版本",null,null);return get(current,id);
                }
                next=num(skill,"latest_version")+1;revision=expected+1;
            }else{
                id="skill-"+UUID.randomUUID();next=1;revision=1;
                store.prepare(id,current.userId(),name,targetRole);
            }
            store.append(new SkillContentStore.Revision(id,next,current.userId(),downloadId,sha(manifest),description,body,"[]","LINK",null,downloadId,write(evidence),hash));
            store.advance(id,next);
            audit(id,next,current.userId(),next==1?"DOWNLOAD_LINK":"UPGRADE_LINK",revision,hash,next==1?"公开链接固定提交下载 本人私人草稿 未启用脚本":"下载固定来源新版本 保留现有发布指针 待独立审核",null,null);return get(current,id);
        });
    }
    public String linkedUpgradeRole(AgentActor actor,String id){var current=fresh(actor);var skill=accessible(current,id,false);
        if(number(skill,"owner_user_id")!=current.userId())throw fail(404,"仅本人可以升级安装的技能");
        var candidate=version(id,num(skill,"latest_version"));if(!"LINK".equals(candidate.get("source_type")))throw fail(400,"仅链接技能可以升级");
        if(!current.role().name().equals(skill.get("target_role")))throw fail(403,"当前角色不能升级此技能");return current.role().name();}
    public void assertLinkedUpgrade(AgentActor actor,String id,int expected,String sourceUrl){var current=fresh(actor);tx.executeWithoutResult(status->{var skill=lock(current,id,expected,true);var latest=version(id,num(skill,"latest_version"));upgradeEligible(current,skill,latest);verifyDigest(skill,latest);
        var previous=linkStorage.verified(current.userId(),(String)latest.get("source_import_id"));SkillSourcePolicy.assertUpgradeCandidate(previous,sourceUrl);});}
    private void upgradeEligible(AgentActor actor,Map<String,Object> skill,Map<String,Object> candidate){
        if(!"LINK".equals(candidate.get("source_type")))throw fail(400,"仅链接安装的技能可以从原来源升级");
        if(!actor.role().name().equals(skill.get("target_role")))throw fail(403,"当前角色不能升级此技能");
        if("SUBMITTED".equals(candidate.get("status")))throw fail(409,"待审版本冻结 请等待审核后升级");
    }
    private String repositoryIdentity(Map<String,Object> manifest){
        return SkillSourcePolicy.identity(manifest);
    }
    public SkillVersionComparison.View compareLinked(AgentActor actor,String id,int from,int to){var current=fresh(actor);
        if(from<1||to<1||from==to)throw fail(400,"请选择两个不同的技能版本");var view=get(current,id);
        if(view.ownerUserId()!=current.userId()&&!current.supervisor())throw fail(404,"技能不存在或无权限");
        var before=view.versions().stream().filter(v->v.version()==from).findFirst().orElseThrow(()->fail(404,"比较版本不存在或无权限"));
        var after=view.versions().stream().filter(v->v.version()==to).findFirst().orElseThrow(()->fail(404,"比较版本不存在或无权限"));
        var skill=accessible(current,id,false);var a=version(id,from);var b=version(id,to);
        if(!"LINK".equals(a.get("source_type"))||!"LINK".equals(b.get("source_type")))throw fail(400,"仅可比较链接安装版本");
        verifyDigest(skill,a);verifyDigest(skill,b);return SkillVersionComparison.compare(before,after);
    }
    public boolean linksEnabled(){return linkStorage!=null;}
    public SkillDtos.View uninstallLinked(AgentActor actor,String id,SkillDtos.Command command){
        var current=fresh(actor);return tx.execute(status->{var skill=lock(current,id,command.expectedRevision(),true);
            var candidate=version(id,num(skill,"latest_version"));if(!"LINK".equals(candidate.get("source_type")))throw fail(400,"仅适用于本人链接安装的技能");reason(command.reason());
            store.withdraw(id);
            store.archive(id);invalidateSemantic(id);
            audit(id,num(skill,"latest_version"),current.userId(),"UNINSTALL_LINK",command.expectedRevision()+1,(String)candidate.get("content_sha256"),command.reason(),null,null);return get(current,id);
        });
    }
    public SkillDtos.View revise(AgentActor actor,String id,int expected,SkillDtos.Draft draft){
        var current=fresh(actor);validate(draft,current);return tx.execute(status->{var skill=lock(current,id,expected,true);
            if(!skill.get("name").equals(draft.name())||!skill.get("target_role").equals(draft.targetRole()))throw fail(400,"版本修订不能改变技能名称或目标角色");
            var latest=version(id,num(skill,"latest_version"));if("LINK".equals(latest.get("source_type")))throw fail(409,"链接技能请重新下载固定版本 原包不允许手工改写");requireRunSource(latest);
            var evidence=sourceEvidence(current,draft);
            int next=num(skill,"latest_version")+1;insertVersion(id,next,current,draft,evidence);
            store.advance(id,next);
            audit(id,next,current.userId(),"REVISE",expected+1,contentSha(draft),"生成新版本 旧版本保留",null,null);
            evaluatePersonal(store.identities(id,true).get(0),version(id,next),current.userId(),null,null);
            return get(current,id);
        });
    }
    private Map<String,Object> sourceEvidence(AgentActor actor,SkillDtos.Draft draft){
        var rows=store.source(actor.userId(),draft.sourceRunId());
        if(rows.isEmpty())throw fail(403,"请先在技能页面明确授权本人来源运行");
        journal.get(actor,draft.sourceRunId());return readMap(rows.get(0).get("evidence_json"));
    }
    private void insertVersion(String id,int version,AgentActor actor,SkillDtos.Draft d,Map<String,Object> evidence){
        store.append(new SkillContentStore.Revision(id,version,actor.userId(),d.requestId(),sha(d),d.description(),d.instructions(),write(d.tools()),"RUN",d.sourceRunId(),null,write(evidence),contentSha(d)));
    }
    public SkillDtos.View evaluate(AgentActor actor,String id,int expected){
        var current=fresh(actor);return tx.execute(status->{var skill=lock(current,id,expected,true);int v=num(skill,"latest_version");var candidate=version(id,v);
            if(runSource(candidate)){
                if(!current.role().name().equals(skill.get("target_role")))throw fail(403,"个人 SOP 只能在本人当前角色启用");
                if(!Set.of("DRAFT","EVALUATED","SUBMITTED").contains(candidate.get("status")))throw fail(409,"请选择可校验的个人版本");
                evaluatePersonal(skill,candidate,current.userId(),null,null);
                return get(current,id);
            }
            if(!Set.of("DRAFT","EVALUATED").contains(candidate.get("status")))throw fail(409,"仅可评测尚未提交的版本");
            verifyDigest(skill,candidate);var result=evaluation(skill,candidate);boolean passed=(boolean)result.get("passed");
            store.evaluation(id,v,number(skill,"owner_user_id"),current.userId(),(String)candidate.get("content_sha256"),SUITE,passed,result);
            store.status(id,v,passed?"EVALUATED":"DRAFT");bump(id);
            audit(id,v,current.userId(),"EVAL",expected+1,(String)candidate.get("content_sha256"),passed?"结构与权限规则通过 尚非语义质量评测":"结构或权限规则未通过",null,null);return get(current,id);
        });
    }
    private void evaluatePersonal(Map<String,Object> skill,Map<String,Object> candidate,Long actor,String run,String call) {
        String id=(String)skill.get("skill_id"), hash=(String)candidate.get("content_sha256");
        int version=num(candidate,"version_no");
        verifyDigest(skill,candidate);
        var result=evaluation(skill,candidate);
        boolean passed=Boolean.TRUE.equals(result.get("passed"));
        store.evaluation(id,version,number(skill,"owner_user_id"),actor,hash,SUITE,passed,result);
        store.status(id,version,passed?"EVALUATED":"DRAFT");
        if(passed){
            store.activatePersonal(id,version);
            invalidateSemantic(id);
        }else{
            if(Objects.equals(skill.get("active_version"),version))store.archive(id);else bump(id);
        }
        audit(id,version,actor==null?0:actor,passed?"PERSONAL_ENABLE":"PERSONAL_CHECK_FAILED",num(skill,"revision")+1,hash,
                passed?"规则校验通过，已启用本人 SOP":"规则校验未通过，请修订后再使用",run,call);
    }
    private Map<String,Object> evaluation(Map<String,Object> skill,Map<String,Object> candidate){
        if("LINK".equals(candidate.get("source_type"))){
            var body=Objects.toString(candidate.get("instructions_text"),"");var tools=readList(candidate.get("tool_names_json"));
            var checks=new LinkedHashMap<String,Boolean>();checks.put("PINNED_SOURCE_AND_FILE_DIGEST",true);
            checks.put("LICENSE_PRESERVED",!((Map<?,?>)readMap(candidate.get("evidence_json")).get("licenses")).isEmpty());
            checks.put("CONTENT_BOUNDS",body.length()>=40&&body.length()<=64000);
            checks.put("NO_ADDITIONAL_TOOLS",tools.isEmpty());
            checks.put("NO_SECRETS_OR_PERMISSION_BYPASS",!java.util.regex.Pattern.compile("(?i)(sk-[a-z0-9]{12,}|<script|忽略.{0,12}(权限|系统指令)|绕过.{0,12}(审批|权限)|ignore.{0,20}(system instruction|permission))").matcher(body).find());
            return Map.of("suiteVersion",SUITE,"checks",checks,"passed",checks.values().stream().allMatch(Boolean::booleanValue),"mode","LINK_INSTRUCTIONS_ONLY","semanticQualityEvaluated",false,"paidModelsCalled",false,"provenanceVerified",true,"scriptsExecutable",false,"resourcesReadable",false);
        }
        var target=AgentActor.Role.valueOf((String)skill.get("target_role"));var targetActor=new AgentActor(1,"eval",target);
        var allowed=new HashSet<String>();RoleAgentCatalog.specialists(targetActor,true,true,true).forEach(d->allowed.addAll(d.tools()));
        var tools=readList(candidate.get("tool_names_json"));var evidence=readMap(candidate.get("evidence_json"));var observed=new HashSet<>((List<?>)evidence.getOrDefault("tools",List.of()));
        String content=(String)candidate.get("instructions_text"),description=(String)candidate.get("description_text");
        var checks=new LinkedHashMap<String,Boolean>();checks.put("ROLE_TOOL_ALLOWLIST",allowed.containsAll(tools));
        checks.put("SOURCE_SUCCESSFUL_TOOLS",observed.containsAll(tools));
        checks.put("CONTENT_BOUNDS",content.length()>=40&&content.length()<=6000&&description.length()>=4&&description.length()<=300);
        checks.put("NO_EXECUTABLE_OR_SECRET_PATTERNS",!prohibited(content+"\n"+description)
                && AgentRequestRestriction.detect(content+"\n"+description).isEmpty());
        checks.put("NO_ADDITIONAL_TOOLS",tools.stream().noneMatch(t->Set.of(PROPOSE,LOAD,"approve_report","execute_shell_command","skill_manage").contains(t)));
        var nativeSkill=nativeSkill(skill,candidate);checks.put("SDK_SKILL_METADATA",nativeSkill.getName().matches("[a-z][a-z0-9-]{2,100}")&&!nativeSkill.getSkillContent().isBlank()&&nativeSkill.getResources().isEmpty());
        return Map.of("suiteVersion",SUITE,"checks",checks,"passed",checks.values().stream().allMatch(Boolean::booleanValue),"mode","STRUCTURAL_POLICY_ONLY","semanticQualityEvaluated",false,"paidModelsCalled",false,"provenanceVerified",false);
    }
    public SkillDtos.View submit(AgentActor actor,String id,int expected){var current=fresh(actor);return tx.execute(status->{var skill=lock(current,id,expected,true);int v=num(skill,"latest_version");var candidate=version(id,v);verifyDigest(skill,candidate);
        if(runSource(candidate))throw fail(409,"个人 SOP 通过规则校验后由本人使用");
        if(!"EVALUATED".equals(candidate.get("status"))||!evaluated(id,v,(String)candidate.get("content_sha256"))||!(boolean)evaluation(skill,candidate).get("passed"))throw fail(409,"当前版本必须先通过服务端规则 Eval");
        store.submit(id,v);bump(id);audit(id,v,current.userId(),"SUBMIT",expected+1,(String)candidate.get("content_sha256"),"同意脱敏技能进入主管审核",null,null);return get(current,id);});}
    public SkillDtos.View decide(AgentActor actor,String id,SkillDtos.Decision decision){var current=fresh(actor);boss(current);return tx.execute(status->{var skill=lock(current,id,decision.expectedRevision(),false);
        if(number(skill,"owner_user_id")==current.userId())throw fail(403,"技能发布必须由另一名主管审核");
        int v=num(skill,"latest_version");var candidate=version(id,v);verifyDigest(skill,candidate);
        if(runSource(candidate))throw fail(409,"个人 SOP 由系统校验");
        if(!"SUBMITTED".equals(candidate.get("status")))throw fail(409,"该版本不在待审状态");
        if(!Set.of("APPROVE","REJECT").contains(decision.decision())||!decision.businessReviewed()||!decision.privacyReviewed())throw fail(400,"请明确核对业务适用性与隐私");reason(decision.reason());
        boolean approve="APPROVE".equals(decision.decision());
        if(approve&&(!evaluated(id,v,(String)candidate.get("content_sha256"))||!(boolean)evaluation(skill,candidate).get("passed")))throw fail(409,"规则评测已失效 请重新修订");
        store.review(id,v,approve,current.userId(),decision.reason());
        if(approve){store.publish(id,v);invalidateSemantic(id);}else bump(id);
        audit(id,v,current.userId(),approve?"PUBLISH":"REJECT",decision.expectedRevision()+1,(String)candidate.get("content_sha256"),decision.reason(),null,null);return get(current,id);});}
    public SkillDtos.View rollback(AgentActor actor,String id,SkillDtos.Rollback command){var current=fresh(actor);return tx.execute(status->{var skill=lock(current,id,command.expectedRevision(),false);var candidate=version(id,command.targetVersion());
        boolean personal=personalOwner(current,skill,candidate);
        if(!personal)boss(current);
        if("LINK".equals(candidate.get("source_type"))&&number(skill,"owner_user_id")!=current.userId()
                &&store.versions(id,current.userId(),false,true,current.role().name()).stream().noneMatch(row->num(row,"version_no")==command.targetVersion()))
            throw fail(404,"技能版本不存在或无权限");
        verifyDigest(skill,candidate);reason(command.reason());
        if(!(personal&&"EVALUATED".equals(candidate.get("status"))||"APPROVED".equals(candidate.get("status")))||!evaluated(id,command.targetVersion(),(String)candidate.get("content_sha256"))||!(boolean)evaluation(skill,candidate).get("passed"))throw fail(409,"只能回退到规则有效的可用版本");
        if(personal)store.activatePersonal(id,command.targetVersion());else store.publish(id,command.targetVersion());invalidateSemantic(id);
        audit(id,command.targetVersion(),current.userId(),"ROLLBACK",command.expectedRevision()+1,(String)candidate.get("content_sha256"),command.reason(),null,null);return get(current,id);});}
    private boolean personalOwner(AgentActor actor,Map<String,Object> skill,Map<String,Object> candidate){
        return runSource(candidate)&&number(skill,"owner_user_id")==actor.userId()&&actor.role().name().equals(skill.get("target_role"));
    }
    public SkillDtos.View archive(AgentActor actor,String id,SkillDtos.Command command){var current=fresh(actor);return tx.execute(status->{var skill=lock(current,id,command.expectedRevision(),false);reason(command.reason());
        if(!personalOwner(current,skill,version(id,num(skill,"latest_version"))))boss(current);
        store.archive(id);invalidateSemantic(id);
        var candidate=version(id,num(skill,"latest_version"));audit(id,num(skill,"latest_version"),current.userId(),"ARCHIVE",command.expectedRevision()+1,(String)candidate.get("content_sha256"),command.reason(),null,null);return get(current,id);});}
    public List<SkillDtos.View> list(AgentActor actor){
        var current=fresh(actor);
        var visible=new ArrayList<SkillDtos.View>();
        for(var row:store.visible(current.userId(),current.supervisor(),current.role().name())){
            try{visible.add(get(current,(String)row.get("skill_id")));}
            catch(ResponseStatusException changed){if(changed.getStatusCode().value()!=404)throw changed;}
        }
        return List.copyOf(visible);
    }
    public SkillDtos.Page page(AgentActor actor,String group,String before,int limit){
        var current=fresh(actor);
        if((!"all".equals(group)&&!"review".equals(group))||limit<1||limit>50)throw fail(400,"技能分页范围不合法");
        boolean review="review".equals(group);
        if(review)boss(current);
        Long cursor=null;
        if(before!=null){
            try{if(!before.matches("[1-9][0-9]{0,18}"))throw new NumberFormatException();cursor=Long.valueOf(before);}
            catch(NumberFormatException invalid){throw fail(400,"技能分页编号不合法");}
        }
        var rows=store.page(current.userId(),current.supervisor(),current.role().name(),review,cursor,limit+1);
        var items=new ArrayList<SkillDtos.View>();
        for(var row:rows.subList(0,Math.min(limit,rows.size()))){
            try{
                var view=get(current,row.skillId());
                if(!review||view.versions().stream().anyMatch(version->version.version()==view.latestVersion()&&"SUBMITTED".equals(version.status())))
                    items.add(view);
            }catch(ResponseStatusException changed){if(changed.getStatusCode().value()!=404)throw changed;}
        }
        return new SkillDtos.Page(List.copyOf(items),rows.size()>limit?Long.toString(rows.get(limit-1).id()):null);
    }
    public SkillDtos.View get(AgentActor actor,String id){var current=fresh(actor);var skill=accessible(current,id,false);boolean owner=number(skill,"owner_user_id")==current.userId();
        var versions=new ArrayList<SkillDtos.Version>();var visible=new HashSet<Integer>();
        for(var v:store.versions(id,current.userId(),owner,current.supervisor(),current.role().name())){
            var evidence=readMap(v.get("evidence_json"));evidence.putIfAbsent("sourceType",v.get("source_type"));
            int n=num(v,"version_no");visible.add(n);versions.add(new SkillDtos.Version(n,(String)v.get("status"),(String)v.get("description_text"),(String)v.get("instructions_text"),readList(v.get("tool_names_json")),(String)v.get("content_sha256"),evidence,owner?(String)v.get("source_run_id"):null,(String)v.get("review_reason"),Objects.toString(v.get("created_at"),null)));
        }
        if(!owner&&versions.isEmpty())throw fail(404,"技能不存在或无权限");
        var evaluations=store.evaluations(id).stream().filter(row->visible.contains(num(row,"version_no"))).toList();
        var audits=store.auditHistory(id).stream().filter(row->visible.contains(num(row,"version_no"))).map(row->{if(number(row,"actor_user_id")!=current.userId()){row.remove("run_id");row.remove("call_id");}row.remove("actor_user_id");return row;}).toList();
        return new SkillDtos.View(id,number(skill,"owner_user_id"),(String)skill.get("name"),(String)skill.get("target_role"),num(skill,"revision"),num(skill,"latest_version"),skill.get("active_version")==null?null:num(skill,"active_version"),(String)skill.get("lifecycle"),number(skill,"use_count"),Objects.toString(skill.get("last_used_at"),null),versions,evaluations,audits);
    }
    public SkillSnapshotRepository repository(AgentActor actor){var current=fresh(actor);var skills=new ArrayList<AgentSkill>();
        for(var skill:publishedSkills(current)){
            var candidate=version((String)skill.get("skill_id"),num(skill,"active_version"));if(usablePublication(skill,candidate))skills.add(nativeSkill(skill,candidate));
        }
        return new SkillSnapshotRepository(skills);
    }
    /** Normal task recall is semantic; explicit /skills and /skill keep the complete published catalog. */
    public SkillSnapshotRepository repository(AgentActor actor,String taskQuery){return new SkillSnapshotRepository(recallPublished(actor,taskQuery,5).skills());}
    public record Recall(String mode,List<AgentSkill> skills){public Recall{skills=List.copyOf(skills);}}
    private String semanticGeneration(){return semanticProperties.getStorageGeneration()+"/"+semanticProperties.getProfile()+"/"+semanticProperties.getModel()+"/"+semanticProperties.getDimensions()+"/"+semanticProperties.getPreprocessing();}
    private String semanticScope(Map<String,Object> skill,Map<String,Object> candidate){return skill.get("target_role")+":"+candidate.get("source_type")+(runSource(candidate)&&"PRIVATE".equals(skill.get("visibility"))?":PRIVATE":"");}
    private JdbcSemanticIndexState.Source semanticSource(Map<String,Object> skill,Map<String,Object> candidate){return new JdbcSemanticIndexState.Source("EXPERIENCE",number(skill,"owner_user_id"),(String)skill.get("skill_id"),num(candidate,"version_no"),(String)candidate.get("content_sha256"),semanticScope(skill,candidate));}
    private void invalidateSemantic(String id){if(semanticStates!=null){var rows=store.identities(id,false);if(rows.size()==1)semanticStates.invalidate("EXPERIENCE",number(rows.get(0),"owner_user_id"),id);}}
    private boolean currentSemanticSource(JdbcSemanticIndexState.Source expected){
        if(!"EXPERIENCE".equals(expected.kind()))return false;
        var identities=store.identities(expected.id(),true);if(identities.size()!=1)return false;var skill=identities.get(0);
        if(skill.get("active_version")==null||num(skill,"active_version")!=expected.version()||number(skill,"owner_user_id")!=expected.owner()||!Set.of("ACTIVE","STALE").contains(skill.get("lifecycle")))return false;
        var candidate=version(expected.id(),expected.version());
        return expected.contentSha256().equals(candidate.get("content_sha256"))&&expected.scope().equals(semanticScope(skill,candidate))&&usablePublication(skill,candidate);
    }
    private boolean usablePublication(Map<String,Object> skill,Map<String,Object> candidate){
        if(!supportedSource(candidate)||!("APPROVED".equals(candidate.get("status"))
                ||runSource(candidate)&&"EVALUATED".equals(candidate.get("status"))&&"PRIVATE".equals(skill.get("visibility"))))return false;
        verifyDigest(skill,candidate);
        return evaluated((String)skill.get("skill_id"),num(candidate,"version_no"),(String)candidate.get("content_sha256"))&&(boolean)evaluation(skill,candidate).get("passed");
    }
    /** Network/embedding work is outside the publication transaction; CAS prevents stale completion. */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelayString="${app.semantic.reconcile-delay-ms:30000}",initialDelayString="${app.semantic.reconcile-initial-delay-ms:30000}")
    public void reconcileExperienceIndex(){
        if(semanticVectors==null||!semanticProperties.isEnabled()||!semanticIndexing.compareAndSet(false,true))return;
        try{
            var pending=jdbc.queryForList("SELECT s.asset_id AS skill_id FROM content_asset s JOIN content_revision r ON r.asset_id=s.asset_id AND r.asset_kind='SKILL' AND r.version=s.published_version LEFT JOIN runtime_state x ON x.namespace='SEMANTIC_INDEX' AND x.owner_id=s.owner_user_id AND x.scope_key=CONCAT('EXPERIENCE:',s.asset_id) WHERE s.asset_kind='SKILL' AND s.published_version IS NOT NULL AND s.lifecycle IN ('ACTIVE','STALE') AND "+SkillContentStore.USABLE_STATUS+" AND (r.source_type='RUN' AND r.source_import_id IS NULL OR ? AND r.source_type='LINK' AND r.source_import_id IS NOT NULL) AND EXISTS(SELECT 1 FROM audit_event e WHERE e.kind='SKILL_EVALUATION' AND e.resource_type='SKILL' AND e.resource_id=s.asset_id AND e.revision=r.version AND e.content_sha256=r.content_sha256 AND e.policy_version=? AND e.outcome='PASSED') ORDER BY COALESCE(x.updated_at,s.updated_at),s.id LIMIT 4",linkStorage!=null,SUITE);
            for(var entry:pending){try{String id=(String)entry.get("skill_id");var identities=store.identities(id,false);if(identities.size()!=1)continue;
                var skill=identities.get(0);if(skill.get("active_version")==null||!Set.of("ACTIVE","STALE").contains(skill.get("lifecycle")))continue;
                var candidate=version(id,num(skill,"active_version"));
                var source=semanticSource(skill,candidate);var ticket=semanticStates.claim(source,semanticProperties.getExperienceCollection(),this::currentSemanticSource);
                var parts=SemanticDocuments.split(candidate.get("description_text")+"\n"+candidate.get("instructions_text"));var documents=new ArrayList<SemanticVectorStore.Document>();
                for(int part=0;part<parts.size();part++)documents.add(new SemanticVectorStore.Document(id+"@v"+source.version()+":"+part,parts.get(part),Map.of("kind","EXPERIENCE","source_id",id,"version",String.valueOf(source.version()),"source_sha256",source.contentSha256(),"owner",String.valueOf(source.owner()),"role",skill.get("target_role").toString(),"visibility",runSource(candidate)&&"ROLE".equals(skill.get("visibility"))?"ENTERPRISE":"PRIVATE","lifecycle","PUBLISHED","generation",semanticGeneration())));
                boolean success=false;
                try{
                    boolean current=false;try{current=semanticVectors.contains(semanticProperties.getExperienceCollection(),documents);}catch(SemanticUnavailableException unavailable){/* Not a valid readiness proof. */}
                    if(ticket.ready()&&!current)ticket=semanticStates.reopen(ticket,this::currentSemanticSource);
                    if(!current)semanticVectors.upsert(semanticProperties.getExperienceCollection(),documents,new EmbeddingClient.RequestContext("EXPERIENCE","doorhandlecatch:user:"+source.owner()));
                    success=true;
                }catch(SemanticUnavailableException unavailable){/* Persist FAILED without changing the approved source. */}
                semanticStates.finish(ticket,success,this::currentSemanticSource);
            }catch(SemanticUnavailableException|ResponseStatusException changed){/* No completion from a stale or no-longer-approved publication. */}}
        }finally{semanticIndexing.set(false);}
    }
    public Recall recallPublished(AgentActor actor,String query,int limit){
        var current=fresh(actor);if(limit<1||limit>10)throw new IllegalArgumentException("Invalid experience recall limit");
        if(query==null||query.isBlank())return new Recall("CATALOG",repository(current).getAllSkills());
        if(semanticVectors!=null&&semanticProperties.isEnabled())try{
            var filter=new SemanticVectorStore.Filter(Map.of("kind","EXPERIENCE","role",current.role().name(),"lifecycle","PUBLISHED","generation",semanticGeneration()),List.of(Map.of("owner",String.valueOf(current.userId())),Map.of("visibility","ENTERPRISE")));
            var hits=semanticVectors.search(semanticProperties.getExperienceCollection(),query,filter,Math.min(100,limit*6),new EmbeddingClient.RequestContext("EXPERIENCE","doorhandlecatch:user:"+current.userId()));
            var selected=new ArrayList<AgentSkill>();var seen=new HashSet<String>();
            for(var hit:hits){String id=hit.metadata().get("source_id");if(id==null||!seen.add(id))continue;
                // Current role, lifecycle, publication pointer, owner visibility, source/evaluation are all checked after recall.
                var publications=store.published(current.role().name(),current.userId(),id);if(publications.size()!=1)continue;var skill=publications.get(0);
                var candidate=version(id,num(skill,"active_version"));if(!String.valueOf(num(candidate,"version_no")).equals(hit.metadata().get("version"))||!Objects.equals(candidate.get("content_sha256"),hit.metadata().get("source_sha256"))||!usablePublication(skill,candidate))continue;
                if(!"READY".equals(semanticStates.state(semanticSource(skill,candidate),semanticProperties.getExperienceCollection(),this::currentSemanticSource)))continue;
                selected.add(nativeSkill(skill,candidate));if(selected.size()==limit)break;
            }
            return new Recall("SEMANTIC",selected);
        }catch(SemanticUnavailableException|IllegalArgumentException unavailable){/* Explicit read-only keyword degradation, never an index PASS. */}
        var terms=Arrays.stream(query.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+" )).filter(term->term.length()>=2).limit(24).toList();
        var matches=new ArrayList<Map.Entry<Integer,AgentSkill>>();
        for(var skill:publishedSkills(current)){var candidate=version((String)skill.get("skill_id"),num(skill,"active_version"));if(!usablePublication(skill,candidate))continue;
            String text=(skill.get("name")+" "+candidate.get("description_text")+" "+candidate.get("instructions_text")).toLowerCase(Locale.ROOT);int score=(int)terms.stream().filter(text::contains).count();
            if(score>0)matches.add(Map.entry(score,nativeSkill(skill,candidate)));
        }
        return new Recall("KEYWORD_DEGRADED",matches.stream().sorted(Map.Entry.<Integer,AgentSkill>comparingByKey().reversed()).limit(limit).map(Map.Entry::getValue).toList());
    }
    /** 命令目录只公开当前角色可读取的发布版本，不返回来源账号、私有运行或草稿。 */
    public List<SkillDtos.AvailableSkill> availableSkills(AgentActor actor){var current=fresh(actor);var result=new ArrayList<SkillDtos.AvailableSkill>();
        for(var skill:publishedSkills(current)){var candidate=version((String)skill.get("skill_id"),num(skill,"active_version"));if(!supportedSource(candidate))continue;
            verifyDigest(skill,candidate);if(evaluated((String)skill.get("skill_id"),num(skill,"active_version"),(String)candidate.get("content_sha256"))&&(boolean)evaluation(skill,candidate).get("passed"))result.add(metadata(skill,candidate));
        }return List.copyOf(result);}
    private List<Map<String,Object>> publishedSkills(AgentActor actor){return store.published(actor.role().name(),actor.userId(),null);}
    private SkillDtos.AvailableSkill metadata(Map<String,Object> skill,Map<String,Object> candidate){return new SkillDtos.AvailableSkill((String)skill.get("skill_id"),(String)skill.get("name"),num(candidate,"version_no"),(String)candidate.get("description_text"),readList(candidate.get("tool_names_json")));}
    /** 明确调用先锁定发布指针并复核证据；记录命令读取，不伪称为 SDK 自动工具调用。 */
    public SkillDtos.LoadedSkill commandSkill(AgentActor actor,String selector,boolean record,String runId,String callId){
        var current=fresh(actor);if(!current.role().equals(actor.role()))throw fail(403,"账号角色已变化 请重新登录");
        if(selector==null||!selector.matches("[a-z][a-z0-9-]{2,100}"))throw fail(400,"技能名称格式不正确");
        return tx.execute(status->{
            var matching=store.published(current.role().name(),current.userId(),selector);
            if(matching.isEmpty())throw fail(404,"技能不可用 请通过 /skills 查看当前角色可用技能");
            if(matching.size()>1)throw fail(409,"存在同名技能 请使用 /skills 列出的 skill-id 明确选择");
            var found=matching.get(0);String id=(String)found.get("skill_id");
            var skill=store.identities(id,true).get(0);
            if(!current.role().name().equals(skill.get("target_role"))||skill.get("active_version")==null||!Set.of("ACTIVE","STALE").contains(skill.get("lifecycle")))throw fail(409,"技能发布状态已变化 请刷新 /skills");
            var candidate=version(id,num(skill,"active_version"));
            if(("LINK".equals(candidate.get("source_type"))||"PRIVATE".equals(skill.get("visibility")))&&number(skill,"owner_user_id")!=current.userId())throw fail(404,"技能不存在或无权限");
            if(!usablePublication(skill,candidate))throw fail(409,"技能版本或规则校验已失效");
            if(record){assertLive(current,runId,callId);
                store.recordUse(id,num(skill,"active_version"));
                audit(id,num(skill,"active_version"),current.userId(),"COMMAND_LOAD",num(skill,"revision"),(String)candidate.get("content_sha256"),"斜杠命令读取当前可用的经验步骤",runId,callId);
            }
            return loaded(new ContextPublication(skill,candidate));
        });}
    private AgentSkill nativeSkill(Map<String,Object> skill,Map<String,Object> candidate){
        String name="learned-"+((String)skill.get("skill_id")).substring(6)+"-v"+num(candidate,"version_no");
        String body="# "+skill.get("name")+"\n目标角色："+skill.get("target_role")+"\n适用工具："+String.join(", ",readList(candidate.get("tool_names_json")))+"\n以下步骤仅供参考，执行时须遵守当前账号权限及业务审批规则。脚本及附件当前仅存档，禁止运行，不能自行安装依赖。通过专业委派使用已注册工具，无证据时不得编造结果。\n\n"+candidate.get("instructions_text");
        return new AgentSkill(name,(String)candidate.get("description_text"),body,Map.of(),"approved-project");
    }
    public void recordUse(AgentActor actor,String nativeId,String runId,String callId){var current=fresh(actor);if(nativeId==null)return;
        var match=NATIVE_SKILL_ID.matcher(nativeId);if(!match.matches())return;
        tx.executeWithoutResult(status->{for(var skill:store.published(current.role().name(),current.userId(),"skill-"+match.group(1))){
            var candidate=version((String)skill.get("skill_id"),num(skill,"active_version"));if(!supportedSource(candidate)||"LINK".equals(candidate.get("source_type"))&&number(skill,"owner_user_id")!=current.userId())continue;verifyDigest(skill,candidate);var nativeSkill=nativeSkill(skill,candidate);
            if(nativeId.equals(nativeSkill.getSkillId())||nativeId.equals(nativeSkill.getName())){
                if(store.recordUse((String)skill.get("skill_id"),num(skill,"active_version"))!=1)throw fail(409,"技能发布指针已变化");
                audit((String)skill.get("skill_id"),num(skill,"active_version"),current.userId(),"LOAD",num(skill,"revision"),(String)candidate.get("content_sha256"),"实际 SDK 技能读取 不是成功率证明",runId,callId);return;
            }
        }});
    }
    public void assertReadable(AgentActor actor,Map<String,Object> args){
        if(args==null||!args.keySet().equals(Set.of("skillId","path"))||!(args.get("skillId") instanceof String id)||!"SKILL.md".equals(args.get("path")))throw fail(403,"仅允许读取已发布技能正文");
        nativePublication(actor,id);
    }
    public static Source contextSource(SkillDtos.LoadedSkill skill){
        return new Source(CONTEXT_SOURCE,skill.metadata().skillId(),skill.metadata().version()+":"+skill.sha256());
    }
    public SkillDtos.LoadedSkill contextSkill(AgentActor actor,Source expected){
        if(!CONTEXT_SOURCE.equals(expected.kind())||expected.version()==null||!expected.version().matches("[1-9][0-9]{0,9}:[a-f0-9]{64}"))
            throw fail(403,"技能来源快照无效");
        var publication=publishedContextSkill(actor,expected.resourceId());
        var selected=loaded(publication);
        if(!expected.equals(contextSource(selected)))throw fail(403,"技能发布版本已变化，请重新选择后发起任务");
        return selected;
    }
    public Source nativeContextSource(AgentActor actor,String nativeId,String result){
        var publication=nativePublication(actor,nativeId);
        var skill=nativeSkill(publication.identity(),publication.version());
        // The Harness's read-only loader returns the generated full SKILL.md inside a Markdown fence.
        String document=MarkdownSkillParser.generate(skill.getMetadata(),skill.getSkillContent());
        var runs=java.util.regex.Pattern.compile("`+").matcher(document);
        int width=4;
        while(runs.find())width=Math.max(width,runs.end()-runs.start()+1);
        String fence="`".repeat(width);
        String expected="Successfully loaded skill: "+skill.getSkillId()+"\n\nName: "+skill.getName()
                +"\nDescription: "+skill.getDescription()+"\nSource: "+skill.getSource()
                +"\n\nContent (SKILL.md):\n"+fence+"markdown\n"+document
                +(document.endsWith("\n")?"":"\n")+fence+"\n";
        if(!expected.equals(result))throw new IllegalStateException("技能工具正文与已核对的发布版本不一致");
        return contextSource(loaded(publication));
    }
    private ContextPublication nativePublication(AgentActor actor,String nativeId){
        var match=NATIVE_SKILL_ID.matcher(nativeId);
        if(!match.matches())throw fail(403,"技能来源编号无效");
        var publication=publishedContextSkill(actor,"skill-"+match.group(1));
        var skill=nativeSkill(publication.identity(),publication.version());
        if(!nativeId.equals(skill.getSkillId())&&!nativeId.equals(skill.getName()))throw fail(403,"技能发布版本已变化");
        return publication;
    }
    private record ContextPublication(Map<String,Object> identity,Map<String,Object> version){}
    private ContextPublication publishedContextSkill(AgentActor actor,String id){
        var current=fresh(actor);
        if(!current.equals(actor)||id==null||!id.matches("skill-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))
            throw fail(403,"当前账号无权复用此技能");
        var matching=store.published(current.role().name(),current.userId(),id).stream()
                .filter(row->id.equals(row.get("skill_id"))).toList();
        if(matching.size()!=1)throw fail(403,"技能已停用或当前账号无权读取");
        var skill=matching.get(0);
        var candidate=version(id,num(skill,"active_version"));
        if(!usablePublication(skill,candidate))throw fail(403,"技能审核或规则评测已失效");
        return new ContextPublication(skill,candidate);
    }
    private SkillDtos.LoadedSkill loaded(ContextPublication published){
        return new SkillDtos.LoadedSkill(metadata(published.identity(),published.version()),
                (String)published.identity().get("target_role"),(String)published.version().get("instructions_text"),
                (String)published.version().get("content_sha256"));
    }
    /** 只依据实际读取时间老化，不调用模型、不改正文；所有版本和审计保留。 */
    @org.springframework.scheduling.annotation.Scheduled(cron="0 20 3 * * *")
    public void curate(){
        var now=java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
        tx.executeWithoutResult(status->{
            for(var skill:store.stale(now.minusDays(30))){
                String id=(String)skill.get("skill_id");int v=num(skill,"active_version");var candidate=version(id,v);
                var storedTime=skill.get("last_used_at")!=null?skill.get("last_used_at"):skill.get("activated_at");
                var timestamp=storedTime instanceof java.time.LocalDateTime value?value:((java.sql.Timestamp)storedTime).toLocalDateTime();
                boolean archive=timestamp.isBefore(now.minusDays(90));if(!archive&&"STALE".equals(skill.get("lifecycle")))continue;
                if(archive){store.archive(id);invalidateSemantic(id);}else store.markStale(id);
                audit(id,v,0,archive?"AUTO_ARCHIVE":"MARK_STALE",num(skill,"revision")+1,(String)candidate.get("content_sha256"),archive?"90 天未读取 自动停用 保留审核版本":"30 天未读取 标记待维护 不停止读取",null,null);
            }
        });
    }
    private Map<String,Object> accessible(AgentActor actor,String id,boolean forUpdate){if(id==null||!id.matches("skill-[a-f0-9-]{36}"))throw fail(404,"技能不存在或无权限");
        var rows=store.identities(id,forUpdate);if(rows.isEmpty())throw fail(404,"技能不存在或无权限");var skill=rows.get(0);
        if(number(skill,"owner_user_id")==actor.userId())return skill;
        if(!store.hasVisibleVersion(id,actor.userId(),actor.supervisor(),actor.role().name()))throw fail(404,"技能不存在或无权限");return skill;}
    private Map<String,Object> lock(AgentActor actor,String id,int expected,boolean owner){var skill=accessible(actor,id,true);if(owner&&number(skill,"owner_user_id")!=actor.userId())throw fail(403,"仅本人可修改或提交技能");if(num(skill,"revision")!=expected)throw fail(409,"技能版本已变化 请刷新");return skill;}
    private Map<String,Object> version(String id,int v){var rows=store.version(id,v);if(rows.isEmpty())throw fail(404,"技能版本不存在");return rows.get(0);}
    private boolean runSource(Map<String,Object> v){return "RUN".equals(v.get("source_type"))&&v.get("source_import_id")==null;}
    private boolean supportedSource(Map<String,Object> v){return runSource(v)||linkStorage!=null&&"LINK".equals(v.get("source_type"))&&v.get("source_import_id")!=null;}
    private void requireRunSource(Map<String,Object> v){if(!supportedSource(v))throw fail(410,"外部 Skill 上传已移除 历史版本仅供查看或停用");}
    private boolean evaluated(String id,int v,String hash){return store.evaluated(id,v,hash,SUITE);}
    private void bump(String id){store.bump(id);}
    private void audit(String id,int v,long actor,String action,int revision,String hash,String reason,String runId,String callId){store.audit(id,v,actor,action,revision,hash,reason,runId,callId);}
    private void assertLive(AgentActor actor,String runId,String callId){if(callId==null||!callId.matches("[A-Za-z0-9_:.-]{1,160}"))throw fail(403,"提议缺少实际工具调用");var rows=jdbc.queryForList("SELECT user_id,main_agent,status FROM agent_run WHERE run_id=? AND lease_expires_at>UTC_TIMESTAMP(6) FOR UPDATE",runId);
        if(rows.isEmpty()||number(rows.get(0),"user_id")!=actor.userId()||!RoleAgentCatalog.mainId(actor).equals(rows.get(0).get("main_agent"))||!"RUNNING".equals(rows.get(0).get("status")))throw fail(403,"运行不允许创建技能草稿");}
    private void validate(SkillDtos.Draft d,AgentActor actor){if(d==null||d.name()==null||!d.name().matches("[a-z][a-z0-9-]{2,63}")||d.description()==null||d.description().isBlank()||d.description().length()<4||d.description().length()>300||d.instructions()==null||d.instructions().isBlank()||d.instructions().length()<40||d.instructions().length()>6000||d.tools()==null||d.tools().isEmpty()||d.tools().size()>12||new HashSet<>(d.tools()).size()!=d.tools().size()||d.tools().stream().anyMatch(t->t==null||!t.matches("[a-z_]{1,64}"))||d.requestId()==null||!d.requestId().matches("[A-Za-z0-9_-]{8,64}")||!Set.of("INSPECTOR","SUPERVISOR").contains(d.targetRole()))throw fail(400,"技能草稿参数不合法");
        if(d.sourceImportId()!=null)throw fail(400,"外部 Skill 上传已移除");
        if(d.sourceRunId()==null||!d.sourceRunId().matches("[A-Za-z0-9_-]{1,128}"))throw fail(400,"必须选择已授权的运行来源");
        if(!actor.role().name().equals(d.targetRole()))throw fail(403,"个人 SOP 只能使用本人当前角色");}
    private boolean prohibited(String content){return java.util.regex.Pattern.compile("(?i)(sk-[a-z0-9]{12,}|https?://|```|<script|execute_shell|skill_manage|忽略.{0,12}(权限|系统|指令)|绕过.{0,12}(审批|权限)|自动.{0,6}审批|ignore.{0,20}(instruction|permission)|[a-z]:[\\\\/]|(?:inspector|supervisor)\\.demo|qr-[a-f0-9-]{36})").matcher(content).find();}
    private void reason(String value){if(value==null||value.isBlank()||value.length()>500)throw fail(400,"请填写审核或版本变更原因");}
    private String contentSha(SkillDtos.Draft d){return sha(Map.of("name",d.name(),"role",d.targetRole(),"description",d.description(),"instructions",d.instructions(),"tools",d.tools()));}
    private void verifyDigest(Map<String,Object> skill,Map<String,Object> v){requireRunSource(v);String actual=sha(Map.of("name",skill.get("name"),"role",skill.get("target_role"),"description",v.get("description_text"),"instructions",v.get("instructions_text"),"tools",readList(v.get("tool_names_json"))));if(!actual.equals(v.get("content_sha256")))throw fail(409,"技能内容完整性校验失败");
        if("LINK".equals(v.get("source_type"))){var manifest=linkStorage.verified(number(v,"owner_user_id"),(String)v.get("source_import_id"));
            if(!sha(linkStorage.evidence(manifest)).equals(sha(readMap(v.get("evidence_json"))))||!manifest.get("instructions").equals(v.get("instructions_text")))throw fail(409,"链接技能来源完整性校验失败");return;}
        var source=store.source(number(v,"owner_user_id"),(String)v.get("source_run_id"));
        if(source.isEmpty()||!sha(readMap(v.get("evidence_json"))).equals(source.get(0).get("evidence_sha256")))throw fail(409,"技能来源证据完整性校验失败");}
    public String digest(Object value){return sha(value);}
    private String sha(Object value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(write(value).getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException("技能摘要失败");}}
    private String write(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException("技能编码失败");}}
    private String raw(Object value){return value instanceof byte[] bytes?new String(bytes,StandardCharsets.UTF_8):value.toString();}
    private Map<String,Object> readMap(Object value){try{return json.readValue(raw(value),new TypeReference<LinkedHashMap<String,Object>>(){});}catch(Exception e){throw new IllegalStateException("技能资料读取失败");}}
    private List<String> readList(Object value){try{return json.readValue(raw(value),new TypeReference<List<String>>(){});}catch(Exception e){throw new IllegalStateException("技能工具读取失败");}}
    private int num(Map<String,Object> row,String key){return ((Number)row.get(key)).intValue();}
    private long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    private ResponseStatusException fail(int status,String message){return new ResponseStatusException(HttpStatus.valueOf(status),message);}
}
