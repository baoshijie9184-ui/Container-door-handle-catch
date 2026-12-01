package com.ruanzhu.doorhandle.module.model.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DetectionWorkerModels {
    private final ObjectMapper json;
    private final String url;
    private final String token;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public DetectionWorkerModels(ObjectMapper json, @Value("${detection.preview.url:}") String url,
                                 @Value("${detection.preview.token:}") String token) {
        this.json = json;
        this.url = url;
        this.token = token;
    }

    /** The inference service returns the primary model first and never exposes checkpoint paths. */
    public Map<Integer, String> loaded() {
        if (url.isBlank() || token.isBlank()) throw unavailable();
        var request = HttpRequest.newBuilder(URI.create(url + "/models")).timeout(Duration.ofSeconds(3))
                .header("Authorization", "Bearer " + token).GET().build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var input = response.body()) {
                if (response.statusCode() != 200) throw unavailable();
                byte[] body = input.readNBytes(32_769);
                if (body.length > 32_768) throw unavailable();
                var rows = json.readTree(body);
                if (rows == null || !rows.isArray()) throw unavailable();
                var models = new LinkedHashMap<Integer, String>();
                for (var row : rows) {
                    var id = row.path("modelId");
                    var version = row.path("revision").asText();
                    if (!id.isIntegralNumber() || !id.canConvertToInt() || id.intValue() <= 0
                            || !version.matches("[0-9a-f]{16}") || models.put(id.intValue(), version) != null)
                        throw unavailable();
                }
                return models;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (IOException failure) {
            throw unavailable();
        }
    }

    private static BusinessException unavailable() {
        return new BusinessException(503, "暂时无法读取检测服务的模型映射，请稍后重试");
    }
}
