package com.ruanzhu.doorhandle.module.ai.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.ruanzhu.doorhandle.module.ai.config.AgentModelProperties;
import com.ruanzhu.doorhandle.module.ai.config.AgentScopeProperties;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ThinkingBlock;
import io.agentscope.core.message.ToolResultMessage;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.model.GenerateOptions;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GeminiModelTest {
    @Test void onlyTheThreeNamedModelsShareStaffAccessAndSerializeThatPolicy() {
        var json = new ObjectMapper();
        for (String name : List.of("gemini-4-hydrogen", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-4-carbon")) {
            String id = "gemini:" + name;
            boolean shared = !name.equals("gemini-4-carbon");
            assertThat(GeminiFreeTier.shared(id)).isEqualTo(shared);
            var employee = new PersonalModelQuotaService.MineModel(id, "gemini", name, true, false,
                    null, 0, 0, null, null, null, null);
            var catalog = new AgentModelService.ModelInfo(id, "gemini", name, "GENERATE_CONTENT", true,
                    false, "CLOSED", null, 0);
            assertThat(json.valueToTree(employee).required("sharedFreeTier").asBoolean()).isEqualTo(shared);
            assertThat(json.valueToTree(catalog).required("sharedFreeTier").asBoolean()).isEqualTo(shared);
            assertThat(GeminiFreeTier.shared("openai-official:" + name)).isFalse();
        }
    }

    @Test void sharedModelFailureCannotSwitchToAPaidCandidate() throws Exception {
        var paidCalls = new AtomicInteger();
        var gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/llm/gemini/", exchange -> {
            byte[] error = "{\"error\":{\"code\":503,\"message\":\"Unavailable\",\"status\":\"UNAVAILABLE\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(503, error.length);
            exchange.getResponseBody().write(error);
            exchange.close();
        });
        gateway.createContext("/llm/openai/", exchange -> {
            paidCalls.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        gateway.start();
        var props = new AgentModelProperties();
        props.getOpenai().setApiKey("fixture-primary");
        props.getGemini().setApiKey("fixture-google");
        props.setGatewayBaseUrl("http://127.0.0.1:" + gateway.getAddress().getPort());
        props.setFallbackEnabled(true);
        props.setFallbackModels(List.of("openai-official:" + props.getOpenai().getModel()));
        try (var models = new AgentModelService(props, new AgentScopeProperties())) {
            var shared = models.resolve("gemini:" + props.getGemini().getModel());
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> shared.stream(List.of(new UserMessage("Hello")),
                    List.of(), GenerateOptions.builder().build()).blockLast(Duration.ofSeconds(10)))
                    .isInstanceOf(RuntimeException.class);
            assertThat(paidCalls).hasValue(0);
        } finally {
            gateway.stop(0);
        }
    }

    @Test void nativeFallbackResumesToolHistoryThroughGatewayWithOwnCredential() throws Exception {
        ObjectMapper json = new ObjectMapper();
        var bodies = new CopyOnWriteArrayList<JsonNode>();
        var paths = new CopyOnWriteArrayList<String>();
        var googleKeys = new CopyOnWriteArrayList<String>();
        var primaryCalls = new AtomicInteger();
        var gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/llm/openai/v1/responses", exchange -> {
            primaryCalls.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        gateway.createContext("/llm/gemini/", exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            googleKeys.add(String.valueOf(exchange.getRequestHeaders().getFirst("x-goog-api-key")));
            bodies.add(json.readTree(exchange.getRequestBody()));
            byte[] data = "data: {\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"ready\"}]},\"finishReason\":\"STOP\"}]}\n\n".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, data.length);
            exchange.getResponseBody().write(data);
            exchange.close();
        });
        gateway.start();
        var props = new AgentModelProperties();
        props.getOpenai().setApiKey("fixture-primary");
        props.getGemini().setApiKey("fixture-google");
        props.setFallbackEnabled(true);
        props.setGatewayBaseUrl("http://127.0.0.1:" + gateway.getAddress().getPort());
        String backup = "gemini:" + props.getGemini().getModel();
        props.setFreeTierFallbackOnly(true);
        // This paid standby has no credentials. It must be removed before creating any provider clients.
        props.setFallbackModels(List.of("deepseek:" + props.getDeepseek().getModel(), backup));
        props.setAdditionalFallbackModels(List.of("dashscope:" + props.getDashscope().getModel(), backup));
        var agent = new AgentScopeProperties();
        agent.setModel("openai-official:" + props.getOpenai().getModel());
        try (var models = new AgentModelService(props, agent)) {
            assertThat(models.catalog().freeTierFallbackOnly()).isTrue();
            assertThat(models.catalog().fallbackModels()).containsExactly(backup);
            var original = "original signature".getBytes(StandardCharsets.UTF_8);
            for (boolean signed : List.of(false, true)) {
                var call = ToolUseBlock.builder().id("call-1").name("lookup_label").input(Map.of("code","C7"));
                if (signed) call.metadata(Map.of(ToolUseBlock.METADATA_THOUGHT_SIGNATURE, original));
                var history = new ArrayList<Msg>();
                history.add(new UserMessage("Read the label."));
                history.add(new AssistantMessage(call.build()));
                history.add(new ToolResultMessage("call-1", "lookup_label", "violet"));
                var response = models.resolve(signed ? backup : agent.getModel()).stream(history, List.of(),
                        GenerateOptions.builder().stream(true).build()).collectList().block(Duration.ofSeconds(12));
                assertThat(response).isNotEmpty();
                assertThat(response.get(0).getContent().get(0)).isInstanceOfSatisfying(TextBlock.class,
                        text -> assertThat(text.getText()).isEqualTo("ready"));
            }
            assertThat(primaryCalls).hasValue(1);
            assertThat(googleKeys).containsExactly("fixture-google","fixture-google");
            assertThat(paths).containsOnly("/llm/gemini/v1beta/models/" + props.getGemini().getModel() + ":streamGenerateContent");
            for (int i = 0; i < bodies.size(); i++) {
                JsonNode part = bodies.get(i).path("contents").get(1).path("parts").get(0);
                byte[] expected = i == 0 ? "skip_thought_signature_validator".getBytes(StandardCharsets.UTF_8) : original;
                assertThat(Base64.getDecoder().decode(part.path("thoughtSignature").asText())).isEqualTo(expected);
            }
            assertThat(json.writeValueAsString(models.catalog())).doesNotContain("fixture-primary","fixture-google");
        } finally {
            gateway.stop(0);
        }
    }

    @Test void currentDeploymentRestrictsFrozenTasksEvenWithNoEligibleStandby() {
        var frozen = new AgentModelProperties();
        frozen.getDashscope().setApiKey("fixture-key");
        frozen.setFallbackEnabled(true);
        frozen.setFallbackModels(List.of("deepseek:" + frozen.getDeepseek().getModel()));
        var deployed = new AgentModelProperties();
        deployed.setFreeTierFallbackOnly(true);
        var effective = AgentModelService.deploymentTransport(frozen, deployed);
        var agent = new AgentScopeProperties();
        agent.setModel("dashscope:" + frozen.getDashscope().getModel());
        try (var models = new AgentModelService(effective, agent)) {
            assertThat(models.catalog().fallbackModels()).isEmpty();
            assertThat(models.catalog().fallbackModel()).isNull();
            assertThat(models.resolve(agent.getModel())).isNotNull();
            assertThat(frozen.isFreeTierFallbackOnly()).isFalse();
        }
    }

    @Test void geminiThinkingDefaultAppliesLowWithThoughtsOnlyToSupportedReasoningModels() throws Exception {
        for (String model : List.of("gemini-4-neon", "gemini-4-hydrogen", "gemini-4-carbon", "gemini-3.8-flash", "gemini-3.1-pro-preview")) {
            var config = GeminiHistoryFormatter.defaultThinkingConfig(model);
            assertThat(config).as(model).isPresent();
            assertThat(config.get().thinkingLevel().map(Object::toString)).contains("LOW");
            assertThat(config.get().includeThoughts()).contains(true);
        }
        for (String untouched : List.of("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.1-flash-lite-image",
                "gemini-3.8-flash-tts", "gemini-2.5-flash", "gemini-2.0-flash", "")) {
            assertThat(GeminiHistoryFormatter.defaultThinkingConfig(untouched)).as(untouched).isEmpty();
        }
        var explicitBuilder = com.google.genai.types.GenerateContentConfig.builder();
        new GeminiHistoryFormatter("gemini-4-neon").applyOptions(
                explicitBuilder,
                GenerateOptions.builder().thinkingBudget(512).build(),
                GenerateOptions.builder().build());
        var explicitThinking = explicitBuilder.build().thinkingConfig().orElseThrow();
        assertThat(explicitThinking.thinkingBudget()).contains(512);
        assertThat(explicitThinking.thinkingLevel()).isEmpty();

        ObjectMapper json = new ObjectMapper();
        var bodiesByPath = new java.util.concurrent.ConcurrentHashMap<String, JsonNode>();
        var gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/llm/gemini/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            bodiesByPath.put(path, json.readTree(exchange.getRequestBody()));
            byte[] data = ("data: {\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"先核对问题\",\"thought\":true}]}}]}\n\n"
                    + "data: {\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"已就绪\"}]},\"finishReason\":\"STOP\"}]}\n\n")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, data.length);
            exchange.getResponseBody().write(data);
            exchange.close();
        });
        gateway.start();

        var props = new AgentModelProperties();
        props.getGemini().setApiKey("fixture-google");
        props.getGemini().setModel("gemini-3.5-flash-lite");
        props.getGemini().setAdditionalModels(List.of("gemini-4-neon"));
        props.setGatewayBaseUrl("http://127.0.0.1:" + gateway.getAddress().getPort());
        try (var models = new AgentModelService(props, new AgentScopeProperties())) {
            var neonResponses = models.resolve("gemini:gemini-4-neon")
                    .stream(List.of(new UserMessage("只回复已就绪")), List.of(), GenerateOptions.builder().stream(true).build())
                    .collectList().block(Duration.ofSeconds(10));
            assertThat(neonResponses).hasSize(2);
            assertThat(neonResponses.get(0).getContent().get(0)).isInstanceOfSatisfying(ThinkingBlock.class,
                    tb -> assertThat(tb.getThinking()).isEqualTo("先核对问题"));
            assertThat(neonResponses.get(1).getContent().get(0)).isInstanceOfSatisfying(TextBlock.class,
                    tb -> assertThat(tb.getText()).isEqualTo("已就绪"));

            models.resolve("gemini:gemini-3.5-flash-lite")
                    .stream(List.of(new UserMessage("只回复已就绪")), List.of(), GenerateOptions.builder().stream(true).build())
                    .collectList().block(Duration.ofSeconds(10));

            JsonNode neonThinking = bodiesByPath.get("/llm/gemini/v1beta/models/gemini-4-neon:streamGenerateContent")
                    .path("generationConfig").path("thinkingConfig");
            assertThat(neonThinking.path("thinkingLevel").asText()).isEqualTo("LOW");
            assertThat(neonThinking.path("includeThoughts").asBoolean()).isTrue();

            JsonNode liteGenCfg = bodiesByPath.get("/llm/gemini/v1beta/models/gemini-3.5-flash-lite:streamGenerateContent")
                    .path("generationConfig");
            assertThat(liteGenCfg.has("thinkingConfig")).isFalse();
        } finally {
            gateway.stop(0);
        }
    }

    @Test void supervisorThinkingPoliciesApplyPerModelAndCustomOpenAiProviderWorks() throws Exception {
        // 1. Gemini explicit supervisor overrides (HIGH, XHIGH, CUSTOM, OFF)
        var xhigh = GeminiHistoryFormatter.resolveThinkingConfig("gemini-4-neon",
                new ModelThinkingPolicy("XHIGH", true, null, null)).orElseThrow();
        assertThat(xhigh.thinkingLevel().map(Object::toString)).contains("XHIGH");
        assertThat(xhigh.includeThoughts()).contains(true);

        var customGemini = GeminiHistoryFormatter.resolveThinkingConfig("gemini-4-neon",
                new ModelThinkingPolicy("CUSTOM", false, "thinkingLevel", "MEDIUM")).orElseThrow();
        assertThat(customGemini.thinkingLevel().map(Object::toString)).contains("MEDIUM");
        assertThat(customGemini.includeThoughts()).contains(false);

        var offGemini25 = GeminiHistoryFormatter.resolveThinkingConfig("gemini-2.5-flash",
                new ModelThinkingPolicy("OFF", null, null, null)).orElseThrow();
        assertThat(offGemini25.thinkingBudget()).contains(0);

        // 2. Custom OpenAI-compatible provider (like Kimi) with custom thinking parameter + x-api-key + fullUrl
        ObjectMapper json = new ObjectMapper();
        var capturedBodies = new CopyOnWriteArrayList<JsonNode>();
        var capturedHeaders = new CopyOnWriteArrayList<String>();
        var capturedPaths = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            capturedPaths.add(exchange.getRequestURI().getPath());
            capturedHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("x-api-key")));
            capturedBodies.add(json.readTree(exchange.getRequestBody()));
            byte[] sse = ("data: {\"id\":\"cmpl-1\",\"choices\":[{\"delta\":{\"content\":\"你好\"},\"finish_reason\":\"stop\"}]}\n\n"
                    + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, sse.length);
            exchange.getResponseBody().write(sse);
            exchange.close();
        });
        server.start();
        try {
            var props = new AgentModelProperties();
            var kimi = new AgentModelProperties.Connection("http://127.0.0.1:" + server.getAddress().getPort() + "/custom/chat/completions", "kimi-k2");
            kimi.setApiKey("fixture-kimi-secret");
            kimi.setUpstreamFormat("OPENAI_CHAT_COMPLETIONS");
            kimi.setAuthField("X_API_KEY");
            kimi.setFullUrl(true);
            props.setCustomProviders(Map.of("kimi", kimi));
            props.setModelThinking(Map.of("kimi:kimi-k2", new ModelThinkingPolicy("CUSTOM", null, "thinking.type", "disabled")));
            var agent = new AgentScopeProperties();
            agent.setModel("kimi:kimi-k2");
            try (var models = new AgentModelService(props, agent)) {
                var chunks = models.resolve("kimi:kimi-k2")
                        .stream(List.of(new UserMessage("hi")), List.of(), GenerateOptions.builder().stream(true).build())
                        .collectList().block(Duration.ofSeconds(10));
                assertThat(chunks).isNotEmpty();
                assertThat(capturedPaths).containsExactly("/custom/chat/completions");
                assertThat(capturedHeaders).containsExactly("fixture-kimi-secret");
                assertThat(capturedBodies.get(0).path("thinking").path("type").asText()).isEqualTo("disabled");
                assertThat(json.writeValueAsString(models.catalog())).doesNotContain("fixture-kimi-secret");
            }
        } finally {
            server.stop(0);
        }
    }
}
