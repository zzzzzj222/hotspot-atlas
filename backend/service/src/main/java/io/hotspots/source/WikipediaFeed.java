package io.hotspots.source;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.SocketException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

record WikipediaFeed(FeedHttp http, ObjectMapper json) implements Feed {
    private static final String BASE = "https://wikimedia.org/api/rest_v1/metrics/pageviews/top/zh.wikipedia.org/all-access/";
    private static final int LIMIT = 2 * FeedHttp.MB;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu/MM/dd", Locale.ROOT);
    private static final Pattern NON_ARTICLE = Pattern.compile(
            "(?i)^(?:special|wikipedia|portal|help|user|file|category|template|talk|mediawiki|module|"
                    + "特殊|用户|用戶|维基百科|維基百科|分类|分類|模板|文件|帮助|幫助|讨论|討論):.*");

    public String id() { return "wikipedia"; }
    public String name() { return "中文维基热读"; }
    public String metric() { return "views"; }
    public Duration interval() { return Duration.ofHours(1); }

    public List<Batch> fetch(Instant now, Instant lastSuccess) throws Exception {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        for (int lag = 1; lag <= 3; lag++) {
            LocalDate day = today.minusDays(lag);
            Instant observed = day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
            if (lastSuccess != null && !observed.isAfter(lastSuccess)) return List.of();
            Batch latest = load(day);
            if (latest == null) continue;
            if (lastSuccess == null || observed.isAfter(lastSuccess.plus(1, ChronoUnit.DAYS))) {
                // 首次或跨日断档都需要前一天的基线。缺失时保留最新榜单，后续单独补采。
                try {
                    Batch previous = load(day.minusDays(1));
                    if (previous != null) return List.of(previous, latest);
                } catch (InterruptedException interrupted) {
                    throw interrupted;
                } catch (Exception unavailable) {
                    return List.of(latest);
                }
            }
            return List.of(latest);
        }
        throw new IOException("中文维基近三日热读数据暂未发布");
    }

    @Override
    public List<Batch> backfill(List<Instant> missing) throws Exception {
        // 观测时间对应统计日结束的 UTC 午夜。只补最近一个基线，避免重复请求更早的日榜。
        Instant at = missing.stream().filter(t -> t.equals(t.truncatedTo(ChronoUnit.DAYS)))
                .max(Instant::compareTo).orElse(null);
        if (at == null) return List.of();
        Batch previous = load(LocalDate.ofInstant(at, ZoneOffset.UTC).minusDays(1));
        return previous == null ? List.of() : List.of(previous);
    }

    private byte[] download(LocalDate day) throws Exception {
        URI uri = URI.create(BASE + day.format(DATE));
        // 仅在临时网络故障或网关异常时重试一次。限流、证书错误和未发布的日榜留到下一轮。
        for (int attempt = 0; ; attempt++) {
            FeedHttp.Reply response;
            try {
                response = http.get(uri, LIMIT);
            } catch (Exception failure) {
                Throwable reason = failure instanceof ExecutionException ? failure.getCause() : failure;
                if (attempt != 0 || !(reason instanceof HttpTimeoutException || reason instanceof SocketException
                        || reason instanceof TimeoutException)) throw failure;
                continue;
            }
            int status = response.status();
            if (status == 404) return null;
            if (attempt == 0 && (status == 408 || status == 502 || status == 503 || status == 504)) continue;
            return response.checked();
        }
    }

    private Batch load(LocalDate day) throws Exception {
        byte[] bytes = download(day);
        if (bytes == null) return null;
        if (bytes.length > LIMIT) throw new IOException("中文维基日榜过大");
        var rows = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(bytes).path("items");
        var data = rows.path(0);
        if (!rows.isArray() || rows.size() != 1 || !data.path("project").asText().equals("zh.wikipedia")
                || (data.has("access") && !"all-access".equals(data.path("access").asText()))
                || !day.format(DATE).equals(data.path("year").asText() + "/" + data.path("month").asText()
                        + "/" + data.path("day").asText())) {
            throw new IOException("中文维基统计日期或站点不匹配");
        }
        var articles = data.path("articles");
        if (!articles.isArray() || articles.size() > 1000) throw new IOException("中文维基条目列表格式异常");
        var items = new ArrayList<Item>();
        for (var article : articles) {
            String page = article.path("article").textValue();
            var views = article.path("views");
            if (page == null || page.isBlank() || page.length() > 400 || page.equals("-") || NON_ARTICLE.matcher(page).matches()
                    || !views.isIntegralNumber() || !views.canConvertToLong() || views.longValue() <= 0) continue;
            String url = "https://zh.wikipedia.org/wiki/" + URLEncoder.encode(page, StandardCharsets.UTF_8).replace("+", "%20");
            var item = FeedItems.item(page.replace('_', ' '), url, "中文维基百科", views.longValue());
            if (item != null) items.add(item);
        }
        if (items.isEmpty()) throw new IOException("中文维基日榜没有有效条目");
        return new Batch(day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant(), items);
    }
}
