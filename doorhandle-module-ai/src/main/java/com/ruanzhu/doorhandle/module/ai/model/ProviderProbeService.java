package com.ruanzhu.doorhandle.module.ai.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.module.ai.config.AgentModelProperties;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Supervisor-only CC-Switch-style provider connectivity test and remote model-list discovery.
 * Never returns or logs API keys or raw upstream error bodies.
 */
@Service
@ConditionalOnProperty(prefix = "agentscope.model-config", name = "enabled", havingValue = "true")
public class ProviderProbeService {
    private static final Map<String, String> DEFAULT_GATEWAY_HOSTS = Map.of(
            "dashscope", "dashscope.aliyuncs.com",
            "deepseek", "api.deepseek.com",
            "openai", "api.openai.com",
            "gemini", "generativelanguage.googleapis.com"
    );
    private static final int MAX_MODELS = 120;

    public record ProviderProbeRequest(
            String providerKey,
            String endpointUrl,
            String apiKey,
            String upstreamFormat,
            String authField,
            Boolean fullUrl,
            Long revision) {
        public ProviderProbeRequest(String providerKey, String endpointUrl, String apiKey,
                                    String upstreamFormat, String authField, Boolean fullUrl) {
            this(providerKey, endpointUrl, apiKey, upstreamFormat, authField, fullUrl, null);
        }
        @Override public String toString() { return "ProviderProbeRequest[credentials redacted]"; }
    }

    public record ProviderTestResult(boolean ok, int httpStatus, long latencyMs, int modelCount, String message) {}
    public record ProviderModelsResult(boolean ok, int httpStatus, long latencyMs, List<String> models, String message) {}

    private final ModelConfigurationService configurations;
    private final ObjectMapper json;
    private final HttpClient http;

    public ProviderProbeService(ModelConfigurationService configurations, ObjectMapper json) {
        this.configurations = configurations;
        this.json = json;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public ProviderTestResult testConnectivity(AgentActor actor, ProviderProbeRequest req) {
        var result = fetchModels(actor, req);
        return new ProviderTestResult(result.ok(), result.httpStatus(), result.latencyMs(),
                result.models().size(), result.message());
    }

    public ProviderModelsResult fetchModels(AgentActor actor, ProviderProbeRequest req) {
        if (req == null) throw ModelConfigurationService.fail(400, "缺少供应商检测参数");
        String providerKey = req.providerKey() == null ? "" : req.providerKey().trim().toLowerCase(Locale.ROOT);
        AgentModelProperties.Connection saved = configurations.connectionForProbe(actor, providerKey, req.revision());

        String endpoint = req.endpointUrl() != null && !req.endpointUrl().isBlank()
                ? req.endpointUrl().trim()
                : (saved != null ? saved.getBaseUrl() : null);
        if (endpoint == null || endpoint.isBlank()) {
            throw ModelConfigurationService.fail(400, "请先填写供应商请求地址");
        }
        String providedKey = ModelConfigurationService.sanitizeApiKey(req.apiKey());
        String apiKey = !providedKey.isBlank()
                ? providedKey
                : (saved != null ? ModelConfigurationService.sanitizeApiKey(saved.getApiKey()) : "");
        if (apiKey.isBlank()) {
            throw ModelConfigurationService.fail(400, "请先填写 API Key 或使用已保存凭证");
        }
        if (apiKey.length() > 4096 || apiKey.chars().anyMatch(Character::isISOControl)) {
            throw ModelConfigurationService.fail(400, "API Key 格式无效");
        }

        String format = resolveFormat(providerKey, req.upstreamFormat(), saved);
        String authField = resolveAuthField(format, req.authField(), saved);

        URI baseUri = parseAndValidateEndpoint(providerKey, endpoint);
        URI targetUri = buildModelsUri(providerKey, baseUri, format, Boolean.TRUE.equals(req.fullUrl()));

        HttpRequest.Builder builder = HttpRequest.newBuilder(targetUri)
                .timeout(Duration.ofSeconds(12))
                .header("Accept", "application/json")
                .GET();
        if ("X_GOOG_API_KEY".equals(authField)) {
            builder.header("x-goog-api-key", apiKey);
        } else if ("X_API_KEY".equals(authField)) {
            builder.header("x-api-key", apiKey);
        } else {
            builder.header("Authorization", "Bearer " + apiKey);
        }

        long startNs = System.nanoTime();
        try {
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            long latencyMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            int code = response.statusCode();
            if (code >= 200 && code < 300) {
                List<String> models = extractModelIds(response.body(), format);
                String msg = models.isEmpty()
                        ? "连接成功，但接口未返回模型列表（可手动填写模型名）"
                        : "连接正常，发现 " + models.size() + " 个模型";
                return new ProviderModelsResult(true, code, latencyMs, models, msg);
            }
            String reason = switch (code) {
                case 401, 403 -> "鉴权失败（HTTP " + code + "）：上游拒绝了该 API Key。请确认 Key 来源与当前请求地址匹配（例如百炼 Key 需填在「阿里云百炼」下）、Key 未过期且认证字段正确";
                case 404 -> "模型列表端点不存在（HTTP 404），请检查请求地址或上游格式";
                case 429 -> "请求触发限流（HTTP 429），接口地址可达但当前额度受限";
                default -> "上游返回 HTTP " + code + "，请核对地址与协议";
            };
            return new ProviderModelsResult(false, code, latencyMs, List.of(), reason);
        } catch (Exception error) {
            long latencyMs = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            return new ProviderModelsResult(false, 0, latencyMs, List.of(), "连接超时或网络不可达，请检查请求地址与网络出口");
        }
    }

    private URI parseAndValidateEndpoint(String providerKey, String raw) {
        if (raw.length() > 512) throw ModelConfigurationService.fail(400, "请求地址长度超出限制");
        URI uri;
        try {
            uri = URI.create(raw);
        } catch (IllegalArgumentException invalid) {
            throw ModelConfigurationService.fail(400, "请求地址格式无效");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) || uri.getHost() == null || uri.getHost().isBlank()
                || uri.getUserInfo() != null || uri.getFragment() != null) {
            throw ModelConfigurationService.fail(400, "测速与拉取模型仅支持合法 HTTPS 请求地址");
        }
        String gatewayBase = configurations.deployedGatewayBaseUrl();
        String defaultHost = DEFAULT_GATEWAY_HOSTS.get(providerKey);
        boolean routedViaGateway = gatewayBase != null && !gatewayBase.isBlank()
                && defaultHost != null && defaultHost.equalsIgnoreCase(uri.getHost());
        if (!routedViaGateway) {
            assertPublicHost(uri.getHost());
        }
        return uri;
    }

