package com.ruanzhu.doorhandle.module.ai.model;

import com.ruanzhu.doorhandle.module.ai.config.AgentModelProperties;
import com.ruanzhu.doorhandle.module.ai.config.AgentScopeProperties;
import io.agentscope.core.model.*;
import io.agentscope.core.model.transport.ProxyConfig;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import io.agentscope.extensions.model.gemini.GeminiChatModel;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import io.agentscope.extensions.model.openaiofficial.OpenAIResponsesIoBridge;
import io.github.resilience4j.bulkhead.Bulkhead;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/** Explicit Spring credential binding; no JVM environment or shared registry mutation. */
public class AgentModelService implements AutoCloseable {
    private final AgentModelProperties connections;
    private final AgentScopeProperties agent;
    private final Bulkhead providerSlots;
    private final Map<String, Model> models = new ConcurrentHashMap<>();
    private final Map<String, ModelCircuit> health = new ConcurrentHashMap<>();
    private boolean closed;
    private ModelConfigurationService configurations;
    private ModelUsageRecorder recorder;
    public void setUsageRecorder(ModelUsageRecorder value){recorder=value;}
    private static final int MAX_CACHED_VERSIONS = 16;
    private final Map<Long, VersionClient> versions = new java.util.LinkedHashMap<>(16, .75f, true);
    private final List<AutoCloseable> ownedResources = new ArrayList<>();
    private static final class VersionClient {
        final AgentModelService client;
        int activeStreams;
        VersionClient(AgentModelService client) { this.client = client; }
    }
    private java.util.function.Consumer<String> configurationGuard=id->{};
    private org.springframework.data.redis.core.StringRedisTemplate circuitRedis;
    private long circuitRevision;
    public void setCircuitRedis(org.springframework.data.redis.core.StringRedisTemplate value){circuitRedis=value;}
    public void setConfigurations(ModelConfigurationService value){configurations=value;}
    public String currentDefault(){return configurations==null?agent.getModel():configurations.active().defaultModel();}
    public record RunModel(String id, long version) {}
    public RunModel snapshot(String preference) {
        if (configurations != null) {
            var active = configurations.active();
            String id = preference.isEmpty() ? active.defaultModel() : preference;
            configurations.assertUsable(active.version(), id);
            return new RunModel(id, active.version());
        }
        String id = preference.isEmpty() ? agent.getModel() : preference;
        if (entries().stream().noneMatch(entry -> entry.configured() && entry.id().equals(id)))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "任务首选模型已不可用，请重新选择");
        return new RunModel(id, 0);
    }
    public Model resolveAt(String id,long revision){
        if(configurations==null)return resolve(id);
        long version=revision==0?configurations.active().version():revision;
        configurations.assertUsable(version,id);
        return new Model(){
            public String getModelName(){return id;}
            public reactor.core.publisher.Flux<ChatResponse> stream(List<io.agentscope.core.message.Msg> input,List<ToolSchema> tools,GenerateOptions options){
                return reactor.core.publisher.Flux.using(() -> lease(version), holder -> {
                    configurations.assertUsable(version,id);
                    return holder.client.resolve(id).stream(input,tools,options);
                }, AgentModelService.this::release);
            }
            public int getContextWindowSize(){return metadata(version,id).getContextWindowSize();}
            public boolean supportsNativeStructuredOutput(){return metadata(version,id).supportsNativeStructuredOutput();}
            public boolean supportsNativeStructuredOutputWithTools(){return metadata(version,id).supportsNativeStructuredOutputWithTools();}
        };
    }
    private synchronized AgentModelService versionClient(long revision){
        if(closed)throw new IllegalStateException("模型服务已关闭");
        var existing = versions.get(revision);
        if(existing != null) return existing.client;
        if(versions.size() >= MAX_CACHED_VERSIONS){
            var iterator = versions.entrySet().iterator();
            boolean evicted = false;
            while(iterator.hasNext()){
                var candidate = iterator.next().getValue();
                if(candidate.activeStreams == 0){ iterator.remove(); candidate.client.close(); evicted = true; break; }
            }
            if(!evicted)throw new IllegalStateException("模型版本执行资源已满，请稍后重试");
        }
        var snapshot=configurations.runtime(revision);var settings=new AgentScopeProperties();settings.setModel(snapshot.document().defaultModel());
        var runtime = deploymentTransport(snapshot.properties(), connections);
        runtime.setFallbackModels(snapshot.document().fallbackModels());
        runtime.setAdditionalFallbackModels(List.of());
        runtime.setFallbackEnabled(snapshot.document().fallbackEnabled() && !snapshot.document().fallbackModels().isEmpty());
        var thinkingByModel = new java.util.LinkedHashMap<String, ModelThinkingPolicy>();
        for (var opt : snapshot.document().models()) {
            if (opt.thinking() != null) {
                var norm = opt.thinking().normalized();
                if (norm != null) thinkingByModel.put(opt.id(), norm);
            }
        }
        runtime.setModelThinking(thinkingByModel);
        var client=new AgentModelService(runtime,settings,providerSlots);
        client.recorder=recorder;
        if(circuitRedis==null)throw new RedisModelCircuit.Unavailable();
        client.circuitRedis=circuitRedis;client.circuitRevision=revision;
        client.configurationGuard=id->configurations.assertUsable(revision,id);
        versions.put(revision,new VersionClient(client));
        return client;
    }
    /** Pinned tasks keep their provider credentials but obey the current network and fallback policy. */
    static AgentModelProperties deploymentTransport(AgentModelProperties frozen,AgentModelProperties deployment){
        var copy=new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules()
                .convertValue(frozen,AgentModelProperties.class);
        // Empty values intentionally clear a proxy/gateway from an older deployment.
        // Never mutate the decrypted snapshot or inherit another deployment's API keys.
        copy.setGatewayBaseUrl(deployment.getGatewayBaseUrl());
        copy.setProxyUrl(deployment.getProxyUrl());
        copy.setMaxConcurrentCalls(deployment.getMaxConcurrentCalls());
        copy.setFreeTierFallbackOnly(deployment.isFreeTierFallbackOnly());
        return copy;
    }
    private synchronized VersionClient lease(long revision){versionClient(revision);var holder=versions.get(revision);holder.activeStreams++;return holder;}
    private synchronized void release(VersionClient holder){holder.activeStreams--;}
    private synchronized Model metadata(long revision,String id){return versionClient(revision).resolve(id);}
    private Model guarded(String id,Model delegate){
        if(delegate instanceof AutoCloseable resource)ownedResources.add(resource);
        return new Model(){
            public String getModelName(){return delegate.getModelName();}
            public int getContextWindowSize(){return delegate.getContextWindowSize();}
            public boolean supportsNativeStructuredOutput(){return delegate.supportsNativeStructuredOutput();}
            public boolean supportsNativeStructuredOutputWithTools(){return delegate.supportsNativeStructuredOutputWithTools();}
            public reactor.core.publisher.Flux<ChatResponse> stream(List<io.agentscope.core.message.Msg> input,List<ToolSchema> tools,GenerateOptions options){return reactor.core.publisher.Flux.defer(()->{configurationGuard.accept(id);return delegate.stream(input,tools,options);});}
        };
    }

    public AgentModelService(AgentModelProperties connections, AgentScopeProperties agent) {
        this(connections,agent,ManagedAgentModel.providerBulkhead(connections.getMaxConcurrentCalls()));
    }

    private AgentModelService(AgentModelProperties connections,AgentScopeProperties agent,Bulkhead providerSlots) {
        this.connections = connections;
        this.agent = agent;
        this.providerSlots = providerSlots;
        positive(connections.getTimeout()); positive(connections.getFirstTokenTimeout());
        positive(connections.getCircuitCooldown()); positive(connections.getQuotaCooldown());
        if (connections.getFirstTokenTimeout().compareTo(connections.getTimeout()) > 0)
            throw new IllegalArgumentException("首字超时不能超过模型总超时");
        if (connections.getFailureThreshold() < 1 || connections.getMaxRetries() < 0 || connections.getMaxRetries() > 3)
            throw new IllegalArgumentException("模型重试或熔断阈值不正确");
    }

    public synchronized Model resolve(String id) {
        if(configurations!=null)return resolveAt(id,configurations.active().version());
        if (closed) throw new IllegalStateException("模型服务已关闭");
        var ids = new ArrayList<String>();
        ids.add(id);
        if (connections.isFallbackEnabled()) {
            ids.addAll(eligibleFallbacks(id, fallbackIds()));
        }
        var candidates = new ArrayList<ManagedAgentModel.Candidate>();
        for (String modelId : ids) {
            var entry = entries().stream().filter(info -> info.id().equals(modelId)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("未登记的模型 ID"));
            candidates.add(new ManagedAgentModel.Candidate(modelId, entry.provider(), models.computeIfAbsent(modelId, key->guarded(key,create(key))),
                    health.computeIfAbsent(modelId, this::circuit), transientRetries(entry.provider())));
        }
        var primaryConfig = connection(candidates.get(0).provider());
        return new ManagedAgentModel(candidates, GenerateOptions.builder()
                .maxTokens(connections.getMaxOutputTokens()).executionConfig(execution(primaryConfig)).build(), connections,
                connections.isFallbackEnabled() || circuitRedis != null,providerSlots).recorder(recorder);
    }
    private ModelCircuit circuit(String id){return circuitRedis==null?new ModelCircuit(connections.getFailureThreshold(),connections.getCircuitCooldown(),connections.getQuotaCooldown()):new RedisModelCircuit(circuitRedis,circuitRevision,id,connections.getFailureThreshold(),connections.getCircuitCooldown(),connections.getQuotaCooldown(),connections.getTimeout());}

    private static void positive(Duration value) {
        if (value == null || value.isNegative() || value.isZero() || value.compareTo(Duration.ofHours(1)) > 0)
            throw new IllegalArgumentException("模型超时和冷却时间必须在 0 到 1 小时之间");
    }
    List<String> fallbackIds() {
        var list = connections.getFallbackModels();
        if (list == null || list.isEmpty()) list = List.of(connections.getFallbackModel());
        list = new ArrayList<>(list);
        if (connections.getAdditionalFallbackModels() != null) list.addAll(connections.getAdditionalFallbackModels());
        if (list.stream().anyMatch(id -> id == null || id.isBlank())) throw new IllegalArgumentException("备用模型 ID 不能为空");
        return List.copyOf(new LinkedHashSet<>(list));
    }

    private List<String> eligibleFallbacks(String primary, List<String> configured) {
        boolean freeOnly = connections.isFreeTierFallbackOnly() || GeminiFreeTier.shared(primary);
        return configured.stream().filter(id -> !id.equals(primary))
                .filter(id -> !freeOnly || GeminiFreeTier.shared(id)).distinct().toList();
    }

    private int transientRetries(String provider) {
        var config = connection(provider);
        return config != null && "TRANSIENT_RETRY".equalsIgnoreCase(config.getRetryPolicy()) ? 2 : 0;
    }

    private ExecutionConfig execution() {
        return execution(null);
    }

    private ExecutionConfig execution(AgentModelProperties.Connection config) {
        // Every paid attempt must have its own durable quota admission; hidden SDK retries cannot share one receipt.
        boolean disableRetry = config != null && "NONE".equalsIgnoreCase(config.getRetryPolicy());
        int attempts = disableRetry || recorder != null || connections.isFallbackEnabled()
                ? 1 : connections.getMaxRetries() + 1;
        return ExecutionConfig.builder().timeout(connections.getTimeout())
                .maxAttempts(attempts).build();
    }

    private ProxyConfig proxy() {
        if (gatewayEnabled()) return null;
        if (connections.getProxyUrl() == null || connections.getProxyUrl().isBlank()) return null;
        URI uri = URI.create(connections.getProxyUrl());
        if (uri.getHost() == null || uri.getPort() < 1 || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null
                || !(uri.getPath().isEmpty() || uri.getPath().equals("/"))) throw new IllegalArgumentException("模型代理地址格式不正确");
        return switch (uri.getScheme()) {
            case "http" -> ProxyConfig.http(uri.getHost(), uri.getPort());
            case "socks5" -> ProxyConfig.socks5(uri.getHost(), uri.getPort());
            default -> throw new IllegalArgumentException("模型代理仅支持 HTTP 或 SOCKS5");
        };
    }

    Model memoryProbeModel(String id) {
        if (!id.startsWith("gemini:")) return resolve(id);
        var gemini = connections.getGemini();
        // Mem0 uses Google's OpenAI-compatible extraction endpoint, through the same gateway as chat.
        String base = effectiveBaseUrl("gemini", URI.create(gemini.getBaseUrl()));
        return OpenAIChatModel.builder().apiKey(gemini.getApiKey()).baseUrl(base)
                .endpointPath("/v1beta/openai/chat/completions")
                .modelName(gemini.getModel()).stream(false).proxy(proxy())
                .generateOptions(GenerateOptions.builder().executionConfig(execution()).build()).build();
    }

    private Model create(String id) {
        var entry = entries().stream().filter(e -> e.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未登记的模型 ID"));
        var config = connection(entry.provider());
        if (!hasKey(config)) throw new IllegalStateException("模型凭证尚未配置：" + entry.provider());
        URI base = URI.create(config.getBaseUrl());
        if (!("https".equals(base.getScheme()) || "http".equals(base.getScheme())) || base.getHost() == null
                || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null) {
            throw new IllegalArgumentException("模型基础地址格式不正确");
        }
        String baseUrl = effectiveBaseUrl(entry.provider(), base);
        var execution = execution(config);
        ModelThinkingPolicy thinking = thinkingPolicy(id);
        String format = resolveUpstreamFormat(entry.provider(), config, base);
        if ("OPENAI_RESPONSES".equals(format)) {
            Map<String, String> headers = connections.getActorAuthorization() == null
                    || connections.getActorAuthorization().isBlank() ? Map.of()
                    : Map.of("x-openai-actor-authorization", connections.getActorAuthorization());
            var optBuilder = GenerateOptions.builder()
                    .maxTokens(connections.getMaxOutputTokens()).executionConfig(execution)
                    .additionalBodyParam("store", connections.isStore());
            if (thinking != null) thinking.applyToOpenAiResponsesOptions(optBuilder);
            return OpenAIResponsesIoBridge.create(config.getApiKey(), baseUrl, entry.model(), proxy(), headers, optBuilder.build());
        }
        if ("GEMINI_NATIVE".equals(format)) {
            var options = GenerateOptions.builder().maxTokens(connections.getMaxOutputTokens())
                    .executionConfig(execution).build();
            var builder = GeminiChatModel.builder().apiKey(config.getApiKey()).vertexAI(false)
                    .modelName(entry.model()).baseUrl(baseUrl).streamEnabled(true).defaultOptions(options)
                    .formatter(new GeminiHistoryFormatter(entry.model(), thinking))
                    .httpOptions(HttpOptions.builder().apiVersion("v1beta")
                            .timeout(Math.toIntExact(connections.getTimeout().toMillis()))
                            .retryOptions(HttpRetryOptions.builder().attempts(1)).build());
            if (proxy() != null) builder.proxy(proxy());
            var client = builder.build();
            ownedResources.add(client::close);
            return client;
        }
        if ("OPENAI_CHAT_COMPLETIONS".equals(format) || "DASHSCOPE_COMPATIBLE".equals(format)) {
            var optBuilder = GenerateOptions.builder()
                    .maxTokens(connections.getMaxOutputTokens()).executionConfig(execution);
            if (thinking != null && !thinking.isAuto()) {
                thinking.applyToOpenAiChatOptions(optBuilder, entry.provider(), entry.model());
            } else if ("DASHSCOPE_COMPATIBLE".equals(format) && entry.model().startsWith("qwen3.")) {
                // Qwen 混合思考模型在非思考模式下兼容强制工具选择及非流式摘要调用。
                optBuilder.additionalBodyParam("enable_thinking", false);
            }
            if ("X_API_KEY".equalsIgnoreCase(config.getAuthField())) {
                optBuilder.additionalHeader("x-api-key", config.getApiKey());
            }
            var chatBuilder = OpenAIChatModel.builder().apiKey(config.getApiKey())
                    .modelName(entry.model()).stream(true).proxy(proxy()).generateOptions(optBuilder.build());
            if (Boolean.TRUE.equals(config.getFullUrl())) {
                URI full = URI.create(baseUrl);
                String origin = full.getScheme() + "://" + full.getHost() + (full.getPort() > 0 ? ":" + full.getPort() : "");
                String path = full.getRawPath();
                chatBuilder.baseUrl(origin);
                if (path != null && !path.isBlank()) chatBuilder.endpointPath(path);
            } else {
                chatBuilder.baseUrl(baseUrl);
            }
            return chatBuilder.build();
        }
        var options = GenerateOptions.builder().maxTokens(connections.getMaxOutputTokens())
                .executionConfig(execution).build();
        boolean enableThinking = thinking != null && thinking.resolveDeepSeekThinking(false);
        var context = ModelCreationContext.builder().apiKey(config.getApiKey())
                .baseUrl(baseUrl).stream(true).enableThinking(enableThinking)
                .cachePolicy(CachePolicy.DISABLED).component(GenerateOptions.class, options);
        if (proxy() != null) context.component(ProxyConfig.class, proxy());
        return ModelRegistry.resolve(id, context.build());
    }

    private ModelThinkingPolicy thinkingPolicy(String modelId) {
        var map = connections.getModelThinking();
        if (map == null || map.isEmpty()) return null;
        return map.get(modelId);
    }

    static String resolveUpstreamFormat(String provider, AgentModelProperties.Connection config, URI base) {
        String configured = config.getUpstreamFormat();
        if (configured != null && !configured.isBlank()) {
            return configured.trim().toUpperCase(java.util.Locale.ROOT);
        }
        if ("openai".equals(provider)) return "OPENAI_RESPONSES";
        if ("gemini".equals(provider)) return "GEMINI_NATIVE";
        if ("dashscope".equals(provider)) {
            return base != null && base.getPath() != null && base.getPath().contains("compatible-mode")
                    ? "DASHSCOPE_COMPATIBLE" : "DASHSCOPE_NATIVE";
        }
        if ("deepseek".equals(provider)) return "DEEPSEEK_NATIVE";
        return "OPENAI_CHAT_COMPLETIONS";
    }

    private static final Map<String, String> DEFAULT_GATEWAY_HOSTS = Map.of(
            "dashscope", "dashscope.aliyuncs.com",
            "deepseek", "api.deepseek.com",
            "openai", "api.openai.com",
            "gemini", "generativelanguage.googleapis.com"
    );

    private boolean gatewayEnabled() { return connections.getGatewayBaseUrl() != null && !connections.getGatewayBaseUrl().isBlank(); }
    String effectiveBaseUrl(String provider, URI original) {
        if (!gatewayEnabled()) return original.toString();
        String expectedHost = DEFAULT_GATEWAY_HOSTS.get(provider);
        if (expectedHost == null || original.getHost() == null || !expectedHost.equalsIgnoreCase(original.getHost())) {
            return original.toString();
        }
        URI gateway = URI.create(connections.getGatewayBaseUrl());
        if (!("http".equals(gateway.getScheme()) || "https".equals(gateway.getScheme())) || gateway.getHost() == null
                || gateway.getUserInfo() != null || gateway.getQuery() != null || gateway.getFragment() != null
                || !(gateway.getPath().isEmpty() || gateway.getPath().equals("/")))
            throw new IllegalArgumentException("AI 网关地址格式不正确");
        return gateway.toString().replaceAll("/$", "") + "/llm/" + provider + original.getRawPath();
    }
    private AgentModelProperties.Connection connection(String provider) {
        return switch (provider) {
            case "dashscope" -> connections.getDashscope();
            case "deepseek" -> connections.getDeepseek();
            case "openai" -> connections.getOpenai();
            case "gemini" -> connections.getGemini();
            default -> {
                var custom = connections.getCustomProviders() == null ? null : connections.getCustomProviders().get(provider);
                if (custom == null) throw new IllegalArgumentException("未知模型供应商");
                yield custom;
            }
        };
    }
    private static boolean hasKey(AgentModelProperties.Connection c) { return c != null && c.getApiKey() != null && !c.getApiKey().isBlank(); }
    @Override public synchronized void close() {
        if (closed) return;
        closed=true;
        try {
            for (AutoCloseable resource:ownedResources)try{resource.close();}catch(Exception ignored){/* Never log provider exception bodies. */}
        } finally { ownedResources.clear();models.clear();versions.values().forEach(holder->holder.client.close());versions.clear(); }
    }
    public List<ModelInfo> entries() {
        if(configurations!=null){var active=configurations.active();var enabled=configurations.enabledIds(active.version());return versionClient(active.version()).entries().stream().map(info->new ModelInfo(info.id(),info.provider(),info.model(),info.protocol(),info.configured()&&enabled.contains(info.id()),info.id().equals(active.defaultModel()),info.healthState(),info.lastFailure(),info.retryAfterSeconds())).toList();}
        var result = new ArrayList<ModelInfo>();
        register(result, "dashscope", "dashscope:", connections.getDashscope(),
                protocolFor("dashscope", connections.getDashscope()));
        register(result, "deepseek", "deepseek:", connections.getDeepseek(),
                protocolFor("deepseek", connections.getDeepseek()));
        register(result, "openai", "openai-official:", connections.getOpenai(),
                protocolFor("openai", connections.getOpenai()));
        if (hasKey(connections.getGemini()))
            register(result, "gemini", "gemini:", connections.getGemini(),
                    protocolFor("gemini", connections.getGemini()));
        if (connections.getCustomProviders() != null) {
            for (var item : connections.getCustomProviders().entrySet()) {
                String providerKey = item.getKey();
                var conn = item.getValue();
                if (conn == null || conn.getModel() == null || conn.getModel().isBlank()) continue;
                register(result, providerKey, providerKey + ":", conn, protocolFor(providerKey, conn));
            }
        }
        return List.copyOf(result);
    }
    private static String protocolFor(String provider, AgentModelProperties.Connection c) {
        URI base = null;
        try { if (c != null && c.getBaseUrl() != null && !c.getBaseUrl().isBlank()) base = URI.create(c.getBaseUrl()); }
        catch (Exception ignored) { }
        return switch (resolveUpstreamFormat(provider, c == null ? new AgentModelProperties.Connection() : c, base)) {
            case "OPENAI_RESPONSES" -> "RESPONSES";
            case "GEMINI_NATIVE" -> "GENERATE_CONTENT";
            case "DASHSCOPE_NATIVE" -> "DASHSCOPE";
            default -> "CHAT_COMPLETIONS";
        };
    }
    private void register(List<ModelInfo> result, String provider, String prefix,
                          AgentModelProperties.Connection c, String protocol) {
        var names = new LinkedHashSet<String>();
        names.add(c.getModel());
        if (c.getAdditionalModels() != null) names.addAll(c.getAdditionalModels());
        if (names.size() > 16 || names.stream().anyMatch(name -> name == null
                || !name.matches("[A-Za-z0-9][A-Za-z0-9._/\\-]{0,127}")))
            throw new IllegalArgumentException("每个供应商最多登记 16 个合法模型名称");
        for (String name : names) result.add(info(provider, prefix, c, protocol, name));
    }
    private ModelInfo info(String provider, String prefix, AgentModelProperties.Connection c, String protocol, String model) {
        String id = prefix + model;
        var circuit = circuitRedis==null?health.get(id):health.computeIfAbsent(id,this::circuit);
        var state = circuit == null ? new ModelCircuit.Health("CLOSED", null, 0) : circuit.health();
        return new ModelInfo(id, provider, model, protocol, hasKey(c), id.equals(agent.getModel()),
                state.state(), state.lastFailure(), state.retryAfterSeconds());
    }
    public Catalog catalog() {
        if (configurations != null) {
            var active = configurations.active();
            var doc = configurations.runtime(active.version()).document();
            return catalog(active.defaultModel(), doc.fallbackEnabled(), doc.fallbackModels(), doc.firstTokenTimeoutMs(), active.version());
        }
        boolean enabled = connections.isFallbackEnabled();
        return catalog(agent.getModel(), enabled, enabled ? fallbackIds() : List.of(), connections.getFirstTokenTimeout().toMillis(), 0);
    }

    private Catalog catalog(String primary, boolean enabled, List<String> ordered, long timeout, long version) {
        List<String> fallback = enabled ? eligibleFallbacks(primary, ordered) : List.of();
        return new Catalog(primary, enabled, fallback.isEmpty() ? null : fallback.get(0), fallback, timeout,
                entries(), version, connections.isFreeTierFallbackOnly());
    }
    public record ModelInfo(String id, String provider, String model, String protocol, boolean configured, boolean selected,
                            String healthState, String lastFailure, long retryAfterSeconds) {
        public boolean isSharedFreeTier() { return GeminiFreeTier.shared(id); }
    }
    public record Catalog(String selectedModel, boolean fallbackEnabled, String fallbackModel, List<String> fallbackModels,
                          long firstTokenTimeoutMs, List<ModelInfo> models, long configVersion, boolean freeTierFallbackOnly) {
        public Catalog(String selectedModel,boolean fallbackEnabled,String fallbackModel,List<String> fallbackModels,long firstTokenTimeoutMs,List<ModelInfo> models){this(selectedModel,fallbackEnabled,fallbackModel,fallbackModels,firstTokenTimeoutMs,models,0,false);}
    }
}
