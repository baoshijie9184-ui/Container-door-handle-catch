package com.ruanzhu.doorhandle.module.ai.assistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.AgentContextDataApi.Source;
import com.ruanzhu.doorhandle.contracts.agent.AgentConversationApi.ReferenceContext;
import com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import com.ruanzhu.doorhandle.framework.security.SensitiveDataSanitizer;
import com.ruanzhu.doorhandle.framework.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.*;

/**
 * mem0 记忆服务客户端
 * 调用 Python mem0 服务进行记忆管理
 */
@Slf4j
@Service
public class Mem0Client {

    @Value("${mem0.service-url:http://localhost:8081}")
    private String serviceUrl;

    @Value("${mem0.enabled:true}")
    private boolean enabled;

    @Value("${mem0.connect-timeout-ms:2000}")
    private int connectTimeoutMs;

    @Value("${mem0.read-timeout-ms:5000}")
    private int readTimeoutMs;

    private final SensitiveDataSanitizer sensitiveDataSanitizer;
    private final MemoryPreferenceService preferences;
    @Value("${mem0.bridge-token:}")
    private String bridgeToken;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private org.springframework.beans.factory.ObjectProvider<com.ruanzhu.doorhandle.contracts.agent.ModelConfigurationApi> modelConfiguration;
    @org.springframework.beans.factory.annotation.Autowired
    public void setModelConfiguration(org.springframework.beans.factory.ObjectProvider<com.ruanzhu.doorhandle.contracts.agent.ModelConfigurationApi> value){modelConfiguration=value;}
    private void requireCurrentMemoryModel(){if(modelConfiguration!=null){var config=modelConfiguration.getIfAvailable();if(config!=null)config.assertMemoryAvailable();}}

    public Mem0Client(SensitiveDataSanitizer sensitiveDataSanitizer) {
        this(sensitiveDataSanitizer, null);
    }
    @org.springframework.beans.factory.annotation.Autowired
    public Mem0Client(SensitiveDataSanitizer sensitiveDataSanitizer, MemoryPreferenceService preferences) {
        this.sensitiveDataSanitizer = sensitiveDataSanitizer;
        this.preferences = preferences;
    }

    /**
     * 添加记忆
     */
    public Map<String, Object> addMemory(TenantContext tenant, String sessionId,
                                         String content, Map<String, Object> metadata) {
        if (!allowed(tenant, false)) return Collections.emptyMap();
        requireCurrentMemoryModel();
        var scope=buildScope(tenant,sessionId);
        String sanitized=sensitiveDataSanitizer.sanitize(content);
        String turn=metadata!=null&&metadata.get("turn_id")!=null?metadata.get("turn_id").toString():sanitized;
        String requestId=sha256(tenant.mem0UserId()+"\u0000doorhandlecatch\u0000"+sessionId+"\u0000"+turn);
        try {
            if(preferences!=null&&preferences.reserveAutomatic(tenant,requestId,sha256(sanitized)))return Map.of("replayed",true);
        }catch(RuntimeException error){log.warn("记忆提炼未派发，审计未通过：errorType={}",error.getClass().getSimpleName());return Collections.emptyMap();}
        return addMemory(tenant,scope,sanitized,metadata,requestId);
    }