    private void assertPublicHost(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(lower) || lower.endsWith(".local") || lower.endsWith(".internal") || lower.endsWith(".localhost")) {
            throw ModelConfigurationService.fail(400, "不允许探测本地或内网地址");
        }
        try {
            InetAddress[] addresses = InetAddress.getAllByName(host);
            if (addresses.length == 0) throw ModelConfigurationService.fail(400, "无法解析目标主机地址");
            for (InetAddress addr : addresses) {
                if (addr.isAnyLocalAddress() || addr.isLoopbackAddress() || addr.isLinkLocalAddress()
                        || addr.isSiteLocalAddress() || addr.isMulticastAddress()) {
                    throw ModelConfigurationService.fail(400, "不允许探测本地或内网 IP 地址");
                }
            }
        } catch (org.springframework.web.server.ResponseStatusException rejected) {
            throw rejected;
        } catch (Exception dnsError) {
            throw ModelConfigurationService.fail(400, "无法解析目标主机域名");
        }
    }

    private URI buildModelsUri(String providerKey, URI baseUri, String format, boolean fullUrl) {
        String effectiveBase = baseUri.toString();
        String gatewayBase = configurations.deployedGatewayBaseUrl();
        String defaultHost = DEFAULT_GATEWAY_HOSTS.get(providerKey);
        if (gatewayBase != null && !gatewayBase.isBlank()
                && defaultHost != null && defaultHost.equalsIgnoreCase(baseUri.getHost())) {
            effectiveBase = gatewayBase.replaceAll("/$", "") + "/llm/" + providerKey + (baseUri.getRawPath() == null ? "" : baseUri.getRawPath());
        }
        String trimmed = effectiveBase.replaceAll("/+$", "");
        if ("GEMINI_NATIVE".equals(format)) {
            if (trimmed.endsWith("/v1beta/models")) return URI.create(trimmed);
            if (trimmed.endsWith("/v1beta")) return URI.create(trimmed + "/models");
            return URI.create(trimmed + "/v1beta/models");
        }
        if (fullUrl) {
            trimmed = trimmed.replaceAll("/(chat/completions|responses)$", "");
        }
        if (trimmed.endsWith("/models")) return URI.create(trimmed);
        return URI.create(trimmed + "/models");
    }

    private List<String> extractModelIds(String body, String format) {
        if (body == null || body.isBlank()) return List.of();
        try {
            JsonNode root = json.readTree(body);
            var ids = new LinkedHashSet<String>();
            if ("GEMINI_NATIVE".equals(format) && root.path("models").isArray()) {
                for (JsonNode item : root.path("models")) {
                    String raw = item.path("name").asText("");
                    if (raw.startsWith("models/")) raw = raw.substring("models/".length());
                    if (isSafeModelName(raw)) ids.add(raw);
                    if (ids.size() >= MAX_MODELS) break;
                }
            }
            if (root.path("data").isArray()) {
                for (JsonNode item : root.path("data")) {
                    String raw = item.path("id").asText("");
                    if (isSafeModelName(raw)) ids.add(raw);
                    if (ids.size() >= MAX_MODELS) break;
                }
            }
            var sorted = new ArrayList<>(ids);
            sorted.sort(String::compareToIgnoreCase);
            return List.copyOf(sorted);
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private static boolean isSafeModelName(String name) {
        return name != null && name.matches("[A-Za-z0-9][A-Za-z0-9._/\\-]{0,127}");
    }

    private static String resolveFormat(String providerKey, String requested, AgentModelProperties.Connection saved) {
        if (requested != null && !requested.isBlank()) return requested.trim().toUpperCase(Locale.ROOT);
        if (saved != null && saved.getUpstreamFormat() != null && !saved.getUpstreamFormat().isBlank()) {
            return saved.getUpstreamFormat().trim().toUpperCase(Locale.ROOT);
        }
        return switch (providerKey) {
            case "gemini" -> "GEMINI_NATIVE";
            case "openai" -> "OPENAI_RESPONSES";
            case "dashscope" -> "DASHSCOPE_COMPATIBLE";
            default -> "OPENAI_CHAT_COMPLETIONS";
        };
    }

    private static String resolveAuthField(String format, String requested, AgentModelProperties.Connection saved) {
        if (requested != null && !requested.isBlank()) return requested.trim().toUpperCase(Locale.ROOT);
        if (saved != null && saved.getAuthField() != null && !saved.getAuthField().isBlank()) {
            return saved.getAuthField().trim().toUpperCase(Locale.ROOT);
        }
        return "GEMINI_NATIVE".equals(format) ? "X_GOOG_API_KEY" : "BEARER";
    }
}
