package io.hotspots;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** Match explicit title mentions only. A coordinate represents an area, not the scene of an incident. */
final class GeographicIndex {
    record Place(String id, String name, String kind, double lat, double lon, String parentId) {}

    private static final class Node {
        final Map<Character, Node> next = new HashMap<>();
        final List<Place> matches = new ArrayList<>();
    }
    private static final Node ROOT = new Node();
    private static final Map<String, Place> PLACES = new HashMap<>();
    private static final Pattern BYLINE = Pattern.compile("[-_|｜—]{1,3}\\s*(?:凤凰网房产\\S{0,8}|\\S{1,22}"
            + "(?:新闻|新聞|日报|日報|时报|時報|网|網|新聞台|客户端|客戶端|频道|頻道)(?:[-_|｜—].*)?)$");
    // Mask common homonyms and word-boundary collisions while preserving any other explicit locations.
    private static final Pattern NON_PLACE = Pattern.compile("李四川|郝海[东東]|方大同|河北彩花|李[宝寶]安|[韩韓][国國]瑜"
            + "|美[国國][队隊][长長]|[边邊]海防|未[开開]封|平衡水[油分]|暮[云雲]南板[块塊]|[崑昆]山科[技大]");

    static {
        try (var in = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(GeographicIndex.class.getResourceAsStream("/places.tsv")), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] v = line.split("\\t", -1);
                Place place = new Place(v[0], v[1], v[2], Double.parseDouble(v[3]), Double.parseDouble(v[4]),
                        v[5].isEmpty() ? null : v[5]);
                if (PLACES.put(place.id, place) != null || !place.id.matches("[a-z0-9-]{1,48}")
                        || !(Math.abs(place.lat)<=90 && Math.abs(place.lon)<=180)) {
                    throw new IllegalStateException("地点数据异常 " + place.id);
                }
                for (String alias : v[6].split("\\|")) {
                    if (alias.length() < 2) continue;
                    Node node = ROOT;
                    for (int i=0; i<alias.length(); i++)
                        node = node.next.computeIfAbsent(alias.charAt(i), k -> new Node());
                    if (!node.matches.contains(place)) node.matches.add(place);
                }
            }
            for (Place p : PLACES.values()) {
                int depth=0;
                for (Place a=p; a.parentId!=null; a=PLACES.get(a.parentId))
                    if (!PLACES.containsKey(a.parentId) || ++depth>6)
                        throw new IllegalStateException("地点层级异常 " + p.id);
            }
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    private static Set<Place> parents(Collection<Place> places) {
        Set<Place> result = new LinkedHashSet<>();
        for (Place p : places)
            for (Place a = PLACES.get(p.parentId); a!=null; a=PLACES.get(a.parentId)) result.add(a);
        return result;
    }

    static List<Place> match(String title) {
        if (title == null || title.isBlank()) return List.of();
        String text = NON_PLACE.matcher(BYLINE.matcher(title).replaceFirst("")).replaceAll(" ");
        List<List<Place>> tokens = new ArrayList<>();
        Set<Place> context = new HashSet<>();
        for (int i=0; i<text.length();) {
            Node node=ROOT, longest=null;
            int end=i+1;
            for (int j=i; j<text.length(); j++) {
                node=node.next.get(text.charAt(j));
                if (node==null) break;
                if (!node.matches.isEmpty()) { longest=node; end=j+1; }
            }
            if (longest!=null) {
                tokens.add(longest.matches);
                if (longest.matches.size()==1 && longest.matches.getFirst().parentId!=null)
                    context.add(longest.matches.getFirst());
            }
            i=end;
        }
        if (tokens.isEmpty()) return List.of();
        Set<Place> result = new LinkedHashSet<>();
        for (List<Place> possible : tokens) {
            if (possible.size()==1) result.add(possible.getFirst());
            else {
                // 同名区县必须有明确上级地名，避免把“朝阳区”默认定位到北京。
                List<Place> candidates = possible.stream().filter(p -> !Collections.disjoint(
                        context, parents(List.of(p)))).toList();
                if (candidates.size()==1) result.add(candidates.getFirst());
            }
        }
        result.removeAll(parents(result));
        return List.copyOf(result);
    }

    static List<Place> grouped(String title) {
        List<Place> matched = match(title);
        if (matched.isEmpty()) return matched;
        var result = new ArrayList<>(matched);
        result.addAll(parents(matched));
        return result;
    }
}