    private Map<String, Object> addMemory(TenantContext tenant,Map<String, Object> scope, String content,
                                          Map<String, Object> metadata,String requestId) {
        if (!enabled) return Collections.emptyMap();

        try {
            Map<String, Object> body = new HashMap<>();
            body.putAll(scope);
            body.put("content", content);
            body.put("request_id",requestId);
            if (metadata != null) {
                body.put("metadata", metadata);
            }

            HttpHeaders headers = bridgeHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);

            ResponseEntity<JsonNode> response = restTemplate().exchange(
                    serviceUrl + "/memories/add",
                    HttpMethod.POST,
                    request,
                    JsonNode.class
            );

            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                if(!Set.of(200,202).contains(response.getStatusCode().value())||response.getBody().path("code").asInt()!=response.getStatusCode().value())throw new IllegalStateException("Memory receipt envelope is invalid");
                JsonNode data = response.getBody().path("data");
                String state=data.path("operation").path("status").asText();
                if(!requestId.equals(data.path("operation").path("requestId").asText())||!Set.of("SUCCEEDED","RUNNING","NEEDS_REVIEW","NOT_STARTED").contains(state))throw new IllegalStateException("Memory receipt is missing");
                if ("SUCCEEDED".equals(state)) {
                    if(preferences!=null)preferences.deletionOutcome(tenant,requestId,"SUCCEEDED");
                    log.info("记忆提炼已核对: userId={}", scope.get("user_id"));
                    return objectMapper.convertValue(data, Map.class);
                }
                log.info("记忆提炼等待核对: userId={},state={}",scope.get("user_id"),state);
                return Map.of("requestId",requestId,"status",state);
            }
        } catch (Exception e) {
            boolean notStarted=e instanceof org.springframework.web.client.HttpStatusCodeException status&&(Set.of(400,422).contains(status.getStatusCode().value())||status.getStatusCode().value()==503&&status.getResponseHeaders()!=null&&"false".equals(status.getResponseHeaders().getFirst("X-Memory-Operation-Started")));
            if(preferences!=null)try{preferences.deletionOutcome(tenant,requestId,notStarted?"REJECTED":"UNKNOWN");}catch(RuntimeException audit){log.warn("提炼回执待核对：errorType={}",audit.getClass().getSimpleName());}
            log.warn("记忆提炼结果待核对，不自动重做：errorType={}", e.getClass().getSimpleName());
        }
        return Collections.emptyMap();
    }

    private static String sha256(String value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException error){throw new IllegalStateException(error);}}

    public com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Extraction extractionReceipt(TenantContext owner,String requestId){
        if(!enabled||bridgeToken==null||bridgeToken.isBlank())throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"记忆回执服务尚未启用");
        try{
            var response=restTemplate().exchange(serviceUrl+"/memories/operations/get",HttpMethod.POST,new HttpEntity<>(Map.of("user_id",owner.mem0UserId(),"app_id","doorhandlecatch","request_id",requestId),bridgeHeaders()),JsonNode.class);
            var root=response.getBody();if(root==null||root.path("code").asInt()!=200)throw new IllegalStateException();var data=root.path("data");String state=data.path("status").asText();
            if(!requestId.equals(data.path("requestId").asText())||!Set.of("RUNNING","SUCCEEDED","NEEDS_REVIEW","NOT_STARTED").contains(state)||!data.path("results").isArray()||data.path("results").size()>100)throw new IllegalStateException();
            return new com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Extraction(requestId,state,"SUCCEEDED".equals(state)?data.path("results").size():null,data.path("updatedAt").asText(null));
        }catch(Exception error){throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"提炼回执暂不可用，请稍后核对；不会重新执行");}
    }

    /**
     * 搜索记忆
     */
    public List<Map<String, Object>> searchMemories(TenantContext tenant, String sessionId,
                                                     String query, int topK) {
        if (!allowed(tenant, true)) return Collections.emptyList();
        return searchMemories(buildScope(tenant, sessionId), query, topK);
    }

    /** 长期记忆跨会话检索，但始终保留当前账号与应用过滤；来源会话仍用于追溯。 */
    public List<Map<String, Object>> searchAccountMemories(TenantContext tenant, String sessionId, String query, int topK) {
        if (!allowed(tenant, true)) return Collections.emptyList();
        var scope = new HashMap<>(buildScope(tenant, sessionId));
        scope.put("scope", "ACCOUNT");
        return searchMemories(scope, query, topK);
    }

    /** Uses vector ranking for discovery and the owner-scoped record for text and provenance. */
    public ReferenceContext accountReference(TenantContext owner, String session, String query, int topK, int budget) {
        var text = new StringBuilder("[用户历史记忆]\n");
        var sources = new ArrayList<Source>();
        var seen = new HashSet<String>();
        for (var hit : searchAccountMemories(owner, session, query, topK)) {
            int available = budget - text.length() - 3;
            if (available <= 0) break;
            if (!(hit.get("id") instanceof String id) || !id.matches("[A-Za-z0-9_-]{1,64}") || !seen.add(id)) continue;
            if (!(hit.get("memory") instanceof String rankedText) || rankedText.isBlank()) continue;
            MemoryDtos.Item current;
            try {
                current = getOwned(owner, id);
            } catch (org.springframework.web.server.ResponseStatusException unavailable) {
                if (unavailable.getStatusCode().value() == 404 || unavailable.getStatusCode().value() == 409) continue;
                break;
            }
            String version = contextSourceVersion(current);
            if (version == null || !rankedText.equals(current.memory())) continue;
            int end = Math.min(available, rankedText.length());
            if (end < rankedText.length() && Character.isHighSurrogate(rankedText.charAt(end - 1))) end--;
            if (end == 0) break;
            text.append("- ").append(rankedText, 0, end).append('\n');
            sources.add(new Source("MEMORY", id, version));
        }
        return sources.isEmpty() ? new ReferenceContext("", List.of()) : new ReferenceContext(text.toString(), sources);
    }

    public void assertContextSources(TenantContext owner, List<Source> references) {
        if (!allowed(owner, true)) throw new SecurityException("当前账号已停用记忆读取");
        for (var reference : references) {
            if (!"MEMORY".equals(reference.kind()) || !reference.resourceId().matches("[A-Za-z0-9_-]{1,64}")
                    || reference.version() == null || !reference.version().matches("(?:0|[1-9][0-9]{0,9}):[a-f0-9]{64}")) {
                throw new SecurityException("记忆来源格式无效");
            }
            var current = getOwned(owner, reference.resourceId());
            if (!reference.version().equals(contextSourceVersion(current))) {
                throw new SecurityException("记忆已变化或当前账号不可使用");
            }
        }
    }

    private static String contextSourceVersion(MemoryDtos.Item item) {
        var lifecycle = item.lifecycle();
        if (lifecycle == null || lifecycle.revision() < 0 || !item.id().equals(lifecycle.memoryId())
                || !"ACTIVE".equals(lifecycle.state()) || lifecycle.cleanupState() == null
                || !Set.of("NONE", "READY").contains(lifecycle.cleanupState())) {
            return null;
        }
        try {
            if (lifecycle.expiresAt() != null && !OffsetDateTime.parse(lifecycle.expiresAt()).isAfter(OffsetDateTime.now(ZoneOffset.UTC))) {
                return null;
            }
        } catch (java.time.DateTimeException invalid) {
            return null;
        }
        return lifecycle.revision() + ":" + item.digest();
    }

    private List<Map<String, Object>> searchMemories(Map<String, Object> scope, String query, int topK) {
        if (!enabled) return Collections.emptyList();

        try {
            Map<String, Object> body = new HashMap<>();
            body.putAll(scope);
            body.put("query", query);
            body.put("top_k", topK);

            HttpHeaders headers = bridgeHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);

            ResponseEntity<JsonNode> response = restTemplate().exchange(
                    serviceUrl + "/memories/search",
                    HttpMethod.POST,
                    request,
                    JsonNode.class
            );

            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                JsonNode data = response.getBody().get("data");
                if (data != null && data.isArray()) {
                    List<Map<String, Object>> memories = new ArrayList<>();
                    for (JsonNode item : data) {
                        Map<String, Object> memory = new HashMap<>();
                        memory.put("id", item.path("id").asText(""));
                        memory.put("memory", item.path("memory").asText(""));
                        memory.put("score", item.path("score").asDouble(0));
                        if (item.has("metadata") && !item.get("metadata").isNull()) {
                            memory.put("metadata", objectMapper.convertValue(item.get("metadata"), Map.class));
                        }
                        memories.add(memory);
                    }
                    log.debug("搜索到 {} 条记忆: userId={}", memories.size(), scope.get("user_id"));
                    return memories;
                }
            }
        } catch (Exception e) {
            log.warn("搜索记忆失败 (服务可能未启动): {}", e.getClass().getSimpleName());
        }
        return Collections.emptyList();
    }

    public com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Page listOwned(TenantContext owner, int limit) {
        return listOwned(owner,limit,0);
    }
    public com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Lifecycle changeLifecycle(TenantContext owner,String id,com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.ChangeLifecycle request) {
        var body=new HashMap<String,Object>();body.put("user_id",owner.mem0UserId());body.put("app_id","doorhandlecatch");body.put("memory_id",id);
        body.put("expected_digest",request.expectedDigest());body.put("expected_revision",request.expectedRevision());body.put("state",request.state());body.put("expires_at",request.expiresAt());body.put("auto_delete",request.autoDelete());
        var result=lifecycleDto(ownedRequest("lifecycle",body));
        boolean sameExpiry=result.expiresAt()==null?request.expiresAt()==null:request.expiresAt()!=null&&java.time.OffsetDateTime.parse(result.expiresAt()).toInstant().equals(java.time.OffsetDateTime.parse(request.expiresAt()).toInstant());
        if(!id.equals(result.memoryId())||result.revision()!=request.expectedRevision()+1||!request.state().equals(result.state())||request.autoDelete()!=result.autoDelete()||!sameExpiry)
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"记忆治理回执不匹配，请刷新核对");
        return result;
    }
    public com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Review startReview(TenantContext owner,String id,com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.StartReview request){
        requireCurrentMemoryModel();
        return reviewDto(reviewRequest(owner,"start",Map.of("memory_id",id,"request_id",request.requestId(),"expected_digest",request.expectedDigest(),"expected_revision",request.expectedRevision())),request.requestId());
    }
    public com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Review getReview(TenantContext owner,String id){return reviewDto(reviewRequest(owner,"get",Map.of("request_id",id)),id);}
    public List<com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.ReviewHistory> reviewHistory(TenantContext owner){
        var data=reviewRequest(owner,"list",Map.of());
        try{if(!data.isArray()||data.size()>20)throw new IllegalArgumentException();var rows=new ArrayList<com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.ReviewHistory>();
            for(var row:data){var value=objectMapper.treeToValue(row,com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.ReviewHistory.class);if(value.id()==null||!value.id().matches("[A-Za-z0-9_-]{1,64}"))throw new IllegalArgumentException();rows.add(value);}return rows;
        }catch(Exception error){throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"记忆分析记录暂不可用");}
    }
    public com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Review resolveReview(TenantContext owner,String id,com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.ResolveReview request){
        return reviewDto(reviewRequest(owner,"resolve",Map.of("request_id",id,"decision_id",request.requestId(),"candidate_id",request.candidateId(),"expected_revision",request.expectedRevision(),"choice",request.choice())),id);
    }
    private JsonNode reviewRequest(TenantContext owner,String operation,Map<String,Object> values){
        if(!enabled||bridgeToken==null||bridgeToken.isBlank())throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"记忆分析服务尚未启用");
        var body=new HashMap<String,Object>(values);body.put("user_id",owner.mem0UserId());body.put("app_id","doorhandlecatch");
        try{var response=restTemplate().exchange(serviceUrl+"/memories/reviews/"+operation,HttpMethod.POST,new HttpEntity<>(body,bridgeHeaders()),JsonNode.class);
            if(response.getBody()==null||!Set.of(200,202).contains(response.getStatusCode().value())||response.getBody().path("code").asInt()!=response.getStatusCode().value())throw new IllegalArgumentException();return response.getBody().path("data");
        }catch(org.springframework.web.client.HttpClientErrorException error){if(error.getStatusCode().value()==404)throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"记忆或分析不存在或无权限");if(error.getStatusCode().value()==409)throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"记忆、控制或审阅版本已变化 请重新读取");throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"记忆分析暂不可用 请稍后读取结果");}
        catch(Exception error){throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"记忆分析结果待核对 不会自动重新执行");}
    }
    private com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Review reviewDto(JsonNode data,String id){
        try{var row=objectMapper.treeToValue(data,com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Review.class);
            if(!id.equals(row.id())||row.sourceId()==null||!row.sourceId().matches("[A-Za-z0-9_-]{1,64}")||row.revision()<0||!Set.of("RUNNING","READY","FAILED","INTERRUPTED").contains(row.status())||row.candidates()==null||row.candidates().size()>5||row.decisions()==null||row.decisions().size()>5||!Set.of("PENDING","COMPLETE","UNAVAILABLE").contains(row.judgmentStatus()))throw new IllegalArgumentException();
            if(row.source()!=null&&!row.sourceId().equals(row.source().id()))throw new IllegalArgumentException();
            if(!Set.of("PROVIDER","UNKNOWN").contains(row.usageSource())||row.modelMillis()!=null&&row.modelMillis()<0)throw new IllegalArgumentException();
            for(Integer tokens:new Integer[]{row.inputTokens(),row.outputTokens(),row.totalTokens()})if(tokens!=null&&tokens<0)throw new IllegalArgumentException();
            for(var pair:row.candidates())if(pair.id()==null||!pair.id().matches("[A-Za-z0-9_-]{1,64}")||!Set.of("DUPLICATE","CONFLICT","RELATED","DISTINCT","UNSURE").contains(pair.label())||pair.similarity()==null||!Double.isFinite(pair.similarity())||pair.similarity() < -1||pair.similarity()>1||pair.item()!=null&&!pair.id().equals(pair.item().id()))throw new IllegalArgumentException();
            for(var decision:row.decisions())if(decision.requestId()==null||!decision.requestId().matches("[A-Za-z0-9_-]{1,64}")||decision.candidateId()==null||!decision.candidateId().matches("[A-Za-z0-9_-]{1,64}")||decision.expectedRevision()<1||!Set.of("KEEP_SOURCE","KEEP_CANDIDATE","KEEP_BOTH").contains(decision.choice()))throw new IllegalArgumentException();return row;
        }catch(Exception error){throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"记忆分析返回格式无法核对");}
    }
    public List<com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Lifecycle> lifecycleHistory(TenantContext owner) {
        var data=lifecycleRequest(owner,"list",null);
        if(!data.isArray()||data.size()>50)throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"记忆清理记录暂不可用");
        var rows=new ArrayList<com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Lifecycle>();for(var row:data)rows.add(lifecycleDto(row));return rows;
    }
    public com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.ReceiptPage<com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Lifecycle>
            cleanupReviews(TenantContext owner,String before,int limit){
        var body=new HashMap<String,Object>();body.put("user_id",owner.mem0UserId());body.put("app_id","doorhandlecatch");body.put("limit",limit);
        if(before!=null)body.put("before",before);
        var data=bridgeRequest("/memories/lifecycle/needs-review",body);
        var items=data.path("items");var next=data.path("nextCursor");
        if(!items.isArray()||items.size()>limit||!(next.isNull()||next.isTextual()))throw invalidCleanupPage();
        var rows=new ArrayList<com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Lifecycle>();
        var upper=before;
        for(var item:items){
            var row=lifecycleDto(item);
            if(!"NEEDS_REVIEW".equals(row.cleanupState())||upper!=null&&row.memoryId().compareTo(upper)>=0)throw invalidCleanupPage();
            rows.add(row);upper=row.memoryId();
        }
        var cursor=next.isNull()?null:next.asText();
        if(cursor!=null&&(rows.size()!=limit||!cursor.equals(upper)))throw invalidCleanupPage();
        return new com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.ReceiptPage<>(List.copyOf(rows),cursor);
    }
    private org.springframework.web.server.ResponseStatusException invalidCleanupPage(){
        return new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"记忆清理核对列表暂不可用");
    }
    public com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Lifecycle verifyCleanup(TenantContext owner,String id) {
        var result=lifecycleDto(lifecycleRequest(owner,"verify",id));
        if(!id.equals(result.memoryId()))throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"清理回执不匹配");
        return result;
    }
    private JsonNode lifecycleRequest(TenantContext owner,String operation,String id) {
        var body=new HashMap<String,Object>();body.put("user_id",owner.mem0UserId());body.put("app_id","doorhandlecatch");if(id!=null)body.put("memory_id",id);
        return bridgeRequest("/memories/lifecycle/"+operation,body);
    }
    private com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Lifecycle lifecycleDto(JsonNode data) {
        try {
            var dto=objectMapper.treeToValue(data,com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Lifecycle.class);
            if(dto.memoryId()==null||!dto.memoryId().matches("[A-Za-z0-9_-]{1,64}")||dto.revision()<0||!Set.of("ACTIVE","EXCLUDED").contains(dto.state())||!Set.of("NONE","READY","RUNNING","SUCCEEDED","NEEDS_REVIEW").contains(dto.cleanupState()))throw new IllegalArgumentException();
            return dto;
        }catch(Exception error){throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"记忆治理回执暂不可用，请刷新核对");}
    }
    public com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Page listOwned(TenantContext owner, int limit, int offset) {
        var data = ownedRequest("list", Map.of("user_id", owner.mem0UserId(), "app_id", "doorhandlecatch", "limit", limit,"offset",offset));
        try {
            var page = objectMapper.treeToValue(data, com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Page.class);
            if (page.items() == null || page.items().size() > limit) throw new IllegalArgumentException();
            if (page.hasMore() && (page.nextOffset() == null || page.nextOffset() <= offset || page.nextOffset() > (long)offset + limit)) throw new IllegalArgumentException();
            return page;
        } catch (Exception ignored) { throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "记忆服务返回格式不正确"); }
    }
    public com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Item getOwned(TenantContext owner,String id) {
        var data=ownedRequest("get",Map.of("user_id",owner.mem0UserId(),"app_id","doorhandlecatch","memory_id",id));
        try {
            var item=objectMapper.treeToValue(data,com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos.Item.class);
            if(!id.equals(item.id())||item.memory()==null||item.digest()==null||!item.digest().matches("[a-f0-9]{64}"))throw new IllegalArgumentException();
            return item;
        } catch(Exception error) { throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"记忆服务返回格式不正确"); }
    }
    public void deleteOwned(TenantContext owner, String id, String digest) {
        var data = ownedRequest("delete", Map.of("user_id", owner.mem0UserId(), "app_id", "doorhandlecatch", "memory_id", id, "expected_digest", digest));
        if (!data.path("deleted").asBoolean()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "删除结果待核对，请刷新记忆列表");
    }
    public void updateOwned(TenantContext owner, String id, String digest, String content) {
        var data = ownedRequest("update", Map.of("user_id",owner.mem0UserId(),"app_id","doorhandlecatch","memory_id",id,"expected_digest",digest,"memory",content));
        if (!data.path("updated").asBoolean()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"修改结果待核对，请刷新记忆列表");
    }
    private JsonNode ownedRequest(String operation, Map<String,Object> body) {
        return bridgeRequest("/memories/owned/"+operation,body);
    }
    private JsonNode bridgeRequest(String path, Map<String,Object> body) {
        if (!enabled || bridgeToken == null || bridgeToken.isBlank()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "记忆服务未启用或桥接认证未配置");
        try {
            var response = exchangeBridge(path, new HttpEntity<>(body, bridgeHeaders()));
            if (response.getBody() == null || response.getBody().path("code").asInt() != 200 || !response.getBody().has("data")) throw new IllegalStateException();
            return response.getBody().get("data");
        } catch (org.springframework.web.client.HttpClientErrorException error) {
            int code = error.getStatusCode().value();
            if (code == 404) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND, "记忆不可用");
            if (code == 409) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT, "记忆已变化，请刷新核对后再操作");
            if (code == 422) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST, "记忆操作参数不正确");
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "记忆服务认证或访问暂不可用");
        } catch (Exception error) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "记忆服务暂不可用；操作结果需要刷新核对");
        }
    }
    private static final long[] READ_RETRY_DELAYS_MS = {200L, 600L};
    private ResponseEntity<JsonNode> exchangeBridge(String path, HttpEntity<?> request) {
        var client = restTemplate();
        String url = serviceUrl + path;
        boolean read = path.equals("/memories/owned/list") || path.equals("/memories/owned/get");
        for (int attempt = 0; ; attempt++) {
            try {
                return client.exchange(url, HttpMethod.POST, request, JsonNode.class);
            } catch (HttpServerErrorException error) {
                if (!read || !Set.of(502, 503, 504).contains(error.getStatusCode().value()) || attempt >= READ_RETRY_DELAYS_MS.length) throw error;
            } catch (ResourceAccessException error) {
                if (!read || Thread.currentThread().isInterrupted() || attempt >= READ_RETRY_DELAYS_MS.length) throw error;
            }
            // 只读请求在记忆服务短暂繁忙时退避重试，写入和治理请求不自动重做。
            try { Thread.sleep(READ_RETRY_DELAYS_MS[attempt]); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new ResourceAccessException("记忆读取已中断"); }
        }
    }
    private HttpHeaders bridgeHeaders() {
        var headers = new HttpHeaders(); headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Doorhandle-Memory-Protocol","2");
        if (bridgeToken != null && !bridgeToken.isBlank()) headers.set("X-Doorhandle-Memory-Token", bridgeToken);
        return headers;
    }
    private boolean allowed(TenantContext owner, boolean read) {
        if (!enabled) return false;
        if (preferences == null) return true;
        try { var settings = preferences.get(owner); return read ? settings.readEnabled() : settings.saveEnabled(); }
        catch (RuntimeException error) { log.warn("记忆设置读取失败，已跳过记忆：errorType={}", error.getClass().getSimpleName()); return false; }
    }

    /**
     * 异步添加记忆（不阻塞主流程）
     */
    @Async
    public void addMemoryAsync(TenantContext tenant, String sessionId, String content,
                               Map<String, Object> metadata) {
        addMemory(tenant, sessionId, content, metadata);
    }

    Map<String, Object> buildScope(TenantContext tenant, String sessionId) {
        if (tenant == null || sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("tenant and sessionId are required");
        }
        return Map.of(
                "user_id", tenant.mem0UserId(),
                "app_id", "doorhandlecatch",
                "run_id", sessionId
        );
    }

    private RestTemplate restTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);
        return new RestTemplate(factory);
    }

    /**
     * 将记忆列表格式化为上下文文本
     */
    public String formatMemoriesAsContext(List<Map<String, Object>> memories) {
        if (memories == null || memories.isEmpty()) {
            return "";
        }

        StringBuilder sb = new StringBuilder("[用户历史记忆]\n");
        for (Map<String, Object> memory : memories) {
            String content = (String) memory.get("memory");
            if (content != null && !content.isEmpty()) {
                sb.append("- ").append(content).append("\n");
            }
        }
        return sb.toString();
    }
}
