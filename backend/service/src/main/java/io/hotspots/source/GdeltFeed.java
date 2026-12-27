package io.hotspots.source;

import org.jsoup.parser.Parser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

/** GDELT 2.1 translation GKG。只下载官方固定域名下的时间批次，不访问新闻原文。 */
record GdeltFeed(FeedHttp http) implements Feed {
    private static final String BASE = "https://data.gdeltproject.org/gdeltv2/";
    private static final String SUFFIX = ".translation.gkg.csv.zip";
    private static final Pattern LATEST = Pattern.compile("/(\\d{14})\\.translation\\.gkg\\.csv\\.zip\\s*$", Pattern.MULTILINE);
    private static final DateTimeFormatter BATCH = DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final Pattern PAGE_TITLE = Pattern.compile("<PAGE_TITLE>([^<]{1,8192})</PAGE_TITLE>");
    private static final int MAX_EXPANDED = 200 * FeedHttp.MB;

    public String id() { return "gdelt"; }
    public String name() { return "GDELT 中文报道"; }
    public String metric() { return "coverage"; }
    public Duration interval() { return Duration.ofMinutes(15); }

    public List<Batch> fetch(Instant now, Instant lastSuccess) throws Exception {
        byte[] index = http.get(URI.create(BASE + "lastupdate-translation.txt"), 8192).checked();
        var match = LATEST.matcher(new String(index, StandardCharsets.UTF_8));
        if (!match.find()) throw new IOException("GDELT 索引缺少多语 GKG 批次");
        Instant latest = LocalDateTime.parse(match.group(1), BATCH).toInstant(ZoneOffset.UTC);
        if (latest.isAfter(now.plusSeconds(120)) || latest.getEpochSecond() % interval().toSeconds() != 0) {
            throw new IOException("GDELT 批次时间异常");
        }
        if (lastSuccess != null && !latest.isAfter(lastSuccess)) return List.of();

        // 最新索引可能领先实际归档。先取最新可用数据，断档交给定向回补。
        var candidates = new ArrayList<Instant>();
        for (int i = 0; i < 8; i++) {
            Instant observed = latest.minus(interval().multipliedBy(i));
            if (lastSuccess != null && !observed.isAfter(lastSuccess)) break;
            candidates.add(observed);
        }
        int recent = Math.min(5,candidates.size());
        var batches = archives(candidates.subList(0,recent), lastSuccess == null);
        // 最近五个文件均尚未发布时，最多再向前找三个时间点，找到一个就停止。
        if (batches.isEmpty() && recent<candidates.size())
            batches = archives(candidates.subList(recent,candidates.size()),true);
        if (batches.isEmpty()) throw new IOException("GDELT 已发布索引，批次文件暂不可用");
        return batches;
    }

    @Override
    public List<Batch> backfill(List<Instant> missing) throws Exception {
        return archives(missing.stream()
                .filter(at -> at.getNano() == 0 && at.getEpochSecond() % interval().toSeconds() == 0)
                .distinct().limit(4).toList(), false);
    }

    private List<Batch> archives(List<Instant> candidates, boolean firstOnly) throws Exception {
        var batches = new ArrayList<Batch>();
        Exception failure = null;
        for (Instant observed : candidates) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            try {
                var archive = http.get(URI.create(BASE + BATCH.format(observed) + SUFFIX), 40 * FeedHttp.MB);
                if (archive.status() == 404) continue;
                batches.add(parse(observed, archive.checked()));
                if (firstOnly) break;
            } catch (InterruptedException interrupted) {
                throw interrupted;
            } catch (Exception unavailable) {
                // 单个归档超时、损坏或没有中文条目时，其他有效批次仍可入库。
                failure = unavailable;
            }
        }
        if (batches.isEmpty() && failure != null) throw failure;
        batches.sort(Comparator.comparing(Batch::observedAt));
        return batches;
    }

    static Batch parse(Instant observed, byte[] zip) throws IOException {
        Map<String, Item> entries = new LinkedHashMap<>();
        String timestamp = BATCH.format(observed);
        try (var stream = new ZipInputStream(new ByteArrayInputStream(zip))) {
            var entry = stream.getNextEntry();
            if (entry == null || entry.isDirectory() || entry.getSize() > MAX_EXPANDED) {
                throw new IOException("GDELT 压缩包格式或大小异常");
            }
            // GKG 第 27 列可能很长，按行解析并同时限制单行和总解压大小。
            var line = new ByteArrayOutputStream();
            var chunk = new byte[16 * 1024];
            int total = 0;
            int count;
            while ((count = stream.read(chunk)) != -1) {
                total += count;
                if (total > MAX_EXPANDED) throw new IOException("GDELT 解压超过限制");
                int start = 0;
                for (int i = 0; i < count; i++) {
                    if (chunk[i] != '\n') continue;
                    line.write(chunk, start, i - start);
                    readRow(line, timestamp, entries);
                    line.reset();
                    start = i + 1;
                }
                line.write(chunk, start, count - start);
                if (line.size() > 2 * FeedHttp.MB) throw new IOException("GDELT 单行超过限制");
            }
            if (line.size() > 0) readRow(line, timestamp, entries);
        }
        return new Batch(observed, List.copyOf(entries.values()));
    }

    private static void readRow(ByteArrayOutputStream line, String timestamp, Map<String, Item> entries) {
        String row = line.toString(StandardCharsets.UTF_8);
        if (!row.contains("srclc:zho;")) return;
        String[] fields = row.split("\t", 27);
        if (fields.length != 27 || !fields[1].equals(timestamp) || !fields[25].startsWith("srclc:zho;")) return;
        var match = PAGE_TITLE.matcher(fields[26]);
        if (!match.find()) return;
        String title = Parser.unescapeEntities(match.group(1), false)
                .replaceFirst("(?:\\s+\\|\\s+|_)[^_]{1,15}(?:_[^_]{1,12}){0,3}$", "");
        var item = FeedItems.item(title, fields[4], fields[3], 1);
        if (item != null) entries.putIfAbsent(item.url(), item);
    }
}
