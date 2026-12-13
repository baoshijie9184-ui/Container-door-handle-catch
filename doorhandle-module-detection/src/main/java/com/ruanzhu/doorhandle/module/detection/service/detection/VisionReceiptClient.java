package com.ruanzhu.doorhandle.module.detection.service.detection;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.module.detection.config.VisionSignatures;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

@Component
public class VisionReceiptClient {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final String url, token, key;
    private final ObjectMapper json;

    public VisionReceiptClient(ObjectMapper json, @Value("${detection.preview.url:}") String url,
            @Value("${detection.preview.token:}") String token, @Value("${DETECTION_EVENT_KEY:}") String key) {
        this.json=json;
        this.url=url;
        this.token=token;
        this.key=key;
    }

    public record Receipt(String task_id, String dispatch_id, String status, String result_json, String result_sha256) {}
    private record Response(Receipt receipt, Integer released) {}

    public Optional<Receipt> read(String task, String dispatch) {
        var receipt = request("read",task,dispatch).receipt();
        if (receipt != null && (!task.equals(receipt.task_id()) || !dispatch.equals(receipt.dispatch_id())))
            throw new BusinessException(503,"检测回执标识不匹配");
        return Optional.ofNullable(receipt);
    }

    public int release(String task, String dispatch) {
        Integer released=request("release",task,dispatch).released();
        if (released == null || released < 0 || released > 1) throw new BusinessException(503,"检测回执释放结果不明确");
        return released;
    }

    private Response request(String action,String task,String dispatch) {
        String path="/v1/receipts/"+action;
        try {
            if (token.isBlank() || url.isBlank()) throw new IllegalStateException();
            byte[] body=json.writeValueAsBytes(Map.of("taskId",task,"dispatchId",dispatch));
            var request=HttpRequest.newBuilder(URI.create(url+path)).timeout(Duration.ofSeconds(5))
                    .header("Authorization","Bearer "+token)
                    .header(VisionSignatures.HEADER,HexFormat.of().formatHex(VisionSignatures.sign(key,path,body)))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            var response=http.send(request,HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode()==200) {
                var node=json.readTree(response.body());
                if (node.has(action.equals("read") ? "receipt" : "released"))
                    return json.treeToValue(node,Response.class);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (java.io.IOException | RuntimeException failed) {
            // Never treat a timeout as proof that no execution exists.
        }
        throw new BusinessException(503,"检测执行回执暂不可核实，请稍后重试");
    }
}
