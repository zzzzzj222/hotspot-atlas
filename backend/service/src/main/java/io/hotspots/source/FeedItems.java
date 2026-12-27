package io.hotspots.source;

import java.net.URI;
import java.util.List;
import java.util.regex.Pattern;

final class FeedItems {
    private record Category(String name, Pattern pattern) {
        Category(String name, String words) { this(name, Pattern.compile(words, Pattern.CASE_INSENSITIVE)); }
    }

    private static final List<Category> CATEGORIES = List.of(
            new Category("体育", "足球|篮球|籃球|排球|网球|網球|联赛|聯賽|世界杯|世界盃|冠军|冠軍|奥运|奧運|NBA|CBA|体育|體育|决赛|決賽"),
            new Category("科技", "人工智[能慧]|(?<![a-z])AI(?![a-z])|大模型|科技|芯片|晶片|半导体|半導體|手机|手機|机器人|機器人|量子|航天|软件|軟體|互联网|網路|[电電]池|智驾|储能|儲能"),
            new Category("财经", "基金|期货|期貨|股市|[美港台陸A]股|证券|證券|交易所|投资|投資|上市|货币|貨幣|经济|經濟|金融|财报|財報|银行|銀行|融资|融資|利率|营收|營收|市場|市场"),
            new Category("文娱", "电影|電影|电视|電視|演唱会|演唱會|艺人|藝人|娱乐|娛樂|音乐|音樂|歌手|剧集|劇集|演员|演員|导演|導演|动画|動畫|游戏|遊戲"),
            new Category("社会", "学校|學校|教育|医院|醫院|交通|公路|高铁|高鐵|交警|警方|法院|火灾|火災|地震|天气|天氣|暴雨|居民|社区|社區|民生|安全|疫情|政策")
    );

    private FeedItems() {}

    static Feed.Item item(String rawTitle, String rawUrl, String publisher, long value) {
        String title = text(rawTitle);
        if (title.isEmpty() || title.length() > 400 || value <= 0 || rawUrl.length() > 2000) return null;
        try {
            URI url = URI.create(rawUrl.strip());
            if (url.getHost() == null || url.getUserInfo() != null ||
                    !("https".equalsIgnoreCase(url.getScheme()) || "http".equalsIgnoreCase(url.getScheme()))) return null;
            String name = text(publisher);
            if (name.isEmpty() || name.length() > 120) name = url.getHost();
            String category = CATEGORIES.stream().filter(c -> c.pattern.matcher(title).find())
                    .map(Category::name).findFirst().orElse("其他");
            return new Feed.Item(title, url.toString(), name, category, value);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    static String text(String value) {
        return value.replaceAll("[\\p{Cc}\\p{Cf}\\p{Z}\\s]+", " ").strip();
    }
}
