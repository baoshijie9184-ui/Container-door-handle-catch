package com.ruanzhu.doorhandle.module.ai.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.ruanzhu.doorhandle.module.ai.config.AgentModelProperties;
import com.ruanzhu.doorhandle.module.ai.config.AgentScopeProperties;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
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
}
