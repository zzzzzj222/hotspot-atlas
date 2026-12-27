package io.hotspots.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** TrendRadar v6.13 / MCP 5，固定调用 trigger_crawl，不向上游传递账号、订阅或任意工具名。 */
final class TrendRadarFeed implements Feed {
    private static final String PROTOCOL = "2025-06-18";
    private static final DateTimeFormatter CRAWL_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");
    private final String platform;
    private final String name;
    private final URI endpoint;
    private final String token;
    private final ZoneId zone;
    private final FeedHttp http;
    private final ObjectMapper json;

    TrendRadarFeed(String platform, String name, URI endpoint, String token, ZoneId zone, FeedHttp http, ObjectMapper json) {
        this.platform = platform;
        this.name = name;
        this.endpoint = endpoint;
        this.token = token;
        this.zone = zone;
        this.http = http;
        this.json = json;
    }

    public String id() { return "trend-" + platform; }
    public String name() { return name; }
    public String metric() { return "rank"; }
    public Duration interval() { return Duration.ofMinutes(30); }

    public List<Batch> fetch(Instant now, Instant lastSuccess) throws Exception {
        var init = rpc("", "initialize", 1, Map.of("protocolVersion", PROTOCOL, "capabilities", Map.of(),
                "clientInfo", Map.of("name", "hotspots", "version", "1.0")));
        String session = init.session();
        try {
            if (!PROTOCOL.equals(result(init, 1).path("protocolVersion").asText())) {
                throw new IOException("TrendRadar MCP 协议版本不兼容");
            }
            var ack = rpc(session, "notifications/initialized", 0, Map.of());
            if (ack.status() != 202) ack.checked();
            var response = rpc(session, "tools/call", 2, Map.of("name", "trigger_crawl", "arguments",
                    Map.of("platforms", List.of(platform), "include_url", true, "save_to_local", false)));
            var call = result(response, 2);
            if (call.path("isError").asBoolean()) throw new IOException("TrendRadar 工具调用失败");
            JsonNode crawl = json.readTree(call.path("content").path(0).path("text").asText());
            var summary = crawl.path("summary");
            if (!crawl.path("success").asBoolean() || !summary.path("failed_platforms").isEmpty()) {
                throw new IOException("TrendRadar 目标平台采集失败");
            }
            Instant observed = LocalDateTime.parse(summary.path("crawl_time").asText(), CRAWL_TIME)
                    .atZone(zone).toInstant();
            if (observed.isAfter(now.plusSeconds(180))) throw new IOException("TrendRadar 时区或采集时间异常");
            if (lastSuccess != null && !observed.isAfter(lastSuccess)) return List.of();
            var items = new ArrayList<Item>();
            for (var row : crawl.path("data")) {
                if (!row.path("platform_id").asText().equals(platform)) continue;
                String url = row.path("url").asText("");
                if (url.isBlank()) url = row.path("mobile_url").asText("");
                var item = FeedItems.item(row.path("title").asText(""), url, name, row.path("ranks").path(0).asLong());
                if (item != null) items.add(item);
                if (items.size() >= 1000) break;
            }
            return List.of(new Batch(observed, items));
        } finally {
            if (!session.isBlank()) {
                try {
                    http.send(request(session).DELETE().build(), 8192);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (Exception ignored) {
                    // 部分无状态 MCP 服务不支持显式结束会话。
                }
            }
        }
    }

    private HttpRequest.Builder request(String session) {
        var request = HttpRequest.newBuilder(endpoint)
                .header("Accept", "application/json, text/event-stream")
                .header("Authorization", "Bearer " + token)
                .header("MCP-Protocol-Version", PROTOCOL);
        if (!session.isBlank()) request.header("Mcp-Session-Id", session);
        return request;
    }

    private FeedHttp.Reply rpc(String session, String method, int id, Map<String, ?> parameters) throws Exception {
        var body = json.createObjectNode().put("jsonrpc", "2.0").put("method", method);
        if (id != 0) body.put("id", id);
        body.set("params", json.valueToTree(parameters));
        var post = request(session).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
        return http.send(post, 3 * FeedHttp.MB);
    }

    private JsonNode result(FeedHttp.Reply reply, int id) throws IOException {
        String body = new String(reply.checked(), StandardCharsets.UTF_8).stripLeading();
        if (body.startsWith("{")) return readResult(body, id);
        // Streamable HTTP 也可返回 SSE。忽略预热、心跳与无关的进度通知。
        for (String event : body.split("\\R\\R")) {
            var data = new StringBuilder();
            event.lines().filter(line -> line.startsWith("data:"))
                    .forEach(line -> data.append(line.substring(5).stripLeading()).append('\n'));
            if (data.toString().isBlank()) continue;
            JsonNode message = json.readTree(data.toString());
            if (message.path("id").asInt(-1) == id) return readResult(data.toString(), id);
        }
        throw new IOException("TrendRadar 未返回本次请求结果");
    }

    private JsonNode readResult(String body, int id) throws IOException {
        var value = json.readTree(body);
        if (value.path("id").asInt(-1) != id || value.has("error") || !value.hasNonNull("result")) {
            throw new IOException("TrendRadar MCP 响应错误");
        }
        return value.path("result");
    }
}
